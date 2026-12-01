package io.privatehub.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

abstract class HubActivity extends Activity {
    Appearance appearance;

    @Override protected void attachBaseContext(Context base) {
        appearance = Appearance.read(base);
        super.attachBaseContext(appearance.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        setTheme(Appearance.isDark(this) ? R.style.HubThemeDark : R.style.HubThemeLight);
        super.onCreate(state);
    }

    @Override protected void onResume() {
        super.onResume();
        Appearance saved = Appearance.read(this);
        if (appearance.theme != saved.theme || appearance.language != saved.language) recreate();
    }

    void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }
}
