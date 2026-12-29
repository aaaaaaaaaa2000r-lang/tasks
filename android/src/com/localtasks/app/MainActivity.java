package com.localtasks.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Shows the same index.html as the website, bundled inside the app. Tasks are kept in the app's private storage. */
public class MainActivity extends Activity {
  private static final int EXPORT = 1, IMPORT = 2;
  private WebView web;
  private String exportJson;
  private ValueCallback<Uri[]> importCallback;

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    FrameLayout root = new FrameLayout(this);
    web = new WebView(this);
    root.addView(web);
    setContentView(root);

    // Keep clear of the status bar, navigation bar, camera cutout and keyboard
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener((v, in) -> {
        Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
        v.setPadding(i.left, i.top, i.right, i.bottom);
        return WindowInsets.CONSUMED;
      });
    }

    web.setBackgroundColor(getColor(R.color.bg));
    web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    web.addJavascriptInterface(new Bridge(), "AndroidApp");
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; } // never leave the app
      @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
        recreate(); // the browser engine died (e.g. low memory): reload instead of crashing; tasks are already saved
        return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onJsConfirm(WebView v, String url, String msg, JsResult r) { return dialog(msg, r, true); }
      @Override public boolean onJsAlert(WebView v, String url, String msg, JsResult r) { return dialog(msg, r, false); }
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
        if (importCallback != null) importCallback.onReceiveValue(null);
        importCallback = cb;
        // Any type: many file managers don't recognise .json. The page checks the content.
        open(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT);
        return true;
      }
    });
    web.loadUrl("file:///android_asset/index.html");
  }

  private boolean dialog(String msg, JsResult r, boolean cancel) {
    AlertDialog.Builder b = new AlertDialog.Builder(this).setMessage(msg)
        .setPositiveButton(android.R.string.ok, (d, w) -> r.confirm())
        .setOnCancelListener(d -> r.cancel());
    if (cancel) b.setNegativeButton(android.R.string.cancel, (d, w) -> r.cancel());
    b.show();
    return true;
  }

  private void open(Intent i, int code) {
    try {
      startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code);
    } catch (ActivityNotFoundException e) {
      toast("No file manager found on this phone");
      onActivityResult(code, RESULT_CANCELED, null);
    }
  }

  private class Bridge {
    @JavascriptInterface public void saveBackup(String name, String json) {
      runOnUiThread(() -> {
        exportJson = json;
        open(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, name), EXPORT);
      });
    }
  }

  @Override protected void onActivityResult(int code, int result, Intent data) {
    Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
    if (code == IMPORT && importCallback != null) {
      importCallback.onReceiveValue(uri == null ? null : new Uri[] { uri });
      importCallback = null;
    } else if (code == EXPORT) {
      String json = exportJson;
      exportJson = null;
      if (uri == null) return;
      try (OutputStream out = getContentResolver().openOutputStream(uri)) {
        out.write(json.getBytes(StandardCharsets.UTF_8));
        toast("Backup saved");
      } catch (Exception e) {
        toast("Backup was not saved. Please try again.");
      }
    }
  }

  private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

  @Override public void onBackPressed() {
    web.evaluateJavascript("window.appBack ? appBack() : false", handled -> {
      if (!"true".equals(handled)) moveTaskToBack(true);
    });
  }

  @Override protected void onDestroy() {
    web.destroy();
    super.onDestroy();
  }
}
