// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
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
  // Artist or label page
  private static final Pattern BAND_NAME = Pattern.compile("id=\"band-name-location\".*?class=\"title\"[^>]*>(.*?)</", Pattern.DOTALL);
  private static final Pattern BAND_LOCATION = Pattern.compile("id=\"band-name-location\".*?class=\"location[^\"]*\"[^>]*>(.*?)</", Pattern.DOTALL);
  private static final Pattern BAND_PHOTO = Pattern.compile("<img[^>]*\\ssrc=\"([^\"]+)\"[^>]*band-photo");
  private static final Pattern PAGE_IMAGE = Pattern.compile("property=\"og:image\"\\s+content=\"([^\"]+)\"");
  private static final Pattern LINK = Pattern.compile("<a[^>]*\\shref=\"([^\"]+)\"");
  private static final Pattern GRID_TITLE = Pattern.compile("<p[^>]*class=\"title\"[^>]*>(.*?)</p>", Pattern.DOTALL);
  private static final Pattern GRID_ARTIST = Pattern.compile("<span[^>]*class=\"artist-override\"[^>]*>(.*?)</span>", Pattern.DOTALL);
  private static final Pattern GRID_IMAGE = Pattern.compile("(?:src|data-original)=\"(https://[^\"]+/img/a\\d+_\\d+\\.\\w+)\"");
  private static final Pattern CLIENT_ITEMS = Pattern.compile("data-client-items=\"([^\"]*)\"");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

  private BandcampParser() {
  }

  // Names were "item_url" until autumn 2026, and are "itemUrl" since: both are read
  public static SearchPage parseSearch(String answer) throws JSONException {
    final JSONObject json = new JSONObject(answer);
    final JSONArray results = json.getJSONArray("results");
    final SearchPage page = new SearchPage();
    page.total = json.optInt("result_count", json.optInt("resultCount"));
    page.cursor = text(json, "cursor");
    int merchandiseCount = 0;
    for (int i = 0; i < results.length(); i++) {
      final JSONObject item = results.getJSONObject(i);
      if ("s".equals(any(item, "result_type"))) {
        merchandiseCount++;
        continue;
      }
      final String url = any(item, "item_url").replaceAll("[?#].*$", "").replaceFirst("^http://", "https://");
      if (!url.contains("/album/") && !url.contains("/track/")) {
        continue;
      }
      final SearchResult result = new SearchResult();
      result.id = item.optLong("item_id", item.optLong("itemId"));
      result.url = url;
      result.title = Tagger.clean(text(item, "title"));
      result.artist = Tagger.clean(any(item, "album_artist"));
      if (result.artist.isEmpty()) {
        result.artist = Tagger.clean(any(item, "band_name"));
      }
      result.location = Tagger.clean(any(item, "band_location"));
      final JSONObject image = anyObject(item, "primary_image");
      final long imageId = (image == null) ? 0 : image.optLong("image_id", image.optLong("imageId"));
      if (imageId > 0) {
        result.artworkUrl = String.format(Locale.ROOT, IMAGE_URL, imageId);
      }
      final JSONObject newTrack = anyObject(item, "player_data");
      final JSONObject track = (newTrack == null) ? anyObject(item, "featured_track") : newTrack;
      result.isPlayable = (track != null) && !any(track, "stream_url").isEmpty();
      page.results.add(result);
    }
    // Not the same as finding nothing: Bandcamp changed its answers
    if (page.results.isEmpty() && (results.length() > merchandiseCount)) {
      throw new JSONException("unknown answer " + results.getJSONObject(0).names());
    }
    return page;
  }

  // Releases of an artist or label, or the only one: Bandcamp then shows it directly.
  // The first ones are in the page, the others in an attribute.
  public static SearchPage parsePage(String html, String pageUrl) throws JSONException {
    final SearchPage page = new SearchPage();
    final Matcher bandMatcher = BAND_NAME.matcher(html);
    final String band = bandMatcher.find() ? toText(bandMatcher.group(1)) : "";
    for (final String part : html.split("<li(?=\\s)")) {
      if (!part.substring(0, Math.max(0, part.indexOf('>'))).contains("music-grid-item")) {
        continue;
      }
      final Matcher linkMatcher = LINK.matcher(part);
      final Matcher titleMatcher = GRID_TITLE.matcher(part);
      if (!linkMatcher.find() || !titleMatcher.find()) {
        continue;
      }
      final String title = titleMatcher.group(1);
      final Matcher artistMatcher = GRID_ARTIST.matcher(title);
      final boolean hasArtist = artistMatcher.find();
      final Matcher imageMatcher = GRID_IMAGE.matcher(part);
      String imageUrl = "";
      // The last one: covers further down the page are loaded later, from data-original
      while (imageMatcher.find()) {
        imageUrl = imageMatcher.group(1);
      }
      add(page, pageUrl, unescape(linkMatcher.group(1)),
        toText(hasArtist ? title.substring(0, artistMatcher.start()) : title),
        hasArtist ? toText(artistMatcher.group(1)) : band,
        imageUrl.isEmpty() ? "" : Release.resize(imageUrl, 10));
    }
    final Matcher itemsMatcher = CLIENT_ITEMS.matcher(html);
    if (itemsMatcher.find()) {
      final JSONArray items = new JSONArray(unescape(itemsMatcher.group(1)));
      for (int i = 0; i < items.length(); i++) {
        final JSONObject item = items.getJSONObject(i);
        final String artist = Tagger.clean(text(item, "artist"));
        final long artId = item.optLong("art_id", item.optLong("artId"));
        add(page, pageUrl, any(item, "page_url"), Tagger.clean(text(item, "title")), artist.isEmpty() ? band : artist,
          (artId > 0) ? String.format(Locale.ROOT, IMAGE_URL, artId) : "");
      }
    }
    if (page.results.isEmpty()) {
      final Release release = parseRelease(html);
      final SearchResult result = new SearchResult();
      result.id = release.id;
      result.url = release.url;
      result.title = release.title;
      result.artist = release.artist;
      result.artworkUrl = release.artworkUrl;
      result.isPlayable = !release.getPlayable().isEmpty();
      page.results.add(result);
    }
    page.total = page.results.size();
    if (pageUrl.endsWith("/music")) {
      page.band = new BandPage();
      page.band.url = pageUrl;
      page.band.name = band.isEmpty() ? page.results.get(0).artist : band;
      final Matcher locationMatcher = BAND_LOCATION.matcher(html);
      page.band.location = locationMatcher.find() ? toText(locationMatcher.group(1)) : "";
      for (final Pattern pattern : new Pattern[]{BAND_PHOTO, PAGE_IMAGE}) {
        final Matcher matcher = pattern.matcher(html);
        if (page.band.imageUrl.isEmpty() && matcher.find()) {
          page.band.imageUrl = unescape(matcher.group(1));
        }
      }
      if (page.band.imageUrl.isEmpty()) {
        page.band.imageUrl = page.results.get(0).artworkUrl;
      }
    }
    return page;
  }

  private static void add(SearchPage page, String pageUrl, String link, String title, String artist, String artworkUrl) {
    final String url = resolve(pageUrl, link).replaceAll("[?#].*$", "").replaceFirst("^http://", "https://");
    if ((!url.contains("/album/") && !url.contains("/track/")) || title.isEmpty()) {
      return;
    }
    for (final SearchResult other : page.results) {
      if (other.url.equals(url)) {
        return;
      }
    }
    final SearchResult result = new SearchResult();
    result.url = url;
    result.title = title;
    result.artist = artist;
    result.artworkUrl = artworkUrl;
    // Not told by the page: known when the release is read
    result.isPlayable = true;
    page.results.add(result);
  }

  private static String toText(String html) {
    return Tagger.clean(unescape(html.replaceAll("<[^>]*>", " ")));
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

  // "item_url", or "itemUrl"
  private static String any(JSONObject json, String key) {
    final String text = text(json, key);
    return text.isEmpty() ? text(json, toCamelCase(key)) : text;
  }

  private static JSONObject anyObject(JSONObject json, String key) {
    final JSONObject object = json.optJSONObject(key);
    return (object == null) ? json.optJSONObject(toCamelCase(key)) : object;
  }

  private static String toCamelCase(String key) {
    final StringBuilder result = new StringBuilder();
    for (final String word : key.split("_")) {
      result.append((result.length() == 0) ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1));
    }
    return result.toString();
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
