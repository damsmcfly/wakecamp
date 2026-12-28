// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

public final class SearchResult {
  public long id;
  public String url = "";
  public String title = "";
  public String artist = "";
  public String location = "";
  public String artworkUrl = "";
  // False when nothing can be streamed (e.g. pre-order without preview)
  public boolean isPlayable;
}
