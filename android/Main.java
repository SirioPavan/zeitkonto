package ch.siriopavan.zeitkonto;
import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
/** Huelle um die Web-App: laedt ausschliesslich die eigene Adresse. */
public class Main extends Activity {
  static final String HOST = "siriopavan.github.io", PATH = "/zeitkonto/", URL = "https://" + HOST + PATH;
  private WebView w;
  static boolean own(Uri u) {
    return u != null && "https".equals(u.getScheme()) && HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith(PATH);
  }
  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    w = new WebView(this);
    w.setBackgroundColor(0xff2a8049);
    WebSettings s = w.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    w.setWebChromeClient(new WebChromeClient());
    w.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, String u) { return !own(Uri.parse(u)); }
      @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
        if (r.isForMainFrame()) v.loadDataWithBaseURL(URL, "<meta name=viewport content='width=device-width'><body style='background:#10231a;color:#fff;font:20px sans-serif;text-align:center;padding:30vh 24px'><p>Keine Verbindung.</p><p><a style='color:#ffd23f' href='" + URL + "'>Nochmals versuchen</a></p>", "text/html", "utf-8", null);
      }
    });
    setContentView(w);
    w.loadUrl(URL);
  }
  @Override protected void onPause() { super.onPause(); w.onPause(); }
  @Override protected void onResume() { super.onResume(); w.onResume(); }
  @Override protected void onDestroy() { w.destroy(); super.onDestroy(); }
}
