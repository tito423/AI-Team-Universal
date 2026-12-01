package io.privatehub.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.DateFormat;
import java.text.NumberFormat;
import java.util.Date;

import static io.privatehub.mobile.Style.dp;

public final class TeamActivity extends TeamScreen {
    static final String JOB = "job";
    private String[] agentIds = {""};
    private static final String[] STATES = {"", "running", "done", "failed", "stopped", "stale"};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::refresh;
    private String page = "jobs";
    private String item = "";
    private String caption = "";
    private int epoch;
    private int pending = -1;
    private boolean resumed;
    private boolean working;
    private LinearLayout tabs;
    private LinearLayout results;
    private TextView metrics;
    private TextView detailTitle;
    private TextView detailInfo;
    private TextView detailOutput;
    private TextView stop;
    private JSONArray jobs = new JSONArray();
    private String lastList = "";
    private String lastOutput = "";
    private int agentFilter;
    private int statusFilter;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading.addView(button(tr("الإعدادات", "Settings"), false, this::openSettings));
        tabs = Style.row(this);
        tabs.setPadding(dp(this, 16), 0, dp(this, 16), dp(this, 8));
        shell.addView(tabs);
        if (state != null) {
            agentFilter = state.getInt("agent");
            statusFilter = state.getInt("status");
            open(state.getString("page", "jobs"), state.getString("item", ""), state.getString("caption", ""));
        } else {
            openIntent(getIntent());
        }
        TeamUpdates.schedule(this);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openIntent(intent);
    }

    private void openIntent(Intent intent) {
        String id = intent.getStringExtra(JOB);
        open(id == null || id.isEmpty() ? "jobs" : "detail", id == null ? "" : id, "");
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page);
        out.putString("item", item);
        out.putString("caption", caption);
        out.putInt("agent", agentFilter);
        out.putInt("status", statusFilter);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        refresh();
    }

    @Override protected void onPause() {
        resumed = false;
        epoch++;
        handler.removeCallbacks(poll);
        super.onPause();
    }

    @Override public void onBackPressed() {
        switch (page) {
            case "detail": open("jobs", "", ""); break;
            case "debate": open("debates", "", ""); break;
            case "shot": open("shots", "", ""); break;
            case "accounts":
            case "debates":
            case "shots":
            case "history": open("more", "", ""); break;
            default: super.onBackPressed();
        }
    }

    private void open(String screen, String value, String label) {
        epoch++;
        handler.removeCallbacks(poll);
        page = screen;
        item = value;
        caption = label;
        working = false;
        lastList = "";
        lastOutput = "";
        tabs.removeAllViews();
        equal(tabs, button(tr("المهام", "Jobs"), screen.equals("jobs") || screen.equals("detail"),
                () -> open("jobs", "", "")));
        equal(tabs, button(tr("مهمة جديدة", "New task"), false,
                () -> startActivity(new Intent(this, ComposeActivity.class))));
        equal(tabs, button(tr("المزيد", "More"), !screen.equals("jobs") && !screen.equals("detail"),
                () -> open("more", "", "")));
        layout(pageTitle(screen), this::refresh);
        if (screen.equals("more")) {
            more();
            return;
        }
        if (screen.equals("jobs") || screen.equals("history")) {
            LinearLayout summary = card(body);
            metrics = text("", 17, R.color.hub_text, true);
            summary.addView(metrics);
            if (screen.equals("jobs")) filters();
        }
        results = Style.vertical(this);
        body.addView(results);
        if (screen.equals("detail")) detailShell();
        if ((screen.equals("jobs") || screen.equals("history")) && jobs.length() > 0) renderJobs();
        status(getString(R.string.checking), false);
        if (resumed) refresh();
    }

    private String pageTitle(String screen) {
        switch (screen) {
            case "detail": return tr("تفاصيل المهمة", "Job details");
            case "history": return tr("السجل الأخير", "Recent history");
            case "accounts": return tr("الحسابات والحصص", "Accounts & quota");
            case "debates": return tr("النقاشات", "Debates");
            case "debate": return tr("النقاش", "Debate");
            case "shots": return tr("لقطات الشاشة", "Screenshots");
            case "shot": return tr("لقطة الشاشة", "Screenshot");
            case "more": return tr("المزيد", "More");
            default: return tr("مهام الفريق", "Team jobs");
        }
    }

    private void more() {
        LinearLayout sections = card(body);
        for (String section : new String[]{"history", "debates", "shots", "accounts"}) {
            sections.addView(button(pageTitle(section), false, () -> open(section, "", "")));
            Style.space(sections, 7);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            Style.space(sections, 7);
            sections.addView(button(tr("التنبيهات", "Notifications"), false, () -> {
                if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        && !getPreferences(MODE_PRIVATE).getBoolean("asked_notifications", false)) {
                    getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notifications", true).apply();
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
                    return;
                }
                Intent settings = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                settings.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(settings);
            }));
        }
    }

    private void filters() {
        LinearLayout row = Style.row(this);
        body.addView(row);
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        ids.add("");
        for (Agents.Agent found : Agents.all(this)) ids.add(found.id);
        java.util.Collections.addAll(ids, "auto", "all", "debate");
        agentIds = ids.toArray(new String[0]);
        if (agentFilter >= agentIds.length) agentFilter = 0;
        String[] agents = new String[agentIds.length];
        String[] states = new String[STATES.length];
        for (int i = 0; i < agents.length; i++) agents[i] = agentName(agentIds[i]);
        for (int i = 0; i < states.length; i++) states[i] = stateName(STATES[i]);
        Spinner agent = select(tr("الوكيل", "Agent filter"), agents, agentFilter);
        Spinner state = select(tr("الحالة", "Status filter"), states, statusFilter);
        equal(row, agent);
        equal(row, state);
        Style.space(body, 8);
        AdapterView.OnItemSelectedListener filters = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                agentFilter = agent.getSelectedItemPosition();
                statusFilter = state.getSelectedItemPosition();
                renderJobs();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        };
        agent.setOnItemSelectedListener(filters);
        state.setOnItemSelectedListener(filters);
    }

    private void refresh() {
        handler.removeCallbacks(poll);
        if (!resumed || pending == epoch || page.equals("more")) return;
        final int generation = epoch;
        final String current = page;
        final String name = item;
        pending = generation;
        request(() -> {
            switch (current) {
                case "detail": return get("api/job?id=" + Uri.encode(name));
                case "accounts": return section("api/accounts", "accounts");
                case "debates": return section("api/debates", "debates");
                case "debate": return get("api/debate?name=" + Uri.encode(name));
                case "shots": return get("api/shots");
                case "shot": return HubRequest.shot(name);
                default: return get("api/state?summary=1");
            }
        }, data -> {
            if (generation != epoch) return;
            pending = -1;
            status("", false);
            switch (current) {
                case "detail": renderDetail((JSONObject) data); break;
                case "accounts": renderAccounts(array((JSONObject) data, "accounts")); break;
                case "debates": renderCollection(array((JSONObject) data, "debates"), false); break;
                case "debate": renderDocument(((JSONObject) data).optString("text")); break;
                case "shots": renderCollection(array((JSONObject) data, "shots"), true); break;
                case "shot": renderShot((android.graphics.Bitmap) data); break;
                default:
                    JSONObject state = (JSONObject) data;
                    jobs = array(state, "jobs");
                    TeamUpdates.observe(this, jobs, state.optLong("now", System.currentTimeMillis() / 1000));
                    renderJobs();
            }
            if (current.equals("jobs") || current.equals("history") || (current.equals("detail") && stop.getTag() == Boolean.TRUE)) {
                handler.postDelayed(poll, current.equals("detail") ? 1500 : 3000);
            }
        }, problem -> {
            if (generation != epoch) return;
            pending = -1;
            status(failure(problem) + tr(" · اضغط لإعادة المحاولة", " · Tap to retry"), true);
            if (current.equals("jobs") || current.equals("history") || current.equals("detail")) {
                handler.postDelayed(poll, 6500);
            }
        });
    }

    private static JSONObject section(String path, String key) throws Exception {
        try {
            return get(path);
        } catch (HubRequest.HttpFailure failure) {
            if (failure.code != 404) throw failure;
            return new JSONObject().put(key, array(get("api/state"), key));
        }
    }

    static JSONArray array(JSONObject data, String key) {
        JSONArray result = data.optJSONArray(key);
        return result == null ? new JSONArray() : result;
    }

    private void renderJobs() {
        if (results == null || (!page.equals("jobs") && !page.equals("history"))) return;
        int running = 0;
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject job = jobs.optJSONObject(i);
            if (job != null && job.optString("status").equals("running")) running++;
        }
        boolean history = page.equals("history");
        metrics.setText(history ? tr("المهام المكتملة والمتوقفة", "Completed and stopped jobs")
                : tr("قيد التنفيذ  ", "Running  ") + number(running) + tr("    ·    آخر المهام  ", "    ·    Recent jobs  ") + number(jobs.length()));
        StringBuilder signature = new StringBuilder();
        JSONArray visible = new JSONArray();
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject job = jobs.optJSONObject(i);
            if (job == null) continue;
            String state = job.optString("status");
            if (history && state.equals("running")) continue;
            if (!history && agentFilter > 0 && !agentIds[agentFilter].equals(job.optString("agent"))) continue;
            if (!history && statusFilter > 0 && !STATES[statusFilter].equals(state)) continue;
            visible.put(job);
            signature.append(job.optString("id")).append('|').append(state).append('|').append(job.optString("title")).append('\n');
        }
        if (signature.toString().equals(lastList) && results.getChildCount() > 0) return;
        lastList = signature.toString();
        results.removeAllViews();
        for (int i = 0; i < visible.length(); i++) {
            JSONObject job = visible.optJSONObject(i);
            LinearLayout tile = card(results);
            TextView title = text(job.optString("title"), 17, R.color.hub_text, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(title);
            Style.space(tile, 6);
            TextView metadata = text(jobInfo(job, false), 13, color(job.optString("status")), true);
            direction(metadata);
            tile.addView(metadata);
            Style.clickable(tile, getColor(R.color.hub_surface), 18, getColor(R.color.hub_border),
                    v -> open("detail", job.optString("id"), job.optString("title")));
        }
        if (visible.length() == 0) empty(tr("مفيش مهام هنا.", "No jobs match this view."));
    }

    private String jobInfo(JSONObject job, boolean detail) {
        String state = job.optString("status");
        String agent = android.text.BidiFormatter.getInstance(arabic()).unicodeWrap(agentName(job.optString("agent")));
        String info = agent + "  ·  " + stateName(state);
        if (job.optString("kind").equals("external")) info += tr("  ·  من خارج اللوحة", "  ·  Outside the dashboard");
        long started = job.optLong("started");
        if (started > 0) info += (detail ? "\n" : "  ·  ") + date(started);
        if (detail) {
            long seconds = state.equals("running") ? Math.max(0, System.currentTimeMillis() / 1000 - started) : job.optLong("secs");
            info += "  ·  " + number(seconds) + tr(" ث", " s");
            String workspace = job.optString("workspace");
            if (!workspace.isEmpty()) info += "\n" + android.text.BidiFormatter.getInstance(arabic()).unicodeWrap(workspace);
        }
        return info;
    }

    private void detailShell() {
        LinearLayout meta = card(results);
        detailTitle = text(caption, 20, R.color.hub_text, true);
        meta.addView(detailTitle);
        detailInfo = text("", 13, R.color.hub_muted, true);
        direction(detailInfo);
        meta.addView(detailInfo);
        stop = button(tr("إيقاف المهمة", "Stop job"), false, this::confirmStop);
        stop.setVisibility(View.GONE);
        meta.addView(stop);
        LinearLayout log = card(results);
        log.addView(text(tr("سجل التنفيذ", "Activity log"), 16, R.color.hub_text, true));
        Style.space(log, 6);
        detailOutput = text(tr("بستنى أول تحديث…", "Waiting for output…"), 14, R.color.hub_text, false);
        detailOutput.setTextIsSelectable(true);
        detailOutput.setLineSpacing(dp(this, 3), 1);
        log.addView(detailOutput);
    }

    private void renderDetail(JSONObject job) {
        if (!job.has("id")) {
            detailInfo.setText(tr("المهمة مش موجودة في السجل.", "This job is no longer in history."));
            detailOutput.setText("");
            stop.setVisibility(View.GONE);
            stop.setTag(false);
            return;
        }
        detailTitle.setText(job.optString("title"));
        detailInfo.setText(jobInfo(job, true));
        boolean wasRunning = Boolean.TRUE.equals(stop.getTag());
        boolean running = job.optString("status").equals("running");
        stop.setTag(running);
        if (wasRunning && !running) {
            request(() -> get("api/state?summary=1"), state -> TeamUpdates.observe(this, array(state, "jobs"),
                    state.optLong("now", System.currentTimeMillis() / 1000)), ignored -> { });
        }
        stop.setVisibility(running && !job.optBoolean("read_only") && !job.optString("kind").equals("external") ? View.VISIBLE : View.GONE);
        String output = job.optString("output");
        if (output.isEmpty()) {
            detailOutput.setText(running ? tr("بستنى أول تحديث…", "Waiting for output…") : tr("مفيش خرج محفوظ.", "No output was recorded."));
            return;
        }
        if (lastOutput.equals(output)) return;
        boolean follow = scroll.getScrollY() > 0 && !scroll.canScrollVertically(1);
        lastOutput = output;
        detailOutput.setText(formatOutput(output));
        if (follow) {
            ScrollView current = scroll;
            current.post(() -> current.fullScroll(View.FOCUS_DOWN));
        }
    }

    private CharSequence formatOutput(String output) {
        SpannableStringBuilder log = new SpannableStringBuilder();
        for (String line : output.split("\n", -1)) {
            if (log.length() > 0) log.append('\n');
            if (!line.startsWith("@@ev ")) {
                log.append(line);
                continue;
            }
            try {
                JSONObject event = new JSONObject(line.substring(5));
                String type = event.optString("t");
                int start = log.length();
                log.append(agentName(event.optString("a")) + " · " + eventName(type));
                log.setSpan(new ForegroundColorSpan(getColor(type.equals("say") ? R.color.hub_accent : R.color.hub_team)),
                        start, log.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                log.append('\n').append(event.optString("x")).append('\n');
            } catch (JSONException ignored) {
                log.append(line);
            }
        }
        return log;
    }

    private String eventName(String kind) {
        switch (kind) {
            case "say": return tr("رد", "Reply");
            case "tool": return tr("أداة", "Tool");
            case "out": return tr("نتيجة", "Result");
            case "think": return tr("تفكير", "Thinking");
            case "start": return tr("بدأ", "Started");
            case "end": return tr("خلص", "Finished");
            default: return tr("خطوة", "Step");
        }
    }

    private void confirmStop() {
        String id = item;
        new AlertDialog.Builder(this).setTitle(tr("توقف المهمة دي؟", "Stop this job?"))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(tr("إيقاف", "Stop"), (dialog, which) ->
                        action("api/stop", () -> new JSONObject().put("id", id), this::refresh)).show();
    }

    private void renderCollection(JSONArray entries, boolean shots) {
        results.removeAllViews();
        if (shots) {
            results.addView(button(tr("التقاط من جهاز الخادم", "Capture from server device"), false,
                    () -> action("api/screenshot", JSONObject::new, this::refresh)));
            Style.space(results, 10);
        }
        for (int i = 0; i < entries.length(); i++) {
            JSONObject row = entries.optJSONObject(i);
            if (row == null) continue;
            String name = row.optString("name");
            String title = shots ? name : row.optString("title", name);
            LinearLayout tile = card(results);
            tile.addView(text(title, 16, R.color.hub_text, true));
            tile.addView(text(shots ? date(row.optLong("mtime")) : row.optString("when"), 13, R.color.hub_muted, false));
            Style.clickable(tile, getColor(R.color.hub_surface), 18, getColor(R.color.hub_border),
                    v -> open(shots ? "shot" : "debate", name, title));
        }
        if (entries.length() == 0) empty(shots ? tr("مفيش لقطات محفوظة.", "No saved screenshots.")
                : tr("مفيش نقاشات محفوظة.", "No saved debates."));
    }

    private void renderDocument(String content) {
        results.removeAllViews();
        LinearLayout panel = card(results);
        panel.addView(text(caption, 19, R.color.hub_text, true));
        Style.space(panel, 6);
        TextView document = text(content.isEmpty() ? tr("النقاش مش موجود.", "Debate unavailable.") : content,
                15, R.color.hub_text, false);
        document.setTextIsSelectable(true);
        panel.addView(document);
    }

    private void renderShot(android.graphics.Bitmap bitmap) {
        results.removeAllViews();
        ImageView image = new ImageView(this);
        image.setContentDescription(caption);
        image.setAdjustViewBounds(true);
        image.setImageBitmap(bitmap);
        results.addView(image, new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderAccounts(JSONArray accounts) {
        results.removeAllViews();
        for (int i = 0; i < accounts.length(); i++) {
            JSONObject account = accounts.optJSONObject(i);
            if (account == null) continue;
            String id = account.optString("id");
            boolean enabled = account.optBoolean("enabled");
            String limited = account.isNull("limited_until") ? "" : account.optString("limited_until");
            LinearLayout tile = card(results);
            tile.addView(text(agentName(account.optString("agent")) + "  ·  " + account.optString("label", id),
                    17, R.color.hub_text, true));
            tile.addView(text(id + "  ·  " + (!enabled ? tr("متوقف", "Disabled")
                    : limited.isEmpty() ? tr("جاهز", "Ready") : tr("وصل للحد لحد ", "Limited until ") + limited.replace('T', ' ')),
                    13, R.color.hub_muted, false));
            JSONObject quota = account.optJSONObject("quota");
            if (quota != null && (!quota.isNull("week") || !quota.isNull("five"))) {
                tile.addView(text(tr("الأسبوع ", "Week ") + percent(quota, "week") + tr("   ·   ٥ ساعات ", "   ·   5 hours ")
                        + percent(quota, "five") + tr("   ·   من ", "   ·   ") + number(quota.optLong("age_min")) + tr(" د", " min ago"),
                        14, quota.optDouble("week", 0) >= .6 ? R.color.hub_error : R.color.hub_accent, true));
            }
            tile.addView(text(tr("طلبات النهارده ", "Calls today ") + number(account.optLong("calls"))
                    + tr("   ·   فشل ", "   ·   Failed ") + number(account.optLong("fails"))
                    + tr("   ·   وحدات الاستخدام ", "   ·   Tokens ") + number(account.optLong("tokens")),
                    13, R.color.hub_muted, false));
            Style.space(tile, 6);
            tile.addView(button(enabled ? tr("إيقاف الحساب", "Disable account") : tr("تشغيل الحساب", "Enable account"),
                    false, () -> action("api/accounts",
                            () -> new JSONObject().put("act", enabled ? "disable" : "enable").put("id", id), this::refresh)));
        }
        if (accounts.length() == 0) empty(tr("مفيش حسابات متسجلة.", "No accounts configured."));
        results.addView(button(tr("ابحث عن الحسابات", "Find accounts"), true, () -> action("api/discover", JSONObject::new, this::refresh)));
        Style.space(results, 7);
        results.addView(button(tr("إضافة حساب", "Add account"), false, this::addAccount));
    }

    private void addAccount() {
        LinearLayout form = Style.vertical(this);
        form.setPadding(dp(this, 20), 0, dp(this, 20), 0);
        Spinner agents = select(tr("الوكيل", "Agent"), new String[]{"Codex", "Claude Code"}, 0);
        form.addView(agents);
        EditText id = new EditText(this);
        id.setSingleLine(true);
        id.setHint(tr("اسم قصير بالإنجليزي", "Short account ID"));
        form.addView(id);
        EditText label = new EditText(this);
        label.setSingleLine(true);
        label.setHint(tr("وصف الحساب", "Account label"));
        form.addView(label);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(tr("إضافة حساب", "Add account")).setView(form)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(tr("إضافة", "Add"), null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String key = id.getText().toString().trim();
            if (key.isEmpty()) {
                id.setError(tr("اكتب اسم الحساب", "Enter an account ID"));
                return;
            }
            String provider = new String[]{"codex", "claude"}[agents.getSelectedItemPosition()];
            String description = label.getText().toString();
            dialog.dismiss();
            action("api/accounts", () -> new JSONObject().put("act", "add").put("id", key)
                    .put("agent", provider).put("label", description), this::refresh);
        });
    }

    private void action(String path, java.util.concurrent.Callable<JSONObject> payload, Runnable done) {
        if (working) return;
        working = true;
        int generation = epoch;
        status(tr("جاري التنفيذ…", "Working…"), false);
        request(() -> post(path, payload.call()), response -> {
            if (generation != epoch) return;
            working = false;
            String instructions = response.optString("text");
            if (!instructions.isEmpty()) {
                new AlertDialog.Builder(this).setTitle(tr("تعليمات الحساب", "Account instructions")).setMessage(instructions)
                        .setPositiveButton(android.R.string.ok, null).show();
            }
            if (response.has("name") && page.equals("shots")) {
                String name = response.optString("name");
                open("shot", name, name);
                return;
            }
            done.run();
        }, error -> {
            if (generation != epoch) return;
            working = false;
            new AlertDialog.Builder(this).setMessage(failure(error)).setPositiveButton(android.R.string.ok, null).show();
            status("", false);
        });
    }

    private void empty(String message) {
        card(results).addView(text(message, 15, R.color.hub_muted, false));
    }

    private String percent(JSONObject quota, String key) {
        double value = quota.optDouble(key);
        return Double.isNaN(value) ? "—" : NumberFormat.getPercentInstance(getResources().getConfiguration().getLocales().get(0)).format(value);
    }

    private String number(long value) {
        return NumberFormat.getIntegerInstance(getResources().getConfiguration().getLocales().get(0)).format(value);
    }

    private String date(long seconds) {
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT,
                getResources().getConfiguration().getLocales().get(0)).format(new Date(seconds * 1000));
    }

    private String agentName(String agent) {
        switch (agent) {
            case "": return tr("كل الوكلاء", "All agents");
            case "auto": return tr("تلقائي", "Auto");
            case "all": return tr("كل الوكلاء", "All agents");
            case "debate": return tr("نقاش", "Debate");
            default: return Agents.name(this, agent);
        }
    }

    private String stateName(String status) {
        switch (status) {
            case "running": return tr("شغّالة", "Running");
            case "done": return tr("خلصت", "Completed");
            case "failed": return tr("فشلت", "Failed");
            case "stopped": return tr("اتوقفت", "Stopped");
            case "stale": return tr("مفيش تحديث", "Stale");
            default: return tr("كل الحالات", "All statuses");
        }
    }

    private int color(String status) {
        switch (status) {
            case "running":
            case "done": return R.color.hub_accent;
            case "failed": return R.color.hub_error;
            default: return R.color.hub_muted;
        }
    }

    private void direction(TextView label) {
        label.setTextDirection(arabic() ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
        label.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
    }
}

