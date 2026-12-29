// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.service;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.damsmcfly.wakecamp.model.BandPage;
import com.damsmcfly.wakecamp.model.Playlist;
import com.damsmcfly.wakecamp.model.Release;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// The user's releases with their tags, pages, playlists, alarm and settings, in one JSON file.
// Logins (Last.fm session and API keys, ListenBrainz token) are never saved.
public final class Backup {
  private static final String FORMAT = "wakecamp-backup";
  // Former name of the app
  private static final String FORMER_FORMAT = "wakescrobble-backup";
  private static final int VERSION = 1;
  private static final String[] ACCOUNTS = {
    Scrobbler.KEY_LASTFM_ON, Scrobbler.KEY_LASTFM_USER, Scrobbler.KEY_LISTENBRAINZ_ON, Scrobbler.KEY_LISTENBRAINZ_URL};
  private static final String[] SETTINGS = {Settings.KEY_THEME, Settings.KEY_SLEEP_MINUTES, Settings.KEY_UPDATE_CHECK, Settings.KEY_LAUNCH_PAGE};

  private Backup() {
  }

  @NonNull
  public static String save(@NonNull Context context) throws JSONException {
    final JSONArray releases = new JSONArray();
    for (final Release release : Library.getInstance(context).getAll()) {
      releases.put(release.toJson());
    }
    final JSONArray pages = new JSONArray();
    for (final BandPage page : SavedPages.getInstance(context).getAll()) {
      pages.put(page.toJson());
    }
    return new JSONObject()
      .put("format", FORMAT)
      .put("version", VERSION)
      .put("releases", releases)
      .put("pages", pages)
      .put("playlists", Playlists.getInstance(context).toJson())
      .put("alarm", read(AlarmSettings.getPreferences(context), AlarmSettings.SAVED_KEYS))
      .put("accounts", read(Scrobbler.getPreferences(context), ACCOUNTS))
      .put("settings", read(Settings.get(context), SETTINGS))
      .toString(2);
  }

  // Returns the number of releases added; those already here are kept as they are.
  // The alarm is left off, for the user to switch on.
  public static int restore(@NonNull Context context, @NonNull String content) throws JSONException {
    final JSONObject backup = new JSONObject(content);
    if (!FORMAT.equals(backup.optString("format")) && !FORMER_FORMAT.equals(backup.optString("format"))) {
      throw new JSONException("Not a backup");
    }
    // Everything is read before anything is changed
    final JSONArray array = backup.getJSONArray("releases");
    final List<Release> releases = new ArrayList<>();
    for (int i = 0; i < array.length(); i++) {
      final Release release = Release.fromJson(array.getJSONObject(i));
      if (release.url.startsWith("https://") && !release.title.isEmpty()) {
        releases.add(release);
      }
    }
    // Missing from the backups of older versions
    final JSONArray pages = backup.optJSONArray("pages");
    for (int i = 0; (pages != null) && (i < pages.length()); i++) {
      final BandPage page = BandPage.fromJson(pages.getJSONObject(i));
      if (page.url.startsWith("https://") && !page.name.isEmpty()) {
        SavedPages.getInstance(context).add(Integer.MAX_VALUE, page);
      }
    }
    final JSONObject jsonPlaylists = backup.optJSONObject("playlists");
    final List<Playlist> playlists = (jsonPlaylists == null) ? null : Playlist.fromJson(jsonPlaylists);
    AlarmScheduler.turnOff(context);
    write(AlarmSettings.getPreferences(context), AlarmSettings.SAVED_KEYS, backup.optJSONObject("alarm"));
    write(Scrobbler.getPreferences(context), ACCOUNTS, backup.optJSONObject("accounts"));
    write(Settings.get(context), SETTINGS, backup.optJSONObject("settings"));
    if (playlists != null) {
      Playlists.getInstance(context).addAll(playlists);
    } else {
      final String alarmId = Playlists.getInstance(context).addAlarmReleases(releases);
      final AlarmSettings settings = new AlarmSettings(context);
      if ((alarmId != null) && (settings.getSource() != AlarmSettings.SOURCE_SEARCH)) {
        settings.setPlaylist(alarmId);
      }
    }
    return Library.getInstance(context).addAll(releases);
  }

  @NonNull
  private static JSONObject read(@NonNull SharedPreferences preferences, @NonNull String[] keys) throws JSONException {
    final Map<String, ?> all = preferences.getAll();
    final JSONObject json = new JSONObject();
    for (final String key : keys) {
      if (all.get(key) != null) {
        json.put(key, all.get(key));
      }
    }
    return json;
  }

  private static void write(@NonNull SharedPreferences preferences, @NonNull String[] keys, JSONObject json) {
    if (json == null) {
      return;
    }
    final SharedPreferences.Editor editor = preferences.edit();
    for (final String key : keys) {
      final Object value = json.opt(key);
      if (value instanceof String) {
        editor.putString(key, (String) value);
      } else if (value instanceof Boolean) {
        editor.putBoolean(key, (Boolean) value);
      } else if (value instanceof Integer) {
        editor.putInt(key, (Integer) value);
      }
    }
    editor.apply();
  }
}
