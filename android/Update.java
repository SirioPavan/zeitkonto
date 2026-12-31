package ch.siriopavan.zeitkonto;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.os.*;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import org.json.JSONObject;
/** Laedt neue Versionen aus dem eigenen Repo und installiert sie. Android nimmt nur Pakete mit derselben Signatur an. */
public class Update extends BroadcastReceiver {
  private static final String SRC = "https://raw.githubusercontent.com/SirioPavan/zeitkonto/main/";
  private static volatile boolean busy; private static long next;

  static boolean allowed(Context c) {
    if (Build.VERSION.SDK_INT < 26) return true;
    try { return (Boolean) android.content.pm.PackageManager.class.getMethod("canRequestPackageInstalls").invoke(c.getPackageManager()); } catch (Exception e) { return false; }
  }
  static int own(Context c) { try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; } catch (Exception e) { return Integer.MAX_VALUE; } }

  static void check(Context x, final boolean reopen) {
    final Context c = x.getApplicationContext();
    if (busy || SystemClock.elapsedRealtime() < next || !allowed(c)) return;
    busy = true; next = SystemClock.elapsedRealtime() + 60000;
    new Thread(new Runnable() { @Override public void run() {
      try {
        JSONObject j = new JSONObject(new String(get("version.json"), "UTF-8"));
        if (j.getInt("code") <= own(c)) return;
        byte[] apk = get("zeitkonto.apk");
        StringBuilder h = new StringBuilder(); for (byte b : MessageDigest.getInstance("SHA-256").digest(apk)) h.append(String.format("%02x", b));
        if (!h.toString().equals(j.getString("sha256"))) return; // noch nicht ueberall verteilt, naechstes Mal
        next = SystemClock.elapsedRealtime() + 600000;
        say(c, "Zeitkonto wird aktualisiert");
        install(c, apk, reopen);
      } catch (Exception e) { android.util.Log.i("Zeitkonto", "Update", e); }
      finally { busy = false; }
    } }).start();
  }
  private static byte[] get(String f) throws IOException {
    HttpURLConnection h = (HttpURLConnection) new URL(SRC + f).openConnection(); h.setConnectTimeout(6000); h.setReadTimeout(20000); h.setUseCaches(false);
    try {
      if (h.getResponseCode() != 200) throw new IOException("Status " + h.getResponseCode());
      InputStream i = h.getInputStream(); ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); return o.toByteArray();
    } finally { h.disconnect(); }
  }
  private static void install(Context c, byte[] apk, boolean reopen) throws IOException {
    PackageInstaller pi = c.getPackageManager().getPackageInstaller();
    PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
    p.setAppPackageName(c.getPackageName()); p.setSize(apk.length);
    if (Build.VERSION.SDK_INT >= 31) try { PackageInstaller.SessionParams.class.getMethod("setRequireUserAction", int.class).invoke(p, 2); } catch (Exception e) { android.util.Log.i("Zeitkonto", "Rueckfrage noetig", e); }
    PackageInstaller.Session s = pi.openSession(pi.createSession(p));
    try {
      OutputStream o = s.openWrite("app", 0, apk.length); o.write(apk); s.fsync(o); o.close();
      Guard.prefs(c).edit().putBoolean("reopen", reopen).commit();
      int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0); // veraenderlich: Android ergaenzt das Ergebnis
      s.commit(PendingIntent.getBroadcast(c, 7, new Intent(c, Update.class), f).getIntentSender());
    } finally { s.close(); }
  }
  static void say(final Context c, final String t) { new Handler(Looper.getMainLooper()).post(new Runnable() { @Override public void run() { Toast.makeText(c, t, Toast.LENGTH_LONG).show(); } }); }

  /** Ergebnis der Installation. */
  @Override public void onReceive(Context c, Intent i) {
    int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, 99);
    if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      Intent q = i.getParcelableExtra(Intent.EXTRA_INTENT);
      if (q != null) { Guard.installUntil = SystemClock.elapsedRealtime() + 120000; c.startActivity(q.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
    } else if (st != PackageInstaller.STATUS_SUCCESS) {
      Guard.prefs(c).edit().remove("reopen").apply();
      android.util.Log.w("Zeitkonto", "Update " + st + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
      if (st == PackageInstaller.STATUS_FAILURE_BLOCKED) say(c, "Update blockiert. In Family Link unbekannte Quellen erlauben.");
      else if (st != PackageInstaller.STATUS_FAILURE_ABORTED) say(c, "Update hat nicht geklappt, nächster Versuch später.");
    }
  }
}
