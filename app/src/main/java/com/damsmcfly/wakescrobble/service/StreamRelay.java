// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.model.ByteRange;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Small web server on the home network: many speakers can't read https addresses, so the phone
// passes the stream on as it comes. Only serves the addresses given to it, under random names.
final class StreamRelay {
  private static final String LOG_TAG = StreamRelay.class.getSimpleName();
  private static final int TIMEOUT_MS = 15_000;
  private static final int BUFFER_SIZE = 16 * 1024;
  private final ServerSocket serverSocket;
  private final ExecutorService executor = Executors.newCachedThreadPool();
  // By path
  private final Map<String, String> urls = new ConcurrentHashMap<>();
  // Addresses Bandcamp refused (expired) or stopped sending
  private final Set<String> failedUrls = ConcurrentHashMap.newKeySet();

  StreamRelay() throws IOException {
    serverSocket = new ServerSocket(0);
    executor.execute(() -> {
      while (!serverSocket.isClosed()) {
        try {
          final Socket socket = serverSocket.accept();
          executor.execute(() -> serve(socket));
        } catch (IOException | RuntimeException exception) {
          Log.d(LOG_TAG, "No more clients");
        }
      }
    });
  }

  int getPort() {
    return serverSocket.getLocalPort();
  }

  // Path to ask for, instead of this address
  @NonNull
  String add(@NonNull String url, @NonNull String extension) {
    for (final Map.Entry<String, String> entry : urls.entrySet()) {
      if (entry.getValue().equals(url)) {
        return entry.getKey();
      }
    }
    final String path = "/" + UUID.randomUUID() + extension;
    urls.put(path, url);
    return path;
  }

  boolean hasFailed(@NonNull String url) {
    return failedUrls.contains(url);
  }

  void close() {
    try {
      serverSocket.close();
    } catch (IOException exception) {
      Log.d(LOG_TAG, "Already closed");
    }
    executor.shutdownNow();
  }

  private void serve(@NonNull Socket client) {
    try (Socket socket = client) {
      socket.setSoTimeout(TIMEOUT_MS);
      final BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
      final String request = reader.readLine();
      final String[] parts = (request == null) ? new String[0] : request.split(" ");
      String range = null;
      String line;
      while (((line = reader.readLine()) != null) && !line.isEmpty()) {
        if (line.toLowerCase(Locale.ROOT).startsWith("range:")) {
          range = line.substring(6).trim();
        }
      }
      final OutputStream output = socket.getOutputStream();
      final String url = (parts.length < 2) ? null : urls.get(parts[1]);
      final boolean isHead = (parts.length > 0) && parts[0].equals("HEAD");
      if ((url == null) || (!isHead && !parts[0].equals("GET"))) {
        writeHeaders(output, "404 Not Found", null);
        return;
      }
      if (url.startsWith("file:")) {
        relayFile(new File(Uri.parse(url).getPath()), url, isHead, range, output);
      } else {
        relay(url, isHead, range, output);
      }
    } catch (IOException exception) {
      // Speakers often hang up and ask again
      Log.d(LOG_TAG, "Client gone: " + exception.getMessage());
    }
  }

  // Track kept on the phone
  private void relayFile(
    @NonNull File file, @NonNull String url, boolean isHead, @Nullable String range, @NonNull OutputStream output) throws IOException {
    final RandomAccessFile input;
    try {
      input = new RandomAccessFile(file, "r");
    } catch (IOException exception) {
      failedUrls.add(url);
      writeHeaders(output, "404 Not Found", null);
      return;
    }
    try (RandomAccessFile content = input) {
      final long size = content.length();
      final long[] part = ByteRange.parse(range, size);
      if (part == null) {
        writeHeaders(output, "416 Error", null);
        return;
      }
      final boolean isPart = (part[0] > 0) || (part[1] < size - 1);
      long left = part[1] - part[0] + 1;
      output.write((
        "HTTP/1.1 " + (isPart ? "206 Partial Content" : "200 OK") + "\r\nContent-Type: audio/mpeg\r\nContent-Length: " + left + "\r\n" +
          (isPart ? "Content-Range: bytes " + part[0] + "-" + part[1] + "/" + size + "\r\n" : "") +
          "Accept-Ranges: bytes\r\ntransferMode.dlna.org: Streaming\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
      if (!isHead) {
        content.seek(part[0]);
        final byte[] buffer = new byte[BUFFER_SIZE];
        int length;
        while ((left > 0) && ((length = content.read(buffer, 0, (int) Math.min(left, buffer.length))) > 0)) {
          output.write(buffer, 0, length);
          left -= length;
        }
      }
      output.flush();
    }
  }

  private void relay(@NonNull String url, boolean isHead, @Nullable String range, @NonNull OutputStream output) throws IOException {
    final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
    try {
      final int code;
      InputStream input = null;
      try {
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setRequestMethod(isHead ? "HEAD" : "GET");
        connection.setRequestProperty("User-Agent", Http.USER_AGENT);
        // As is: sizes and ranges must stay right
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (range != null) {
          connection.setRequestProperty("Range", range);
        }
        code = connection.getResponseCode();
        if ((code < 400) && !isHead) {
          input = connection.getInputStream();
        }
      } catch (IOException exception) {
        failedUrls.add(url);
        writeHeaders(output, "502 Bad Gateway", null);
        return;
      }
      if (code >= 400) {
        // 416: the speaker asked for more than there is
        if (code != 416) {
          failedUrls.add(url);
        }
        writeHeaders(output, code + " Error", null);
        return;
      }
      writeHeaders(output, (code == 206) ? "206 Partial Content" : "200 OK", connection);
      if (input == null) {
        return;
      }
      final byte[] buffer = new byte[BUFFER_SIZE];
      while (true) {
        final int length;
        try {
          length = input.read(buffer);
        } catch (IOException exception) {
          failedUrls.add(url);
          throw exception;
        }
        if (length < 0) {
          break;
        }
        output.write(buffer, 0, length);
      }
      output.flush();
    } finally {
      connection.disconnect();
    }
  }

  private static void writeHeaders(@NonNull OutputStream output, @NonNull String status, @Nullable HttpURLConnection connection) throws IOException {
    final StringBuilder headers = new StringBuilder("HTTP/1.1 ").append(status).append("\r\n");
    if (connection == null) {
      headers.append("Content-Length: 0\r\n");
    } else {
      for (final String name : new String[]{"Content-Type", "Content-Length", "Content-Range"}) {
        final String value = connection.getHeaderField(name);
        if (value != null) {
          headers.append(name).append(": ").append(value).append("\r\n");
        }
      }
      headers.append("Accept-Ranges: bytes\r\ntransferMode.dlna.org: Streaming\r\n");
    }
    headers.append("Connection: close\r\n\r\n");
    output.write(headers.toString().getBytes(StandardCharsets.ISO_8859_1));
    output.flush();
  }
}
