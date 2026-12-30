package ch.siriopavan.zeitkonto;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.net.Uri;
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
    w.addJavascriptInterface(new Bridge(), "ZKNative");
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

  @Override protected void onStart() { super.onStart(); Guard.start(this); }
  private void open(String action, boolean pkg) {
    try { startActivity(pkg ? new Intent(action, Uri.parse("package:" + getPackageName())) : new Intent(action)); }
    catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
  }
  /** Bruecke zur eigenen Web-App. Andere Seiten kann diese Ansicht nicht laden. */
  private class Bridge {
    @JavascriptInterface public void state(String token, boolean child, boolean lock, double ends, double now, double left) {
      SharedPreferences p = Guard.prefs(Main.this);
      if (!child || token == null || token.isEmpty()) { if (p.contains("token")) p.edit().clear().apply(); return; }
      boolean fresh = !token.equals(p.getString("token", null));
      if (fresh) p.edit().putString("token", token).apply();
      Guard.save(p, lock, (long) ends, (long) now, (long) left);
      if (fresh) runOnUiThread(new Runnable() { @Override public void run() { Guard.start(Main.this); } });
    }
    @JavascriptInterface public String perms() {
      boolean bat = ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
      return "{\"usage\":" + Guard.usage(Main.this) + ",\"overlay\":" + Settings.canDrawOverlays(Main.this) + ",\"battery\":" + bat + "}";
    }
    @JavascriptInterface public void ask(final String what) {
      runOnUiThread(new Runnable() { @Override public void run() {
        if ("usage".equals(what)) open(Settings.ACTION_USAGE_ACCESS_SETTINGS, false);
        else if ("overlay".equals(what)) open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true);
        else if ("battery".equals(what)) open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true);
        else if ("info".equals(what)) open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0 && "battery".equals(what)) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
      } });
    }
  }
}
