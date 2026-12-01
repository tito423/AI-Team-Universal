package io.privatehub.mobile;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static io.privatehub.mobile.Style.dp;

public final class ComposeActivity extends TeamScreen {
    private static final int PICK = 1;
    private static final int CAMERA = 2;
    private static final int RECORD = 3;
    private static final int MAX_FILES = 24;
    private static final long MIB = 1024 * 1024;
    private static final String[] KINDS = {"do", "delegate", "ask", "review", "debate", "visual", "check"};
    private java.util.List<Agents.Agent> agents = java.util.Collections.emptyList();
    private Spinner second;
    private static final String[] LEVELS = {"auto", "easy", "medium", "hard", "extreme"};
    private final ArrayList<Uri> attachments = new ArrayList<>();
    private final ArrayList<String> serverImages = new ArrayList<>();
    private final android.util.ArrayMap<Uri, String> uploadIds = new android.util.ArrayMap<>();
    private Spinner kind;
    private Spinner agent;
    private Spinner exclude;
    private Spinner level;
    private Spinner first;
    private Spinner rounds;
    private Spinner judge;
    private EditText prompt;
    private EditText workspace;
    private EditText commit;
    private CheckBox writeFiles;
    private LinearLayout options;
    private LinearLayout attachmentPanel;
    private LinearLayout attached;
    private LinearLayout composer;
    private LinearLayout fileOptions;
    private LinearLayout imageOptions;
    private TextView serverShot;
    private TextView submit;
    private Uri camera;
    private boolean sending;
    private boolean listening;
    private SpeechRecognizer speech;
    private TextView voice;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        agents = Agents.ready(this);
        layout(tr("مهمة جديدة", "New task"), null);
        shell.setFocusableInTouchMode(true);
        shell.requestFocus();

        LinearLayout form = card(body);
        kind = field(form, tr("نوع المهمة", "Task type"),
                new String[]{tr("تلقائي (منسّق وفريق)", "Auto (coordinator and team)"), tr("تفويض ومراجعة", "Delegate and review"),
                        tr("اسأل وكيل", "Ask an agent"), tr("مراجعة الكود", "Code review"), tr("نقاش", "Debate"),
                        tr("فحص بصري", "Visual check"), tr("اختبار الوكلاء", "Check agents")}, 0);
        options = Style.vertical(this);
        form.addView(options);
        workspace = edit(form, tr("مجلد العمل (اختياري)", "Workspace folder (optional)"), "project", false, true);

        composer = card(body);
        prompt = edit(composer, tr("نص المهمة", "Prompt"), tr("اكتب المطلوب…", "Describe the task…"), true, false);
        voice = button(tr("إملاء صوتي", "Voice dictation"), false, this::dictate);
        composer.addView(voice);

        attachmentPanel = card(body);
        attachmentPanel.addView(text(tr("المرفقات", "Attachments"), 16, R.color.hub_text, true));
        Style.space(attachmentPanel, 6);
        imageOptions = Style.row(this);
        attachmentPanel.addView(imageOptions);
        equal(imageOptions, button(tr("كاميرا", "Camera"), false, this::takePhoto));
        equal(imageOptions, button(tr("صور", "Photos"), false, () -> pick("image/*")));
        fileOptions = Style.row(this);
        Style.space(attachmentPanel, 6);
        attachmentPanel.addView(fileOptions);
        equal(fileOptions, button(tr("ملفات", "Files"), false, () -> pick("*/*")));
        serverShot = button(tr("لقطة من جهاز الخادم", "Capture from server device"), false, this::capture);
        attachmentPanel.addView(serverShot);
        attached = Style.vertical(this);
        attachmentPanel.addView(attached);

        submit = button(tr("شغّل المهمة", "Start task"), true, this::submit);
        body.addView(submit);
        if (state == null) {
            readShare(getIntent());
            renderOptions(null);
        } else {
            prompt.setText(state.getString("prompt", ""));
            workspace.setText(state.getString("workspace", ""));
            kind.setSelection(state.getInt("kind"));
            ArrayList<Uri> savedUris = state.getParcelableArrayList("uris");
            if (savedUris != null) attachments.addAll(savedUris);
            ArrayList<String> savedImages = state.getStringArrayList("serverImages");
            if (savedImages != null) serverImages.addAll(savedImages);
            camera = state.getParcelable("camera");
            renderOptions(state);
        }
        kind.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            private int previous = kind.getSelectedItemPosition();
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position != previous) {
                    previous = position;
                    renderOptions(null);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        shell.requestFocus();
    }

    private void readShare(Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null) prompt.setText(text.toString());
        if (Intent.ACTION_SEND.equals(action)) {
            add(intent.getParcelableExtra(Intent.EXTRA_STREAM));
        } else {
            ArrayList<Uri> files = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (files != null) for (Uri uri : files) add(uri);
        }
        ClipData clip = intent.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) add(clip.getItemAt(i).getUri());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("prompt", prompt.getText().toString());
        state.putString("workspace", workspace.getText().toString());
        state.putInt("kind", kind.getSelectedItemPosition());
        state.putParcelableArrayList("uris", new ArrayList<>(attachments));
        state.putStringArrayList("serverImages", new ArrayList<>(serverImages));
        state.putParcelable("camera", camera);
        state.putInt("agent", position(agent, 0));
        state.putInt("exclude", position(exclude, 0));
        state.putInt("level", position(level, 0));
        state.putInt("first", position(first, 0));
        state.putInt("rounds", position(rounds, 1));
        state.putInt("judge", position(judge, 0));
        state.putString("commit", commit == null ? "" : commit.getText().toString());
        state.putBoolean("write", writeFiles != null && writeFiles.isChecked());
    }

    private void renderOptions(Bundle saved) {
        Bundle state = saved == null ? new Bundle() : saved;
        options.removeAllViews();
        agent = exclude = level = first = second = rounds = judge = null;
        String auto = tr("تلقائي", "Automatic");
        commit = null;
        writeFiles = null;
        String type = type();
        composer.setVisibility(hasPrompt(type) ? View.VISIBLE : View.GONE);
        if (type.equals("ask") || type.equals("review") || type.equals("delegate")) {
            agent = field(options, tr("الوكيل", "Agent"), Agents.names(agents, auto), state.getInt("agent"));
        }
        if (type.equals("do")) {
            level = field(options, tr("الصعوبة", "Difficulty"),
                    new String[]{tr("تلقائي", "Auto"), tr("سهلة", "Easy"), tr("متوسطة", "Medium"),
                            tr("صعبة", "Hard"), tr("معقدة جدًا", "Extreme")}, state.getInt("level"));
            exclude = field(options, tr("استبعاد وكيل", "Leave out an agent"),
                    Agents.names(agents, tr("لا أحد", "Nobody")), state.getInt("exclude"));
        }
        if (type.equals("ask") || type.equals("do") || type.equals("delegate")) {
            writeFiles = new CheckBox(this);
            writeFiles.setText(tr("السماح بتعديل الملفات", "Allow file changes"));
            writeFiles.setChecked(state.getBoolean("write"));
            writeFiles.setMinHeight(dp(this, 48));
            options.addView(writeFiles);
        }
        if (type.equals("review")) {
            commit = edit(options, tr("التعديل (اختياري)", "Commit (optional)"),
                    tr("سيبه فاضي لمراجعة التعديلات الحالية", "Leave blank to review current changes"), false, true);
            commit.setText(state.getString("commit", ""));
        }
        if (type.equals("debate")) {
            first = field(options, tr("يبدأ النقاش", "Starts the debate"), Agents.names(agents, auto), state.getInt("first"));
            second = field(options, tr("الناقد", "Critic"), Agents.names(agents, auto), 0);
            rounds = field(options, tr("الجولات", "Rounds"), new String[]{"2", "3", "4"}, state.getInt("rounds", 1));
            judge = field(options, tr("الحَكَم", "Judge"), Agents.names(agents, tr("بدون حَكَم", "No judge")), state.getInt("judge"));
        }
        boolean attachmentsAllowed = hasPrompt(type);
        attachmentPanel.setVisibility(attachmentsAllowed ? View.VISIBLE : View.GONE);
        fileOptions.setVisibility(type.equals("visual") ? View.GONE : View.VISIBLE);
        imageOptions.setVisibility(type.equals("debate") ? View.GONE : View.VISIBLE);
        serverShot.setVisibility(type.equals("visual") || type.equals("do") ? View.VISIBLE : View.GONE);
        showAttachments();
    }

    private Spinner field(LinearLayout layout, String label, String[] values, int selected) {
        layout.addView(text(label, 13, R.color.hub_muted, true));
        Spinner field = select(label, values, selected);
        layout.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }

    private EditText edit(LinearLayout layout, String label, String hint, boolean multi, boolean left) {
        layout.addView(text(label, 13, R.color.hub_muted, true));
        EditText field = new EditText(this);
        field.setContentDescription(label);
        field.setTextSize(16);
        field.setTextColor(getColor(R.color.hub_text));
        field.setHintTextColor(getColor(R.color.hub_muted));
        field.setBackground(Style.rounded(this, getColor(R.color.hub_bg), 12, getColor(R.color.hub_border)));
        field.setPadding(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        field.setHint(hint);
        field.setSingleLine(!multi);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES : 0));
        field.setTextDirection(left ? View.TEXT_DIRECTION_LTR : View.TEXT_DIRECTION_FIRST_STRONG);
        field.setGravity(Gravity.TOP | (left ? Gravity.LEFT : Gravity.START));
        field.setMinHeight(dp(this, multi ? 114 : 48));
        layout.addView(field, new LinearLayout.LayoutParams(-1, -2));
        Style.space(layout, 8);
        return field;
    }

    private int position(Spinner field, int fallback) { return field == null ? fallback : field.getSelectedItemPosition(); }
    private String type() { return KINDS[kind.getSelectedItemPosition()]; }
    private static boolean hasPrompt(String type) {
        return type.equals("ask") || type.equals("do") || type.equals("visual") || type.equals("debate");
    }

    private void pick(String mime) {
        if (sending) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(picker, PICK);
        } catch (android.content.ActivityNotFoundException missing) {
            status(tr("اختيار الملفات مش متاح على الجهاز.", "No file picker is available."), true);
        }
    }

    private void takePhoto() {
        if (sending) return;
        try {
            camera = CameraPhotoProvider.create(this);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, camera)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("photo", camera));
            startActivityForResult(intent, CAMERA);
        } catch (Exception failure) {
            clearPendingCamera();
            status(tr("الكاميرا مش متاحة على الجهاز.", "Camera unavailable on this device."), true);
        }
    }

    private void clearPendingCamera() {
        if (camera != null) {
            revokeUriPermission(camera, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            CameraPhotoProvider.resolve(this, camera).delete();
            camera = null;
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == CAMERA) {
            if (camera != null && result == RESULT_OK && CameraPhotoProvider.resolve(this, camera).length() > 0 && add(camera)) {
                revokeUriPermission(camera, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                camera = null;
            } else clearPendingCamera();
            showAttachments();
        } else if (request == PICK && result == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip == null) add(data.getData());
            else for (int i = 0; i < clip.getItemCount(); i++) add(clip.getItemAt(i).getUri());
            showAttachments();
        }
    }

    private boolean add(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || attachments.contains(uri)) return false;
        if ("io.privatehub.mobile.camera".equals(uri.getAuthority())) {
            try {
                if (!CameraPhotoProvider.resolve(this, uri).isFile()) return false;
            } catch (IllegalArgumentException invalidCameraUri) {
                return false;
            }
        }
        if (attachments.size() >= MAX_FILES) {
            status(tr("الحد الأقصى ٢٤ مرفق.", "Attach up to 24 files."), true);
            return false;
        }
        attachments.add(uri);
        return true;
    }

    private void capture() {
        if (sending || !serverShot.isEnabled()) return;
        serverShot.setEnabled(false);
        status(tr("باخد لقطة…", "Capturing…"), false);
        request(() -> post("api/screenshot", new JSONObject()), response -> {
            serverShot.setEnabled(true);
            if (response.has("path")) serverImages.add(response.optString("path"));
            showAttachments();
            status("", false);
        }, error -> {
            serverShot.setEnabled(true);
            status(failure(error), true);
        });
    }

    private void showAttachments() {
        attached.removeAllViews();
        for (Uri uri : attachments) {
            attachmentRow(name(uri), () -> {
                attachments.remove(uri);
                uploadIds.remove(uri);
                if ("io.privatehub.mobile.camera".equals(uri.getAuthority())) CameraPhotoProvider.resolve(this, uri).delete();
                showAttachments();
            });
        }
        for (String path : serverImages) {
            attachmentRow(new File(path).getName(), () -> {
                serverImages.remove(path);
                showAttachments();
            });
        }
    }

    private void attachmentRow(String label, Runnable remove) {
        LinearLayout row = Style.row(this);
        attached.addView(row);
        row.addView(text(label, 14, R.color.hub_text, false), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(button(tr("شيل", "Remove"), false, () -> { if (!sending) remove.run(); }));
    }

    private String name(Uri uri) {
        String name = "";
        try (Cursor row = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst() && !row.isNull(0)) name = row.getString(0);
        } catch (RuntimeException ignored) { }
        if (name.isEmpty()) name = "attachment";
        String mime = attachmentType(uri);
        if (mime.startsWith("image/") && !name.toLowerCase(java.util.Locale.ROOT)
                .matches(".*\\.(png|jpe?g|gif|webp|bmp|avif|heic|heif|tiff|svg|ico)$")) {
            String extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (extension != null) name += "." + extension;
        }
        return name;
    }

    private boolean image(Uri uri) {
        return attachmentType(uri).startsWith("image/");
    }

    private String attachmentType(Uri uri) {
        try {
            String mime = getContentResolver().getType(uri);
            return mime == null ? "" : mime;
        } catch (RuntimeException inaccessible) {
            return "";
        }
    }

    private void submit() {
        if (sending || !serverShot.isEnabled()) return;
        String type = type();
        String message = prompt.getText().toString().trim();
        if (hasPrompt(type) && !type.equals("visual") && message.isEmpty()) {
            prompt.setError(tr("اكتب المهمة الأول", "Enter a prompt"));
            prompt.requestFocus();
            return;
        }
        if (!hasPrompt(type) && (!attachments.isEmpty() || !serverImages.isEmpty())) {
            status(tr("شيل المرفقات قبل تشغيل نوع المهمة ده.", "Remove attachments before running this task type."), true);
            // Keep the attachment controls visible so changing task type does not hide the way to remove files.
            attachmentPanel.setVisibility(View.VISIBLE);
            return;
        }
        try {
            if (type.equals("visual") && serverImages.isEmpty() && attachments.isEmpty()) {
                status(tr("ضيف صورة واحدة على الأقل.", "Add at least one image."), true);
                return;
            }
            if ((type.equals("visual") && attachments.stream().anyMatch(uri -> !image(uri)))
                    || (type.equals("debate") && (!serverImages.isEmpty() || attachments.stream().anyMatch(this::image)))) {
                status(type.equals("visual") ? tr("الفحص البصري بيقبل صور بس.", "Visual checks take images only.")
                        : tr("النقاش بيقبل ملفات نصية ومستندات بس.", "Debate accepts document attachments only."), true);
                return;
            }
            JSONObject payload = new JSONObject().put("kind", type).put("prompt", message)
                    .put("workspace", workspace.getText().toString().trim()).put("images", new JSONArray(serverImages));
            if (agent != null) put(payload, "agent", agent);
            if (level != null) {
                payload.put("level", LEVELS[position(level, 0)]);
                put(payload, "notby", exclude);
            }
            if (writeFiles != null) payload.put("write", writeFiles.isChecked());
            if (commit != null) payload.put("commit", commit.getText().toString().trim());
            if (first != null) {
                put(payload, "first", first);
                put(payload, "second", second);
                put(payload, "judge", judge);
                payload.put("rounds", 2 + position(rounds, 1));
            }
            send(payload, new ArrayList<>(attachments));
        } catch (Exception error) {
            status(tr("تعذّر قراءة بيانات المهمة.", "Could not read task details."), true);
        }
    }

    private void put(JSONObject payload, String key, Spinner choice) throws org.json.JSONException {
        int index = position(choice, 0) - 1;
        if (index >= 0 && index < agents.size()) payload.put(key, agents.get(index).id);
    }

    private void send(JSONObject payload, List<Uri> files) {
        sending = true;
        submit.setEnabled(false);
        kind.setEnabled(false);
        status(tr("ببعت المهمة…", "Sending task…"), false);
        request(() -> {
            JSONArray tokens = new JSONArray();
            long total = 0;
            for (Uri uri : files) {
                File copy = File.createTempFile("upload-", ".tmp", getCacheDir());
                try {
                    String name = name(uri);
                    total += stage(uri, copy, 100 * MIB - total);
                    String token = uploadIds.get(uri);
                    if (token == null) {
                        token = HubRequest.checked(HubRequest.upload(copy, name)).getString("id");
                        uploadIds.put(uri, token);
                    }
                    tokens.put(token);
                } finally {
                    copy.delete();
                }
            }
            return post("api/run", payload.put("uploads", tokens)).getString("id");
        }, id -> {
            sending = false;
            for (Uri uri : attachments) {
                if ("io.privatehub.mobile.camera".equals(uri.getAuthority())) CameraPhotoProvider.resolve(this, uri).delete();
            }
            Intent job = new Intent(this, TeamActivity.class).putExtra(TeamActivity.JOB, id)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(job);
            finish();
        }, error -> {
            sending = false;
            submit.setEnabled(true);
            kind.setEnabled(true);
            status(failure(error), true);
        });
    }

    private long stage(Uri uri, File copy, long left) throws Exception {
        long size = 0;
        try (InputStream input = getContentResolver().openInputStream(uri); FileOutputStream output = new FileOutputStream(copy)) {
            if (input == null) throw new IllegalArgumentException(tr("الملف مش متاح.", "Attachment unavailable."));
            byte[] buffer = new byte[64 * 1024];
            for (int count; (count = input.read(buffer)) != -1;) {
                size += count;
                if (size > 50 * MIB || size > left) {
                    throw new IllegalArgumentException(tr("الحد ٥٠ ميجابايت للملف و١٠٠ للمهمة.",
                            "Files are limited to 50 MB each and 100 MB per task."));
                }
                output.write(buffer, 0, count);
            }
        }
        return size;
    }

    private void dictate() {
        if (sending || listening) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status(tr("الإملاء الصوتي مش متاح على الجهاز.", "Voice recognition is unavailable on this device."), true);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD);
            return;
        }
        SpeechRecognizer recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speech = recognizer;
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle partialResults) { }
            @Override public void onEvent(int eventType, Bundle params) { }

            @Override public void onError(int code) {
                if (speech != recognizer) return;
                endSpeech();
                status(tr("تعذّر الإملاء. جرّب تاني.", "Dictation failed. Try again."), true);
            }

            @Override public void onResults(Bundle result) {
                if (speech != recognizer) return;
                endSpeech();
                ArrayList<String> phrases = result.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (phrases != null && !phrases.isEmpty()) {
                    int at = Math.max(prompt.getSelectionStart(), 0);
                    int end = Math.max(prompt.getSelectionEnd(), at);
                    String insert = (at > 0 && !Character.isWhitespace(prompt.getText().charAt(at - 1)) ? " " : "") + phrases.get(0);
                    prompt.getText().replace(at, end, insert);
                    prompt.setSelection(at + insert.length());
                }
                status("", false);
            }
        });
        listening = true;
        voice.setEnabled(false);
        status(tr("اتكلم دلوقتي…", "Speak now…"), false);
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tr("ar-EG", "en"))
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            recognizer.startListening(intent);
        } catch (RuntimeException failure) {
            endSpeech();
            status(tr("الإملاء الصوتي مش متاح على الجهاز.", "Voice recognition is unavailable on this device."), true);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != RECORD) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) dictate();
        else status(tr("فعّل إذن الميكروفون لاستخدام الإملاء.", "Allow microphone access to use dictation."), true);
    }

    private void endSpeech() {
        SpeechRecognizer recognizer = speech;
        speech = null;
        if (recognizer != null) recognizer.destroy();
        listening = false;
        voice.setEnabled(true);
    }

    @Override protected void onStop() {
        super.onStop();
        if (listening) {
            endSpeech();
            status("", false);
        }
    }

    @Override public void onBackPressed() {
        if (sending) {
            Toast.makeText(this, tr("استنى لحد ما الإرسال يخلص.", "Wait for the task to finish sending."), Toast.LENGTH_SHORT).show();
        } else if (prompt.length() > 0 || !attachments.isEmpty() || !serverImages.isEmpty()) {
            new AlertDialog.Builder(this).setMessage(tr("تخرج من غير إرسال المهمة؟", "Leave without sending this task?"))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(tr("خروج", "Leave"), (dialog, which) -> finish()).show();
        } else {
            super.onBackPressed();
        }
    }
}

