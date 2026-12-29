// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.model.OfflinePath;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.Track;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

// Library releases kept on the phone, only from the pages the user owns the rights to (see SavedPages).
// Read one by one, off mobile data, while the app runs; goes on by itself when it can.
public final class Offline {
  private static final String LOG_TAG = Offline.class.getSimpleName();
  private static final int TIMEOUT_MS = 15_000;
  private static final long PAUSE_MS = 1000;
  private static final int MAX_FAILURES = 3;
  // Time to undo a deletion
  private static final long DELETE_DELAY_MS = 10_000;
  // Bandcamp's streams are at 128 kbit/s
  private static final int BYTES_PER_SECOND = 16_000;
  @Nullable
  private static Offline instance = null;
  @NonNull
  private final Context context;
  @NonNull
  private final AtomicFile indexFile;
  // Files, by "address of the release#track"
  private final Map<String, String> paths = new ConcurrentHashMap<>();
  // Not streamed by Bandcamp: not asked again before the app restarts
  private final Set<String> skipped = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean isPending = new AtomicBoolean();
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  // Main thread
  private Set<String> kept;

  private Offline(@NonNull Context context) {
    this.context = context;
    indexFile = new AtomicFile(new File(context.getFilesDir(), "offline.json"));
    if (indexFile.getBaseFile().exists()) {
      try {
        final JSONObject json = new JSONObject(new String(indexFile.readFully(), StandardCharsets.UTF_8));
        for (final Iterator<String> keys = json.keys(); keys.hasNext(); ) {
          final String key = keys.next();
          paths.put(key, json.getString(key));
        }
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Files could not be listed", exception);
      }
    }
    kept = getKept();
    Library.getInstance(context).addListener(this::onChange);
    SavedPages.getInstance(context).addListener(this::onChange);
    // Wi-Fi is back
    context.getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
      private boolean isFree = false;

      @Override
      public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities capabilities) {
        final boolean wasFree = isFree;
        isFree = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        if (isFree && !wasFree) {
          sync();
        }
      }

      @Override
      public void onLost(@NonNull Network network) {
        isFree = false;
      }
    });
    sync();
  }

  @NonNull
  public static synchronized Offline getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new Offline(context.getApplicationContext());
    }
    return instance;
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  public boolean isKept(@NonNull Release release) {
    return SavedPages.getInstance(context).isMine(release.url);
  }

  // Tracks of the release that are here
  public int count(@NonNull Release release) {
    int count = 0;
    for (final Track track : release.tracks) {
      count += paths.containsKey(getKey(release, track)) ? 1 : 0;
    }
    return count;
  }

  // Address of the file, null without any
  @Nullable
  String getUri(@NonNull Release release, @NonNull Track track) {
    final String path = paths.get(getKey(release, track));
    return (path == null) ? null : Uri.fromFile(new File(path)).toString();
  }

  // Saved release with the files as streams; null if there is none, or not all if they are needed
  @Nullable
  public Release read(@NonNull String url, boolean isWhole) {
    final Release saved = Library.getInstance(context).get(url);
    if (saved == null) {
      return null;
    }
    final Release release = saved.copy();
    addFiles(release);
    final int count = release.getPlayable().size();
    return ((count == 0) || (isWhole && (count < release.tracks.size()))) ? null : release;
  }

  // Files rather than streams
  public void addFiles(@NonNull Release release) {
    for (final Track track : release.tracks) {
      final String uri = getUri(release, track);
      if ((uri != null) && isHere(release, track)) {
        track.streamUrl = uri;
      }
    }
  }

  @NonNull
  private static String getKey(@NonNull Release release, @NonNull Track track) {
    return release.url + "#" + track.id;
  }

  // The user may have deleted the file
  private boolean isHere(@NonNull Release release, @NonNull Track track) {
    final String path = paths.get(getKey(release, track));
    return (path != null) && new File(path).canRead();
  }

  @NonNull
  private Set<String> getKept() {
    final Set<String> urls = new HashSet<>();
    for (final Release release : Library.getInstance(context).getAll()) {
      if (isKept(release)) {
        urls.add(release.url);
      }
    }
    return urls;
  }

  private void onChange() {
    final Set<String> removed = kept;
    kept = getKept();
    removed.removeAll(kept);
    if (!removed.isEmpty()) {
      handler.postDelayed(() -> executor.execute(() -> delete(removed)), DELETE_DELAY_MS);
    }
    sync();
  }

  private void sync() {
    // Once is enough, whatever the number of changes
    if (isPending.compareAndSet(false, true)) {
      executor.execute(() -> {
        isPending.set(false);
        int failures = 0;
        for (final Release release : Library.getInstance(context).getAll()) {
          if (failures < MAX_FAILURES) {
            try {
              if (isKept(release)) {
                keep(release);
              }
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
              return;
            } catch (Exception exception) {
              // Tried again at the next change, connection or start
              Log.w(LOG_TAG, "Release could not be kept: " + release.url, exception);
              failures++;
            }
          }
        }
      });
    }
  }

  // From here: executor thread

  private void keep(@NonNull Release release) throws IOException, JSONException, InterruptedException {
    Release fresh = null;
    for (final Track track : release.tracks) {
      final String key = getKey(release, track);
      if (skipped.contains(key) || isHere(release, track)) {
        continue;
      }
      // Listed, but deleted by the user
      paths.remove(key);
      final Release current = Library.getInstance(context).get(release.url);
      // Changed in the meantime, or on mobile data
      if ((current == null) || !isKept(current) || context.getSystemService(ConnectivityManager.class).isActiveNetworkMetered()) {
        return;
      }
      final String relativePath = OfflinePath.of(release, track);
      File file = findFormer(relativePath, track);
      if (file == null) {
        fresh = (fresh == null) ? Bandcamp.getRelease(release.url) : fresh;
        final Track freshTrack = fresh.getTrack(track.id);
        if ((freshTrack == null) || freshTrack.streamUrl.isEmpty()) {
          skipped.add(key);
          continue;
        }
        file = load(freshTrack.streamUrl, relativePath);
        Thread.sleep(PAUSE_MS);
      }
      paths.put(key, file.getPath());
      changed();
    }
  }

  // Seen by the user and other players, except on older Android versions
  @NonNull
  private File getRoot() {
    return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ?
      new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "wakescrobble") : getPrivateRoot();
  }

  @NonNull
  private File getPrivateRoot() {
    final File directory = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
    return (directory == null) ? new File(context.getFilesDir(), "music") : directory;
  }

  // From before the app was installed again
  @Nullable
  private File findFormer(@NonNull String relativePath, @NonNull Track track) {
    final File file = new File(getRoot(), relativePath);
    return (file.canRead() && !paths.containsValue(file.getPath()) && (track.duration > 0) &&
      (file.length() > 0.9 * track.duration * BYTES_PER_SECOND)) ? file : null;
  }

  // Under its name only once complete
  @NonNull
  private File load(@NonNull String url, @NonNull String relativePath) throws IOException {
    final File temporaryFile = new File(context.getCacheDir(), "track.mp3");
    final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
    try {
      connection.setConnectTimeout(TIMEOUT_MS);
      connection.setReadTimeout(TIMEOUT_MS);
      connection.setRequestProperty("User-Agent", Http.USER_AGENT);
      connection.setRequestProperty("Accept-Encoding", "identity");
      if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
        throw new IOException("HTTP " + connection.getResponseCode());
      }
      final long length = connection.getContentLengthLong();
      try (InputStream input = connection.getInputStream()) {
        copy(input, temporaryFile);
      }
      if ((temporaryFile.length() == 0) || ((length >= 0) && (temporaryFile.length() != length))) {
        throw new IOException("Not complete");
      }
      try {
        return store(temporaryFile, getRoot(), relativePath);
      } catch (IOException exception) {
        Log.w(LOG_TAG, "Music folder refused", exception);
        return store(temporaryFile, getPrivateRoot(), relativePath);
      }
    } finally {
      connection.disconnect();
      temporaryFile.delete();
    }
  }

  @NonNull
  private File store(@NonNull File temporaryFile, @NonNull File root, @NonNull String relativePath) throws IOException {
    // Two tracks may have the same name, or a file from another installation can't be replaced
    for (int i = 1; ; i++) {
      final File file = new File(root, (i == 1) ? relativePath : relativePath.replaceFirst("\\.mp3$", " (" + i + ").mp3"));
      if (paths.containsValue(file.getPath())) {
        continue;
      }
      final File directory = file.getParentFile();
      if (!directory.isDirectory() && !directory.mkdirs()) {
        throw new IOException("No folder " + directory);
      }
      try (InputStream input = new FileInputStream(temporaryFile)) {
        copy(input, file);
        return file;
      } catch (IOException exception) {
        file.delete();
        if (i >= 3) {
          throw exception;
        }
      }
    }
  }

  private static void copy(@NonNull InputStream input, @NonNull File file) throws IOException {
    try (OutputStream output = new FileOutputStream(file)) {
      final byte[] buffer = new byte[64 * 1024];
      int length;
      while ((length = input.read(buffer)) >= 0) {
        output.write(buffer, 0, length);
      }
    }
  }

  private void delete(@NonNull Set<String> urls) {
    // Undone
    urls.removeAll(getKept());
    boolean isChanged = false;
    for (final Map.Entry<String, String> entry : paths.entrySet()) {
      if (urls.contains(entry.getKey().replaceFirst("#[^#]*$", ""))) {
        final File file = new File(entry.getValue());
        if (!file.delete() && file.exists()) {
          Log.w(LOG_TAG, "File not deleted: " + file);
        }
        // Only if they are empty: release, then artist
        if (file.getParentFile().delete()) {
          file.getParentFile().getParentFile().delete();
        }
        paths.remove(entry.getKey());
        isChanged = true;
      }
    }
    if (isChanged) {
      changed();
    }
  }

  private void changed() {
    Library.write(indexFile, new JSONObject(paths).toString());
    handler.post(() -> listeners.forEach(Runnable::run));
  }
}
