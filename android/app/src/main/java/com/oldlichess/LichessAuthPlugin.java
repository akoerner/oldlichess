package com.oldlichess;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;

/**
 * Performs a POST to lichess from a page served by lichess itself.
 *
 * The app's own origin is http://localhost, so every request it makes is
 * cross-site. Cloudflare answers a cross-site POST to /login with a managed
 * challenge, and that response carries no Access-Control-Allow-Origin, so the
 * WebView discards it before the app can read it and fetch rejects. Running the
 * same POST from a document on https://lichess.org makes it same-origin, which
 * removes both the challenge and the CORS check.
 *
 * The UA is deliberately left at the WebView default. lila skips its Turnstile
 * check for user agents containing "Lichobile/" but also refuses to log those
 * in at all while its lichobileLogin switch is off, so this path takes the
 * other branch and answers Turnstile instead.
 */
@CapacitorPlugin(name = "LichessAuth")
public class LichessAuthPlugin extends Plugin {

  private static final String BRIDGE = "OldLichessAuthBridge";
  private static final long DEFAULT_TIMEOUT_MS = 45000;
  private static final long REVEAL_AFTER_MS = 8000;

  @PluginMethod
  public void post(final PluginCall call) {
    final String path = call.getString("path");
    // serveLogin redirects straight to the lobby when the cookie jar already
    // holds a session, which would leave no form to read the sitekey from, so
    // the caller passes the page to load separately from the path to POST to.
    final String page = call.getString("page", path);
    final String body = call.getString("body", "{}");
    final String origin = call.getString("origin", "https://lichess.org");
    final int apiVersion = call.getInt("apiVersion", 5);
    final long timeout = call.getInt("timeout", (int) DEFAULT_TIMEOUT_MS);

    if (path == null || !path.startsWith("/") || path.startsWith("//")
      || page == null || !page.startsWith("/") || page.startsWith("//")) {
      call.reject("A relative path beginning with a single slash is required");
      return;
    }

    getActivity().runOnUiThread(new Runnable() {
      @Override
      public void run() {
        new Session(call, origin, page, path, body, apiVersion, timeout).start();
      }
    });
  }

  private class Session {
    private final PluginCall call;
    private final String origin;
    private final String page;
    private final String path;
    private final String body;
    private final int apiVersion;
    private final long timeout;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private WebView webView;
    private boolean injected = false;
    private boolean settled = false;

    Session(PluginCall call, String origin, String page, String path, String body, int apiVersion, long timeout) {
      this.call = call;
      this.origin = origin;
      this.page = page;
      this.path = path;
      this.body = body;
      this.apiVersion = apiVersion;
      this.timeout = timeout;
    }

    void start() {
      webView = new WebView(getActivity());
      WebSettings settings = webView.getSettings();
      settings.setJavaScriptEnabled(true);
      settings.setDomStorageEnabled(true);

      CookieManager cookies = CookieManager.getInstance();
      cookies.setAcceptCookie(true);
      cookies.setAcceptThirdPartyCookies(webView, true);

      webView.addJavascriptInterface(new Object() {
        @JavascriptInterface
        public void report(String json) {
          onReport(json);
        }
      }, BRIDGE);

      webView.setWebViewClient(new WebViewClient() {
        @Override
        public void onPageFinished(final WebView view, String url) {
          if (injected || url == null || !url.startsWith(origin)) return;
          // Cloudflare may serve its interstitial at this URL first and load
          // the real page only afterwards. The password field is what tells
          // the two apart, and it is present on both /login and /signup.
          view.evaluateJavascript(
            "!!document.querySelector('input[name=\"password\"]')",
            value -> {
              if (!injected && "true".equals(value)) {
                injected = true;
                view.evaluateJavascript(buildScript(), null);
              }
            });
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
          if (request != null && request.isForMainFrame()) {
            finish(0, "Could not reach " + origin);
          }
        }
      });

      // Laid out and drawn so Turnstile can render, but transparent until it
      // turns out to want a tap.
      webView.setAlpha(0f);

      ProgressBar spinner = new ProgressBar(getActivity());
      FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      spinnerParams.gravity = Gravity.CENTER;

      FrameLayout root = new FrameLayout(getActivity());
      root.addView(webView, new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
      root.addView(spinner, spinnerParams);

      dialog = new Dialog(getActivity());
      dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
      dialog.setContentView(root);
      dialog.setCancelable(true);
      dialog.setOnCancelListener(d -> finish(0, "Sign in cancelled"));
      Window window = dialog.getWindow();
      if (window != null) {
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
      }
      dialog.show();

      handler.postDelayed(() -> {
        if (!settled && webView != null) webView.setAlpha(1f);
      }, REVEAL_AFTER_MS);

      handler.postDelayed(() -> finish(0, "Request timeout."), timeout);

      webView.loadUrl(origin + page);
    }

    private String buildScript() {
      String payload = JSONObject.quote(body);
      String url = JSONObject.quote(origin + path);
      String accept = JSONObject.quote("application/vnd.lichess.v" + apiVersion + "+json");

      return "(async function(){\n"
        + "  var report = function(o){ try { " + BRIDGE + ".report(JSON.stringify(o)) } catch (e) {} };\n"
        + "  try {\n"
        + "    var payload = JSON.parse(" + payload + ");\n"
        + "    var el = document.querySelector('.cf-turnstile');\n"
        + "    if (el && window.turnstile && el.dataset.sitekey) {\n"
        + "      var token = await new Promise(function(resolve){\n"
        + "        var host = document.createElement('div');\n"
        + "        document.body.appendChild(host);\n"
        + "        try {\n"
        + "          var id = window.turnstile.render(host, {\n"
        + "            sitekey: el.dataset.sitekey,\n"
        + "            callback: resolve,\n"
        + "            'error-callback': function(){ resolve(null) },\n"
        + "            'timeout-callback': function(){ resolve(null) }\n"
        + "          });\n"
        + "          window.turnstile.execute(id);\n"
        + "        } catch (e) { resolve(null) }\n"
        + "      });\n"
        + "      if (token) payload['cf-turnstile-response'] = token;\n"
        + "    }\n"
        + "    var r = await fetch(" + url + ", {\n"
        + "      method: 'POST',\n"
        + "      credentials: 'include',\n"
        + "      headers: {\n"
        + "        'Accept': " + accept + ",\n"
        + "        'Content-Type': 'application/json; charset=UTF-8',\n"
        + "        'X-Requested-With': 'XMLHttpRequest'\n"
        + "      },\n"
        + "      body: JSON.stringify(payload)\n"
        + "    });\n"
        + "    report({ status: r.status, body: await r.text() });\n"
        + "  } catch (e) {\n"
        + "    report({ status: 0, body: String((e && e.message) || e) });\n"
        + "  }\n"
        + "})()";
    }

    private void onReport(String json) {
      JSObject parsed;
      try {
        parsed = new JSObject(json);
      } catch (Exception e) {
        finish(0, "Malformed response from the sign in page");
        return;
      }
      final int status = parsed.optInt("status", 0);
      final String responseBody = parsed.optString("body", "");
      handler.post(() -> finish(status, responseBody));
    }

    private void finish(int status, String responseBody) {
      if (settled) return;
      settled = true;
      handler.removeCallbacksAndMessages(null);

      CookieManager.getInstance().flush();

      if (webView != null) {
        webView.removeJavascriptInterface(BRIDGE);
        webView.stopLoading();
        ViewGroup parent = (ViewGroup) webView.getParent();
        if (parent != null) parent.removeView(webView);
        webView.destroy();
        webView = null;
      }
      if (dialog != null) {
        dialog.setOnCancelListener(null);
        if (dialog.isShowing()) dialog.dismiss();
        dialog = null;
      }

      JSObject result = new JSObject();
      result.put("status", status);
      result.put("body", responseBody);
      call.resolve(result);
    }
  }
}
