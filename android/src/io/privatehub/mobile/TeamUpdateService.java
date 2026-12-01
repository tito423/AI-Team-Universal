package io.privatehub.mobile;

import android.app.job.JobParameters;
import android.app.job.JobService;

import org.json.JSONObject;

import java.util.concurrent.FutureTask;

public final class TeamUpdateService extends JobService {
    private FutureTask<Void> check;
    private int generation;

    @Override public boolean onStartJob(JobParameters params) {
        int attempt = ++generation;
        check = new FutureTask<>(() -> {
            JSONObject state = null;
            try {
                state = TeamScreen.get("api/state?summary=1");
            } catch (Exception unavailable) {
                // The next network-constrained check can reconnect after Tailscale returns.
            }
            JSONObject result = state;
            getMainExecutor().execute(() -> {
                if (attempt != generation || check == null || check.isCancelled()) return;
                check = null;
                if (result != null) TeamUpdates.observe(this, TeamActivity.array(result, "jobs"),
                        result.optLong("now", System.currentTimeMillis() / 1000));
                jobFinished(params, false);
            });
            return null;
        });
        new Thread(check, "team-job-check").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        generation++;
        if (check != null) {
            check.cancel(true);
            check = null;
        }
        return false;
    }
}

