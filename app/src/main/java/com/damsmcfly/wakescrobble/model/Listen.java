// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// A track being listened to, with all that Last.fm and ListenBrainz can store about it
public final class Listen {
  private static final int MIN_DURATION = 30;
  private static final int MAX_NEEDED = 4 * 60;
  // ListenBrainz limits: 50 tags of 64 characters
  private static final int MAX_TAGS = 50;
  private static final int MAX_TAG_LENGTH = 64;
  public String artist = "";
  public String title = "";
  public String album = "";
  public String albumArtist = "";
  public int number;
  public int duration;
  public String url = "";
  // For the history only
  public String releaseUrl = "";
  public String artworkUrl = "";
  public final List<String> tags = new ArrayList<>();
  // Services that have it, for the history
  public final List<String> scrobbledTo = new ArrayList<>();
  // When it started, in seconds
  public long startedAt;
  // Still to be sent to
  public boolean isForLastFm;
  public boolean isForListenBrainz;

  // Corrected while it plays
  public void setTags(Listen other) {
    artist = other.artist;
    title = other.title;
    album = other.album;
    albumArtist = other.albumArtist;
  }

  public boolean hasSameTags(Listen other) {
    return artist.equals(other.artist) && title.equals(other.title) && album.equals(other.album) && albumArtist.equals(other.albumArtist);
  }

  public static Listen of(Release release, Track track) {
    final Listen listen = new Listen();
    listen.artist = track.artist.isEmpty() ? release.artist : track.artist;
    listen.title = track.title;
    listen.album = release.getAlbum(track);
    listen.albumArtist = release.artist;
    listen.number = track.number;
    listen.duration = track.duration;
    listen.url = track.url;
    listen.releaseUrl = release.url;
    listen.artworkUrl = release.artworkUrl;
    listen.tags.addAll(release.tags);
    return listen;
  }

  // Last.fm rule: longer than 30 s, and played for half its length or 4 minutes.
  // Seconds to be played, -1 if it is never scrobbled.
  public int getNeededSeconds() {
    if (artist.isEmpty() || title.isEmpty()) {
      return -1;
    }
    if (duration <= 0) {
      return MAX_NEEDED;
    }
    return (duration <= MIN_DURATION) ? -1 : Math.min((duration + 1) / 2, MAX_NEEDED);
  }

  // Track parameters of track.scrobble and track.updateNowPlaying
  public Map<String, String> toLastFm(boolean isNowPlaying) {
    final Map<String, String> params = new TreeMap<>();
    params.put("artist", artist);
    params.put("track", title);
    if (!album.isEmpty()) {
      params.put("album", album);
      if (!albumArtist.isEmpty() && !albumArtist.equals(artist)) {
        params.put("albumArtist", albumArtist);
      }
    }
    if (number > 0) {
      params.put("trackNumber", Integer.toString(number));
    }
    if (duration > 0) {
      params.put("duration", Integer.toString(duration));
    }
    if (!isNowPlaying) {
      params.put("timestamp", Long.toString(startedAt));
    }
    return params;
  }

  // Body of submit-listens
  public JSONObject toListenBrainz(boolean isNowPlaying, String client, String version) throws JSONException {
    final JSONObject info = new JSONObject()
      .put("media_player", client)
      .put("submission_client", client)
      .put("submission_client_version", version)
      .put("music_service", "bandcamp.com");
    if (!url.isEmpty()) {
      info.put("origin_url", url);
    }
    if (duration > 0) {
      info.put("duration_ms", duration * 1000);
    }
    if (number > 0) {
      info.put("tracknumber", Integer.toString(number));
    }
    if (!album.isEmpty() && !albumArtist.isEmpty()) {
      info.put("release_artist_name", albumArtist);
    }
    final JSONArray jsonTags = new JSONArray();
    for (final String tag : tags) {
      if ((jsonTags.length() < MAX_TAGS) && (tag.length() <= MAX_TAG_LENGTH)) {
        jsonTags.put(tag);
      }
    }
    if (jsonTags.length() > 0) {
      info.put("tags", jsonTags);
    }
    final JSONObject metadata = new JSONObject()
      .put("artist_name", artist)
      .put("track_name", title)
      .put("additional_info", info);
    if (!album.isEmpty()) {
      metadata.put("release_name", album);
    }
    final JSONObject payload = new JSONObject().put("track_metadata", metadata);
    if (!isNowPlaying) {
      payload.put("listened_at", startedAt);
    }
    return new JSONObject()
      .put("listen_type", isNowPlaying ? "playing_now" : "single")
      .put("payload", new JSONArray().put(payload));
  }

  // Waiting list, on disk
  public static Listen fromJson(JSONObject json) {
    final Listen listen = new Listen();
    listen.artist = json.optString("artist");
    listen.title = json.optString("title");
    listen.album = json.optString("album");
    listen.albumArtist = json.optString("albumArtist");
    listen.number = json.optInt("number");
    listen.duration = json.optInt("duration");
    listen.url = json.optString("url");
    listen.releaseUrl = json.optString("releaseUrl");
    listen.artworkUrl = json.optString("artworkUrl");
    listen.startedAt = json.optLong("startedAt");
    listen.isForLastFm = json.optBoolean("isForLastFm");
    listen.isForListenBrainz = json.optBoolean("isForListenBrainz");
    final JSONArray tags = json.optJSONArray("tags");
    for (int i = 0; (tags != null) && (i < tags.length()); i++) {
      listen.tags.add(tags.optString(i));
    }
    final JSONArray scrobbledTo = json.optJSONArray("scrobbledTo");
    for (int i = 0; (scrobbledTo != null) && (i < scrobbledTo.length()); i++) {
      listen.scrobbledTo.add(scrobbledTo.optString(i));
    }
    return listen;
  }

  public JSONObject toJson() throws JSONException {
    return new JSONObject()
      .put("artist", artist)
      .put("title", title)
      .put("album", album)
      .put("albumArtist", albumArtist)
      .put("number", number)
      .put("duration", duration)
      .put("url", url)
      .put("releaseUrl", releaseUrl)
      .put("artworkUrl", artworkUrl)
      .put("startedAt", startedAt)
      .put("isForLastFm", isForLastFm)
      .put("isForListenBrainz", isForListenBrainz)
      .put("scrobbledTo", new JSONArray(scrobbledTo))
      .put("tags", new JSONArray(tags));
  }
}
