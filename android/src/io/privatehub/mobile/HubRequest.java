package io.privatehub.mobile;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

final class HubRequest {
    static final class Response {
        final int code;
        final JSONObject data;

        Response(int code, JSONObject data) {
            this.code = code;
            this.data = data;
        }
    }

    static Response get(Endpoint endpoint, String path, boolean json) throws IOException, JSONException {
        HttpsURLConnection connection = connect(endpoint, path, 8_000);
        try {
            return read(connection, json);
        } finally {
            connection.disconnect();
        }
    }

    static Response post(String path, JSONObject payload, int timeout) throws IOException, JSONException {
        HttpsURLConnection connection = connect(Endpoint.TEAM, path, timeout);
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        try {
            preparePost(connection, "application/json", body.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(body); }
            return read(connection, true);
        } finally {
            connection.disconnect();
        }
    }

    static Response upload(File file, String name) throws IOException, JSONException {
        HttpsURLConnection connection = connect(Endpoint.TEAM, "api/upload", 60_000);
        try {
            connection.setRequestProperty("X-Upload-Name", Uri.encode(name));
            preparePost(connection, "application/octet-stream", file.length());
            try (InputStream input = new FileInputStream(file); OutputStream output = connection.getOutputStream()) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
            }
            return read(connection, true);
        } finally {
            connection.disconnect();
        }
    }

    static Bitmap shot(String name) throws IOException {
        HttpsURLConnection connection = connect(Endpoint.TEAM, "api/shot?name=" + Uri.encode(name), 12_000);
        try {
            int code = connection.getResponseCode();
            if (code != 200) throw new HttpFailure(code, "");
            byte[] bytes;
            try (InputStream input = connection.getInputStream()) { bytes = readBytes(input, 16 * 1024 * 1024); }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 3000) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            if (bitmap == null) throw new IOException("Invalid image");
            return bitmap;
        } finally {
            connection.disconnect();
        }
    }

    static final class HttpFailure extends IOException {
        final int code;
        HttpFailure(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    static JSONObject checked(Response response) throws HttpFailure {
        String error = response.data.optString("error");
        if (response.code < 200 || response.code >= 300 || !error.isEmpty()) {
            throw new HttpFailure(response.code, error);
        }
        return response.data;
    }

    private static HttpsURLConnection connect(Endpoint endpoint, String path, int timeout) throws IOException {
        Uri uri = Uri.parse(endpoint.url() + path);
        if (!endpoint.allows(uri)) throw new IOException("Invalid endpoint");
        HttpsURLConnection connection = (HttpsURLConnection) new URL(uri.toString()).openConnection();
        connection.setConnectTimeout(4_000);
        connection.setReadTimeout(timeout);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private static void preparePost(HttpsURLConnection connection, String mime, long size) throws IOException {
        connection.setRequestMethod("POST");
        String origin = Endpoint.TEAM.url();
        connection.setRequestProperty("Origin", origin.substring(0, origin.length() - 1));
        connection.setRequestProperty("Content-Type", mime);
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(size);
    }

    private static Response read(HttpsURLConnection connection, boolean json) throws IOException, JSONException {
        int code = connection.getResponseCode();
        String mime = connection.getContentType();
        if (!json || mime == null || !mime.startsWith("application/json")) return new Response(code, new JSONObject());
        try (InputStream input = code < 400 ? connection.getInputStream() : connection.getErrorStream()) {
            if (input == null) return new Response(code, new JSONObject());
            byte[] bytes = readBytes(input, 8 * 1024 * 1024);
            return new Response(code, new JSONObject(new String(bytes, StandardCharsets.UTF_8)));
        }
    }

    private static byte[] readBytes(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (bytes.size() + count > limit) throw new IOException("Response exceeds limit");
            bytes.write(buffer, 0, count);
        }
        return bytes.toByteArray();
    }
}

