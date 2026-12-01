package io.privatehub.mobile;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

final class TeamUpdates {
    private static final int CHECK_ID = 8787;
    private static final String CHANNEL = "team_jobs";
    private static final String PREFS = "team_job_updates";
    private static final String SEEN = "seen";
    private static final String RUNNING = "running_ids";

    private TeamUpdates() { }

    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(CHECK_ID) != null) return;
        JobInfo job = new JobInfo.Builder(CHECK_ID, new ComponentName(context, TeamUpdateService.class))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build();
        scheduler.schedule(job);
    }

    static void shortcuts(Context context) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null || manager.isRateLimitingActive()) return;
        boolean arabic = arabic(context);
        Icon icon = Icon.createWithResource(context, R.drawable.hub_icon);
        ShortcutInfo jobs = new ShortcutInfo.Builder(context, "jobs")
                .setShortLabel(arabic ? "المهام" : "Jobs").setIcon(icon)
                .setIntent(new Intent(context, TeamActivity.class).setAction(Intent.ACTION_VIEW)).build();
        ShortcutInfo compose = new ShortcutInfo.Builder(context, "new-task")
                .setShortLabel(arabic ? "مهمة جديدة" : "New task").setIcon(icon)
                .setIntent(new Intent(context, ComposeActivity.class).setAction(Intent.ACTION_VIEW)).build();
        manager.setDynamicShortcuts(Arrays.asList(compose, jobs));
    }

    static synchronized void observe(Context context, JSONArray jobs, long serverTime) {
        SharedPreferences prefs = prefs(context);
        long baseline = prefs.getLong("baseline", -1);
        Set<String> known = prefs.getStringSet(SEEN, java.util.Collections.emptySet());
        Set<String> previousRunning = prefs.getStringSet(RUNNING, java.util.Collections.emptySet());
        Set<String> seen = new HashSet<>();
        Set<String> running = new HashSet<>();
        JSONObject newest = null;
        long latest = -1;
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject job = jobs.optJSONObject(i);
            if (job == null) continue;
            String id = job.optString("id");
            if (id.isEmpty()) continue;
            String state = job.optString("status");
            if (state.equals("running")) running.add(id);
            if (!state.equals("done") && !state.equals("failed")) continue;
            long finished = job.optLong("finished", job.optLong("started") + job.optLong("secs"));
            String key = id + "|" + state;
            seen.add(key);
            if (baseline >= 0 && !known.contains(key)
                    && (previousRunning.contains(id) || finished >= baseline)) notify(context, job);
            if (finished > latest) {
                latest = finished;
                newest = job;
            }
        }

        SharedPreferences.Editor save = prefs.edit().putStringSet(SEEN, seen).putStringSet(RUNNING, running)
                .putLong("baseline", baseline < 0 ? serverTime : baseline)
                .putInt("running", running.size());
        if (newest != null && latest >= prefs.getLong("last_finished", -1)) {
            save.putLong("last_finished", latest).putString("last_title", newest.optString("title"))
                    .putString("last_status", newest.optString("status"));
        }
        save.apply();
        TeamWidget.updateAll(context);
    }

    private static void notify(Context context, JSONObject job) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        boolean arabic = arabic(context);
        NotificationChannel channel = new NotificationChannel(CHANNEL, arabic ? "مهام الفريق" : "Team jobs",
                NotificationManager.IMPORTANCE_DEFAULT);
        manager.createNotificationChannel(channel);
        boolean done = job.optString("status").equals("done");
        String status = done ? (arabic ? "المهمة خلصت" : "Job completed") : (arabic ? "المهمة فشلت" : "Job failed");
        String id = job.optString("id");
        String title = job.optString("title");
        Intent open = new Intent(context, TeamActivity.class).setAction(Intent.ACTION_VIEW)
                .setData(new android.net.Uri.Builder().scheme("privatehub").authority("job").appendPath(id).build())
                .putExtra(TeamActivity.JOB, id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent click = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notice = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.hub_notification).setContentTitle(status).setContentText(title)
                .setStyle(new Notification.BigTextStyle().bigText(title)).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(click).build();
        manager.notify(id, CHECK_ID, notice);
    }

    static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static boolean arabic(Context context) { return Appearance.read(context).language == Appearance.Language.ARABIC; }
}

