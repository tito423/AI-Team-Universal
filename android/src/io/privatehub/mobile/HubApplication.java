package io.privatehub.mobile;

import android.app.Application;
import android.webkit.WebView;

public final class HubApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Endpoint.load(this);
        String process = getProcessName();
        int separator = process.lastIndexOf(':');
        if (separator >= 0) {
            WebView.setDataDirectorySuffix(process.substring(separator + 1));
        }
    }
}
