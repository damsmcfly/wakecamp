// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.model.BandPage;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Artist and label pages saved by the user, newest first, kept on disk.
// Any thread; listeners are called on the main one.
public final class SavedPages {
  private static final String LOG_TAG = SavedPages.class.getSimpleName();
  @Nullable
  private static SavedPages instance = null;
  @NonNull
  private final AtomicFile file;
  private final List<BandPage> pages = new ArrayList<>();
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  private SavedPages(@NonNull Context context) {
    file = new AtomicFile(new File(context.getFilesDir(), "pages.json"));
    if (file.getBaseFile().exists()) {
      try {
        final JSONArray array = new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
        for (int i = 0; i < array.length(); i++) {
          pages.add(BandPage.fromJson(array.getJSONObject(i)));
        }
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Pages could not be read", exception);
      }
    }
  }

  @NonNull
  public static synchronized SavedPages getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new SavedPages(context.getApplicationContext());
    }
    return instance;
  }

  @NonNull
  public synchronized List<BandPage> getAll() {
    return new ArrayList<>(pages);
  }

  // A to Z, whatever the case and accents
  @NonNull
  public List<BandPage> getSorted() {
    final List<BandPage> sorted = getAll();
    final Collator collator = Collator.getInstance();
    collator.setStrength(Collator.PRIMARY);
    sorted.sort((a, b) -> collator.compare(a.name, b.name));
    return sorted;
  }

  public synchronized boolean contains(@NonNull String url) {
    return indexOf(url) >= 0;
  }

  // Added at this position, if it is not here yet
  public synchronized void add(int index, @NonNull BandPage page) {
    if (indexOf(page.url) < 0) {
      pages.add(Math.min(index, pages.size()), page);
      changed();
    }
  }

  // The user owns the rights to its music, or not; saved if it wasn't
  public synchronized void setMine(@NonNull BandPage band, boolean isMine, @NonNull List<String> releases) {
    final BandPage page;
    try {
      page = BandPage.fromJson(band.toJson());
    } catch (JSONException exception) {
      throw new IllegalStateException(exception);
    }
    page.isMine = isMine;
    page.releases.clear();
    final int index = indexOf(band.url);
    if (isMine) {
      // Known ones are kept: the page may have been read in part, and files depend on this
      final Set<String> urls = new LinkedHashSet<>(releases);
      if (index >= 0) {
        urls.addAll(pages.get(index).releases);
      }
      page.releases.addAll(urls);
    }
    if (index < 0) {
      pages.add(0, page);
    } else {
      pages.set(index, page);
    }
    changed();
  }

  @Nullable
  public synchronized BandPage get(@NonNull String url) {
    final int index = indexOf(url);
    return (index < 0) ? null : pages.get(index);
  }

  public synchronized boolean isMine(@NonNull String releaseUrl) {
    for (final BandPage page : pages) {
      if (page.isMine(releaseUrl)) {
        return true;
      }
    }
    return false;
  }

  // Returns its position, for undo; -1 if it wasn't here
  public synchronized int remove(@NonNull String url) {
    final int index = indexOf(url);
    if (index >= 0) {
      pages.remove(index);
      changed();
    }
    return index;
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  private int indexOf(@NonNull String url) {
    for (int i = 0; i < pages.size(); i++) {
      if (pages.get(i).url.equals(url)) {
        return i;
      }
    }
    return -1;
  }

  private void changed() {
    final JSONArray array = new JSONArray();
    try {
      for (final BandPage page : pages) {
        array.put(page.toJson());
      }
    } catch (Exception exception) {
      Log.e(LOG_TAG, "Pages could not be saved", exception);
      return;
    }
    final String content = array.toString();
    writer.execute(() -> Library.write(file, content));
    handler.post(() -> listeners.forEach(Runnable::run));
  }
}
