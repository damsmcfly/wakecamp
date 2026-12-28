// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

// Blocking requests: call them off the main thread
public final class Http {
  // The app says who it is
  public static final String USER_AGENT =
    "wakescrobble/" + BuildConfig.VERSION_NAME + " (Android; +https://github.com/damsmcfly/wakescrobble)";
  private static final int TIMEOUT_MS = 10_000;

  private Http() {
  }

  @NonNull
  public static byte[] getBytes(@NonNull String url, @Nullable String authorization) throws IOException {
    return request(url, null, null, authorization);
  }

  @NonNull
  public static String get(@NonNull String url, @Nullable String authorization) throws IOException {
    return new String(getBytes(url, authorization), StandardCharsets.UTF_8);
  }

  @NonNull
  public static String postJson(@NonNull String url, @NonNull String json, @Nullable String authorization) throws IOException {
    return new String(request(url, json, "application/json", authorization), StandardCharsets.UTF_8);
  }

  @NonNull
  public static String postForm(@NonNull String url, @NonNull Map<String, String> params) throws IOException {
    final StringBuilder body = new StringBuilder();
    for (final Map.Entry<String, String> entry : params.entrySet()) {
      body.append((body.length() == 0) ? "" : "&")
        .append(URLEncoder.encode(entry.getKey(), "UTF-8"))
        .append('=')
        .append(URLEncoder.encode(entry.getValue(), "UTF-8"));
    }
    return new String(request(url, body.toString(), "application/x-www-form-urlencoded", null), StandardCharsets.UTF_8);
  }

  @NonNull
  private static byte[] request(
    @NonNull String url, @Nullable String body, @Nullable String contentType, @Nullable String authorization) throws IOException {
    final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
    try {
      connection.setConnectTimeout(TIMEOUT_MS);
      connection.setReadTimeout(TIMEOUT_MS);
      connection.setRequestProperty("User-Agent", USER_AGENT);
      if (authorization != null) {
        connection.setRequestProperty("Authorization", authorization);
      }
      if (body != null) {
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", contentType);
        try (OutputStream outputStream = connection.getOutputStream()) {
          outputStream.write(body.getBytes(StandardCharsets.UTF_8));
        }
      }
      final int code = connection.getResponseCode();
      if (code >= 400) {
        throw new HttpException(code, new String(read(connection.getErrorStream()), StandardCharsets.UTF_8));
      }
      return read(connection.getInputStream());
    } finally {
      connection.disconnect();
    }
  }

  @NonNull
  private static byte[] read(@Nullable InputStream stream) throws IOException {
    final ByteArrayOutputStream result = new ByteArrayOutputStream();
    if (stream != null) {
      try (InputStream inputStream = stream) {
        final byte[] buffer = new byte[16 * 1024];
        int length;
        while ((length = inputStream.read(buffer)) >= 0) {
          result.write(buffer, 0, length);
        }
      }
    }
    return result.toByteArray();
  }

  public static final class HttpException extends IOException {
    public final int code;
    @NonNull
    public final String body;

    HttpException(int code, @NonNull String body) {
      super("HTTP " + code);
      this.code = code;
      this.body = body;
    }
  }
}
