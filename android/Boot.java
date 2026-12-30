package ch.siriopavan.zeitkonto;
import android.content.*;
import android.provider.Settings;
public class Boot extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) {
    Guard.start(c);
    SharedPreferences p = Guard.prefs(c);
    if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction()) && p.getBoolean("reopen", false)) {
      p.edit().remove("reopen").apply();
      if (Settings.canDrawOverlays(c)) c.startActivity(new Intent(c, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
  }
}
