// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Releases having all the given tags, as on bandcamp.com/discover, or those of one page
public final class SearchQuery {
  public static final String SORT_TOP = "top";
  public static final String SORT_NEW = "new";
  public static final String SORT_RANDOM = "rand";
  private static final int PAGE_SIZE = 40;
  private static final Pattern LINK = Pattern.compile(
    "(?i)(https?://)?((?:[\\w-]+\\.)+[a-z]{2,})(?::\\d+)?(/[^\\s?#]*)?([?#]\\S*)?");
  private static final Pattern HANDLE = Pattern.compile("(?i)[a-z0-9](?:[a-z0-9-]*[a-z0-9])?");
  public final List<Tag> tags = new ArrayList<>();
  public String sort = SORT_TOP;
  // Artist, label or release page; empty when searching by tags
  public String url = "";

  // Link, or handle: "smuv" for smuv.bandcamp.com.
  // Null if there is nothing to list there (e.g. page of a fan).
  public static SearchQuery fromInput(String text) {
    final String input = text.trim().replaceFirst("^@", "");
    if (HANDLE.matcher(input).matches()) {
      return fromInput(input + ".bandcamp.com");
    }
    final Matcher matcher = LINK.matcher(input);
    if (!matcher.matches()) {
      return null;
    }
    final String host = matcher.group(2).toLowerCase();
    final String path = (matcher.group(3) == null) ? "" : matcher.group(3).replaceAll("/+$", "");
    final SearchQuery query = new SearchQuery();
    if (host.equals("bandcamp.com") || host.equals("www.bandcamp.com")) {
      // bandcamp.com/discover/ambient+drone, bandcamp.com/tag/ambient
      final Matcher tagMatcher = Pattern.compile("^/(?:discover|tag)/([^/]+)").matcher(path);
      if (!tagMatcher.find()) {
        return null;
      }
      for (final String slug : tagMatcher.group(1).split("\\+")) {
        final Tag tag = Tag.fromText(slug.replace('-', ' '));
        if (tag != null) {
          query.tags.add(new Tag(tag.name, slug));
        }
      }
      return query.tags.isEmpty() ? null : query;
    }
    query.url = "https://" + host + (isRelease(path) ? path : "/music");
    return query;
  }

  private static boolean isRelease(String path) {
    return (path != null) && path.matches("/(album|track)/[^/]+");
  }

  public boolean isEmpty() {
    return tags.isEmpty() && url.isEmpty();
  }

  // Same page or same tags, whatever the order of the results
  public boolean isSame(SearchQuery other) {
    return url.equals(other.url) && getLabel().equals(other.getLabel());
  }

  public SearchQuery with(String newSort) {
    final SearchQuery query = new SearchQuery();
    query.tags.addAll(tags);
    query.url = url;
    query.sort = newSort;
    return query;
  }

  // "ambient + drone + france", or "label.bandcamp.com"
  public String getLabel() {
    if (!url.isEmpty()) {
      return url.replaceFirst("^https://", "").replaceFirst("/music$", "");
    }
    final StringBuilder label = new StringBuilder();
    for (final Tag tag : tags) {
      label.append((label.length() == 0) ? "" : " + ").append(tag.name);
    }
    return label.toString();
  }

  public static SearchQuery fromJson(String json) {
    final SearchQuery query = new SearchQuery();
    try {
      final JSONObject object = new JSONObject(json);
      query.sort = object.optString("sort", SORT_TOP);
      query.url = object.optString("url");
      final JSONArray tags = object.optJSONArray("tags");
      for (int i = 0; (tags != null) && (i < tags.length()); i++) {
        query.tags.add(Tag.fromJson(tags.optJSONObject(i)));
      }
    } catch (JSONException ignored) {
      // Nothing saved yet
    }
    return query;
  }

  public String toJson() throws JSONException {
    final JSONArray array = new JSONArray();
    for (final Tag tag : tags) {
      array.put(tag.toJson());
    }
    return new JSONObject().put("sort", sort).put("url", url).put("tags", array).toString();
  }

  // Body of the search request; first page if cursor is empty
  public String toRequest(String cursor) throws JSONException {
    final JSONArray slugs = new JSONArray();
    for (final Tag tag : tags) {
      slugs.put(tag.slug);
    }
    return new JSONObject()
      .put("category_id", 0)
      .put("tag_norm_names", slugs)
      .put("geoname_id", 0)
      .put("slice", sort)
      .put("time_facet_id", JSONObject.NULL)
      .put("cursor", cursor.isEmpty() ? "*" : cursor)
      .put("size", PAGE_SIZE)
      .put("include_result_types", new JSONArray().put("a").put("s"))
      .toString();
  }
}
