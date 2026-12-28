// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reads Bandcamp's answers. If Bandcamp changes its site, this is the file to fix.
public final class BandcampParser {
  private static final String IMAGE_URL = "https://f4.bcbits.com/img/a%010d_10.jpg";
  // Everything about the release and its tracks, in an attribute of the page
  private static final Pattern RELEASE_DATA = Pattern.compile("data-tralbum=\"([^\"]*)\"");
  // What the page tells search engines: tags, label, album of a track
  private static final Pattern LINKED_DATA = Pattern.compile(
    "<script[^>]*type=\"application/ld\\+json\"[^>]*>(.*?)</script>", Pattern.DOTALL);
  private static final Pattern ENTITY = Pattern.compile("&(#[xX]?[0-9a-fA-F]+|quot|amp|apos|lt|gt|nbsp);");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

  private BandcampParser() {
  }

  public static SearchPage parseSearch(String answer) throws JSONException {
    final JSONObject json = new JSONObject(answer);
    final JSONArray results = json.getJSONArray("results");
    final SearchPage page = new SearchPage();
    page.total = json.optInt("result_count");
    page.cursor = text(json, "cursor");
    for (int i = 0; i < results.length(); i++) {
      final JSONObject item = results.getJSONObject(i);
      // "s" is merchandise
      if (!"a".equals(item.optString("result_type")) || text(item, "item_url").isEmpty()) {
        continue;
      }
      final SearchResult result = new SearchResult();
      result.id = item.optLong("item_id");
      result.url = text(item, "item_url").replaceAll("[?#].*$", "").replaceFirst("^http://", "https://");
      result.title = Tagger.clean(text(item, "title"));
      result.artist = Tagger.clean(text(item, "album_artist"));
      if (result.artist.isEmpty()) {
        result.artist = Tagger.clean(text(item, "band_name"));
      }
      result.location = Tagger.clean(text(item, "band_location"));
      final JSONObject image = item.optJSONObject("primary_image");
      if ((image != null) && (image.optLong("image_id") > 0)) {
        result.artworkUrl = String.format(Locale.ROOT, IMAGE_URL, image.optLong("image_id"));
      }
      final JSONObject track = item.optJSONObject("featured_track");
      result.isPlayable = (track != null) && !text(track, "stream_url").isEmpty();
      page.results.add(result);
    }
    return page;
  }

  public static List<Tag> parseTags(String answer) throws JSONException {
    final JSONArray array = new JSONArray(answer);
    final List<Tag> tags = new ArrayList<>();
    for (int i = 0; i < array.length(); i++) {
      final JSONObject item = array.getJSONObject(i);
      final String slug = text(item, "norm_name");
      final String name = text(item, "display_name");
      if (!slug.isEmpty()) {
        tags.add(new Tag(name.isEmpty() ? slug : name, slug));
      }
    }
    return tags;
  }

  // Album or track page
  public static Release parseRelease(String html) throws JSONException {
    final Matcher matcher = RELEASE_DATA.matcher(html);
    if (!matcher.find()) {
      throw new JSONException("No release on this page");
    }
    final JSONObject data = new JSONObject(unescape(matcher.group(1)));
    final JSONObject current = (data.optJSONObject("current") == null) ? new JSONObject() : data.optJSONObject("current");
    final JSONObject linked = getLinkedData(html);
    final Release release = new Release();
    release.id = data.optLong("id");
    release.url = text(data, "url").replaceFirst("^http://", "https://");
    release.artist = text(data, "artist");
    release.label = name(linked, "publisher");
    release.title = text(current, "title");
    if ("track".equals(text(data, "item_type"))) {
      // Track of an album: the album is its tag. Otherwise, a single.
      if (text(data, "album_url").isEmpty()) {
        release.isSingle = true;
      } else if (!name(linked, "inAlbum").isEmpty()) {
        release.title = name(linked, "inAlbum");
      }
    }
    release.date = getDate(text(data, "album_release_date"), text(current, "release_date"));
    if (data.optLong("art_id") > 0) {
      release.artworkUrl = String.format(Locale.ROOT, IMAGE_URL, data.optLong("art_id"));
    }
    final JSONArray keywords = (linked == null) ? null : linked.optJSONArray("keywords");
    for (int i = 0; (keywords != null) && (i < keywords.length()); i++) {
      final String keyword = Tagger.clean(keywords.optString(i));
      // Bandcamp lists some twice ("Jazz", "jazz")
      if (!keyword.isEmpty() && release.tags.stream().noneMatch(keyword::equalsIgnoreCase)) {
        release.tags.add(keyword);
      }
    }
    final JSONArray tracks = data.getJSONArray("trackinfo");
    for (int i = 0; i < tracks.length(); i++) {
      final JSONObject item = tracks.getJSONObject(i);
      final Track track = new Track();
      track.id = item.optLong("track_id", item.optLong("id"));
      track.title = text(item, "title");
      track.artist = text(item, "artist");
      track.number = item.optInt("track_num");
      track.duration = (int) Math.round(item.optDouble("duration", 0));
      track.url = resolve(release.url, text(item, "title_link"));
      final JSONObject file = item.optJSONObject("file");
      final String streamUrl = (file == null) ? "" : text(file, "mp3-128");
      track.streamUrl = streamUrl.startsWith("//") ? "https:" + streamUrl : streamUrl;
      release.tracks.add(track);
    }
    Tagger.tag(release);
    if (release.artist.isEmpty() || release.title.isEmpty()) {
      throw new JSONException("Release without artist or title");
    }
    return release;
  }

  static String unescape(String html) {
    final Matcher matcher = ENTITY.matcher(html);
    final StringBuilder result = new StringBuilder(html.length());
    int position = 0;
    while (matcher.find()) {
      result.append(html, position, matcher.start());
      final String entity = matcher.group(1);
      switch (entity) {
        case "quot":
          result.append('"');
          break;
        case "amp":
          result.append('&');
          break;
        case "apos":
          result.append('\'');
          break;
        case "lt":
          result.append('<');
          break;
        case "gt":
          result.append('>');
          break;
        case "nbsp":
          result.append('\u00A0');
          break;
        default:
          final boolean isHexadecimal = (entity.charAt(1) == 'x') || (entity.charAt(1) == 'X');
          try {
            result.appendCodePoint(Integer.parseInt(entity.substring(isHexadecimal ? 2 : 1), isHexadecimal ? 16 : 10));
          } catch (IllegalArgumentException exception) {
            result.append(matcher.group());
          }
      }
      position = matcher.end();
    }
    return result.append(html, position, html.length()).toString();
  }

  // Useful but not needed to play and scrobble: null if missing
  private static JSONObject getLinkedData(String html) {
    final Matcher matcher = LINKED_DATA.matcher(html);
    try {
      return matcher.find() ? new JSONObject(matcher.group(1).trim()) : null;
    } catch (JSONException exception) {
      return null;
    }
  }

  // Bandcamp gives null for what it doesn't know
  private static String text(JSONObject json, String key) {
    return json.isNull(key) ? "" : json.optString(key);
  }

  private static String name(JSONObject json, String key) {
    final JSONObject object = (json == null) ? null : json.optJSONObject(key);
    return (object == null) ? "" : text(object, "name");
  }

  // First known date, "24 Dec 2026 00:00:00 GMT" to "2026-12-24"
  private static String getDate(String... dates) {
    for (final String date : dates) {
      if (date.length() >= 11) {
        try {
          return LocalDate.parse(date.substring(0, 11), DATE).toString();
        } catch (RuntimeException ignored) {
          // Next one
        }
      }
    }
    return "";
  }

  private static String resolve(String base, String link) {
    try {
      return link.isEmpty() ? base : URI.create(base).resolve(link).toString();
    } catch (IllegalArgumentException exception) {
      return base;
    }
  }
}
