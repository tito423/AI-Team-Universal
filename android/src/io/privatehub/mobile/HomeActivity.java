package io.privatehub.mobile;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.EnumMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLException;

import static io.privatehub.mobile.Style.dp;

public final class HomeActivity extends HubActivity {
    private final ExecutorService network = Executors.newFixedThreadPool(Endpoint.values().length);
    private final AtomicInteger scan = new AtomicInteger();
    private final EnumMap<Endpoint, TextView> labels = new EnumMap<>(Endpoint.class);
    private final EnumMap<Endpoint, Result> results = new EnumMap<>(Endpoint.class);
    private final Handler refresh = new Handler(Looper.getMainLooper());
    private final Runnable poll = () -> checkConnections(false);
    private TextView status;
    private String shownAddress;
    private LinearLayout requests;

    private enum Result {
        CHECKING(R.string.checking, R.color.hub_muted),
        READY(R.string.available, R.color.hub_accent),
        IDENTITY(R.string.check_tailscale_account, R.color.hub_error),
        OFFLINE(R.string.connection_unavailable, R.color.hub_muted),
        NO_ADDRESS(R.string.enter_address, R.color.hub_error),
        CERTIFICATE(R.string.check_certificate, R.color.hub_error);

        final int label;
        final int color;
        Result(int label, int color) { this.label = label; this.color = color; }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = Style.vertical(this);
        Style.edgeToEdge(this, screen);
        setContentView(screen);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = Style.vertical(this);
        content.setPadding(dp(this, 20), dp(this, 13), dp(this, 20), dp(this, 20));
        scroll.addView(content);

        LinearLayout header = Style.row(this);
        TextView brand = Style.text(this, getString(R.string.app_name), 20, getColor(R.color.hub_text), true);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        status = Style.button(this, getString(R.string.check_connection), getColor(R.color.hub_status),
                getColor(R.color.hub_accent), v -> checkConnections(true));
        status.setMinHeight(dp(this, 42));
        header.addView(status);
        FrameLayout settings = new FrameLayout(this);
        settings.setContentDescription(getString(R.string.settings));
        settings.addView(new Style.Glyph(this, "settings", getColor(R.color.hub_text)),
                new FrameLayout.LayoutParams(dp(this, 23), dp(this, 23), Gravity.CENTER));
        Style.clickable(settings, getColor(R.color.hub_surface), 14, getColor(R.color.hub_border), v -> openSettings());
        LinearLayout.LayoutParams settingsSize = new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48));
        settingsSize.setMarginStart(dp(this, 8));
        header.addView(settings, settingsSize);
        content.addView(header);
        Style.space(content, 17);
        addHero(content);
        Style.space(content, 18);
        addRequests(content);
        Style.space(content, 18);
        for (Endpoint endpoint : Endpoint.values()) {
            addCard(content, endpoint);
            Style.space(content, 12);
        }

        TextView hint = Style.text(this, getString(R.string.tailscale_hint), 13, getColor(R.color.hub_muted), false);
        content.addView(hint);
        screen.addView(Style.navigation(this, null));
    }

    private void addHero(LinearLayout content) {
        FrameLayout hero = new FrameLayout(this);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                new int[]{getColor(R.color.hub_hero_start), getColor(R.color.hub_hero_mid), getColor(R.color.hub_hero_end)});
        background.setCornerRadius(dp(this, 24));
        background.setStroke(dp(this, 1), getColor(R.color.hub_hero_border));
        hero.setBackground(background);

        FrameLayout.LayoutParams art = new FrameLayout.LayoutParams(dp(this, 120), dp(this, 132), Gravity.END | Gravity.CENTER_VERTICAL);
        art.setMarginEnd(dp(this, 4));
        hero.addView(new Style.TraceArt(this), art);

        LinearLayout copy = Style.vertical(this);
        copy.setPadding(dp(this, 18), dp(this, 18), dp(this, 18), dp(this, 17));
        TextView heading = Style.text(this, getString(R.string.control_center), 30, getColor(R.color.hub_text), true);
        copy.addView(heading);
        TextView description = Style.text(this, getString(R.string.home_description), 15, getColor(R.color.hub_muted), false);
        description.setMaxWidth(dp(this, 240));
        copy.addView(description);
        Style.space(copy, 14);
        copy.addView(Style.button(this, getString(Endpoint.configured() ? R.string.open_team : R.string.enter_address), getColor(R.color.hub_accent),
                getColor(R.color.hub_btn_text), v -> { if (Endpoint.configured()) Style.open(this, Endpoint.TEAM); else openSettings(); }), new LinearLayout.LayoutParams(-2, -2));
        hero.addView(copy, new FrameLayout.LayoutParams(-1, -2));
        content.addView(hero, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addRequests(LinearLayout content) {
        LinearLayout heading = Style.row(this);
        TextView title = Style.text(this, getString(R.string.recent_requests), 21, getColor(R.color.hub_text), true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(Style.button(this, getString(R.string.show_all_requests), getColor(R.color.hub_surface),
                getColor(R.color.hub_accent), v -> Style.openRequests(this, "")));
        content.addView(heading);
        Style.space(content, 6);
        requests = Style.vertical(this);
        content.addView(requests);
        showRequests(null, R.string.checking);
    }

    private void showRequests(JSONArray entries, int emptyMessage) {
        requests.removeAllViews();
        if (entries == null || entries.length() == 0) {
            requests.addView(Style.text(this, getString(emptyMessage), 14, getColor(R.color.hub_muted), false));
            return;
        }
        for (int index = 0; index < entries.length(); index++) {
            JSONObject entry = entries.optJSONObject(index);
            if (entry == null || !entry.optString("id").matches("[a-f0-9]{8}")) continue;
            LinearLayout row = Style.vertical(this);
            row.setPadding(dp(this, 12), dp(this, 9), dp(this, 12), dp(this, 9));
            String summary = entry.optString("title").split("\\R", 2)[0].replaceFirst("^#+\\s*", "");
            TextView title = Style.text(this, summary, 15, getColor(R.color.hub_text), true);
            title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title);
            String status = entry.optString("status");
            int word = R.string.request_stopped;
            if ("running".equals(status)) word = R.string.request_running;
            if ("done".equals(status)) word = R.string.request_done;
            if ("failed".equals(status)) word = R.string.request_failed;
            row.addView(Style.text(this, getString(word), 12,
                    getColor("done".equals(status) ? R.color.hub_accent : R.color.hub_muted), false));
            Style.clickable(row, getColor(R.color.hub_surface), 15, getColor(R.color.hub_border),
                    v -> Style.openRequests(this, entry.optString("id")));
            requests.addView(row);
            if (index + 1 < entries.length()) Style.space(requests, 5);
        }
    }

    private void addCard(LinearLayout parent, Endpoint endpoint) {
        LinearLayout card = Style.vertical(this);
        card.setPadding(dp(this, 14), dp(this, 13), dp(this, 14), dp(this, 13));
        card.setBackground(Style.rounded(this, getColor(R.color.hub_surface), 19, getColor(R.color.hub_border)));
        LinearLayout titleRow = Style.row(this);
        FrameLayout icon = new FrameLayout(this);
        icon.setBackground(Style.rounded(this, getColor(endpoint.badge), 13, 0));
        icon.addView(new Style.Glyph(this, endpoint.icon, getColor(endpoint.accent)),
                new FrameLayout.LayoutParams(dp(this, 25), dp(this, 25), Gravity.CENTER));
        titleRow.addView(icon, new LinearLayout.LayoutParams(dp(this, 47), dp(this, 47)));
        LinearLayout words = Style.vertical(this);
        TextView name = Style.text(this, getString(endpoint.title), 22, getColor(R.color.hub_text), true);
        words.addView(name);
        TextView description = Style.text(this, getString(endpoint.description), 13, getColor(R.color.hub_muted), false);
        words.addView(description);
        LinearLayout.LayoutParams wordSize = new LinearLayout.LayoutParams(0, -2, 1);
        wordSize.setMarginStart(dp(this, 11));
        titleRow.addView(words, wordSize);
        card.addView(titleRow);
        Style.space(card, 12);
        LinearLayout next = Style.row(this);
        TextView state = Style.text(this, getString(Result.CHECKING.label), 12, getColor(Result.CHECKING.color), true);
        next.addView(state, new LinearLayout.LayoutParams(0, -2, 1));
        labels.put(endpoint, state);
        TextView launch = Style.button(this, getString(endpoint.action), getColor(endpoint.accent),
                getColor(R.color.hub_btn_text), v -> Style.open(this, endpoint));
        next.addView(launch);
        card.addView(next);
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override protected void onResume() {
        super.onResume();
        if (shownAddress != null && !shownAddress.equals(Endpoint.address())) {
            recreate();
            return;
        }
        shownAddress = Endpoint.address();
        TeamUpdates.schedule(this);
        TeamUpdates.shortcuts(this);
        TeamWidget.updateAll(this);
        checkConnections(results.isEmpty());
    }

    @Override protected void onPause() {
        refresh.removeCallbacks(poll);
        scan.incrementAndGet();
        super.onPause();
    }

    private void checkConnections(boolean showChecking) {
        refresh.removeCallbacks(poll);
        int current = scan.incrementAndGet();
        if (showChecking) status.setText(R.string.checking);
        status.setEnabled(false);
        AtomicInteger remaining = new AtomicInteger(Endpoint.values().length);
        for (Endpoint endpoint : Endpoint.values()) {
            if (showChecking) showResult(endpoint, Result.CHECKING);
            network.submit(() -> {
                JSONArray recent = new JSONArray();
                Result result = probe(endpoint, recent);
                if (result == Result.READY) Agents.refresh(getApplicationContext());
                runOnUiThread(() -> {
                    if (current != scan.get() || isDestroyed()) return;
                    showResult(endpoint, result);
                    if (endpoint == Endpoint.TEAM) showRequests(recent, result == Result.READY
                            ? R.string.requests_empty : result.label);
                    if (remaining.decrementAndGet() == 0) {
                        int count = (int) results.values().stream().filter(value -> value == Result.READY).count();
                        status.setText(getResources().getQuantityString(R.plurals.active_panels, count, count));
                        status.setEnabled(true);
                        refresh.postDelayed(poll, 15_000);
                    }
                });
            });
        }
    }

    private void showResult(Endpoint endpoint, Result result) {
        results.put(endpoint, result);
        TextView label = labels.get(endpoint);
        label.setText("•  " + getString(result.label));
        label.setTextColor(getColor(result.color));
    }

    private static Result probe(Endpoint endpoint, JSONArray requests) {
        if (!Endpoint.configured()) return Result.NO_ADDRESS;
        try {
            HubRequest.Response response = HubRequest.get(endpoint, endpoint.probePath, true);
            if (response.code == 401 || response.code == 403) return Result.IDENTITY;
            if (response.code != 200) return Result.OFFLINE;
            JSONObject data = response.data;
            JSONArray jobs = data.getJSONArray("jobs");
            for (int index = 0; index < jobs.length(); index++) requests.put(jobs.getJSONObject(index));
            return Result.READY;
        } catch (SSLException failure) {
            return Result.CERTIFICATE;
        } catch (IOException | JSONException failure) {
            return Result.OFFLINE;
        }
    }

    @Override protected void onDestroy() {
        scan.incrementAndGet();
        network.shutdownNow();
        super.onDestroy();
    }
}
