// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

// Artist or label page
public final class BandPage {
  // "https://smuv.bandcamp.com/music"
  public String url = "";
  public String name = "";
  public String location = "";
  public String imageUrl = "";
  // The user owns the rights to its music: saved releases may be kept on the phone
  public boolean isMine;
  // Addresses of its releases when it is: a label's may be on its artists' own pages
  public final List<String> releases = new ArrayList<>();

  public static BandPage fromJson(JSONObject json) {
    final BandPage page = new BandPage();
    page.url = json.optString("url");
    page.name = json.optString("name");
    page.location = json.optString("location");
    page.imageUrl = json.optString("imageUrl");
    page.isMine = json.optBoolean("isMine");
    final JSONArray releases = json.optJSONArray("releases");
    for (int i = 0; (releases != null) && (i < releases.length()); i++) {
      page.releases.add(releases.optString(i));
    }
    return page;
  }

  public JSONObject toJson() throws JSONException {
    return new JSONObject()
      .put("url", url)
      .put("name", name)
      .put("location", location)
      .put("imageUrl", imageUrl)
      .put("isMine", isMine)
      .put("releases", new JSONArray(releases));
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

  // Release the user owns the rights to
  public boolean isMine(String releaseUrl) {
    return isMine && (releases.contains(releaseUrl) || releaseUrl.startsWith(url.replaceFirst("music$", "")));
  }
}
