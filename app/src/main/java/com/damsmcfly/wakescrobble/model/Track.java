// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONException;
import org.json.JSONObject;

public final class Track {
  public long id;
  public String title = "";
  public String artist = "";
  // Its own album tag (empty: none), null to follow the release
  public String album;
  // 0 if unknown (single track)
  public int number;
  // In seconds, 0 if unknown
  public int duration;
  public String url = "";
  // Bandcamp's free stream. Its address expires after a while, so it is never saved.
  public String streamUrl = "";

  static Track fromJson(JSONObject json) {
    final Track track = new Track();
    track.id = json.optLong("id");
    track.title = json.optString("title");
    track.artist = json.optString("artist");
    track.album = json.has("album") ? json.optString("album") : null;
    track.number = json.optInt("number");
    track.duration = json.optInt("duration");
    track.url = json.optString("url");
    return track;
  }

  JSONObject toJson() throws JSONException {
    return new JSONObject()
      .put("id", id)
      .put("title", title)
      .put("artist", artist)
      // Left out if null
      .put("album", album)
      .put("number", number)
      .put("duration", duration)
      .put("url", url);
  }
}
