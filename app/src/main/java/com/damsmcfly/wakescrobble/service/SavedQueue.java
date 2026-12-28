// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.Track;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// The player's tracks, kept on disk: the queue is still there after a restart, and for the alarm. Main thread.
final class SavedQueue {
  private static final String LOG_TAG = SavedQueue.class.getSimpleName();
  private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
  // Latest content, maybe still being written
  @Nullable
  private static String content = null;
  final List<Item> items = new ArrayList<>();
  // Current track
  int index = 0;

  @NonNull
  private static AtomicFile getFile(@NonNull Context context) {
    return new AtomicFile(new File(context.getFilesDir(), "queue.json"));
  }

  // Empty if there is none
  @NonNull
  static SavedQueue load(@NonNull Context context) {
    final SavedQueue queue = new SavedQueue();
    final AtomicFile file = getFile(context);
    if ((content == null) && !file.getBaseFile().exists()) {
      return queue;
    }
    try {
      final JSONObject json = new JSONObject((content == null) ? new String(file.readFully(), StandardCharsets.UTF_8) : content);
      final Library library = Library.getInstance(context);
      final Map<String, Release> releases = new HashMap<>();
      final JSONArray jsonReleases = json.getJSONArray("releases");
      for (int i = 0; i < jsonReleases.length(); i++) {
        final Release release = Release.fromJson(jsonReleases.getJSONObject(i));
        // Maybe corrected since
        final Release saved = library.get(release.url);
        releases.put(release.url, (saved == null) ? release : saved);
      }
      final int savedIndex = json.optInt("index");
      final JSONArray jsonItems = json.getJSONArray("items");
      for (int i = 0; i < jsonItems.length(); i++) {
        if (i == savedIndex) {
          queue.index = queue.items.size();
        }
        final JSONObject jsonItem = jsonItems.getJSONObject(i);
        final Release release = releases.get(jsonItem.getString("url"));
        if (release != null) {
          for (final Track track : release.tracks) {
            if (track.id == jsonItem.getLong("track")) {
              queue.items.add(new Item(release, track));
              break;
            }
          }
        }
      }
      if (queue.index >= queue.items.size()) {
        queue.index = 0;
      }
    } catch (Exception exception) {
      Log.e(LOG_TAG, "Queue could not be read", exception);
      queue.items.clear();
      queue.index = 0;
    }
    return queue;
  }

  void save(@NonNull Context context) {
    try {
      final Map<String, Release> releases = new HashMap<>();
      final JSONArray jsonItems = new JSONArray();
      for (final Item item : items) {
        releases.put(item.release.url, item.release);
        jsonItems.put(new JSONObject().put("url", item.release.url).put("track", item.track.id));
      }
      final JSONArray jsonReleases = new JSONArray();
      for (final Release release : releases.values()) {
        jsonReleases.put(release.toJson());
      }
      final String newContent = new JSONObject().put("releases", jsonReleases).put("items", jsonItems).put("index", index).toString();
      content = newContent;
      final AtomicFile file = getFile(context.getApplicationContext());
      WRITER.execute(() -> Library.write(file, newContent));
    } catch (Exception exception) {
      Log.e(LOG_TAG, "Queue could not be saved", exception);
    }
  }

  static final class Item {
    @NonNull
    final Release release;
    @NonNull
    final Track track;

    Item(@NonNull Release release, @NonNull Track track) {
      this.release = release;
      this.track = track;
    }
  }
}
