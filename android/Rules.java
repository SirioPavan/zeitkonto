package ch.siriopavan.zeitkonto;
import java.util.Set;
/** Reine Mess- und Sperrlogik, ohne Android testbar. Alle Zeiten in Sekunden. */
final class Rules {
  static final int NONE = 0, OVER = 1, SETTINGS = 2;
  /** Tageszaehler. Laeuft auch ohne Verbindung weiter und wird spaeter abgeglichen. */
  static final class Meter {
    String day = "", pday = ""; long total, sent, left, free, ptotal;
    void roll(String today) {
      if (today.equals(day)) return;
      if (!day.isEmpty() && total > sent) { pday = day; ptotal = total; }
      day = today; total = 0; sent = 0; left = free;
    }
    void add(String today, long secs) { roll(today); total += secs; }
    long remaining() { return left - (total - sent); }
    void answer(String d, long asked, long server, long serverLeft, long serverFree) {
      free = serverFree;
      if (!d.equals(day)) return;
      if (server > asked) total += server - asked;
      sent = Math.max(asked, server); left = serverLeft;
    }
  }
  /** Zaehlt alles ausser Zeitkonto, Telefon und Family Link. Laeuft dort noch ein Video oder Musik, zaehlt es auch. */
  static boolean counts(boolean lock, boolean unlocked, String fg, Set<String> free, boolean media) {
    return lock && unlocked && (fg == null || !free.contains(fg) || media);
  }
  static int cover(boolean lock, boolean unlocked, long remaining, String fg, Set<String> free, Set<String> blocked) {
    if (!lock || !unlocked || (fg != null && free.contains(fg))) return NONE;
    if (remaining <= 0) return OVER;
    return fg != null && blocked.contains(fg) ? SETTINGS : NONE;
  }
  static String text(long secs) { long m = Math.max(0, secs) / 60; return m / 60 + ":" + (m % 60 < 10 ? "0" : "") + m % 60; }
  static String points(long n) { return n + (n == 1 ? " Punkt" : " Punkte"); }
  private Rules() {}
}
