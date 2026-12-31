package ch.siriopavan.zeitkonto;
import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.os.*;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.JSONObject;
/** Misst die Bildschirmzeit selbst und sperrt, sobald sie aufgebraucht ist. Laeuft nur auf dem Kindergeraet. */
public class Guard extends Service {
  static final String API = "https://bifrdnipszuoxaorqqnr.supabase.co/rest/v1/rpc/zk_ping", KEY = "sb_publishable_MsbipBqPIbcJ5PjBvO87oA_LNAivxPS";
  static volatile long installUntil; // Rueckfrage eines eigenen Updates nicht abdecken
  private final Handler h = new Handler(Looper.getMainLooper());
  private final Set<String> free = new HashSet<String>(), blocked = new HashSet<String>();
  private final Rules.Meter m = new Rules.Meter();
  private SharedPreferences p; private WindowManager wm; private View cover; private TextView text;
  private String fg; private long seen, nextUpd, nextPing, lastTick, carry, saved; private volatile boolean pinging; private Set<String> learn = new HashSet<String>(); private boolean dead, warned, foreign, wasLearn = true; private long nextApps; private String shown = "";

  static SharedPreferences prefs(Context c) { return c.getSharedPreferences("guard", MODE_PRIVATE); }
  /** Vergisst Verbindung und Zaehler, behaelt aber, was die Eltern bei der Einrichtung schon beantwortet haben. */
  static void forget(SharedPreferences p) {
    boolean u = p.getBoolean("updAsked", false), b = p.getBoolean("batAsked", false), w = p.getBoolean("pinAsked", false);
    p.edit().clear().putBoolean("updAsked", u).putBoolean("batAsked", b).putBoolean("pinAsked", w).commit();
  }
  static boolean usage(Context c) {
    AppOpsManager a = (AppOpsManager) c.getSystemService(APP_OPS_SERVICE);
    return a.checkOpNoThrow("android:get_usage_stats", android.os.Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
  }
  static boolean ready(Context c) { return usage(c) && Settings.canDrawOverlays(c); }
  static void start(Context c) {
    if (prefs(c).getString("token", null) == null) return;
    Intent i = new Intent(c, Guard.class);
    try {
      if (Build.VERSION.SDK_INT >= 26) Context.class.getMethod("startForegroundService", Intent.class).invoke(c, i); else c.startService(i);
    } catch (Exception e) { android.util.Log.w("Zeitkonto", "Start der Sperre nicht moeglich", e); }
  }

  @Override public IBinder onBind(Intent i) { return null; }
  @Override public void onCreate() {
    super.onCreate();
    p = prefs(this); wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    startForeground(1, note());
    load();
    h.post(tick);
  }
  @Override public int onStartCommand(Intent i, int f, int id) { startForeground(1, note()); nextPing = 0; return START_STICKY; }
  @Override public void onDestroy() { dead = true; keep(); h.removeCallbacksAndMessages(null); hide(); super.onDestroy(); }

  private Notification note() {
    Notification.Builder b = new Notification.Builder(this);
    if (Build.VERSION.SDK_INT >= 26) try {
      Class<?> k = Class.forName("android.app.NotificationChannel");
      Object ch = k.getConstructor(String.class, CharSequence.class, int.class).newInstance("guard", "Tablet-Sperre", 2);
      NotificationManager.class.getMethod("createNotificationChannel", k).invoke(getSystemService(NOTIFICATION_SERVICE), ch);
      Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, "guard");
    } catch (Exception e) { android.util.Log.w("Zeitkonto", "Kanal", e); }
    return b.setSmallIcon(R.drawable.st).setContentTitle("Zeitkonto").setContentText(p.getLong("at", 0) == 0 ? "Wird verbunden" : "Noch " + Rules.text(p.getLong("rest", 0)) + " Std., " + Rules.points(p.getLong("points", 0))).setShowWhen(false).setOngoing(true)
      .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE)).build();
  }

  private final Runnable tick = new Runnable() { @Override public void run() {
    try { step(); } catch (Exception e) { android.util.Log.w("Zeitkonto", "Sperre", e); hide(); }
    if (!dead) h.postDelayed(this, 800);
  } };

  private void load() {
    learn = new HashSet<String>(p.getStringSet("learn", new HashSet<String>()));
    m.day = p.getString("day", ""); m.total = p.getLong("total", 0); m.sent = p.getLong("sent", 0); m.left = p.getLong("left", 0); m.free = p.getLong("free", 0);
    m.pday = p.getString("pday", ""); m.ptotal = p.getLong("ptotal", 0);
  }
  private void keep() {
    if (p.getString("token", null) == null) return;
    p.edit().putString("day", m.day).putLong("total", m.total).putLong("sent", m.sent).putLong("left", m.left).putLong("free", m.free).putString("pday", m.pday).putLong("ptotal", m.ptotal).apply();
  }
  /** Serverzeit. Innerhalb eines Gerätestarts unabhaengig von der Uhr, die das Kind verstellen koennte. */
  private long serverNow() {
    long at = p.getLong("at", 0), up = SystemClock.elapsedRealtime(), was = p.getLong("up", Long.MAX_VALUE), wall = System.currentTimeMillis();
    if (at == 0) return wall;
    return up >= was && p.getInt("boot", -1) == boot() ? at + up - was : Math.max(at, wall + p.getLong("offset", 0));
  }
  private int boot() { return Settings.Global.getInt(getContentResolver(), "boot_count", 0); }
  private String today() {
    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US);
    f.setTimeZone(TimeZone.getTimeZone("Europe/Zurich")); return f.format(new Date(serverNow()));
  }

  private void step() {
    String token = p.getString("token", null);
    if (token == null) { hide(); stopSelf(); return; }
    long up = SystemClock.elapsedRealtime(), dt = Math.min(up - lastTick, 3000); boolean first = lastTick == 0; lastTick = up;
    boolean on = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive() && !((KeyguardManager) getSystemService(KEYGUARD_SERVICE)).isKeyguardLocked();
    boolean ready = ready(this), lock = p.getBoolean("lock", false);
    if (!on) { hide(); if (saved != m.total) { saved = m.total; keep(); nextPing = 0; if (!pinging) ping(token, ready); } return; }
    if (free.isEmpty()) allow();
    if (ready) foreground();
    m.roll(today());
    AudioManager au = (AudioManager) getSystemService(AUDIO_SERVICE);
    boolean media = au.isMusicActive(), nowLearn = fg != null && learn.contains(fg);
    foreign = Rules.foreign(foreign, wasLearn, nowLearn, media); wasLearn = nowLearn;
    if (ready && !first && cover == null && Rules.counts(lock, true, fg, free, learn, media, foreign)) { carry += dt; m.add(m.day, carry / 1000); carry %= 1000; }
    if (m.total - saved >= 4 || m.total < saved) { saved = m.total; keep(); }
    if (up >= nextApps) { nextApps = up + 120000; apps(token); }
    if (up >= nextUpd) { nextUpd = up + 1800000; Update.check(this, false); } // haelt sich auch ohne Oeffnen aktuell
    if (up >= nextPing && !pinging) { nextPing = up + 8000; ping(token, ready); }
    long rest = m.remaining();
    if (rest > 300) warned = false;
    if (lock && ready && !warned && rest > 0 && rest <= 300) { warned = true; Toast.makeText(this, "Noch " + Math.max(1, (rest + 59) / 60) + " Min. Bildschirmzeit", Toast.LENGTH_LONG).show(); }
    display(rest);
    int c = ready ? Rules.cover(lock, true, rest, fg, free, learn, foreign, blocked) : Rules.NONE;
    if (up < installUntil && fg != null && fg.endsWith("packageinstaller")) c = Rules.NONE;
    if (c == Rules.NONE) hide(); else show(c == Rules.OVER ? "Deine Bildschirmzeit ist um" : "Die Einstellungen sind gesperrt");
  }

  /** Meldet die startbaren Apps, damit die Eltern Lernapps auswaehlen koennen. Nur bei Aenderungen. */
  private void apps(final String token) {
    new Thread(new Runnable() { @Override public void run() {
      HttpURLConnection c = null;
      try {
        android.content.pm.PackageManager pm = getPackageManager(); TreeMap<String, String> all = new TreeMap<String, String>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) { String k = r.activityInfo.packageName; if (!k.equals(getPackageName()) && !blocked.contains(k)) all.put(k, String.valueOf(r.activityInfo.applicationInfo.loadLabel(pm))); }
        String sig = token.hashCode() + ":" + all.hashCode();
        if (all.isEmpty() || sig.equals(p.getString("apps", ""))) return;
        org.json.JSONArray a = new org.json.JSONArray(); for (Map.Entry<String, String> e : all.entrySet()) a.put(new JSONObject().put("p", e.getKey()).put("n", e.getValue()));
        c = (HttpURLConnection) new URL(API.replace("zk_ping", "zk_apps")).openConnection();
        c.setConnectTimeout(6000); c.setReadTimeout(8000); c.setRequestMethod("POST"); c.setDoOutput(true); c.setRequestProperty("apikey", KEY); c.setRequestProperty("Content-Type", "application/json");
        OutputStream o = c.getOutputStream(); o.write(new JSONObject().put("p_token", token).put("p_apps", a).toString().getBytes("UTF-8")); o.close();
        if (c.getResponseCode() == 200) p.edit().putString("apps", sig).apply();
      } catch (Exception e) { android.util.Log.i("Zeitkonto", "App-Liste", e); }
      finally { if (c != null) c.disconnect(); }
    } }).start();
  }

  /** Widget und Benachrichtigung nur anfassen, wenn sich eine Angabe geaendert hat. */
  private void display(long rest) {
    if (p.getLong("at", 0) == 0) return;
    String s = Math.max(0, rest) / 60 + "|" + p.getLong("points", 0) + "|" + p.getLong("pot", 0);
    if (s.equals(shown)) return;
    shown = s; p.edit().putLong("rest", Math.max(0, rest)).apply();
    Widget.draw(this); ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, note());
  }

  /** Immer bedienbar: Zeitkonto selbst, Telefon und Notruf, Family Link. */
  private void allow() {
    free.add(getPackageName());
    TelecomManager t = (TelecomManager) getSystemService(TELECOM_SERVICE);
    if (t != null && t.getDefaultDialerPackage() != null) free.add(t.getDefaultDialerPackage());
    Collections.addAll(free, "com.android.phone", "com.android.server.telecom", "com.android.emergency",
      "com.google.android.apps.kids.familylink", "com.google.android.apps.kids.familylinkhelper");
    // In den Einstellungen liesse sich die Messung abschalten, im Installer die App entfernen
    ResolveInfo s = getPackageManager().resolveActivity(new Intent(Settings.ACTION_SETTINGS), 0);
    if (s != null) blocked.add(s.activityInfo.packageName);
    Collections.addAll(blocked, "com.android.settings", "com.android.packageinstaller", "com.google.android.packageinstaller", "com.miui.packageinstaller");
  }

  private void foreground() {
    long now = System.currentTimeMillis();
    UsageEvents ev = ((UsageStatsManager) getSystemService("usagestats")).queryEvents(seen == 0 || seen > now ? now - 21600000L : seen - 1500, now);
    if (ev == null) return;
    UsageEvents.Event e = new UsageEvents.Event();
    while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) fg = e.getPackageName(); }
    seen = now;
  }

  private void ping(final String token, final boolean ready) {
    pinging = true;
    final boolean old = !m.pday.isEmpty(); final String day = old ? m.pday : m.day; final long asked = old ? m.ptotal : m.total;
    new Thread(new Runnable() { @Override public void run() {
      HttpURLConnection c = null;
      try {
        c = (HttpURLConnection) new URL(API).openConnection();
        c.setConnectTimeout(6000); c.setReadTimeout(6000); c.setRequestMethod("POST"); c.setDoOutput(true);
        c.setRequestProperty("apikey", KEY); c.setRequestProperty("Content-Type", "application/json");
        OutputStream o = c.getOutputStream(); o.write(new JSONObject().put("p_token", token).put("p_ok", ready).put("p_day", day.isEmpty() ? JSONObject.NULL : day).put("p_total", asked).put("p_ver", (Update.allowed(Guard.this) || p.getBoolean("updAsked", false) ? 1 : -1) * Update.own(Guard.this)).toString().getBytes("UTF-8")); o.close();
        boolean ok = c.getResponseCode() == 200;
        InputStream in = ok ? c.getInputStream() : c.getErrorStream();
        String s = ""; if (in != null) { Scanner q = new Scanner(in, "UTF-8").useDelimiter("\\A"); if (q.hasNext()) s = q.next(); }
        if (ok) {
          final JSONObject j = new JSONObject(s);
          h.post(new Runnable() { @Override public void run() { answer(token, old, asked, j); } });
        } else if (s.contains("KEIN_ZUGANG") && token.equals(p.getString("token", null))) forget(p); // Geraet entfernt: Sperre endet
      } catch (Exception e) { android.util.Log.i("Zeitkonto", "Keine Verbindung"); }
      finally { if (c != null) c.disconnect(); pinging = false; }
    } }).start();
  }
  private void answer(String token, boolean old, long asked, JSONObject j) {
    if (dead || !token.equals(p.getString("token", null))) return;
    org.json.JSONArray l = j.optJSONArray("learn");
    if (l != null) { Set<String> n = new HashSet<String>(); for (int k = 0; k < l.length(); k++) n.add(l.optString(k)); if (!n.equals(learn)) { learn = n; p.edit().putStringSet("learn", new HashSet<String>(n)).apply(); } }
    long now = j.optLong("now");
    p.edit().putBoolean("lock", j.optBoolean("lock")).putLong("points", j.optLong("bank") / 60).putLong("pot", j.optLong("pot")).putLong("at", now).putLong("up", SystemClock.elapsedRealtime()).putInt("boot", boot()).putLong("offset", now - System.currentTimeMillis()).apply();
    if (old) { m.pday = ""; m.ptotal = 0; m.free = j.optLong("free"); nextPing = 0; }
    else { m.roll(j.optString("day")); m.answer(j.optString("day"), asked, j.optLong("total"), j.optLong("left"), j.optLong("free")); }
    keep();
  }

  private void show(String s) {
    if (cover != null) { text.setText(s); return; }
    int d = (int) (getResources().getDisplayMetrics().density + .5f);
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setGravity(Gravity.CENTER); l.setPadding(28 * d, 28 * d, 28 * d, 28 * d); l.setBackgroundColor(0xff10231a);
    text = new TextView(this); text.setText(s); text.setTextColor(0xffffffff); text.setTextSize(30); text.setGravity(Gravity.CENTER);
    Button b = new Button(this); b.setText("Zeitkonto öffnen"); b.setAllCaps(false); b.setTextSize(20); b.setTextColor(0xff10231a); b.setBackgroundColor(0xffffd23f); b.setPadding(28 * d, 16 * d, 28 * d, 16 * d);
    b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
      startActivity(new Intent(Guard.this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    } });
    LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(-2, -2); m.topMargin = 32 * d;
    l.addView(text, new LinearLayout.LayoutParams(-1, -2)); l.addView(b, m);
    int type = Build.VERSION.SDK_INT >= 26 ? 2038 : WindowManager.LayoutParams.TYPE_PHONE;
    WindowManager.LayoutParams a = new WindowManager.LayoutParams(-1, -1, type,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.OPAQUE);
    wm.addView(l, a); cover = l;
    ((AudioManager) getSystemService(AUDIO_SERVICE)).requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN); // laufende Musik und Videos pausieren
  }
  private void hide() {
    if (cover == null) return;
    try { wm.removeView(cover); } catch (Exception e) { android.util.Log.w("Zeitkonto", "Abdeckung", e); }
    cover = null; text = null;
  }
}
