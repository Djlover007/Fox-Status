package de.foxstatus.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;
import androidx.core.content.FileProvider;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

@CapacitorPlugin(name = "Status")
public class StatusPlugin extends Plugin {

    private static final String ACT_RESULT = "de.foxstatus.app.APP_INSTALL_RESULT";
    private BroadcastReceiver rx;

    /** Ergebnis der Installation (Erfolg oder genaue Fehlerursache) an die Oberflaeche melden. */
    private synchronized void registerRx(Context ctx) {
        if (rx != null) return;
        rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try {
                            c.startActivity(confirm);
                        } catch (Exception ignored) {
                        }
                    }
                    return;
                }
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                String pkg = i.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
                JSObject o = new JSObject();
                o.put("status", st);
                o.put("message", msg == null ? "" : msg);
                o.put("pkg", pkg == null ? "" : pkg);
                notifyListeners("installResult", o);
                // alte Downloads aufraeumen
                File[] old = c.getCacheDir().listFiles();
                if (old != null) for (File f : old) if (f.getName().startsWith("fox-app-")) f.delete();
            }
        };
        IntentFilter f = new IntentFilter(ACT_RESULT);
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.getApplicationContext().registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            ctx.getApplicationContext().registerReceiver(rx, f);
        }
    }

    /** Installation ueber den PackageInstaller (wie beim App-Update der Fox-Apps), ohne Datei-Link. */
    private void installViaSession(Context ctx, File f, String pkg) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (pkg != null && !pkg.isEmpty()) p.setAppPackageName(pkg);
        p.setSize(f.length());
        int id = pi.createSession(p);
        PackageInstaller.Session session = pi.openSession(id);
        try {
            InputStream in = new FileInputStream(f);
            OutputStream out = session.openWrite("base.apk", 0, f.length());
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            session.fsync(out);
            in.close();
            out.close();
            registerRx(ctx);
            Intent cb = new Intent(ACT_RESULT).setPackage(ctx.getPackageName());
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(ctx, id, cb, fl).getIntentSender());
        } catch (Exception e) {
            session.abandon();
            throw e;
        } finally {
            session.close();
        }
    }

    private static JSObject js(JSONObject o) {
        try {
            return o == null ? null : new JSObject(o.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /** App-Liste und letztes Ergebnis. */
    @PluginMethod
    public void list(PluginCall call) {
        Context c = getContext();
        JSObject r = new JSObject();
        try {
            r.put("apps", new JSArray(StatusChecker.apps(c).toString()));
            r.put("defaults", new JSArray(StatusChecker.defaults().toString()));
        } catch (Exception ignored) {
        }
        JSObject last = js(StatusChecker.last(c));
        if (last != null) r.put("last", last);
        r.put("notify", StatusChecker.prefs(c).getBoolean("notify", true));
        int[] ids = AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, StatusWidget.class));
        r.put("widgets", ids == null ? 0 : ids.length);
        call.resolve(r);
    }

    @PluginMethod
    public void check(final PluginCall call) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject before = StatusChecker.last(getContext());
                    JSONObject res = StatusChecker.run(getContext());
                    StatusWidget.notifyNew(getContext(), before, res);
                    call.resolve(js(res));
                } catch (Exception e) {
                    call.reject(String.valueOf(e.getMessage()));
                }
            }
        }).start();
    }

    @PluginMethod
    public void saveApps(PluginCall call) {
        try {
            JSArray a = call.getArray("apps");
            StatusChecker.saveApps(getContext(), a == null ? null : new JSONArray(a.toString()));
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void setNotify(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", true));
        StatusChecker.prefs(getContext()).edit().putBoolean("notify", on).apply();
        if (on && Build.VERSION.SDK_INT >= 33 && getActivity() != null
            && getContext().checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4712);
        }
        call.resolve();
    }

    /** Fox-App starten. */
    @PluginMethod
    public void open(PluginCall call) {
        Context c = getContext();
        Intent i = c.getPackageManager().getLaunchIntentForPackage(call.getString("pkg", ""));
        if (i == null) {
            call.reject("App ist nicht installiert");
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
        call.resolve();
    }

    /** Android-Einstellungen der App (z. B. zum Deinstallieren). */
    @PluginMethod
    public void details(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + call.getString("pkg", "")));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        call.resolve();
    }

    /** Release-Daten von GitHub (APK-Adressen und Notizen). */
    @PluginMethod
    public void release(final PluginCall call) {
        final String repo = call.getString("repo", "");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject rel = StatusChecker.release(repo);
                    JSObject r = new JSObject();
                    r.put("tag", rel.optString("tag_name"));
                    r.put("name", rel.optString("name"));
                    r.put("body", rel.optString("body"));
                    r.put("published", rel.optString("published_at"));
                    r.put("page", rel.optString("html_url"));
                    JSArray apks = new JSArray();
                    JSONArray as = rel.optJSONArray("assets");
                    if (as != null) {
                        for (int i = 0; i < as.length(); i++) {
                            JSONObject a = as.optJSONObject(i);
                            if (a == null || !a.optString("name").toLowerCase().endsWith(".apk")) continue;
                            JSObject x = new JSObject();
                            x.put("name", a.optString("name"));
                            x.put("url", a.optString("browser_download_url"));
                            x.put("size", a.optLong("size"));
                            apks.put(x);
                        }
                    }
                    r.put("apks", apks);
                    call.resolve(r);
                } catch (Exception e) {
                    call.reject(String.valueOf(e.getMessage()));
                }
            }
        }).start();
    }

    /** APK einer anderen Fox-App laden, pruefen und den Android-Installer oeffnen. */
    @PluginMethod
    public void install(final PluginCall call) {
        final String url = call.getString("url", "");
        final String pkg = call.getString("pkg", "");
        final Context c = getContext();
        if (url == null || !url.startsWith("https://")) {
            call.reject("Ungültige Adresse");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
            Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
            s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(s);
            call.reject("permission");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection h = null;
                try {
                    File out = new File(c.getCacheDir(), "fox-app-" + System.currentTimeMillis() + ".apk");
                    h = (HttpURLConnection) new URL(url).openConnection();
                    h.setConnectTimeout(15000);
                    h.setReadTimeout(30000);
                    h.setInstanceFollowRedirects(true);
                    h.setRequestProperty("User-Agent", StatusChecker.UA);
                    int code = h.getResponseCode();
                    if (code != 200) {
                        call.reject("HTTP " + code);
                        return;
                    }
                    long total = h.getContentLength();
                    InputStream in = h.getInputStream();
                    FileOutputStream fo = new FileOutputStream(out);
                    byte[] buf = new byte[65536];
                    long got = 0;
                    int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        fo.write(buf, 0, n);
                        got += n;
                        if (total > 0) {
                            int pct = (int) (got * 100 / total);
                            if (pct != last) {
                                last = pct;
                                JSObject p = new JSObject();
                                p.put("percent", pct);
                                p.put("pkg", pkg);
                                notifyListeners("progress", p);
                            }
                        }
                    }
                    fo.close();
                    in.close();
                    if (total > 0 && got != total) {
                        call.reject("Download unvollständig");
                        return;
                    }
                    PackageInfo ai = c.getPackageManager().getPackageArchiveInfo(out.getAbsolutePath(), 0);
                    if (ai == null) {
                        call.reject("Die geladene Datei ist keine gültige APK (" + got + " Bytes). Bitte nochmal versuchen.");
                        return;
                    }
                    String err = checkApk(c, out, pkg);
                    if (err != null) {
                        call.reject(err);
                        return;
                    }
                    boolean viaSession = true;
                    try {
                        installViaSession(c, out, ai.packageName);
                    } catch (Exception se) {
                        viaSession = false;
                        // Rueckfall: klassischer Paketinstaller
                        Uri uri = FileProvider.getUriForFile(c, c.getPackageName() + ".foxupdate", out);
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri, "application/vnd.android.package-archive");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        c.startActivity(i);
                    }
                    JSObject r = new JSObject();
                    r.put("pkg", ai.packageName);
                    r.put("session", viaSession);
                    call.resolve(r);
                } catch (Exception e) {
                    call.reject(String.valueOf(e.getMessage()));
                } finally {
                    if (h != null) h.disconnect();
                }
            }
        }).start();
    }

    private static String checkApk(Context c, File f, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : 0;
            PackageInfo ai = pm.getPackageArchiveInfo(f.getAbsolutePath(), flags);
            if (ai == null) {
                return "Android kann die Datei nicht lesen. Sie ist defekt oder passt nicht zu diesem Handy.";
            }
            PackageInfo cur;
            try {
                cur = pm.getPackageInfo(ai.packageName, flags);
            } catch (Exception e) {
                return null; // noch nicht installiert: frisch installieren
            }
            if (Build.VERSION.SDK_INT >= 28 && ai.signingInfo != null && cur.signingInfo != null) {
                Signature[] a = ai.signingInfo.getApkContentsSigners();
                Signature[] b = cur.signingInfo.getApkContentsSigners();
                boolean same = false;
                if (a != null && b != null) {
                    for (Signature x : a) for (Signature y : b) if (x.equals(y)) same = true;
                    // Schluesselwechsel (Rotation): neue APK kennt den alten Schluessel
                    if (!same && ai.signingInfo.hasPastSigningCertificates()) {
                        for (Signature x : ai.signingInfo.getSigningCertificateHistory()) for (Signature y : b) if (x.equals(y)) same = true;
                    }
                }
                if (!same) {
                    String label = String.valueOf(pm.getApplicationLabel(cur.applicationInfo));
                    return "Die Signatur passt nicht zur installierten App. Deinstalliere " + label + " einmal und installiere sie dann neu.";
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Widget auf den Startbildschirm legen (Android 8+, wenn der Launcher es kann). */
    @PluginMethod
    public void pinWidget(PluginCall call) {
        Context c = getContext();
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        if (Build.VERSION.SDK_INT >= 26 && m.isRequestPinAppWidgetSupported()) {
            m.requestPinAppWidget(new ComponentName(c, StatusWidget.class), null, null);
            call.resolve();
        } else {
            call.reject("unsupported");
        }
    }
}
