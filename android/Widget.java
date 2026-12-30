package ch.siriopavan.zeitkonto;
import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.os.*;
import android.widget.RemoteViews;
/** Startbildschirm-Widget: Restzeit, Punkte und Ausflugstopf. */
public class Widget extends AppWidgetProvider {
  @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { draw(c); Guard.start(c); }
  static void draw(Context c) {
    AppWidgetManager m = AppWidgetManager.getInstance(c); ComponentName n = new ComponentName(c, Widget.class);
    if (m == null || m.getAppWidgetIds(n).length == 0) return;
    SharedPreferences p = Guard.prefs(c); boolean kid = p.getString("token", null) != null && p.getLong("at", 0) > 0;
    RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
    long rest = Math.max(0, p.getLong("rest", 0));
    v.setTextViewText(R.id.cap, kid ? "Du hast noch" : "Zeitkonto");
    v.setTextViewText(R.id.time, kid ? Rules.text(rest) : "–");
    v.setTextColor(R.id.time, kid && rest < 60 ? 0xffff9a85 : 0xffffffff);
    v.setTextViewText(R.id.sub, kid ? Rules.points(p.getLong("points", 0)) + "\nAusflugstopf: " + p.getLong("pot", 0) : "Antippen zum Öffnen");
    v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 0, new Intent(c, Main.class), PendingIntent.FLAG_IMMUTABLE));
    m.updateAppWidget(n, v);
  }
  /** Bietet an, das Widget direkt abzulegen. Falsch, wenn der Startbildschirm das nicht kann. */
  static boolean pin(Context c) {
    if (Build.VERSION.SDK_INT < 26) return false;
    try {
      AppWidgetManager m = AppWidgetManager.getInstance(c);
      if (!(Boolean) AppWidgetManager.class.getMethod("isRequestPinAppWidgetSupported").invoke(m)) return false;
      return (Boolean) AppWidgetManager.class.getMethod("requestPinAppWidget", ComponentName.class, Bundle.class, PendingIntent.class).invoke(m, new ComponentName(c, Widget.class), null, null);
    } catch (Exception e) { return false; }
  }
}
