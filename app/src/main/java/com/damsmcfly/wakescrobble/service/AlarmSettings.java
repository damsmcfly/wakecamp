// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.model.Playlist;
import com.damsmcfly.wakescrobble.model.SearchQuery;
import com.damsmcfly.wakescrobble.model.SearchResult;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

// What the alarm plays and when, as set on the alarm page
public final class AlarmSettings {
  // Music: a random release (see getQuery), or a playlist
  public static final int SOURCE_SEARCH = 1;
  public static final int SOURCE_PLAYLIST = 2;
  // Up to 0.7: releases chosen in the library
  private static final int SOURCE_RELEASES = 0;
  // One bit per day, bit index is Calendar.DAY_OF_WEEK - 1. No day: rings once.
  private static final int WEEKDAYS = 0x3E;
  private static final String LOG_TAG = AlarmSettings.class.getSimpleName();
  private static final String KEY_ON = "on";
  private static final String KEY_HOUR = "hour";
  private static final String KEY_MINUTE = "minute";
  private static final String KEY_DAYS = "days";
  private static final String KEY_SNOOZE = "snooze_minutes";
  private static final String KEY_FADE = "fade_seconds";
  private static final String KEY_SOURCE = "source";
  private static final String KEY_PLAYLIST = "playlist";
  private static final String KEY_SHUFFLE = "shuffle";
  private static final String KEY_QUERY = "query";
  private static final String KEY_TAG_QUERY = "tag_query";
  private static final String KEY_RESERVE = "reserve";
  private static final String KEY_LAST_URL = "last_url";
  static final String[] SAVED_KEYS = {
    KEY_HOUR, KEY_MINUTE, KEY_DAYS, KEY_SNOOZE, KEY_FADE, KEY_SOURCE, KEY_PLAYLIST, KEY_SHUFFLE, KEY_QUERY, KEY_RESERVE};
  private final SharedPreferences preferences;

  public AlarmSettings(@NonNull Context context) {
    preferences = getPreferences(context);
  }

  @NonNull
  static SharedPreferences getPreferences(@NonNull Context context) {
    return context.getSharedPreferences("alarm", Context.MODE_PRIVATE);
  }

  // Calendar.DAY_OF_WEEK of the day at this position, in locale order
  public static int getDayOfWeek(int position) {
    return (Calendar.getInstance().getFirstDayOfWeek() - 1 + position) % 7 + 1;
  }

  // Next time the alarm rings
  @NonNull
  public Calendar getNext() {
    final int days = getDays();
    final Calendar calendar = Calendar.getInstance();
    calendar.set(Calendar.HOUR_OF_DAY, getHour());
    calendar.set(Calendar.MINUTE, getMinute());
    calendar.set(Calendar.SECOND, 0);
    calendar.set(Calendar.MILLISECOND, 0);
    if (calendar.getTimeInMillis() <= System.currentTimeMillis()) {
      calendar.add(Calendar.DAY_OF_YEAR, 1);
    }
    for (int i = 0; (days != 0) && (i < 7) && ((days & (1 << (calendar.get(Calendar.DAY_OF_WEEK) - 1))) == 0); i++) {
      calendar.add(Calendar.DAY_OF_YEAR, 1);
    }
    return calendar;
  }

  public boolean isOn() {
    return preferences.getBoolean(KEY_ON, false);
  }

  void setOn(boolean isOn) {
    preferences.edit().putBoolean(KEY_ON, isOn).apply();
  }

  public int getHour() {
    return preferences.getInt(KEY_HOUR, 7);
  }

  public int getMinute() {
    return preferences.getInt(KEY_MINUTE, 30);
  }

  public void setTime(int hour, int minute) {
    preferences.edit().putInt(KEY_HOUR, hour).putInt(KEY_MINUTE, minute).apply();
  }

  public int getDays() {
    return preferences.getInt(KEY_DAYS, WEEKDAYS);
  }

  public void setDays(int days) {
    preferences.edit().putInt(KEY_DAYS, days).apply();
  }

  public int getSnoozeMinutes() {
    return preferences.getInt(KEY_SNOOZE, 10);
  }

  public void setSnoozeMinutes(int minutes) {
    preferences.edit().putInt(KEY_SNOOZE, minutes).apply();
  }

  public int getFadeSeconds() {
    return preferences.getInt(KEY_FADE, 30);
  }

  public void setFadeSeconds(int seconds) {
    preferences.edit().putInt(KEY_FADE, seconds).apply();
  }

  public int getSource() {
    return (preferences.getInt(KEY_SOURCE, SOURCE_PLAYLIST) == SOURCE_SEARCH) ? SOURCE_SEARCH : SOURCE_PLAYLIST;
  }

  public void setSource(int source) {
    preferences.edit().putInt(KEY_SOURCE, source).apply();
  }

  // The current one if it was deleted, or never chosen
  @NonNull
  public Playlist getPlaylist(@NonNull Playlists playlists) {
    final Playlist playlist = playlists.get(preferences.getString(KEY_PLAYLIST, ""));
    return (playlist == null) ? playlists.getCurrent() : playlist;
  }

  // Also becomes the source
  public void setPlaylist(@NonNull String id) {
    preferences.edit().putString(KEY_PLAYLIST, id).putInt(KEY_SOURCE, SOURCE_PLAYLIST).apply();
  }

  // Settings from before there were playlists
  void migrate(@NonNull String releasesId, @NonNull String queueId) {
    if (!preferences.contains(KEY_PLAYLIST)) {
      final boolean isQueue = (preferences.getInt(KEY_SOURCE, SOURCE_RELEASES) == SOURCE_PLAYLIST);
      preferences.edit().putString(KEY_PLAYLIST, isQueue ? queueId : releasesId).apply();
    }
  }

  // Tracks of the playlist: at random, or in order
  public boolean isShuffle() {
    return preferences.getBoolean(KEY_SHUFFLE, false);
  }

  public void setShuffle(boolean isShuffle) {
    preferences.edit().putBoolean(KEY_SHUFFLE, isShuffle).apply();
  }

  // Where random releases come from: a page, tags, or the library if it is empty
  @NonNull
  public SearchQuery getQuery() {
    return SearchQuery.fromJson(preferences.getString(KEY_QUERY, "{}"));
  }

  // Also becomes the source
  public void setQuery(@NonNull SearchQuery query) {
    try {
      preferences.edit().putString(KEY_QUERY, query.toJson()).putInt(KEY_SOURCE, SOURCE_SEARCH).remove(KEY_RESERVE).apply();
    } catch (JSONException exception) {
      Log.e(LOG_TAG, "Search could not be saved", exception);
    }
  }

  // Latest search by tags, proposed for random releases; empty if there is none
  @NonNull
  public SearchQuery getTagQuery() {
    return SearchQuery.fromJson(preferences.getString(KEY_TAG_QUERY, "{}"));
  }

  public void setTagQuery(@NonNull SearchQuery query) {
    try {
      preferences.edit().putString(KEY_TAG_QUERY, query.toJson()).apply();
    } catch (JSONException exception) {
      Log.e(LOG_TAG, "Tags could not be saved", exception);
    }
  }

  // Results kept in case the search fails when the alarm rings
  void setReserve(@NonNull List<SearchResult> results) {
    final JSONArray urls = new JSONArray();
    for (final SearchResult result : results) {
      if (result.isPlayable) {
        urls.put(result.url);
      }
    }
    preferences.edit().putString(KEY_RESERVE, urls.toString()).apply();
  }

  @NonNull
  List<String> getReserve() {
    final List<String> urls = new ArrayList<>();
    try {
      final JSONArray array = new JSONArray(preferences.getString(KEY_RESERVE, "[]"));
      for (int i = 0; i < array.length(); i++) {
        urls.add(array.getString(i));
      }
    } catch (JSONException exception) {
      Log.e(LOG_TAG, "Results could not be read", exception);
    }
    return urls;
  }

  // Release that rang last
  @NonNull
  String getLastUrl() {
    return preferences.getString(KEY_LAST_URL, "");
  }

  void setLastUrl(@NonNull String url) {
    preferences.edit().putString(KEY_LAST_URL, url).apply();
  }
}
