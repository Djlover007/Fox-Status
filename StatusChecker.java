package de.foxstatus.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prueft fuer jede Fox-App: installiert? welche Version? gibt es ein neueres GitHub-Release?
 * Ergebnis landet in den SharedPreferences ("last") und wird von App und Widget gelesen.
 */
public class StatusChecker {

    static final String PREFS = "foxstatus";
    static final String UA = "FoxStatus";

    // repo, Name, Paket, Modus ("code" = letzte Zahl im Release-Namen gegen versionCode, "date" = Release-Datum gegen Installationsdatum)
    static final String[][] DEFAULTS = {
        {"Djlover007/Fox-Loader", "Fox Loader", "de.foxloader.app", "code"},
        {"Djlover007/Fox-Browser", "Fox Browser", "de.foxbrowser.app", "code"},
        {"Djlover007/Fox-Center", "Fox Center", "de.foxcenter.app", "code"},
        {"Djlover007/Fox-Stream", "Fox Stream", "de.foxstream.app", "code"},
        {"Djlover007/fox-musik", "Fox Musik", "de.foxmusik.app", "code"},
        {"Djlover007/Fox-Dub", "Fox Dub", "de.foxdub.app", "code"},
        {"Djlover007/Sprach-Fox", "Sprach Fox", "de.sprachfox.app", "code"},
        {"Djlover007/Fox-PS5", "Fox PS5", "de.foxps5.app", "code"},
        {"Djlover007/Fox-Remote", "Fox Remote", "de.foxremote.app", "code"},
        {"Djlover007/Fox-VPN", "Fox VPN", "com.djlover007.foxvpn", "code"},
        {"Djlover007/Fox-Proxy", "Fox Proxy", "de.foxproxy.app", "code"},
        {"Djlover007/Fox-Dealz", "Fox Dealz", "de.fox.dealz", "code"},
        {"Djlover007/Fox-Queue", "Fox Queue", "de.djlover007.foxqueue", "code"},
        {"Djlover007/Fox-Ticket", "Fox Ticket", "de.fox.ticket", "code"},
        {"Djlover007/Fox-Testpilot", "Fox Testpilot", "de.fox.testpilot", "code"},
        {"Djlover007/Fox-Stanze", "Fox Stanze", "de.fox.stanze", "code"},
        {"Djlover007/Fox-Rechnung", "Fox Rechnung", "de.foxrechnung.app", "code"},
        {"Djlover007/Fox-Lohn", "Fox Lohn", "de.foxlohn.app", "code"},
        {"Djlover007/Fox-PDF", "Fox PDF", "de.foxpdf.app", "code"},
        {"Djlover007/Fox-Tank", "Fox Tank", "de.foxtank.app", "code"},
        {"Djlover007/Fox-Wetter", "Fox Wetter", "com.example.foxwetter", "code"},
        {"Djlover007/Fox-OBD", "Fox OBD", "de.foxobd", "date"},
        {"Djlover007/Fox-Status", "Fox Status", "de.foxstatus.app", "code"}
    };

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONArray defaults() {
        JSONArray a = new JSONArray();
        try {
            for (String[] d : DEFAULTS) {
                JSONObject o = new JSONObject();
                o.put("repo", d[0]);
                o.put("name", d[1]);
                o.put("pkg", d[2]);
                o.put("mode", d[3]);
                o.put("on", true);
                a.put(o);
            }
        } catch (Exception ignored) {
        }
        return a;
    }

    /** Liste der Apps (vom Nutzer geaendert oder Standard). */
    static JSONArray apps(Context c) {
        try {
            String s = prefs(c).getString("apps", null);
            if (s != null) {
                return new JSONArray(s);
            }
        } catch (Exception ignored) {
        }
        return defaults();
    }

    static void saveApps(Context c, JSONArray a) {
        prefs(c).edit().putString("apps", a == null ? null : a.toString()).apply();
    }

    static JSONObject last(Context c) {
        try {
            String s = prefs(c).getString("last", null);
            if (s != null) {
                return new JSONObject(s);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    static long codeOf(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    static PackageInfo installed(PackageManager pm, String pkg, String name) {
        if (pkg != null && !pkg.isEmpty()) {
            try {
                return pm.getPackageInfo(pkg, 0);
            } catch (Exception ignored) {
            }
        }
        // Rueckfall: nach dem App-Namen suchen (falls sich der Paketname geaendert hat)
        if (name != null && !name.isEmpty()) {
            try {
                for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                    CharSequence l = pm.getApplicationLabel(ai);
                    if (l != null && name.equalsIgnoreCase(l.toString().trim())) {
                        return pm.getPackageInfo(ai.packageName, 0);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** Neuestes Release ohne API-Limit: github.com/.../releases/latest leitet auf .../tag/NAME weiter. */
    static String latestTag(String repo) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://github.com/" + repo + "/releases/latest").openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("HEAD");
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            if (code == 404) {
                return "";
            }
            String loc = c.getHeaderField("Location");
            if (loc == null) {
                throw new Exception("GitHub " + code);
            }
            int i = loc.indexOf("/releases/tag/");
            if (i < 0) {
                return ""; // keine Releases
            }
            return java.net.URLDecoder.decode(loc.substring(i + 14), "UTF-8");
        } finally {
            c.disconnect();
        }
    }

    static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            int code = c.getResponseCode();
            if (code != 200) {
                throw new Exception(code == 403 ? "GitHub-Limit erreicht, später nochmal" : "GitHub " + code);
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) {
                sb.append(l).append('\n');
            }
            r.close();
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    /** Volle Release-Daten (APK-Adresse, Datum, Notizen) ueber die GitHub-API. */
    static JSONObject release(String repo) throws Exception {
        return new JSONObject(get("https://api.github.com/repos/" + repo + "/releases/latest"));
    }

    static long num(String tag) {
        Matcher m = Pattern.compile("(\\d+)\\s*$").matcher(tag == null ? "" : tag);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    static long isoTime(String s) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.parse(s).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    static JSONObject checkOne(Context ctx, JSONObject app) {
        JSONObject r = new JSONObject();
        try {
            String repo = app.optString("repo"), name = app.optString("name"), mode = app.optString("mode", "code");
            r.put("repo", repo);
            r.put("name", name);
            PackageManager pm = ctx.getPackageManager();
            PackageInfo pi = installed(pm, app.optString("pkg"), name);
            if (pi != null) {
                r.put("pkg", pi.packageName);
                r.put("code", codeOf(pi));
                r.put("ver", pi.versionName == null ? "" : pi.versionName);
                r.put("updated", pi.lastUpdateTime);
            } else {
                r.put("pkg", app.optString("pkg"));
            }
            String tag;
            long latest, pub = 0;
            try {
                if ("date".equals(mode)) {
                    JSONObject rel = release(repo);
                    tag = rel.optString("tag_name");
                    pub = isoTime(rel.optString("published_at"));
                } else {
                    tag = latestTag(repo);
                }
            } catch (Exception e) {
                r.put("status", pi == null ? "none" : "error");
                r.put("err", String.valueOf(e.getMessage()));
                return r;
            }
            latest = num(tag);
            r.put("tag", tag);
            r.put("latest", latest);
            if (pub > 0) {
                r.put("pub", pub);
            }
            String st;
            if (tag.isEmpty()) {
                st = pi == null ? "none" : "ok";
                r.put("norel", true);
            } else if (pi == null) {
                st = "none";
            } else if ("date".equals(mode)) {
                // 15 Minuten Spielraum: Release-Zeit und Installation liegen nah beieinander
                st = pub > pi.lastUpdateTime + 15 * 60000L ? "update" : "ok";
            } else {
                st = latest > codeOf(pi) ? "update" : "ok";
            }
            r.put("status", st);
        } catch (Exception e) {
            try {
                r.put("status", "error");
                r.put("err", String.valueOf(e.getMessage()));
            } catch (Exception ignored) {
            }
        }
        return r;
    }

    /** Alle Apps pruefen (parallel), speichern, Widget auffrischen. */
    static synchronized JSONObject run(final Context c) {
        final Context ctx = c.getApplicationContext();
        JSONArray list = apps(ctx);
        final List<JSONObject> todo = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject a = list.optJSONObject(i);
            if (a != null && a.optBoolean("on", true) && !a.optString("repo").isEmpty()) {
                todo.add(a);
            }
        }
        final JSONObject[] out = new JSONObject[todo.size()];
        ExecutorService ex = Executors.newFixedThreadPool(6);
        for (int i = 0; i < todo.size(); i++) {
            final int k = i;
            ex.execute(new Runnable() {
                @Override
                public void run() {
                    out[k] = checkOne(ctx, todo.get(k));
                }
            });
        }
        ex.shutdown();
        try {
            ex.awaitTermination(40, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        JSONObject res = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            int upd = 0, ok = 0, err = 0, none = 0;
            for (int i = 0; i < out.length; i++) {
                JSONObject o = out[i];
                if (o == null) {
                    o = new JSONObject();
                    o.put("repo", todo.get(i).optString("repo"));
                    o.put("name", todo.get(i).optString("name"));
                    o.put("status", "error");
                    o.put("err", "Zeitüberschreitung");
                }
                String st = o.optString("status");
                if (st.equals("update")) upd++;
                else if (st.equals("ok")) ok++;
                else if (st.equals("none")) none++;
                else err++;
                arr.put(o);
            }
            res.put("time", System.currentTimeMillis());
            res.put("apps", arr);
            res.put("updates", upd);
            res.put("ok", ok);
            res.put("errors", err);
            res.put("missing", none);
            prefs(ctx).edit().putString("last", res.toString()).apply();
        } catch (Exception ignored) {
        }
        StatusWidget.updateAll(ctx);
        return res;
    }
}
