// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.net.ConnectivityManager;
import android.util.Log;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.SearchQuery;
import com.damsmcfly.wakescrobble.model.SearchResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// Random releases for this alarm, the one to play first at the top; the others are next, or replace it if it fails
public final class AlarmPicker {
  private static final int MAX_RANDOM = 20;
  private static final String LOG_TAG = AlarmPicker.class.getSimpleName();

  private AlarmPicker() {
  }

  // Blocking. The same release comes first again after a snooze.
  @NonNull
  static List<String> pick(@NonNull Context context, boolean isSameRelease) {
    final AlarmSettings settings = new AlarmSettings(context);
    final Set<String> urls = new LinkedHashSet<>();
    if (isSameRelease && !settings.getLastUrl().isEmpty()) {
      urls.add(settings.getLastUrl());
    }
    urls.addAll(getRandom(context, settings));
    return new ArrayList<>(urls);
  }

  // Blocking. Results for an alarm without connection.
  public static void prepare(@NonNull Context context) {
    final AlarmSettings settings = new AlarmSettings(context);
    final SearchQuery query = settings.getQuery();
    if (query.isEmpty()) {
      return;
    }
    try {
      final List<SearchResult> results = Bandcamp.search(query.with(SearchQuery.SORT_RANDOM), "").results;
      // Unless another one was chosen in the meantime
      if (settings.getQuery().isSame(query)) {
        settings.setReserve(results);
      }
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Search failed", exception);
    }
  }

  @NonNull
  private static List<String> getRandom(@NonNull Context context, @NonNull AlarmSettings settings) {
    final List<String> urls = new ArrayList<>();
    final SearchQuery query = settings.getQuery();
    if (query.isEmpty()) {
      for (final Release release : Library.getInstance(context).getAll()) {
        urls.add(release.url);
      }
    } else {
      urls.addAll(search(settings, query));
    }
    Collections.shuffle(urls);
    if (urls.size() > 1) {
      urls.remove(settings.getLastUrl());
    }
    // Without connection, those kept on the phone first
    if (context.getSystemService(ConnectivityManager.class).getActiveNetwork() == null) {
      final Offline offline = Offline.getInstance(context);
      urls.sort(Comparator.comparing(url -> offline.read(url, false) == null));
    }
    return urls.subList(0, Math.min(MAX_RANDOM, urls.size()));
  }

  @NonNull
  private static List<String> search(@NonNull AlarmSettings settings, @NonNull SearchQuery query) {
    final List<String> urls = new ArrayList<>();
    try {
      final List<SearchResult> results = Bandcamp.search(query.with(SearchQuery.SORT_RANDOM), "").results;
      for (final SearchResult result : results) {
        if (result.isPlayable) {
          urls.add(result.url);
        }
      }
      if (!urls.isEmpty()) {
        settings.setReserve(results);
      }
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Search failed, using the last results", exception);
    }
    if (urls.isEmpty()) {
      urls.addAll(settings.getReserve());
    }
    return urls;
  }
}
