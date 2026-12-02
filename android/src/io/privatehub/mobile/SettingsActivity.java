package io.privatehub.mobile;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;

import static io.privatehub.mobile.Style.dp;

public final class SettingsActivity extends HubActivity {
    private static final String SUPPORT_URL = "https://paypal.me/Tito320";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = Style.vertical(this);
        Style.edgeToEdge(this, screen);
        setContentView(screen);

        ScrollView scroll = new ScrollView(this);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout content = Style.vertical(this);
        content.setPadding(dp(this, 20), dp(this, 13), dp(this, 20), dp(this, 20));
        scroll.addView(content);

        LinearLayout header = Style.row(this);
        TextView back = Style.backButton(this, v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        TextView title = Style.text(this, getString(R.string.settings), 24, getColor(R.color.hub_text), true);
        LinearLayout.LayoutParams titleSize = new LinearLayout.LayoutParams(0, -2, 1);
        titleSize.setMarginStart(dp(this, 12));
        header.addView(title, titleSize);
        content.addView(header);

        Style.space(content, 22);
        addServer(content);
        Style.space(content, 18);
        addThemeOptions(addSection(content, R.string.theme));
        Style.space(content, 18);
        addLanguageOptions(addSection(content, R.string.language));
        Style.space(content, 18);
        Button notifications = new Button(this);
        notifications.setText(R.string.enable_task_notifications);
        notifications.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(Endpoint.TEAM.url() + "#enablePush"));
            try {
                startActivity(intent);
            } catch (android.content.ActivityNotFoundException unavailable) {
                Toast.makeText(this, R.string.notification_browser_needed, Toast.LENGTH_LONG).show();
            }
        });
        content.addView(notifications);

        Style.space(content, 8);
        Button support = new Button(this);
        support.setText(R.string.support_app);
        support.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL))
                    .addCategory(Intent.CATEGORY_BROWSABLE);
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException unavailable) {
                Toast.makeText(this, R.string.browser_unavailable, Toast.LENGTH_SHORT).show();
            }
        });
        content.addView(support);
    }

    private void addServer(LinearLayout content) {
        TextView heading = Style.text(this, getString(R.string.server_address), 16, getColor(R.color.hub_text), true);
        heading.setAccessibilityHeading(true);
        content.addView(heading);
        Style.space(content, 8);
        content.addView(Style.text(this, getString(R.string.server_help), 13, getColor(R.color.hub_muted), false));
        Style.space(content, 8);
        android.widget.EditText address = new android.widget.EditText(this);
        address.setSingleLine(true);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setHint("laptop.example.ts.net");
        address.setText(Endpoint.address());
        address.setTextDirection(View.TEXT_DIRECTION_LTR);
        address.setTextColor(getColor(R.color.hub_text));
        address.setHintTextColor(getColor(R.color.hub_muted));
        address.setContentDescription(getString(R.string.server_address));
        address.setPadding(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        address.setBackground(Style.rounded(this, getColor(R.color.hub_surface), 12, getColor(R.color.hub_border)));
        content.addView(address, new LinearLayout.LayoutParams(-1, -2));
        Style.space(content, 8);
        content.addView(Style.button(this, getString(R.string.save_address), getColor(R.color.hub_accent),
                getColor(R.color.hub_btn_text), v -> {
                    if (Endpoint.save(this, address.getText().toString())) {
                        getSharedPreferences("agents", MODE_PRIVATE).edit().clear().apply();
                        Toast.makeText(this, R.string.address_saved, Toast.LENGTH_SHORT).show();
                        finish();
                    } else {
                        address.setError(getString(R.string.address_wrong));
                    }
                }), new LinearLayout.LayoutParams(-2, -2));
    }

    private RadioGroup addSection(LinearLayout content, int title) {
        TextView heading = Style.text(this, getString(title), 16, getColor(R.color.hub_text), true);
        heading.setAccessibilityHeading(true);
        content.addView(heading);
        Style.space(content, 8);
        RadioGroup options = new RadioGroup(this);
        options.setOrientation(RadioGroup.VERTICAL);
        options.setPadding(dp(this, 12), dp(this, 4), dp(this, 12), dp(this, 4));
        options.setBackground(Style.rounded(this, getColor(R.color.hub_surface), 18, getColor(R.color.hub_border)));
        content.addView(options, new LinearLayout.LayoutParams(-1, -2));
        return options;
    }

    private void addThemeOptions(RadioGroup options) {
        addOption(options, R.string.theme_system, Appearance.Theme.SYSTEM, appearance.theme);
        addOption(options, R.string.theme_light, Appearance.Theme.LIGHT, appearance.theme);
        addOption(options, R.string.theme_dark, Appearance.Theme.DARK, appearance.theme);
        options.setOnCheckedChangeListener((group, id) -> {
            Appearance.Theme selection = (Appearance.Theme) group.findViewById(id).getTag();
            apply(new Appearance(selection, appearance.language));
        });
    }

    private void addLanguageOptions(RadioGroup options) {
        addOption(options, R.string.language_arabic, Appearance.Language.ARABIC, appearance.language);
        addOption(options, R.string.language_english, Appearance.Language.ENGLISH, appearance.language);
        options.setOnCheckedChangeListener((group, id) -> {
            Appearance.Language selection = (Appearance.Language) group.findViewById(id).getTag();
            apply(new Appearance(appearance.theme, selection));
        });
    }

    private void addOption(RadioGroup group, int label, Enum<?> value, Enum<?> selected) {
        RadioButton button = new RadioButton(this);
        button.setId(View.generateViewId());
        button.setTag(value);
        button.setText(label);
        button.setTextColor(getColor(R.color.hub_text));
        button.setTextSize(16);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        button.setMinHeight(dp(this, 50));
        button.setChecked(value == selected);
        group.addView(button, new RadioGroup.LayoutParams(-1, -2));
    }

    private void apply(Appearance selection) {
        try {
            selection.save(this);
        } catch (IOException failure) {
            Toast.makeText(this, R.string.settings_save_error, Toast.LENGTH_SHORT).show();
        }
        recreate();
    }
}
