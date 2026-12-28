// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.net.Uri;
import android.util.LruCache;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

// Last.fm listeners and plays of a track, looked up once
public final class TrackStats {
  // Last.fm: "Track not found"
  private static final int NOT_FOUND = 6;
  private static final LruCache<String, TrackStats> CACHE = new LruCache<>(200);
  // -1 if Last.fm doesn't know the track
  public final long listeners;
  public final long plays;

  private TrackStats(long listeners, long plays) {
    this.listeners = listeners;
    this.plays = plays;
  }

  public boolean isKnown() {
    return (listeners >= 0) && (plays >= 0);
  }

  @Nullable
  public static TrackStats getCached(@NonNull String artist, @NonNull String title) {
    return CACHE.get(getKey(artist, title));
  }

  // Blocking: call it off the main thread
  @NonNull
  public static TrackStats load(@NonNull String apiKey, @NonNull String artist, @NonNull String title) throws IOException, JSONException {
    final TrackStats cached = getCached(artist, title);
    if (cached != null) {
      return cached;
    }
    String answer;
    try {
      answer = Http.get(Uri.parse(Scrobbler.LAST_FM_URL).buildUpon()
        .appendQueryParameter("method", "track.getInfo")
        .appendQueryParameter("api_key", apiKey)
        .appendQueryParameter("artist", artist)
        .appendQueryParameter("track", title)
        .appendQueryParameter("autocorrect", "1")
        .appendQueryParameter("format", "json")
        .build().toString(), null);
    } catch (Http.HttpException exception) {
      answer = exception.body;
    }
    final JSONObject json = new JSONObject(answer);
    final JSONObject track = json.optJSONObject("track");
    if ((track == null) && (json.optInt("error") != NOT_FOUND)) {
      // Wrong key, Last.fm down...: may work next time
      throw new IOException(json.optString("message"));
    }
    final TrackStats stats = (track == null) ? new TrackStats(-1, -1) :
      new TrackStats(track.optLong("listeners", -1), track.optLong("playcount", -1));
    CACHE.put(getKey(artist, title), stats);
    return stats;
  }

  @NonNull
  private static String getKey(@NonNull String artist, @NonNull String title) {
    return artist.toLowerCase() + "\n" + title.toLowerCase();
  }
}
