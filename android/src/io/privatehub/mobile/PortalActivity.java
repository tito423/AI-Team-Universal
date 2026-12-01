package io.privatehub.mobile;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import javax.net.ssl.HttpsURLConnection;

import static io.privatehub.mobile.Style.dp;

public abstract class PortalActivity extends HubActivity {
    static final String EXTRA_REQUEST = "request";
    private static final int DOCUMENT_PICKER = 101;
    private static final int CAMERA_PICKER = 102;
    private Endpoint endpoint;
    private WebView browser;
    private LinearLayout problem;
    private TextView problemTitle;
    private TextView problemDetails;
    private TextView stateText;
    private ProgressBar progress;
    private boolean pageFailed;
    private SharedPreferences preferences;
    private ValueCallback<Uri[]> pendingFiles;
    private Uri cameraPhoto;

    protected abstract Endpoint panel();

    public static final class Team extends PortalActivity {
        @Override protected Endpoint panel() { return Endpoint.TEAM; }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        endpoint = panel();
        preferences = getSharedPreferences("panel_" + endpoint.name(), MODE_PRIVATE);
        LinearLayout frame = Style.vertical(this);
        setContentView(frame);
        addToolbar(frame);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        frame.addView(progress, new LinearLayout.LayoutParams(-1, dp(this, 3)));

        FrameLayout content = new FrameLayout(this);
        frame.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        browser = new WebView(this);
        browser.setBackgroundColor(getColor(R.color.hub_bg));
        browser.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        browser.setContentDescription(getString(endpoint.title));
        content.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        addProblemCard(content);
        View navigation = endpoint == Endpoint.TEAM ? null : Style.navigation(this, endpoint);
        if (navigation != null) frame.addView(navigation);
        Style.edgeToEdge(this, frame, navigation);

        configureWebView();
        if (saved == null || browser.restoreState(saved) == null) loadHome();
    }

    private void addToolbar(LinearLayout frame) {
        LinearLayout top = Style.row(this);
        top.setPadding(dp(this, 8), dp(this, 3), dp(this, 8), dp(this, 3));
        top.setBackgroundColor(getColor(R.color.hub_bar));
        TextView back = Style.backButton(this, v -> navigateBack());
        top.addView(back, new LinearLayout.LayoutParams(dp(this, 49), dp(this, 49)));

        LinearLayout label = Style.vertical(this);
        label.addView(Style.text(this, getString(endpoint.title), 19, getColor(R.color.hub_text), true));
        stateText = Style.text(this, getString(R.string.connecting), 12, getColor(R.color.hub_muted), false);
        label.addView(stateText);
        LinearLayout.LayoutParams title = new LinearLayout.LayoutParams(0, -2, 1);
        title.setMarginStart(dp(this, 10));
        top.addView(label, title);

        TextView reload = Style.button(this, "↻", getColor(R.color.hub_surface), getColor(R.color.hub_text), v -> reloadPanel());
        reload.setTextSize(23);
        reload.setContentDescription(getString(R.string.reload_page));
        top.addView(reload, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        TextView menu = Style.button(this, "⋮", getColor(R.color.hub_surface), getColor(R.color.hub_text), this::showActions);
        menu.setTextSize(23);
        menu.setContentDescription(getString(R.string.panel_actions));
        LinearLayout.LayoutParams menuSize = new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48));
        menuSize.setMarginStart(dp(this, 6));
        top.addView(menu, menuSize);
        frame.addView(top);
    }

    private void addProblemCard(FrameLayout content) {
        problem = Style.vertical(this);
        problem.setPadding(dp(this, 20), dp(this, 20), dp(this, 20), dp(this, 17));
        problem.setBackground(Style.rounded(this, getColor(R.color.hub_surface), 22, getColor(R.color.hub_border)));
        Style.Glyph icon = new Style.Glyph(this, endpoint == Endpoint.TEAM ? "team" : "chat", getColor(endpoint.accent));
        problem.addView(icon, new LinearLayout.LayoutParams(dp(this, 39), dp(this, 39)));
        Style.space(problem, 9);
        problemTitle = Style.text(this, getString(R.string.connection_unavailable), 25, getColor(R.color.hub_text), true);
        problem.addView(problemTitle);
        problemDetails = Style.text(this, "", 15, getColor(R.color.hub_muted), false);
        problemDetails.setLineSpacing(dp(this, 3), 1);
        problem.addView(problemDetails);
        Style.space(problem, 13);
        LinearLayout actions = Style.row(this);
        TextView retry = Style.button(this, getString(R.string.retry), getColor(endpoint.accent),
                getColor(R.color.hub_btn_text), v -> loadHome());
        actions.addView(retry, new LinearLayout.LayoutParams(0, -2, 1));
        TextView external = Style.button(this, getString(R.string.open_browser), getColor(R.color.hub_secondary),
                getColor(R.color.hub_text), v -> openExternal(Uri.parse(endpoint.url())));
        LinearLayout.LayoutParams other = new LinearLayout.LayoutParams(0, -2, 1);
        other.setMarginStart(dp(this, 8));
        actions.addView(external, other);
        problem.addView(actions);
        FrameLayout.LayoutParams location = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        location.setMarginStart(dp(this, 18));
        location.setMarginEnd(dp(this, 18));
        content.addView(problem, location);
        problem.setVisibility(View.GONE);
    }

    private void configureWebView() {
        WebSettings settings = browser.getSettings();
        if (Build.VERSION.SDK_INT >= 33) settings.setAlgorithmicDarkeningAllowed(Appearance.isDark(this));
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSafeBrowsingEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setGeolocationEnabled(false);
        settings.setTextZoom(preferences.getInt("zoom", 100));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, false);
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri destination = request.getUrl();
                if (endpoint.allows(destination)) return false;
                if (request.isForMainFrame() && request.hasGesture() && "https".equalsIgnoreCase(destination.getScheme())) {
                    new AlertDialog.Builder(PortalActivity.this).setTitle(R.string.confirm_browser)
                            .setMessage(destination.getHost()).setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.open, (dialog, which) -> openExternal(destination)).show();
                }
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (endpoint.allows(request.getUrl())) return null;
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", Collections.emptyMap(),
                        new ByteArrayInputStream(new byte[0]));
            }

            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                if (endpoint.allows(Uri.parse(url))) {
                    pageFailed = false;
                    problem.setVisibility(View.GONE);
                    progress.setVisibility(View.VISIBLE);
                    stateText.setText(R.string.loading);
                }
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (!pageFailed && endpoint.allows(Uri.parse(url))) {
                    progress.setVisibility(View.INVISIBLE);
                    stateText.setText(R.string.private_connection);
                }
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    showError(getString(R.string.panel_unavailable), getString(R.string.panel_unavailable_details));
                }
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (!request.isForMainFrame()) return;
                int code = response.getStatusCode();
                if (code == 401 || code == 403) {
                    showError(getString(R.string.access_denied), getString(R.string.access_denied_details));
                } else {
                    showError(getString(R.string.panel_http_error, code), getString(R.string.panel_http_error_details));
                }
            }

            @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                if (endpoint.allows(Uri.parse(error.getUrl()))) {
                    showError(getString(R.string.certificate_rejected), getString(R.string.certificate_rejected_details));
                }
            }
        });
        browser.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int value) {
                progress.setProgress(value);
                if (value == 100 || pageFailed) progress.setVisibility(View.INVISIBLE);
            }

            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (view.getUrl() == null || !endpoint.allows(Uri.parse(view.getUrl()))) {
                    callback.onReceiveValue(null);
                    return true;
                }
                finishSelection(null);
                pendingFiles = callback;
                ArrayList<String> types = new ArrayList<>();
                for (String type : params.getAcceptTypes()) {
                    if (type != null && type.matches("[a-zA-Z0-9.+*-]+/[a-zA-Z0-9.+*-]+")) types.add(type);
                }
                boolean multiple = params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                boolean imageOnly = !types.isEmpty() && types.stream().allMatch(type -> type.startsWith("image/"));
                if (params.isCaptureEnabled() && imageOnly) openCamera();
                else if (imageOnly || (!types.isEmpty() && !types.contains("*/*"))) {
                    openDocuments(types, multiple);
                } else {
                    String[] choices = {getString(R.string.choose_photo), getString(R.string.take_photo), getString(R.string.choose_file)};
                    new AlertDialog.Builder(PortalActivity.this).setTitle(R.string.choose_attachment)
                            .setItems(choices, (dialog, index) -> {
                                if (index == 1) openCamera();
                                else openDocuments(index == 0 ? Collections.singletonList("image/*") : Collections.emptyList(), multiple);
                            })
                            .setNegativeButton(R.string.cancel, (dialog, which) -> finishSelection(null))
                            .setOnCancelListener(dialog -> finishSelection(null)).show();
                }
                return true;
            }
        });
        browser.setDownloadListener(this::download);
    }

    private void openDocuments(java.util.List<String> types, boolean multiple) {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(types.size() == 1 ? types.get(0) : "*/*");
        if (types.size() > 1) picker.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
        try {
            startActivityForResult(picker, DOCUMENT_PICKER);
        } catch (android.content.ActivityNotFoundException failure) {
            finishSelection(null);
            toast(R.string.picker_unavailable);
        }
    }

    private void openCamera() {
        try {
            cameraPhoto = CameraPhotoProvider.create(this);
            Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraPhoto);
            camera.setClipData(ClipData.newRawUri("Photo", cameraPhoto));
            camera.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(camera, CAMERA_PICKER);
        } catch (IOException | android.content.ActivityNotFoundException | SecurityException failure) {
            returnCameraPhoto(false);
            toast(R.string.camera_unavailable);
        }
    }

    private void finishSelection(Uri[] files) {
        ValueCallback<Uri[]> callback = pendingFiles;
        pendingFiles = null;
        if (callback != null) callback.onReceiveValue(files);
    }

    private void returnCameraPhoto(boolean captured) {
        Uri photo = cameraPhoto;
        cameraPhoto = null;
        if (photo == null) {
            finishSelection(null);
            return;
        }
        revokeUriPermission(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        java.io.File file = CameraPhotoProvider.resolve(this, photo);
        if (captured && file.length() > 0 && pendingFiles != null) finishSelection(new Uri[]{photo});
        else {
            file.delete();
            finishSelection(null);
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == CAMERA_PICKER) {
            returnCameraPhoto(result == RESULT_OK);
            return;
        }
        if (code != DOCUMENT_PICKER || pendingFiles == null) return;
        ArrayList<Uri> files = new ArrayList<>();
        if (result == RESULT_OK && data != null) {
            Uri single = data.getData();
            if (single != null && "content".equals(single.getScheme())) files.add(single);
            ClipData multiple = data.getClipData();
            if (multiple != null) {
                for (int i = 0; i < multiple.getItemCount(); i++) {
                    Uri item = multiple.getItemAt(i).getUri();
                    if (item != null && "content".equals(item.getScheme()) && !files.contains(item)) files.add(item);
                }
            }
        }
        finishSelection(files.isEmpty() ? null : files.toArray(new Uri[0]));
    }

    private void download(String address, String agent, String disposition, String type, long size) {
        Uri uri = Uri.parse(address);
        if (!endpoint.allows(uri) || Build.VERSION.SDK_INT < 29) {
            toast(R.string.download_in_browser);
            return;
        }
        String name = URLUtil.guessFileName(address, disposition, type).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "download";
        final String filename = name;
        toast(R.string.download_started);
        new Thread(() -> saveDownload(address, filename, type, agent), "portal-download").start();
    }

    private void saveDownload(String address, String name, String type, String agent) {
        Uri destination = null;
        HttpsURLConnection connection = null;
        boolean complete = false;
        try {
            URL next = new URL(address);
            for (int redirect = 0; redirect <= 4; redirect++) {
                if (!endpoint.allows(Uri.parse(next.toString()))) throw new IOException("Cross-origin download");
                connection = (HttpsURLConnection) next.openConnection();
                connection.setConnectTimeout(10_000);
                connection.setReadTimeout(45_000);
                connection.setInstanceFollowRedirects(false);
                String cookie = CookieManager.getInstance().getCookie(next.toString());
                if (cookie != null) connection.setRequestProperty("Cookie", cookie);
                if (agent != null) connection.setRequestProperty("User-Agent", agent);
                int code = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                if (code >= 300 && code < 400 && location != null && redirect < 4) {
                    next = new URL(next, location);
                    connection.disconnect();
                    connection = null;
                    continue;
                }
                if (code < 200 || code >= 300) throw new IOException("Download failed: " + code);
                break;
            }
            ContentValues metadata = new ContentValues();
            metadata.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            metadata.put(MediaStore.MediaColumns.MIME_TYPE, type == null || type.isEmpty() ? "application/octet-stream" : type);
            metadata.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Ai team");
            metadata.put(MediaStore.MediaColumns.IS_PENDING, 1);
            destination = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, metadata);
            if (destination == null || connection == null) throw new IOException("Missing download destination");
            try (InputStream input = connection.getInputStream(); OutputStream output = getContentResolver().openOutputStream(destination)) {
                if (output == null) throw new IOException("Cannot open download destination");
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            ContentValues published = new ContentValues();
            published.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(destination, published, null, null);
            complete = true;
            runOnUiThread(() -> toast(R.string.download_saved));
        } catch (IOException | RuntimeException failure) {
            runOnUiThread(() -> toast(R.string.download_failed));
        } finally {
            if (connection != null) connection.disconnect();
            if (!complete && destination != null) getContentResolver().delete(destination, null, null);
        }
    }

    private void showActions(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.open_browser);
        menu.getMenu().add(0, 2, 0, R.string.copy_panel_link);
        menu.getMenu().add(0, 3, 0, R.string.page_start);
        menu.getMenu().add(0, 4, 0, R.string.text_size);
        menu.getMenu().add(0, 5, 0, R.string.settings);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: openExternal(currentUri()); return true;
                case 2:
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(getString(endpoint.title), endpoint.url()));
                    toast(R.string.link_copied);
                    return true;
                case 3: loadHome(); return true;
                case 4: chooseTextSize(); return true;
                case 5: openSettings(); return true;
                default: return false;
            }
        });
        menu.show();
    }

    private void chooseTextSize() {
        int[] sizes = {90, 100, 115, 130};
        String[] words = {getString(R.string.size_small), getString(R.string.size_normal),
                getString(R.string.size_large), getString(R.string.size_largest)};
        int current = browser.getSettings().getTextZoom();
        int index = 1;
        for (int i = 0; i < sizes.length; i++) if (sizes[i] == current) index = i;
        new AlertDialog.Builder(this).setTitle(R.string.text_size).setSingleChoiceItems(words, index, (dialog, selected) -> {
            browser.getSettings().setTextZoom(sizes[selected]);
            preferences.edit().putInt("zoom", sizes[selected]).apply();
            dialog.dismiss();
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private Uri currentUri() {
        String address = browser.getUrl();
        Uri current = address == null ? Uri.EMPTY : Uri.parse(address);
        return endpoint.allows(current) ? current : Uri.parse(endpoint.url());
    }

    private void openExternal(Uri destination) {
        if (!"https".equalsIgnoreCase(destination.getScheme()) || destination.getHost() == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, destination).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (android.content.ActivityNotFoundException failure) {
            toast(R.string.browser_unavailable);
        }
    }

    private void showError(String title, String details) {
        pageFailed = true;
        progress.setVisibility(View.INVISIBLE);
        stateText.setText(R.string.connection_unavailable);
        problemTitle.setText(title);
        problemDetails.setText(details);
        problem.setVisibility(View.VISIBLE);
    }

    private void loadHome() {
        String request = getIntent().getStringExtra(EXTRA_REQUEST);
        if (endpoint == Endpoint.TEAM && request != null) {
            Uri.Builder address = Uri.parse(endpoint.url()).buildUpon().appendQueryParameter("view", "requests");
            if (request.matches("[a-f0-9]{8}")) address.appendQueryParameter("job", request);
            browser.loadUrl(address.build().toString());
        } else browser.loadUrl(endpoint.url());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.hasExtra(EXTRA_REQUEST)) loadHome();
    }

    private void reloadPanel() {
        if (pageFailed || browser.getUrl() == null) loadHome();
        else browser.reload();
    }

    private void navigateBack() {
        if (!pageFailed && browser.canGoBack()) browser.goBack();
        else finish();
    }

    private void toast(int label) { Toast.makeText(this, label, Toast.LENGTH_SHORT).show(); }

    @Override public void onBackPressed() { navigateBack(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        browser.saveState(state);
        super.onSaveInstanceState(state);
    }
    @Override protected void onResume() { super.onResume(); if (browser != null) browser.onResume(); }
    @Override protected void onPause() { if (browser != null) browser.onPause(); super.onPause(); }
    @Override protected void onStop() { CookieManager.getInstance().flush(); super.onStop(); }
    @Override protected void onDestroy() {
        returnCameraPhoto(false);
        if (browser != null) {
            ((FrameLayout) browser.getParent()).removeView(browser);
            browser.destroy();
        }
        super.onDestroy();
    }
}
