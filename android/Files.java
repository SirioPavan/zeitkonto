package ch.siriopavan.zeitkonto;
import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.net.*;
import java.util.*;
/** Oberflaeche der App: neueste Fassung aus dem eigenen Repo, sonst die zuletzt geladene, sonst die mitgelieferte. */
final class Files {
  private static final String SRC = "https://raw.githubusercontent.com/SirioPavan/zeitkonto/main/";
  private static final Map<String, String> TYPES = new HashMap<String, String>();
  static { String[] t = {"html", "text/html", "css", "text/css", "js", "text/javascript", "webmanifest", "application/manifest+json", "png", "image/png", "woff2", "font/woff2"}; for (int i = 0; i < t.length; i += 2) TYPES.put(t[i], t[i + 1]); }
  static WebResourceResponse get(Context c, Uri u, String method) {
    if (!"GET".equals(method) || !Main.own(u)) return null;
    String f = u.getPath().substring(Main.PATH.length()); if (f.isEmpty()) f = "index.html";
    String type = TYPES.get(f.substring(f.lastIndexOf('.') + 1));
    if (type == null || !f.matches("(fonts/)?[a-z0-9-]+\\.[a-z0-9]+")) return null;
    byte[] b = load(c, f, type.startsWith("text/"));
    if (b == null) return null;
    Map<String, String> h = new HashMap<String, String>(); h.put("Cache-Control", "no-cache");
    return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, 200, "OK", h, new ByteArrayInputStream(b));
  }
  private static byte[] load(Context c, String f, boolean live) {
    File k = new File(c.getFilesDir(), "ui5_" + f.replace('/', '_'));
    if (live) {
      HttpURLConnection h = null;
      try {
        h = (HttpURLConnection) new URL(SRC + f).openConnection(); h.setConnectTimeout(4000); h.setReadTimeout(5000);
        if (h.getResponseCode() == 200) {
          byte[] b = all(h.getInputStream());
          File t = File.createTempFile("zeitkonto", null, c.getFilesDir()); FileOutputStream o = new FileOutputStream(t); o.write(b); o.close(); if (!t.renameTo(k)) t.delete();
          return b;
        }
      } catch (Exception e) { android.util.Log.i("Zeitkonto", "Oberflaeche nicht geladen: " + e); }
      finally { if (h != null) h.disconnect(); }
    }
    try { return all(k.exists() ? new FileInputStream(k) : c.getAssets().open(f)); } catch (Exception e) { return null; }
  }
  private static byte[] all(InputStream i) throws IOException {
    try { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); return o.toByteArray(); } finally { i.close(); }
  }
  private Files() {}
}
