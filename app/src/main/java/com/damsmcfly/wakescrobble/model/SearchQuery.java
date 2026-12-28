// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

// Releases having all the given tags, as on bandcamp.com/discover
public final class SearchQuery {
  public static final String SORT_TOP = "top";
  public static final String SORT_NEW = "new";
  public static final String SORT_RANDOM = "rand";
  private static final int PAGE_SIZE = 40;
  public final List<Tag> tags = new ArrayList<>();
  public String sort = SORT_TOP;

  public SearchQuery with(String newSort) {
    final SearchQuery query = new SearchQuery();
    query.tags.addAll(tags);
    query.sort = newSort;
    return query;
  }

  // "ambient + drone + france"
  public String getLabel() {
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
    return new JSONObject().put("sort", sort).put("tags", array).toString();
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
