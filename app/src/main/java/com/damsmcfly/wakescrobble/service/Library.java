// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.model.Release;

import org.json.JSONArray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Saved releases with their tags, newest first, kept on disk. Any thread; listeners are called on the main one.
public final class Library {
  // Releases saved by random alarms: older ones are forgotten
  private static final int MAX_AUTO = 100;
  private static final String LOG_TAG = Library.class.getSimpleName();
  @Nullable
  private static Library instance = null;
  @NonNull
  private final AtomicFile file;
  private final List<Release> releases = new ArrayList<>();
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  private Library(@NonNull Context context) {
    file = new AtomicFile(new File(context.getFilesDir(), "library.json"));
    if (file.getBaseFile().exists()) {
      try {
        final JSONArray array = new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
        for (int i = 0; i < array.length(); i++) {
          releases.add(Release.fromJson(array.getJSONObject(i)));
        }
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Library could not be read", exception);
      }
    }
  }

  @NonNull
  public static synchronized Library getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new Library(context.getApplicationContext());
    }
    return instance;
  }

  @NonNull
  public synchronized List<Release> getAll() {
    return new ArrayList<>(releases);
  }

  @NonNull
  public synchronized List<Release> getAlarms() {
    final List<Release> alarms = new ArrayList<>();
    for (final Release release : releases) {
      if (release.isAlarm) {
        alarms.add(release);
      }
    }
    return alarms;
  }

  @Nullable
  public synchronized Release get(@NonNull String url) {
    final int index = indexOf(url);
    return (index < 0) ? null : releases.get(index);
  }

  // Added, or replaced where it is
  public synchronized void put(@NonNull Release release) {
    final int index = indexOf(release.url);
    if (index < 0) {
      releases.add(0, release);
    } else {
      releases.set(index, release);
    }
    int autoCount = 0;
    for (int i = 0; i < releases.size(); i++) {
      if (releases.get(i).isAuto && !releases.get(i).isAlarm && (++autoCount > MAX_AUTO)) {
        releases.remove(i--);
      }
    }
    changed();
  }

  // After those already here; returns how many are new
  synchronized int addAll(@NonNull List<Release> added) {
    int count = 0;
    for (final Release release : added) {
      if (indexOf(release.url) < 0) {
        releases.add(release);
        count++;
      }
    }
    changed();
    return count;
  }

  public synchronized void setAlarm(@NonNull String url, boolean isAlarm) {
    final Release release = get(url);
    if ((release != null) && (release.isAlarm != isAlarm)) {
      final Release copy = release.copy();
      copy.isAlarm = isAlarm;
      // Chosen by the user from now on
      copy.isAuto &= !isAlarm;
      put(copy);
    }
  }

  // Returns its position, for undo; -1 if it wasn't here
  public synchronized int remove(@NonNull String url) {
    final int index = indexOf(url);
    if (index >= 0) {
      releases.remove(index);
      changed();
    }
    return index;
  }

  // Undo of remove
  public synchronized void restore(int index, @NonNull Release release) {
    if (indexOf(release.url) < 0) {
      releases.add(Math.min(index, releases.size()), release);
      changed();
    }
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  private int indexOf(@NonNull String url) {
    for (int i = 0; i < releases.size(); i++) {
      if (releases.get(i).url.equals(url)) {
        return i;
      }
    }
    return -1;
  }

  private void changed() {
    final JSONArray array = new JSONArray();
    try {
      for (final Release release : releases) {
        array.put(release.toJson());
      }
    } catch (Exception exception) {
      Log.e(LOG_TAG, "Library could not be saved", exception);
      return;
    }
    final String content = array.toString();
    writer.execute(() -> write(file, content));
    handler.post(() -> listeners.forEach(Runnable::run));
  }

  static void write(@NonNull AtomicFile file, @NonNull String content) {
    FileOutputStream outputStream = null;
    try {
      outputStream = file.startWrite();
      outputStream.write(content.getBytes(StandardCharsets.UTF_8));
      file.finishWrite(outputStream);
    } catch (IOException exception) {
      Log.e(LOG_TAG, "File could not be written", exception);
      file.failWrite(outputStream);
    }
  }
}
