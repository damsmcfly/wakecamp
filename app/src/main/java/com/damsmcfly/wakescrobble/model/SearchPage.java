// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import java.util.ArrayList;
import java.util.List;

public final class SearchPage {
  public final List<SearchResult> results = new ArrayList<>();
  public int total;
  // Next page, empty if there is none
  public String cursor = "";
}
