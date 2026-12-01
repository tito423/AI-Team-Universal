package io.privatehub.mobile;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import java.text.NumberFormat;
import java.util.Locale;

public final class TeamWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        TeamUpdates.schedule(context);
        for (int id : ids) manager.updateAppWidget(id, views(context));
    }

    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, TeamWidget.class));
        for (int id : ids) manager.updateAppWidget(id, views(context));
    }

    private static RemoteViews views(Context context) {
        SharedPreferences prefs = TeamUpdates.prefs(context);
        boolean arabic = TeamUpdates.arabic(context);
        RemoteViews widget = new RemoteViews(context.getPackageName(), arabic ? R.layout.team_widget_rtl : R.layout.team_widget);
        String count = NumberFormat.getIntegerInstance(Locale.forLanguageTag(arabic ? "ar-EG" : "en"))
                .format(prefs.getInt("running", 0));
        String running = prefs.contains("running") ? (arabic ? "شغّال دلوقتي  " : "Running now  ") + count
                : (arabic ? "افتح المهام للتحديث" : "Open jobs to sync");
        String title = prefs.getString("last_title", "");
        boolean failed = prefs.getString("last_status", "").equals("failed");
        String last = title.isEmpty() ? (arabic ? "مفيش نتيجة محفوظة" : "No recent result")
                : (failed ? (arabic ? "فشلت · " : "Failed · ") : (arabic ? "خلصت · " : "Completed · ")) + title;
        widget.setTextViewText(R.id.team_widget_running, running);
        widget.setTextViewText(R.id.team_widget_last, last);
        Intent intent = new Intent(context, TeamActivity.class).setAction(Intent.ACTION_VIEW);
        widget.setOnClickPendingIntent(R.id.team_widget_root, PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        return widget;
    }
}

