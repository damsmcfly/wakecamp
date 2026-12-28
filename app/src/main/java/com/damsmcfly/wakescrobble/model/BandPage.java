// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONException;
import org.json.JSONObject;

// Artist or label page
public final class BandPage {
  // "https://smuv.bandcamp.com/music"
  public String url = "";
  public String name = "";
  public String location = "";
  public String imageUrl = "";

  public static BandPage fromJson(JSONObject json) {
    final BandPage page = new BandPage();
    page.url = json.optString("url");
    page.name = json.optString("name");
    page.location = json.optString("location");
    page.imageUrl = json.optString("imageUrl");
    return page;
  }

  public JSONObject toJson() throws JSONException {
    return new JSONObject()
      .put("url", url)
      .put("name", name)
      .put("location", location)
      .put("imageUrl", imageUrl);
  }

  // Search listing its releases
  public SearchQuery toQuery() {
    final SearchQuery query = new SearchQuery();
    query.url = url;
    return query;
  }

  // "smuv.bandcamp.com"
  public String getAddress() {
    return toQuery().getLabel();
  }
}
