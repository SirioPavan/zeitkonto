package ch.siriopavan.zeitkonto;
import android.app.*;
import android.widget.Toast;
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
    ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest r) { return Files.get(getApplicationContext(), r.getUrl(), r.getMethod()); }
    });
    w.setWebChromeClient(new WebChromeClient());
    w.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, String u) { return !own(Uri.parse(u)); }
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return Files.get(getApplicationContext(), r.getUrl(), r.getMethod()); }
      @Override public void onPageFinished(WebView v, String u) { later(); }
      @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
        if (r.isForMainFrame()) v.loadDataWithBaseURL(URL, "<meta name=viewport content='width=device-width'><body style='background:#10231a;color:#fff;font:20px sans-serif;text-align:center;padding:30vh 24px'><p>Keine Verbindung.</p><p><a style='color:#ffd23f' href='" + URL + "'>Nochmals versuchen</a></p>", "text/html", "utf-8", null);
      }
    });
    setContentView(w);
    w.loadUrl(URL);
  }
  @Override protected void onPause() { super.onPause(); w.onPause(); }
  @Override protected void onResume() { super.onResume(); w.onResume(); later(); Update.check(this, true); }
  @Override protected void onDestroy() { h.removeCallbacksAndMessages(null); if (box != null) box.dismiss(); w.destroy(); super.onDestroy(); }

  @Override protected void onStart() { super.onStart(); Guard.start(this); }
  private final Handler h = new Handler(Looper.getMainLooper());
  private AlertDialog box;
  private final Runnable check = new Runnable() { @Override public void run() { adopt(); h.postDelayed(this, 3000); } };
  private void later() { h.removeCallbacks(check); h.postDelayed(check, 1200); }
  @Override protected void onStop() { h.removeCallbacks(check); super.onStop(); }
  /** Liest aus der eigenen Web-App, ob dieses Geraet als Kindergeraet verbunden ist, und fuehrt dann durch die Einrichtung. */
  private void adopt() {
    if (!own(Uri.parse(String.valueOf(w.getUrl())))) return;
    w.evaluateJavascript("(function(){try{return [localStorage.getItem('zk_token')||'',(JSON.parse(localStorage.getItem('zk_state')||'{}')||{}).role||'']}catch(e){return ['','']}})()", new ValueCallback<String>() {
      @Override public void onReceiveValue(String v) {
        try {
          org.json.JSONArray a = new org.json.JSONArray(v);
          if (a.getString(0).isEmpty()) return; // erst verbinden
          if (!"kind".equals(a.getString(1))) { if (!a.getString(1).isEmpty()) updates("Einmalig einschalten"); return; }
          SharedPreferences p = Guard.prefs(Main.this);
          if (!a.getString(0).equals(p.getString("token", null))) { Guard.forget(p); p.edit().putString("token", a.getString(0)).apply(); Guard.start(Main.this); }
          setup();
        } catch (Exception e) { android.util.Log.w("Zeitkonto", "Einrichtung", e); }
      }
    });
  }
  /** Eine fehlende Erlaubnis nach der anderen. Die Abdeckung kommt zuletzt, weil danach die Einstellungen gesperrt sind. */
  private boolean updates(String title) {
    if (isFinishing() || (box != null && box.isShowing())) return true;
    if (Update.allowed(this)) { Update.check(this, true); return false; }
    if (Guard.prefs(this).getBoolean("updAsked", false)) return false;
    ask(title + ": Updates", "Erlaube Zeitkonto, seine eigenen Updates zu installieren. Danach geht das bei jedem Start von selbst.", "updates");
    return true;
  }
  private void setup() {
    if (isFinishing() || (box != null && box.isShowing())) return;
    if (updates("Vorab")) return;
    boolean bat = ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName()), skip = Guard.prefs(this).getBoolean("batAsked", false);
    if (!bat && !skip) ask("Schritt 1 von 3: Akku", "Zeitkonto muss im Hintergrund laufen, damit es die Zeit misst. Bitte gleich «Zulassen» wählen.", "battery");
    else if (!Guard.usage(this)) ask("Schritt 2 von 3: Nutzungsdaten", "In der Liste «Zeitkonto» antippen und den Zugriff erlauben. Danach mit «Zurück» hierher.", "usage");
    else if (!Settings.canDrawOverlays(this)) ask("Schritt 3 von 3: Sperre", "Bei «Zeitkonto» erlauben, dass es über anderen Apps erscheint. Danach misst und sperrt das Tablet automatisch.", "overlay");
    else if (!Guard.prefs(this).getBoolean("pinAsked", false)) widget();
  }
  private void widget() {
    box = new AlertDialog.Builder(this).setTitle("Widget").setMessage("Möchtest du deine Restzeit und deine Punkte immer auf dem Startbildschirm sehen?")
      .setPositiveButton("Hinzufügen", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int i) {
        Guard.prefs(Main.this).edit().putBoolean("pinAsked", true).apply();
        if (!Widget.pin(Main.this)) Toast.makeText(Main.this, "Startbildschirm lange drücken, «Widgets» wählen und Zeitkonto ablegen", Toast.LENGTH_LONG).show();
      } })
      .setNegativeButton("Nein danke", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int i) { Guard.prefs(Main.this).edit().putBoolean("pinAsked", true).apply(); } })
      .setCancelable(false).show();
  }
  private void ask(String title, String text, final String what) {
    AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(title).setMessage("Für die Eltern. " + text).setCancelable(false)
      .setPositiveButton("Öffnen", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int i) { h.removeCallbacks(check); if ("updates".equals(what)) Guard.prefs(Main.this).edit().putBoolean("updAsked", true).apply(); if ("battery".equals(what)) Guard.prefs(Main.this).edit().putBoolean("batAsked", true).apply(); new Bridge().ask(what); } });
    if (!"battery".equals(what)) b.setNeutralButton("Schalter ist grau", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int i) {
      Toast.makeText(Main.this, "Oben rechts ⋮ antippen, dann «Eingeschränkte Einstellungen zulassen»", Toast.LENGTH_LONG).show(); h.removeCallbacks(check); new Bridge().ask("info"); } });
    box = b.show();
  }
  private void open(String action, boolean pkg) {
    try { startActivity(pkg ? new Intent(action, Uri.parse("package:" + getPackageName())) : new Intent(action)); }
    catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
  }
  /** Bruecke zur eigenen Web-App. Andere Seiten kann diese Ansicht nicht laden. */
  private class Bridge {
    @JavascriptInterface public void state(String token, boolean child, boolean lock, double ends, double now, double left) {
      SharedPreferences p = Guard.prefs(Main.this);
      if (!child || token == null || token.isEmpty()) { if (p.contains("token")) Guard.forget(p); return; }
      if (!token.equals(p.getString("token", null))) { Guard.forget(p); p.edit().putString("token", token).apply(); }
      runOnUiThread(new Runnable() { @Override public void run() { Guard.start(Main.this); } }); // gleicht sofort ab, z. B. nach neuen Punkten
    }
    @JavascriptInterface public boolean has(String pkg) { return getPackageManager().getLaunchIntentForPackage(pkg) != null; }
    /** Oeffnet eine Lernapp oder, wenn sie fehlt, ihre Seite im Play Store. */
    @JavascriptInterface public void store(final String pkg) {
      if (!pkg.matches("[A-Za-z0-9_.]+")) return;
      runOnUiThread(new Runnable() { @Override public void run() {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg));
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { Toast.makeText(Main.this, "Play Store nicht gefunden", Toast.LENGTH_LONG).show(); }
      } });
    }
    @JavascriptInterface public int version() { return Update.own(Main.this); }
    @JavascriptInterface public String perms() {
      boolean bat = ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
      return "{\"usage\":" + Guard.usage(Main.this) + ",\"overlay\":" + Settings.canDrawOverlays(Main.this) + ",\"battery\":" + bat + "}";
    }
    @JavascriptInterface public void ask(final String what) {
      runOnUiThread(new Runnable() { @Override public void run() {
        if ("usage".equals(what)) open(Settings.ACTION_USAGE_ACCESS_SETTINGS, false);
        else if ("overlay".equals(what)) open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true);
        else if ("battery".equals(what)) open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true);
        else if ("updates".equals(what)) open("android.settings.MANAGE_UNKNOWN_APP_SOURCES", true);
        else if ("info".equals(what)) open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0 && "battery".equals(what)) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
      } });
    }
  }
}
