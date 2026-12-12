package com.oldlichess;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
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

import java.net.URLDecoder;

/**
 * Signs in on lichess's own login page in a WebView and reads the session id
 * out of the resulting cookie.
 *
 * Posting credentials from the app does not work any more: Cloudflare answers
 * a POST to /login from this WebView with a managed challenge, which only
 * clears by being rendered, and clearing it re-issues the url as a GET so the
 * body is lost. Driving lichess's page instead means its own script answers
 * Turnstile, and two factor, password reset and registration come along for
 * free.
 *
 * lila signs the session cookie but does not encrypt it (conf/base.conf notes
 * the secret is public), so the sessionId entry is readable, and it is the
 * same value the app sends back as a header.
 *
 * The cookie is polled rather than read on navigation because lichess submits
 * the form with fetch (ui/bits/src/bits.auth.ts), so it can be set without any
 * page load of its own.
 */
@CapacitorPlugin(name = "LichessAuth")
public class LichessAuthPlugin extends Plugin {

  private static final String COOKIE = "lila2";
  private static final String SESSION_KEY = "sessionId";
  private static final long POLL_MS = 400;
  private static final long DEFAULT_TIMEOUT_MS = 300000;

  @PluginMethod
  public void signIn(final PluginCall call) {
    final String origin = call.getString("origin", "https://lichess.org");
    final long timeout = call.getInt("timeout", (int) DEFAULT_TIMEOUT_MS);

    getActivity().runOnUiThread(new Runnable() {
      @Override
      public void run() {
        new Attempt(call, origin, timeout).start();
      }
    });
  }

  private class Attempt {
    private final PluginCall call;
    private final String origin;
    private final long timeout;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private WebView webView;
    private boolean settled = false;

    Attempt(PluginCall call, String origin, long timeout) {
      this.call = call;
      this.origin = origin;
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
        public void onPageFinished(WebView view, String url) {
          if (!settled && view != null) view.setAlpha(1f);
          check();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
          if (request != null && request.isForMainFrame() && readSessionId() == null) {
            fail("Could not reach " + origin);
          }
        }
      });

      // hidden only until the page has something to show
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
      // back walks the page history first, so password reset and registration
      // are escapable without dropping the whole attempt
      dialog.setOnKeyListener((d, keyCode, event) -> {
        if (keyCode == KeyEvent.KEYCODE_BACK
          && event.getAction() == KeyEvent.ACTION_UP
          && webView != null
          && webView.canGoBack()) {
          webView.goBack();
          return true;
        }
        return false;
      });
      Window window = dialog.getWindow();
      if (window != null) {
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
      }
      dialog.show();

      handler.postDelayed(() -> fail("Sign in timed out"), timeout);
      poll();

      webView.loadUrl(origin + "/login?switch=1");
    }

    private void poll() {
      if (settled) return;
      if (check()) return;
      handler.postDelayed(this::poll, POLL_MS);
    }

    private boolean check() {
      if (settled) return true;
      String sessionId = readSessionId();
      if (sessionId == null) return false;
      succeed(sessionId);
      return true;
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
        dialog.setOnKeyListener(null);
        if (dialog.isShowing()) dialog.dismiss();
        dialog = null;
      }

      if (result != null) call.resolve(result);
      else call.reject(error == null ? "Sign in failed" : error);
    }
  }
}
