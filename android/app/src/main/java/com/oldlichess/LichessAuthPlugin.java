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

import java.net.URLDecoder;

/**
 * Signs in through a top level form POST in a WebView and reads the session id
 * out of the resulting cookie.
 *
 * Cloudflare answers a POST to /login from this WebView with a managed
 * challenge. lichess's own login page posts the same way (ui/bits/src/bits.auth.ts
 * submits via fetch), so the request shape is not what trips it; the WebView
 * itself is. A managed challenge can only be cleared by rendering it, which a
 * fetch cannot do and a navigation can, so the credentials go out as a real
 * form submission and Cloudflare replays it once solved.
 *
 * lila then answers the html branch with a redirect and a session cookie
 * instead of the json the app used to read. That costs nothing: play signs the
 * cookie but does not encrypt it (conf/base.conf notes the secret is public),
 * so the sessionId entry is readable, and it is the same value the app sends
 * back as a header.
 *
 * The UA is deliberately left at the WebView default. lila skips Turnstile for
 * user agents containing "Lichobile/" but also refuses to log those in while
 * its lichobileLogin switch is off, so this path takes the other branch and
 * answers Turnstile with a token of its own.
 */
@CapacitorPlugin(name = "LichessAuth")
public class LichessAuthPlugin extends Plugin {

  private static final String COOKIE = "lila2";
  private static final String SESSION_KEY = "sessionId";
  private static final int MAX_ATTEMPTS = 3;

  /** "" off the form, the error text on it, or "unknown" when it carries none. */
  private static final String PROBE =
    "(function(){"
      + "var f = document.querySelector('input[name=\"password\"]');"
      + "if (!f) return '';"
      + "var e = document.querySelector('.form-group.is-invalid .form-help, .error:not(.none)');"
      + "return (e && e.textContent.trim()) || 'unknown';"
      + "})()";
  private static final long DEFAULT_TIMEOUT_MS = 90000;
  private static final long REVEAL_AFTER_MS = 6000;

  @PluginMethod
  public void signIn(final PluginCall call) {
    final String username = call.getString("username");
    final String password = call.getString("password");
    final String token = call.getString("token");
    final String origin = call.getString("origin", "https://lichess.org");
    final long timeout = call.getInt("timeout", (int) DEFAULT_TIMEOUT_MS);

    if (username == null || password == null) {
      call.reject("A username and password are required");
      return;
    }

    getActivity().runOnUiThread(new Runnable() {
      @Override
      public void run() {
        new Attempt(call, origin, username, password, token, timeout).start();
      }
    });
  }

  private class Attempt {
    private final PluginCall call;
    private final String origin;
    private final String username;
    private final String password;
    private final String token;
    private final long timeout;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private WebView webView;
    private boolean submitted = false;
    private boolean settled = false;
    private int attempts = 0;

    Attempt(PluginCall call, String origin, String username, String password, String token, long timeout) {
      this.call = call;
      this.origin = origin;
      this.username = username;
      this.password = password;
      this.token = token;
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

      webView.setWebViewClient(new WebViewClient() {
        @Override
        public void onPageFinished(final WebView view, String url) {
          onPage(view, url);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
          if (request != null && request.isForMainFrame() && !submitted) {
            fail("Could not reach " + origin);
          }
        }
      });

      // Laid out and drawn so Turnstile and any challenge can run, but
      // transparent until it turns out to want a tap.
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
      dialog.setOnCancelListener(d -> fail("Sign in cancelled"));
      Window window = dialog.getWindow();
      if (window != null) {
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
      }
      dialog.show();

      handler.postDelayed(() -> {
        if (!settled && webView != null) webView.setAlpha(1f);
      }, REVEAL_AFTER_MS);

      handler.postDelayed(() -> fail("Request timeout."), timeout);

      // switch keeps serveLogin on the form rather than redirecting to the
      // lobby when the jar still holds a session from an earlier sign in
      webView.loadUrl(origin + "/login?switch=1");
    }

    private void onPage(final WebView view, String url) {
      if (settled) return;

      String sessionId = readSessionId();
      if (sessionId != null) {
        succeed(sessionId);
        return;
      }

      if (url == null || !url.startsWith(origin)) return;

      if (!submitted) {
        // Cloudflare may serve its interstitial first, so wait for the form
        // itself rather than acting on the first page that loads.
        view.evaluateJavascript(
          "!!document.querySelector('input[name=\"password\"]')",
          value -> {
            if (!submitted && !settled && "true".equals(value)) submit(view);
          });
        return;
      }

      // Back on a page after submitting and with no session cookie: either the
      // challenge is still in play, or lila re-rendered the form with an error.
      view.evaluateJavascript(PROBE, value -> {
        if (settled || value == null || "null".equals(value)) return;
        String message = stripJsString(value);
        if (message.isEmpty()) return;
        if ("unknown".equals(message)) {
          // The form again with nothing wrong on it. Cloudflare clears a
          // challenge by re-issuing the original url as a GET, so the post body
          // is gone, but the clearance cookie it set lets the next one through.
          if (attempts < MAX_ATTEMPTS) submit(view);
          else fail("Cloudflare challenge did not clear after " + attempts + " attempts.");
          return;
        }
        fail(message);
      });
    }

    private void submit(WebView view) {
      submitted = true;
      attempts++;
      view.evaluateJavascript(buildSubmitScript(), null);
    }

    private String buildSubmitScript() {
      String u = JSONObject.quote(username);
      String p = JSONObject.quote(password);
      String t = token == null ? "null" : JSONObject.quote(token);

      return "(async function(){\n"
        + "  var add = function(f, n, v){\n"
        + "    var i = document.createElement('input');\n"
        + "    i.type = 'hidden'; i.name = n; i.value = v; f.appendChild(i);\n"
        + "  };\n"
        + "  var tt = null;\n"
        + "  var el = document.querySelector('.cf-turnstile');\n"
        + "  if (el && window.turnstile && el.dataset.sitekey) {\n"
        + "    tt = await new Promise(function(resolve){\n"
        + "      var done = false;\n"
        + "      var settle = function(v){ if (!done) { done = true; resolve(v) } };\n"
        + "      setTimeout(function(){ settle(null) }, 25000);\n"
        + "      var host = document.createElement('div');\n"
        + "      if (el.parentNode) el.parentNode.insertBefore(host, el);\n"
        + "      else document.body.appendChild(host);\n"
        + "      try {\n"
        // default execution mode runs the challenge on render and calls back
        // with the token; execute() is only for execution: 'execute'
        + "        window.turnstile.render(host, {\n"
        + "          sitekey: el.dataset.sitekey,\n"
        + "          callback: settle,\n"
        + "          'error-callback': function(){ settle(null) },\n"
        + "          'timeout-callback': function(){ settle(null) }\n"
        + "        });\n"
        + "      } catch (e) { settle(null) }\n"
        + "    });\n"
        + "  }\n"
        + "  var f = document.createElement('form');\n"
        + "  f.method = 'POST';\n"
        + "  f.action = '/login';\n"
        + "  f.style.display = 'none';\n"
        + "  add(f, 'username', " + u + ");\n"
        + "  add(f, 'password', " + p + ");\n"
        + "  var tok = " + t + ";\n"
        + "  if (tok) add(f, 'token', tok);\n"
        + "  if (tt) add(f, 'cf-turnstile-response', tt);\n"
        + "  document.body.appendChild(f);\n"
        // a real navigation, so Cloudflare can render a challenge and replay
        // this POST once it is cleared
        + "  f.submit();\n"
        + "})()";
    }

    private String readSessionId() {
      String header = CookieManager.getInstance().getCookie(origin);
      if (header == null) return null;
      for (String cookie : header.split(";")) {
        String trimmed = cookie.trim();
        if (!trimmed.startsWith(COOKIE + "=")) continue;
        String value = trimmed.substring(COOKIE.length() + 1);
        int dash = value.indexOf('-');
        if (dash >= 0) value = value.substring(dash + 1);
        for (String pair : value.split("&")) {
          int eq = pair.indexOf('=');
          if (eq <= 0) continue;
          if (!SESSION_KEY.equals(decode(pair.substring(0, eq)))) continue;
          String id = decode(pair.substring(eq + 1));
          if (!id.isEmpty()) return id;
        }
      }
      return null;
    }

    private String decode(String s) {
      try {
        return URLDecoder.decode(s, "UTF-8");
      } catch (Exception e) {
        return s;
      }
    }

    private String stripJsString(String value) {
      if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
        try {
          return new JSONObject("{\"v\":" + value + "}").optString("v", "");
        } catch (Exception e) {
          return value.substring(1, value.length() - 1);
        }
      }
      return value;
    }

    private void succeed(String sessionId) {
      JSObject result = new JSObject();
      result.put("sessionId", sessionId);
      settle(result, null);
    }

    private void fail(String message) {
      settle(null, message);
    }

    private void settle(JSObject result, String error) {
      if (settled) return;
      settled = true;
      handler.removeCallbacksAndMessages(null);

      CookieManager.getInstance().flush();

      if (webView != null) {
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

      if (result != null) call.resolve(result);
      else call.reject(error == null ? "Sign in failed" : error);
    }
  }
}
