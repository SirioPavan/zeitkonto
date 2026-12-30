package ch.siriopavan.zeitkonto;
/** Reine Entscheidungslogik, ohne Android testbar. */
final class Rules {
  static boolean timeRuns(long ends, long serverNow) { return ends > serverNow; }
  static boolean cover(boolean lock, boolean ready, boolean screenOn, long ends, long serverNow, String fg, java.util.Set<String> free) {
    if (!lock || !ready || !screenOn || timeRuns(ends, serverNow)) return false;
    return fg != null && !free.contains(fg);
  }
  /** Einmaliger Hinweis, wenn die Restzeit unter fuenf Minuten faellt. */
  static boolean warn(long ends, long serverNow, long warnedFor) {
    long left = ends - serverNow; return left > 0 && left <= 300000 && warnedFor != ends;
  }
  private Rules() {}
}
