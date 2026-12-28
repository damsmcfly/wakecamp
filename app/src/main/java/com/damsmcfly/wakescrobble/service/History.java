// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.model.Listen;

import org.json.JSONArray;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Tracks listened to, newest first, kept on disk. Any thread; listeners are called on the main one.
public final class History {
  private static final int MAX_LISTENS = 500;
  private static final String LOG_TAG = History.class.getSimpleName();
  @Nullable
  private static History instance = null;
  @NonNull
  private final AtomicFile file;
  private final List<Listen> listens = new ArrayList<>();
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  private History(@NonNull Context context) {
    file = new AtomicFile(new File(context.getFilesDir(), "history.json"));
    if (file.getBaseFile().exists()) {
      try {
        final JSONArray array = new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
        for (int i = 0; i < array.length(); i++) {
          listens.add(Listen.fromJson(array.getJSONObject(i)));
        }
      } catch (Exception exception) {
        Log.e(LOG_TAG, "History could not be read", exception);
      }
    }
  }

  @NonNull
  public static synchronized History getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new History(context.getApplicationContext());
    }
    return instance;
  }

  @NonNull
  public synchronized List<Listen> getAll() {
    return new ArrayList<>(listens);
  }

  synchronized void add(@NonNull Listen listen) {
    listens.add(0, listen);
    while (listens.size() > MAX_LISTENS) {
      listens.remove(listens.size() - 1);
    }
    changed();
  }

  // The listen sent may be a copy, read from the waiting list
  // A listen it holds was corrected
  synchronized void update() {
    changed();
  }

  synchronized void setScrobbled(@NonNull Listen sent, @NonNull String service) {
    for (final Listen listen : listens) {
      if ((listen.startedAt == sent.startedAt) && listen.title.equals(sent.title) && !listen.scrobbledTo.contains(service)) {
        listen.scrobbledTo.add(service);
        changed();
        return;
      }
    }
  }

  public synchronized void clear() {
    listens.clear();
    changed();
  }

  public synchronized void remove(@NonNull Listen listen) {
    if (listens.remove(listen)) {
      changed();
    }
  }

  // Undo of clear or remove, newest first again
  public synchronized void restore(@NonNull List<Listen> removed) {
    listens.addAll(removed);
    listens.sort((a, b) -> Long.compare(b.startedAt, a.startedAt));
    changed();
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  private void changed() {
    final JSONArray array = new JSONArray();
    try {
      for (final Listen listen : listens) {
        array.put(listen.toJson());
      }
    } catch (Exception exception) {
      Log.e(LOG_TAG, "History could not be saved", exception);
      return;
    }
    final String content = array.toString();
    writer.execute(() -> Library.write(file, content));
    handler.post(() -> listeners.forEach(Runnable::run));
  }
}
