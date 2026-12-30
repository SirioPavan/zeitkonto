package ch.siriopavan.zeitkonto;
import android.content.*;
public class Boot extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) { Guard.start(c); }
}
