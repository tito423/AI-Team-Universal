package io.privatehub.mobile;

import android.content.Context;
import android.net.Uri;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The user's own computer. Its address is typed in Settings; nothing is built in. */
enum Endpoint {
    TEAM(R.string.team_title, R.string.team_description, R.string.open_team, "api/recent", "team", R.color.hub_team, R.color.hub_team_badge);

    private static final Pattern ADDRESS = Pattern.compile("(?:https://)?((?:[a-z0-9-]+\\.)+ts\\.net)(?::(\\d{2,5}))?/?");
    private static volatile String host = "";
    private static volatile int port = 443;
    final int title;
    final int description;
    final int action;
    final String probePath;
    final String icon;
    final int accent;
    final int badge;

    Endpoint(int title, int description, int action, String probePath, String icon, int accent, int badge) {
        this.title = title;
        this.description = description;
        this.action = action;
        this.probePath = probePath;
        this.icon = icon;
        this.accent = accent;
        this.badge = badge;
    }

    static void load(Context context) {
        apply(context.getSharedPreferences("server", Context.MODE_PRIVATE).getString("address", ""));
    }

    static boolean configured() { return !host.isEmpty(); }

    static String address() { return host.isEmpty() ? "" : host + (port == 443 ? "" : ":" + port); }

    /** Accepts a Tailscale HTTPS name only, because the dashboard trusts nothing else. Empty clears it. */
    static boolean save(Context context, String typed) {
        String clean = typed.trim().toLowerCase(Locale.ROOT);
        if (!clean.isEmpty() && !apply(clean)) return false;
        if (clean.isEmpty()) { host = ""; port = 443; }
        context.getSharedPreferences("server", Context.MODE_PRIVATE).edit().putString("address", address()).apply();
        return true;
    }

    private static boolean apply(String value) {
        Matcher match = ADDRESS.matcher(value == null ? "" : value);
        if (!match.matches()) return false;
        int number = match.group(2) == null ? 443 : Integer.parseInt(match.group(2));
        if (number > 65535) return false;
        host = match.group(1);
        port = number;
        return true;
    }

    String url() { return "https://" + address() + "/"; }

    boolean allows(Uri uri) {
        int target = uri.getPort() < 0 ? 443 : uri.getPort();
        return configured() && "https".equalsIgnoreCase(uri.getScheme()) && host.equalsIgnoreCase(uri.getHost())
                && uri.getUserInfo() == null && port == target;
    }
}
