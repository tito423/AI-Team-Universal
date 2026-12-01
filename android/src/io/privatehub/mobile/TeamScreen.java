package io.privatehub.mobile;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;

import static io.privatehub.mobile.Style.dp;

abstract class TeamScreen extends HubActivity {
    final ExecutorService requests = Executors.newFixedThreadPool(2);
    LinearLayout shell;
    LinearLayout heading;
    LinearLayout body;
    ScrollView scroll;
    TextView title;
    TextView connection;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        shell = Style.vertical(this);
        Style.edgeToEdge(this, shell);
        heading = Style.row(this);
        heading.setPadding(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 8));
        shell.addView(heading);
        heading.addView(Style.backButton(this, v -> onBackPressed()));
        title = text("", 24, R.color.hub_text, true);
        title.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        setContentView(shell);
    }

    void layout(String caption, Runnable retry) {
        title.setText(caption);
        if (scroll != null) shell.removeView(scroll);
        if (connection != null) shell.removeView(connection);
        connection = text("", 13, R.color.hub_muted, true);
        connection.setPadding(dp(this, 20), 0, dp(this, 20), dp(this, 4));
        if (retry != null) connection.setOnClickListener(v -> retry.run());
        connection.setVisibility(View.GONE);
        shell.addView(connection);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        body = Style.vertical(this);
        body.setPadding(dp(this, 16), dp(this, 6), dp(this, 16), dp(this, 22));
        body.setFocusableInTouchMode(true);
        scroll.addView(body);
    }

    void status(String message, boolean error) {
        connection.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        connection.setText(message);
        connection.setTextColor(getColor(error ? R.color.hub_error : R.color.hub_muted));
    }

    boolean arabic() { return appearance.language == Appearance.Language.ARABIC; }

    String tr(String ar, String en) { return arabic() ? ar : en; }

    TextView text(String value, int sp, int color, boolean bold) {
        return Style.text(this, value, sp, getColor(color), bold);
    }

    TextView button(String label, boolean primary, Runnable action) {
        return Style.button(this, label, getColor(primary ? R.color.hub_accent : R.color.hub_secondary),
                getColor(primary ? R.color.hub_btn_text : R.color.hub_text), v -> action.run());
    }

    LinearLayout card(LinearLayout parent) {
        LinearLayout card = Style.vertical(this);
        card.setPadding(dp(this, 14), dp(this, 13), dp(this, 14), dp(this, 13));
        card.setBackground(Style.rounded(this, getColor(R.color.hub_surface), 18, getColor(R.color.hub_border)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(this, 10);
        parent.addView(card, params);
        return card;
    }

    void equal(LinearLayout row, View view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() != 0) params.setMarginStart(dp(this, 6));
        row.addView(view, params);
    }

    Spinner select(String label, String[] values, int initial) {
        Spinner spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        spinner.setContentDescription(label);
        spinner.setMinimumHeight(dp(this, 48));
        spinner.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.hub_muted)));
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, values) {
            @Override public View getView(int position, View reusable, ViewGroup parent) {
                TextView selected = (TextView) super.getView(position, reusable, parent);
                selected.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                selected.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                selected.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                return selected;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(initial);
        return spinner;
    }

    <T> void request(Callable<T> task, Consumer<T> done, Consumer<Exception> failed) {
        requests.execute(() -> {
            try {
                T response = task.call();
                runOnUiThread(() -> { if (!isDestroyed()) done.accept(response); });
            } catch (Exception error) {
                runOnUiThread(() -> { if (!isDestroyed()) failed.accept(error); });
            }
        });
    }

    String failure(Exception error) {
        if (error instanceof HubRequest.HttpFailure) {
            HubRequest.HttpFailure server = (HubRequest.HttpFailure) error;
            if (server.code == 401 || server.code == 403) return getString(R.string.check_tailscale_account);
            if (server.getMessage() != null && !server.getMessage().isEmpty()) return server.getMessage();
            return tr("الخادم رجّع خطأ ", "Server returned error ") + server.code;
        }
        if (error instanceof SSLException) return getString(R.string.check_certificate);
        if (error instanceof IllegalArgumentException) return error.getMessage();
        return tr("الاتصال مش متاح. اتأكد من تيل سكيل وجرب تاني.", "Connection unavailable. Check Tailscale and retry.");
    }

    static JSONObject get(String path) throws Exception {
        return HubRequest.checked(HubRequest.get(Endpoint.TEAM, path, true));
    }

    static JSONObject post(String path, JSONObject body) throws Exception {
        return HubRequest.checked(HubRequest.post(path, body, 65_000));
    }

    @Override protected void onDestroy() {
        requests.shutdownNow();
        super.onDestroy();
    }
}

