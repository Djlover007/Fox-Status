package de.foxstatus.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Startbildschirm-Widget: welche Fox-Apps ein Update haben. */
public class StatusWidget extends AppWidgetProvider {

    static final String ACT_REFRESH = "de.foxstatus.app.WIDGET_REFRESH";
    static final int[] LINES = {R.id.w_l1, R.id.w_l2, R.id.w_l3, R.id.w_l4, R.id.w_l5, R.id.w_l6};

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        JSONObject last = StatusChecker.last(c);
        long age = last == null ? Long.MAX_VALUE : System.currentTimeMillis() - last.optLong("time");
        if (age > 20 * 60000L) {
            checkAsync(c);
        } else {
            updateAll(c);
        }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        if (ACT_REFRESH.equals(i.getAction())) {
            checkAsync(c);
            return;
        }
        super.onReceive(c, i);
    }

    private void checkAsync(final Context c) {
        final PendingResult pr = goAsync();
        showBusy(c);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject before = StatusChecker.last(c);
                    JSONObject res = StatusChecker.run(c);
                    notifyNew(c, before, res);
                } catch (Throwable ignored) {
                    updateAll(c);
                } finally {
                    pr.finish();
                }
            }
        }).start();
    }

    static void showBusy(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, StatusWidget.class));
            if (ids == null || ids.length == 0) return;
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.fox_widget);
            v.setTextViewText(R.id.w_time, "prüfe …");
            m.partiallyUpdateAppWidget(ids, v);
        } catch (Exception ignored) {
        }
    }

    static String line(JSONObject a) {
        String n = a.optString("name"), st = a.optString("status");
        if (st.equals("update")) {
            if (a.has("pub")) return "⬆  " + n + "  neu vom " + new SimpleDateFormat("dd.MM.", Locale.GERMANY).format(new Date(a.optLong("pub")));
            return "⬆  " + n + "   " + a.optLong("code") + " → " + a.optLong("latest");
        }
        if (st.equals("error")) return "⚠  " + n + ": nicht erreichbar";
        return "✓  " + n + "   " + (a.has("code") ? a.optLong("code") : "");
    }

    public static void updateAll(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, StatusWidget.class));
            if (ids == null || ids.length == 0) return;
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.fox_widget);
            JSONObject last = StatusChecker.last(c);
            JSONArray apps = last == null ? null : last.optJSONArray("apps");
            List<JSONObject> upd = new ArrayList<>(), err = new ArrayList<>(), ok = new ArrayList<>();
            if (apps != null) {
                for (int i = 0; i < apps.length(); i++) {
                    JSONObject a = apps.optJSONObject(i);
                    if (a == null) continue;
                    String st = a.optString("status");
                    if (st.equals("update")) upd.add(a);
                    else if (st.equals("error") && a.has("code")) err.add(a);
                    else if (st.equals("ok")) ok.add(a);
                }
            }
            String sum;
            if (last == null) sum = "Noch nicht geprüft – tippe auf ⟳";
            else if (!upd.isEmpty()) sum = upd.size() == 1 ? "1 Update verfügbar" : upd.size() + " Updates verfügbar";
            else if (ok.isEmpty() && !err.isEmpty()) sum = "Keine Verbindung zu GitHub";
            else if (ok.isEmpty()) sum = "Keine Fox-App gefunden";
            else sum = "Alles aktuell · " + ok.size() + (ok.size() == 1 ? " App" : " Apps");
            v.setTextViewText(R.id.w_sum, sum);
            v.setTextColor(R.id.w_sum, upd.isEmpty() && last != null ? 0xFF4CD08F : 0xFFFF7A1A);
            List<JSONObject> rows = new ArrayList<>(upd);
            rows.addAll(err);
            rows.addAll(ok);
            for (int i = 0; i < LINES.length; i++) {
                if (i < rows.size()) {
                    JSONObject a = rows.get(i);
                    String txt = line(a);
                    if (i == LINES.length - 1 && rows.size() > LINES.length) {
                        txt = "… und " + (rows.size() - LINES.length + 1) + " weitere";
                    }
                    v.setTextViewText(LINES[i], txt);
                    String st = a.optString("status");
                    v.setTextColor(LINES[i], st.equals("update") ? 0xFFFFFFFF : st.equals("error") ? 0xFFFF6F61 : 0xB3F4F4F6);
                    v.setViewVisibility(LINES[i], View.VISIBLE);
                } else {
                    v.setViewVisibility(LINES[i], View.GONE);
                }
            }
            v.setTextViewText(R.id.w_time, last == null ? "" : new SimpleDateFormat("HH:mm", Locale.GERMANY).format(new Date(last.optLong("time"))));
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            if (open != null) {
                v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 71, open, fl));
            }
            Intent ref = new Intent(c, StatusWidget.class).setAction(ACT_REFRESH);
            v.setOnClickPendingIntent(R.id.w_ref, PendingIntent.getBroadcast(c, 72, ref, fl));
            m.updateAppWidget(ids, v);
        } catch (Exception ignored) {
        }
    }

    /** Meldung, wenn seit der letzten Pruefung ein neues Update dazugekommen ist. */
    static void notifyNew(Context c, JSONObject before, JSONObject now) {
        try {
            SharedPreferences p = StatusChecker.prefs(c);
            if (!p.getBoolean("notify", true) || now == null) return;
            if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            String seen = p.getString("seen", "");
            JSONArray apps = now.optJSONArray("apps");
            if (apps == null) return;
            StringBuilder names = new StringBuilder();
            StringBuilder nextSeen = new StringBuilder();
            int n = 0;
            for (int i = 0; i < apps.length(); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a == null || !"update".equals(a.optString("status"))) continue;
                String key = "|" + a.optString("repo") + "#" + a.optString("tag") + "|";
                nextSeen.append(key);
                if (!seen.contains(key)) {
                    if (n > 0) names.append(", ");
                    names.append(a.optString("name"));
                    n++;
                }
            }
            p.edit().putString("seen", nextSeen.toString()).apply();
            if (n == 0) return;
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel("upd", "Neue Updates", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            PendingIntent pi = open == null ? null : PendingIntent.getActivity(c, 73, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(c, "upd") : new android.app.Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(n == 1 ? "Neues Update: " + names : n + " neue Updates")
                .setContentText(n == 1 ? "Tippe zum Aktualisieren" : names.toString())
                .setAutoCancel(true);
            if (pi != null) b.setContentIntent(pi);
            nm.notify(4711, b.build());
        } catch (Exception ignored) {
        }
    }
}
