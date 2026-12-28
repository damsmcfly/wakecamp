// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.model.BandcampParser;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.SearchPage;
import com.damsmcfly.wakescrobble.model.SearchQuery;

import org.json.JSONException;

import java.io.IOException;

// Requests to Bandcamp. One per action of the user or per alarm: nothing is crawled, and
// music is streamed as on the site, never downloaded.
// Blocking: call it off the main thread.
public final class Bandcamp {
  private static final String API_URL = "https://bandcamp.com/api/";

  private Bandcamp() {
  }

  // By tags, or releases of a page
  @NonNull
  public static SearchPage search(@NonNull SearchQuery query, @NonNull String cursor) throws IOException, JSONException {
    if (!query.url.isEmpty()) {
      return BandcampParser.parsePage(Http.get(query.url, null), query.url);
    }
    return BandcampParser.parseSearch(Http.postJson(API_URL + "discover/1/discover_web", query.toRequest(cursor), null));
  }

  @NonNull
  public static Release getRelease(@NonNull String url) throws IOException, JSONException {
    final Release release = BandcampParser.parseRelease(Http.get(url, null));
    // Address used to find it again
    release.url = url;
    return release;
  }
}
