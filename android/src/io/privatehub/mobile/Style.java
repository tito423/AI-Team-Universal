package io.privatehub.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Style {
    private Style() { }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static LinearLayout vertical(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    static TextView text(Context context, String value, int size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        view.setIncludeFontPadding(true);
        return view;
    }

    static GradientDrawable rounded(Context context, int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        if (stroke != 0) drawable.setStroke(dp(context, 1), stroke);
        return drawable;
    }

    static void clickable(View view, int color, int radius, int stroke, View.OnClickListener action) {
        Context context = view.getContext();
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.hub_ripple)),
                rounded(context, color, radius, stroke), rounded(context, 0xffffffff, radius, 0)));
        view.setOnClickListener(action);
        view.setFocusable(true);
    }

    static TextView button(Context context, String label, int face, int color, View.OnClickListener action) {
        TextView button = text(context, label, 14, color, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(context, 48));
        button.setPadding(dp(context, 16), dp(context, 6), dp(context, 16), dp(context, 6));
        clickable(button, face, 14, 0, action);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return button;
    }

    static void space(LinearLayout column, int height) {
        column.addView(new View(column.getContext()), new LinearLayout.LayoutParams(1, dp(column.getContext(), height)));
    }

    static void edgeToEdge(Activity activity, View frame) {
        edgeToEdge(activity, frame, null);
    }

    static void edgeToEdge(Activity activity, View frame, View navigation) {
        frame.setLayoutDirection(activity.getResources().getConfiguration().getLayoutDirection());
        frame.setBackgroundColor(activity.getColor(R.color.hub_bg));
        if (Build.VERSION.SDK_INT >= 30) {
            activity.getWindow().setDecorFitsSystemWindows(false);
            frame.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int bottom = Math.max(safe.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
                view.setPadding(safe.left, safe.top, safe.right, bottom);
                if (navigation != null) navigation.setVisibility(insets.isVisible(WindowInsets.Type.ime()) ? View.GONE : View.VISIBLE);
                return insets;
            });
        }
    }

    static TextView backButton(Activity activity, View.OnClickListener action) {
        boolean rtl = activity.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        TextView button = button(activity, rtl ? "›" : "‹", activity.getColor(R.color.hub_surface),
                activity.getColor(R.color.hub_text), action);
        button.setTextDirection(View.TEXT_DIRECTION_LTR);
        button.setTextSize(29);
        button.setContentDescription(activity.getString(R.string.back));
        return button;
    }

    static void open(Activity activity, Endpoint endpoint) {
        Class<?> screen;
        switch (endpoint) {
            case TEAM: screen = TeamActivity.class; break;
            default: throw new IllegalArgumentException(endpoint.name());
        }
        activity.startActivity(new Intent(activity, screen).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }

    static void openRequests(Activity activity, String job) {
        Intent intent = new Intent(activity, TeamActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(TeamActivity.JOB, job);
        activity.startActivity(intent);
    }

    static LinearLayout navigation(Activity activity, Endpoint current) {
        LinearLayout bar = row(activity);
        bar.setPadding(dp(activity, 6), dp(activity, 5), dp(activity, 6), dp(activity, 5));
        bar.setBackgroundColor(activity.getColor(R.color.hub_bar));
        addNav(bar, activity, activity.getString(R.string.nav_home), "home", current == null, () -> {
            if (current != null) activity.startActivity(new Intent(activity, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        });
        addNav(bar, activity, activity.getString(R.string.nav_team), "team", current == Endpoint.TEAM, () -> {
            if (current != Endpoint.TEAM) open(activity, Endpoint.TEAM);
        });
        addNav(bar, activity, activity.getString(R.string.settings), "settings", false, () ->
                activity.startActivity(new Intent(activity, SettingsActivity.class)));
        return bar;
    }

    private static void addNav(LinearLayout bar, Activity activity, String label, String symbol, boolean selected, Runnable action) {
        LinearLayout item = vertical(activity);
        item.setGravity(Gravity.CENTER);
        item.setContentDescription(label);
        item.setSelected(selected);
        int color = activity.getColor(selected ? R.color.hub_accent : R.color.hub_muted);
        Glyph glyph = new Glyph(activity, symbol, color);
        FrameLayout chip = new FrameLayout(activity);
        if (selected) chip.setBackground(rounded(activity, activity.getColor(R.color.hub_active), 15, 0));
        chip.addView(glyph, new FrameLayout.LayoutParams(dp(activity, 20), dp(activity, 20), Gravity.CENTER));
        item.addView(chip, new LinearLayout.LayoutParams(dp(activity, 49), dp(activity, 26)));
        TextView text = text(activity, label, 12, color, selected);
        text.setGravity(Gravity.CENTER);
        item.addView(text);
        clickable(item, 0, 14, 0, view -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(activity, 48), 1);
        params.setMargins(dp(activity, 3), 0, dp(activity, 3), 0);
        bar.addView(item, params);
    }

    static final class Glyph extends View {
        private final String symbol;
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        Glyph(Context context, String symbol, int color) {
            super(context);
            this.symbol = symbol;
            ink.setColor(color);
            ink.setStrokeWidth(1.7f);
            ink.setStrokeCap(Paint.Cap.ROUND);
            ink.setStrokeJoin(Paint.Join.ROUND);
            ink.setStyle(Paint.Style.STROKE);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            float unit = Math.min(getWidth(), getHeight()) / 24f;
            canvas.translate((getWidth() - unit * 24) / 2, (getHeight() - unit * 24) / 2);
            canvas.scale(unit, unit);
            switch (symbol) {
                case "team":
                    canvas.drawLine(6, 17, 12, 7, ink);
                    canvas.drawLine(12, 7, 18, 17, ink);
                    canvas.drawLine(6, 17, 18, 17, ink);
                    ink.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12, 6, 2.7f, ink);
                    canvas.drawCircle(5, 18, 2.7f, ink);
                    canvas.drawCircle(19, 18, 2.7f, ink);
                    ink.setStyle(Paint.Style.STROKE);
                    break;
                case "chat":
                    Path chat = new Path();
                    chat.moveTo(4, 5); chat.lineTo(20, 5); chat.lineTo(20, 16); chat.lineTo(11, 16);
                    chat.lineTo(6, 20); chat.lineTo(6, 16); chat.lineTo(4, 16); chat.close();
                    canvas.drawPath(chat, ink);
                    canvas.drawLine(8, 10, 16, 10, ink);
                    canvas.drawLine(8, 13, 13, 13, ink);
                    break;
                case "shield":
                    Path shield = new Path();
                    shield.moveTo(12, 3);
                    shield.lineTo(20, 6);
                    shield.lineTo(20, 11);
                    shield.cubicTo(20, 16, 17, 19, 12, 22);
                    shield.cubicTo(7, 19, 4, 16, 4, 11);
                    shield.lineTo(4, 6);
                    shield.close();
                    canvas.drawPath(shield, ink);
                    break;
                case "home":
                    Path house = new Path();
                    house.moveTo(3, 11); house.lineTo(12, 4); house.lineTo(21, 11); house.lineTo(19, 11);
                    house.lineTo(19, 20); house.lineTo(5, 20); house.lineTo(5, 11); house.close();
                    canvas.drawPath(house, ink);
                    break;
                case "settings":
                    canvas.drawLine(4, 6, 20, 6, ink);
                    canvas.drawLine(4, 12, 20, 12, ink);
                    canvas.drawLine(4, 18, 20, 18, ink);
                    canvas.drawLine(8, 3, 8, 9, ink);
                    canvas.drawLine(16, 9, 16, 15, ink);
                    canvas.drawLine(10, 15, 10, 21, ink);
                    break;
                default:
                    canvas.drawCircle(12, 12, 8, ink);
                    canvas.drawLine(8, 12, 16, 12, ink);
                    canvas.drawLine(12, 8, 12, 16, ink);
            }
            canvas.restore();
        }
    }

    static final class TraceArt extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Shader gradient;
        private final int green;
        private final int purple;
        TraceArt(Context context) {
            super(context);
            gradient = new LinearGradient(-65, -65, 60, 45, context.getColor(R.color.hub_art_start),
                    context.getColor(R.color.hub_art_end), Shader.TileMode.CLAMP);
            green = context.getColor(R.color.hub_accent);
            purple = context.getColor(R.color.hub_team);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = Math.min(getWidth(), getHeight()) / 126f;
            canvas.save();
            canvas.translate(getWidth() * .48f, getHeight() * .55f);
            canvas.scale(scale, scale);
            canvas.rotate(-22);
            paint.setShader(gradient);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1);
            for (int i = 0; i < 6; i++) {
                float width = 64 - i * 8;
                float height = 52 - i * 5;
                canvas.drawRoundRect(-width, -height, width, height, 16 + i, 16 + i, paint);
            }
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(green);
            canvas.drawCircle(-57, 37, 3, paint);
            paint.setColor(purple);
            canvas.drawCircle(46, -31, 3, paint);
            canvas.restore();
        }
    }
}
