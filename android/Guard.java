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
/** Tablet-Sperre: ohne laufende Bildschirmzeit ist nur Zeitkonto bedienbar. Laeuft nur auf dem Kindergeraet. */
public class Guard extends Service {
  static final String API = "https://bifrdnipszuoxaorqqnr.supabase.co/rest/v1/rpc/zk_ping", KEY = "sb_publishable_MsbipBqPIbcJ5PjBvO87oA_LNAivxPS";
  private final Handler h = new Handler(Looper.getMainLooper());
  private final Set<String> free = new HashSet<String>();
  private SharedPreferences p; private WindowManager wm; private View cover; private TextView text;
  private String fg; private long seen, nextPing, warnedFor; private volatile boolean pinging; private boolean dead;

  static SharedPreferences prefs(Context c) { return c.getSharedPreferences("guard", MODE_PRIVATE); }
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
    h.post(tick);
  }
  @Override public int onStartCommand(Intent i, int f, int id) { startForeground(1, note()); nextPing = 0; return START_STICKY; }
  @Override public void onDestroy() { dead = true; h.removeCallbacksAndMessages(null); hide(); super.onDestroy(); }

  private Notification note() {
    Notification.Builder b = new Notification.Builder(this);
    if (Build.VERSION.SDK_INT >= 26) try {
      Class<?> k = Class.forName("android.app.NotificationChannel");
      Object ch = k.getConstructor(String.class, CharSequence.class, int.class).newInstance("guard", "Tablet-Sperre", 2);
      NotificationManager.class.getMethod("createNotificationChannel", k).invoke(getSystemService(NOTIFICATION_SERVICE), ch);
      Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, "guard");
    } catch (Exception e) { android.util.Log.w("Zeitkonto", "Kanal", e); }
    return b.setSmallIcon(R.drawable.st).setContentTitle("Zeitkonto").setContentText("Achtet auf die Bildschirmzeit").setOngoing(true)
      .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE)).build();
  }

  private final Runnable tick = new Runnable() { @Override public void run() {
    try { step(); } catch (Exception e) { android.util.Log.w("Zeitkonto", "Sperre", e); hide(); }
    if (!dead) h.postDelayed(this, 800);
  } };

  private void step() {
    String token = p.getString("token", null);
    if (token == null) { hide(); stopSelf(); return; }
    boolean on = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive(), ready = ready(this);
    if (!on) { nextPing = 0; return; }
    long up = SystemClock.elapsedRealtime();
    if (up >= nextPing && !pinging) { nextPing = up + 8000; ping(token, ready); }
    if (!ready) { hide(); return; }
    foreground();
    long now = System.currentTimeMillis() + p.getLong("offset", 0), ends = p.getLong("ends", 0);
    boolean lock = p.getBoolean("lock", false);
    if (lock && Rules.warn(ends, now, warnedFor)) { warnedFor = ends; Toast.makeText(this, "Noch 5 Minuten Bildschirmzeit", Toast.LENGTH_LONG).show(); }
    if (free.isEmpty()) allow();
    if (Rules.cover(lock, true, true, ends, now, fg, free)) show(); else hide();
  }

  /** Immer bedienbar: Zeitkonto selbst, Telefon und Notruf, Family Link. */
  private void allow() {
    free.add(getPackageName());
    TelecomManager t = (TelecomManager) getSystemService(TELECOM_SERVICE);
    if (t != null && t.getDefaultDialerPackage() != null) free.add(t.getDefaultDialerPackage());
    Collections.addAll(free, "com.android.phone", "com.android.server.telecom", "com.android.emergency",
      "com.google.android.apps.kids.familylink", "com.google.android.apps.kids.familylinkhelper");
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
    new Thread(new Runnable() { @Override public void run() {
      HttpURLConnection c = null;
      try {
        c = (HttpURLConnection) new URL(API).openConnection();
        c.setConnectTimeout(6000); c.setReadTimeout(6000); c.setRequestMethod("POST"); c.setDoOutput(true);
        c.setRequestProperty("apikey", KEY); c.setRequestProperty("Content-Type", "application/json");
        OutputStream o = c.getOutputStream(); o.write(new JSONObject().put("p_token", token).put("p_ok", ready).toString().getBytes("UTF-8")); o.close();
        boolean ok = c.getResponseCode() == 200;
        InputStream in = ok ? c.getInputStream() : c.getErrorStream();
        String s = ""; if (in != null) { Scanner q = new Scanner(in, "UTF-8").useDelimiter("\\A"); if (q.hasNext()) s = q.next(); }
        if (!token.equals(p.getString("token", null))) return;
        if (ok) { JSONObject j = new JSONObject(s); save(p, j.getBoolean("lock"), j.getLong("ends"), j.getLong("now"), j.getLong("left")); }
        else if (s.contains("KEIN_ZUGANG")) p.edit().clear().apply(); // Geraet entfernt: Sperre endet
      } catch (Exception e) { android.util.Log.i("Zeitkonto", "Keine Verbindung"); }
      finally { if (c != null) c.disconnect(); pinging = false; }
    } }).start();
  }
  static void save(SharedPreferences p, boolean lock, long ends, long now, long left) {
    p.edit().putBoolean("lock", lock).putLong("ends", ends).putLong("offset", now - System.currentTimeMillis()).putLong("left", left).apply();
  }

  private void show() {
    boolean left = p.getLong("left", 0) >= 1 && p.getLong("ends", 0) == 0;
    String s = left ? "Starte zuerst deine Bildschirmzeit" : "Deine Bildschirmzeit ist um";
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
