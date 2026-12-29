// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

// Tracks chosen by the user, in order
public final class Playlist {
  public final String id;
  public String name;
  public final List<Item> items = new ArrayList<>();
  // Track to go on with
  public int index = 0;
  public boolean isShuffle = false;

  public Playlist(String id, String name) {
    this.id = id;
    this.name = name;
  }

  // The items themselves never change
  public Playlist copy() {
    final Playlist copy = new Playlist(id, name);
    copy.items.addAll(items);
    copy.index = index;
    copy.isShuffle = isShuffle;
    return copy;
  }

  // -1 if it isn't there
  public int indexOf(long uid) {
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i).uid == uid) {
        return i;
      }
    }
    return -1;
  }

  // These change the track to go on with only if it is removed

  public void add(int position, Item item) {
    final int to = Math.max(0, Math.min(position, items.size()));
    items.add(to, item);
    if ((to <= index) && (items.size() > 1)) {
      index++;
    }
  }

  public void remove(int position) {
    items.remove(position);
    if (position < index) {
      index--;
    }
    index = Math.max(0, Math.min(index, items.size() - 1));
  }

  public void move(int from, int to) {
    final Item current = items.get(index);
    items.add(to, items.remove(from));
    index = items.indexOf(current);
  }

  // Releases are written once, however many tracks and playlists have them
  public static JSONObject toJson(List<Playlist> playlists) throws JSONException {
    final Map<String, Release> releases = new LinkedHashMap<>();
    final JSONArray jsonPlaylists = new JSONArray();
    for (final Playlist playlist : playlists) {
      final JSONArray jsonItems = new JSONArray();
      for (final Item item : playlist.items) {
        releases.put(item.release.url, item.release);
        jsonItems.put(new JSONObject().put("url", item.release.url).put("track", item.track.id));
      }
      jsonPlaylists.put(new JSONObject()
        .put("id", playlist.id)
        .put("name", playlist.name)
        .put("index", playlist.index)
        .put("shuffle", playlist.isShuffle)
        .put("items", jsonItems));
    }
    final JSONArray jsonReleases = new JSONArray();
    for (final Release release : releases.values()) {
      jsonReleases.put(release.toJson());
    }
    return new JSONObject().put("releases", jsonReleases).put("playlists", jsonPlaylists);
  }

  public static List<Playlist> fromJson(JSONObject json) throws JSONException {
    final Map<String, Release> releases = new HashMap<>();
    final JSONArray jsonReleases = json.getJSONArray("releases");
    for (int i = 0; i < jsonReleases.length(); i++) {
      final Release release = Release.fromJson(jsonReleases.getJSONObject(i));
      releases.put(release.url, release);
    }
    final List<Playlist> playlists = new ArrayList<>();
    final JSONArray jsonPlaylists = json.getJSONArray("playlists");
    for (int i = 0; i < jsonPlaylists.length(); i++) {
      final JSONObject jsonPlaylist = jsonPlaylists.getJSONObject(i);
      final Playlist playlist = new Playlist(jsonPlaylist.getString("id"), jsonPlaylist.getString("name"));
      playlist.isShuffle = jsonPlaylist.optBoolean("shuffle");
      final int savedIndex = jsonPlaylist.optInt("index");
      final JSONArray jsonItems = jsonPlaylist.getJSONArray("items");
      for (int j = 0; j < jsonItems.length(); j++) {
        final JSONObject jsonItem = jsonItems.getJSONObject(j);
        if (j == savedIndex) {
          playlist.index = playlist.items.size();
        }
        final Item item = Item.of(releases.get(jsonItem.getString("url")), jsonItem.getLong("track"));
        if (item != null) {
          playlist.items.add(item);
        }
      }
      playlist.index = Math.max(0, Math.min(playlist.index, playlist.items.size() - 1));
      playlists.add(playlist);
    }
    return playlists;
  }

  public static final class Item {
    private static final AtomicLong NEXT_UID = new AtomicLong(1);
    // The same track may be there twice. Not saved.
    public final long uid;
    public final Release release;
    public final Track track;

    private Item(long uid, Release release, Track track) {
      this.uid = uid;
      this.release = release;
      this.track = track;
    }

    public Item(Release release, Track track) {
      this(NEXT_UID.getAndIncrement(), release, track);
    }

    // Null without this track
    static Item of(Release release, long trackId) {
      final Track track = (release == null) ? null : release.getTrack(trackId);
      return (track == null) ? null : new Item(release, track);
    }

    // Same place in the playlist, with corrected tags; itself without this track
    public Item with(Release corrected) {
      final Track correctedTrack = corrected.getTrack(track.id);
      return (correctedTrack == null) ? this : new Item(uid, corrected, correctedTrack);
    }
  }
}
