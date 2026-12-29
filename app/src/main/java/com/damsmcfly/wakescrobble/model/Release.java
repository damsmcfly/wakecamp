// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

// Album, EP or single, with the tags that are scrobbled
public final class Release {
  public long id;
  public String url = "";
  public String title = "";
  public String artist = "";
  // Empty if the artist published it
  public String label = "";
  // "2026-12-24", or empty
  public String date = "";
  public String artworkUrl = "";
  // A single has no album tag
  public boolean isSingle;
  public final List<String> tags = new ArrayList<>();
  public final List<Track> tracks = new ArrayList<>();
  // Before playlists: chosen to wake the user up. Only read, see Playlists.
  public boolean isAlarm;
  // Saved by a random alarm, not by the user
  public boolean isAuto;

  // Bandcamp image in another size: 7 is 150 px, 16 is 700 px, 10 is 1200 px
  public static String resize(String artworkUrl, int format) {
    return artworkUrl.replaceAll("_\\d+(\\.\\w+)$", "_" + format + "$1");
  }

  public String getAlbum() {
    return isSingle ? "" : title;
  }

  // Album tag of a track
  public String getAlbum(Track track) {
    return (track.album == null) ? getAlbum() : track.album;
  }

  // Corrected by the user. Otherwise than for all tracks, those keep the album tag they had.
  public void rename(String newTitle, boolean isNowSingle, boolean isForTracks) {
    for (final Track track : tracks) {
      track.album = isForTracks ? null : getAlbum(track);
    }
    title = newTitle;
    isSingle = isNowSingle;
    for (final Track track : tracks) {
      setAlbum(track, getAlbum(track));
    }
  }

  // Corrected by the user, for the release and maybe all its tracks
  public void setArtist(String newArtist, boolean isForTracks) {
    for (final Track track : tracks) {
      if (isForTracks) {
        track.artist = newArtist;
      } else if (track.artist.isEmpty()) {
        track.artist = artist;
      }
    }
    artist = newArtist;
  }

  // Follows the release if it is the same
  public void setAlbum(Track track, String album) {
    track.album = album.equals(getAlbum()) ? null : album;
  }

  // Null if it has no such track
  public Track getTrack(long trackId) {
    for (final Track track : tracks) {
      if (track.id == trackId) {
        return track;
      }
    }
    return null;
  }

  // Tracks Bandcamp streams for free
  public List<Track> getPlayable() {
    final List<Track> playable = new ArrayList<>();
    for (final Track track : tracks) {
      if (!track.streamUrl.isEmpty()) {
        playable.add(track);
      }
    }
    return playable;
  }

  // Saved tags are kept (they may have been corrected), streams come from Bandcamp
  public Release withStreams(Release fresh) {
    final Release result = fromJsonString(toJsonString());
    for (final Track track : result.tracks) {
      for (final Track freshTrack : fresh.tracks) {
        if (freshTrack.id == track.id) {
          track.streamUrl = freshTrack.streamUrl;
        }
      }
    }
    // Tracks added since (e.g. a pre-order that came out)
    for (final Track freshTrack : fresh.tracks) {
      boolean isKnown = false;
      for (final Track track : tracks) {
        isKnown |= (track.id == freshTrack.id);
      }
      if (!isKnown) {
        result.tracks.add(freshTrack);
      }
    }
    result.tracks.sort((a, b) -> Integer.compare(a.number, b.number));
    return result;
  }

  public static Release fromJson(JSONObject json) {
    final Release release = new Release();
    release.id = json.optLong("id");
    release.url = json.optString("url");
    release.title = json.optString("title");
    release.artist = json.optString("artist");
    release.label = json.optString("label");
    release.date = json.optString("date");
    release.artworkUrl = json.optString("artworkUrl");
    release.isSingle = json.optBoolean("isSingle");
    release.isAlarm = json.optBoolean("isAlarm");
    release.isAuto = json.optBoolean("isAuto");
    final JSONArray tags = json.optJSONArray("tags");
    for (int i = 0; (tags != null) && (i < tags.length()); i++) {
      release.tags.add(tags.optString(i));
    }
    final JSONArray tracks = json.optJSONArray("tracks");
    for (int i = 0; (tracks != null) && (i < tracks.length()); i++) {
      release.tracks.add(Track.fromJson(tracks.optJSONObject(i)));
    }
    return release;
  }

  public JSONObject toJson() throws JSONException {
    final JSONArray jsonTracks = new JSONArray();
    for (final Track track : tracks) {
      jsonTracks.put(track.toJson());
    }
    return new JSONObject()
      .put("id", id)
      .put("url", url)
      .put("title", title)
      .put("artist", artist)
      .put("label", label)
      .put("date", date)
      .put("artworkUrl", artworkUrl)
      .put("isSingle", isSingle)
      .put("isAlarm", isAlarm)
      .put("isAuto", isAuto)
      .put("tags", new JSONArray(tags))
      .put("tracks", jsonTracks);
  }

  private static Release fromJsonString(String json) {
    try {
      return fromJson(new JSONObject(json));
    } catch (JSONException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private String toJsonString() {
    try {
      return toJson().toString();
    } catch (JSONException exception) {
      throw new IllegalStateException(exception);
    }
  }

  // Independent copy, to be edited
  public Release copy() {
    return fromJsonString(toJsonString());
  }
}
