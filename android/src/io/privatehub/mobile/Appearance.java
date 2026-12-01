package io.privatehub.mobile;

import android.content.Context;
import android.content.res.Configuration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

final class Appearance {
    enum Theme { SYSTEM, LIGHT, DARK }
    enum Language {
        ARABIC("ar"), ENGLISH("en");

        final String tag;
        Language(String tag) { this.tag = tag; }
    }

    final Theme theme;
    final Language language;

    Appearance(Theme theme, Language language) {
        this.theme = theme;
        this.language = language;
    }

    static Appearance read(Context context) {
        File file = new File(context.getFilesDir(), "appearance");
        try {
            String[] stored = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split(",");
            if (stored.length == 2) {
                return new Appearance(Theme.valueOf(stored[0]), Language.valueOf(stored[1]));
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // First launch or unreadable settings.
        }
        return new Appearance(Theme.DARK, Language.ARABIC);
    }

    void save(Context context) throws IOException {
        // The two isolated WebView processes read the same complete settings file.
        File directory = context.getFilesDir();
        File temporary = File.createTempFile("appearance-", ".tmp", directory);
        try {
            Files.write(temporary.toPath(), (theme.name() + "," + language.name()).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), new File(directory, "appearance").toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    Context wrap(Context context) {
        Configuration override = new Configuration();
        override.setLocale(Locale.forLanguageTag(language.tag));
        if (theme != Theme.SYSTEM) {
            int systemMode = context.getResources().getConfiguration().uiMode;
            int night = theme == Theme.DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
            override.uiMode = (systemMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
        }
        return context.createConfigurationContext(override);
    }

    static boolean isDark(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }
}
