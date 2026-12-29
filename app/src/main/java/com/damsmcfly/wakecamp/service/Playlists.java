// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakecamp.R;
import com.damsmcfly.wakecamp.model.Playlist;
import com.damsmcfly.wakecamp.model.Release;
import com.damsmcfly.wakecamp.model.Track;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// The user's playlists, kept on disk; there is always at least one. The current one is shown, and gets what is added.
// Any thread; those returned are copies; listeners are called on the main thread.
public final class Playlists {
  private static final String LOG_TAG = Playlists.class.getSimpleName();
  @Nullable
  private static Playlists instance = null;
  @NonNull
  private final Context context;
  @NonNull
  private final AtomicFile file;
  private final List<Playlist> playlists = new ArrayList<>();
  private String currentId = "";
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  private Playlists(@NonNull Context context) {
    this.context = context;
    file = new AtomicFile(new File(context.getFilesDir(), "playlists.json"));
    if (file.getBaseFile().exists()) {
      try {
        final JSONObject json = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
        playlists.addAll(Playlist.fromJson(json));
        currentId = json.optString("current");
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Playlists could not be read", exception);
      }
    } else {
      migrate();
    }
    updateTags();
    Library.getInstance(context).addListener(this::updateTags);
  }

  @NonNull
  public static synchronized Playlists getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new Playlists(context.getApplicationContext());
    }
    return instance;
  }

  @NonNull
  public synchronized List<Playlist> getAll() {
    final List<Playlist> copies = new ArrayList<>();
    for (final Playlist playlist : playlists) {
      copies.add(playlist.copy());
    }
    return copies;
  }

  @Nullable
  public synchronized Playlist get(@NonNull String id) {
    final Playlist playlist = find(id);
    return (playlist == null) ? null : playlist.copy();
  }

  @NonNull
  public synchronized Playlist getCurrent() {
    return findCurrent().copy();
  }

  public synchronized void setCurrent(@NonNull String id) {
    if ((find(id) != null) && !id.equals(currentId)) {
      currentId = id;
      changed();
    }
  }

  // Becomes the current one
  public synchronized void create(@NonNull String name) {
    final Playlist playlist = new Playlist(UUID.randomUUID().toString(), name);
    playlists.add(playlist);
    currentId = playlist.id;
    changed();
  }

  public synchronized void rename(@NonNull String id, @NonNull String name) {
    final Playlist playlist = find(id);
    if (playlist != null) {
      playlist.name = name;
      changed();
    }
  }

  public synchronized void setShuffle(@NonNull String id, boolean isShuffle) {
    final Playlist playlist = find(id);
    if ((playlist != null) && (playlist.isShuffle != isShuffle)) {
      playlist.isShuffle = isShuffle;
      changed();
    }
  }

  // Returns its position, for undo; -1 if there is none
  public synchronized int delete(@NonNull String id) {
    final int index = playlists.indexOf(find(id));
    if (index >= 0) {
      playlists.remove(index);
      if (id.equals(currentId)) {
        currentId = playlists.isEmpty() ? "" : playlists.get(Math.max(0, index - 1)).id;
      }
      changed();
    }
    return index;
  }

  // Undo of delete
  public synchronized void restore(int index, @NonNull Playlist playlist) {
    if (find(playlist.id) == null) {
      playlists.add(Math.min(index, playlists.size()), playlist.copy());
      currentId = playlist.id;
      changed();
    }
  }

  // Tracks that can be played, at the end. False if the playlist is gone.
  public synchronized boolean add(@NonNull String id, @NonNull Release release) {
    final Playlist playlist = find(id);
    if (playlist == null) {
      return false;
    }
    for (final Track track : release.getPlayable()) {
      playlist.items.add(new Playlist.Item(release, track));
    }
    changed();
    return true;
  }

  // One track: undo of removeItem
  public synchronized void restoreItem(@NonNull String id, int index, @NonNull Playlist.Item item) {
    final Playlist playlist = find(id);
    if ((playlist != null) && (playlist.indexOf(item.uid) < 0)) {
      playlist.add(index, item);
      changed();
    }
  }

  public synchronized void removeItem(@NonNull String id, long uid) {
    final Playlist playlist = find(id);
    final int index = (playlist == null) ? -1 : playlist.indexOf(uid);
    if (index >= 0) {
      playlist.remove(index);
      changed();
    }
  }

  public synchronized void moveItem(@NonNull String id, long uid, int to) {
    final Playlist playlist = find(id);
    final int index = (playlist == null) ? -1 : playlist.indexOf(uid);
    if ((index >= 0) && (to < playlist.items.size())) {
      playlist.move(index, to);
      changed();
    }
  }

  // Track to go on with, set by the player. Listeners are not told.
  synchronized void setIndex(@NonNull String id, long uid) {
    final Playlist playlist = find(id);
    final int index = (playlist == null) ? -1 : playlist.indexOf(uid);
    if ((index >= 0) && (index != playlist.index)) {
      playlist.index = index;
      save();
    }
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  @NonNull
  synchronized JSONObject toJson() throws JSONException {
    return Playlist.toJson(playlists).put("current", currentId);
  }

  // From a backup; those already here are kept as they are
  synchronized void addAll(@NonNull List<Playlist> added) {
    for (final Playlist playlist : added) {
      if (find(playlist.id) == null) {
        playlists.add(playlist);
      }
    }
    changed();
  }

  // Releases that were chosen for the alarm before there were playlists; returns the playlist, null without any
  @Nullable
  synchronized String addAlarmReleases(@NonNull List<Release> releases) {
    final Playlist playlist = new Playlist(UUID.randomUUID().toString(), context.getString(R.string.playlist_alarm));
    for (final Release release : releases) {
      for (final Track track : release.isAlarm ? release.tracks : new ArrayList<Track>()) {
        playlist.items.add(new Playlist.Item(release, track));
      }
    }
    if (playlist.items.isEmpty()) {
      return null;
    }
    playlists.add(playlist);
    changed();
    return playlist.id;
  }

  // Up to 0.7: one queue, and releases chosen for the alarm
  private void migrate() {
    final Playlist first = findCurrent();
    final AtomicFile queueFile = new AtomicFile(new File(context.getFilesDir(), "queue.json"));
    if (queueFile.getBaseFile().exists()) {
      try {
        final JSONObject queue = new JSONObject(new String(queueFile.readFully(), StandardCharsets.UTF_8));
        queue.put("id", first.id).put("name", first.name);
        final Playlist former = Playlist.fromJson(new JSONObject()
          .put("releases", queue.getJSONArray("releases"))
          .put("playlists", new JSONArray().put(queue))).get(0);
        first.items.addAll(former.items);
        first.index = former.index;
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Queue could not be read", exception);
      }
    }
    final String alarmId = addAlarmReleases(Library.getInstance(context).getAll());
    new AlarmSettings(context).migrate((alarmId == null) ? first.id : alarmId, first.id);
    changed();
  }

  // Corrected in the library
  private synchronized void updateTags() {
    final Library library = Library.getInstance(context);
    boolean isChanged = false;
    for (final Playlist playlist : playlists) {
      for (int i = 0; i < playlist.items.size(); i++) {
        final Playlist.Item item = playlist.items.get(i);
        final Release saved = library.get(item.release.url);
        if ((saved != null) && (saved != item.release)) {
          final Playlist.Item corrected = item.with(saved);
          isChanged |= (corrected != item);
          playlist.items.set(i, corrected);
        }
      }
    }
    if (isChanged) {
      changed();
    }
  }

  @Nullable
  private Playlist find(@NonNull String id) {
    for (final Playlist playlist : playlists) {
      if (playlist.id.equals(id)) {
        return playlist;
      }
    }
    return null;
  }

  @NonNull
  private Playlist findCurrent() {
    if (playlists.isEmpty()) {
      playlists.add(new Playlist(UUID.randomUUID().toString(), context.getString(R.string.playlist_default)));
    }
    final Playlist current = find(currentId);
    if (current != null) {
      return current;
    }
    currentId = playlists.get(0).id;
    return playlists.get(0);
  }

  private void changed() {
    findCurrent();
    save();
    handler.post(() -> listeners.forEach(Runnable::run));
  }

  private void save() {
    try {
      final String content = toJson().toString();
      writer.execute(() -> Library.write(file, content));
    } catch (Exception exception) {
      Log.e(LOG_TAG, "Playlists could not be saved", exception);
    }
  }
}
