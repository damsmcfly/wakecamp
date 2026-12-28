// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

// Bandcamp tag: name as shown, slug as used in searches ("drum & bass" / "drum-bass")
public final class Tag {
  public final String name;
  public final String slug;

  public Tag(String name, String slug) {
    this.name = name;
    this.slug = slug;
  }

  // Null if there is nothing to search for in this text
  public static Tag fromText(String text) {
    final String name = Tagger.clean(text).toLowerCase(Locale.ROOT);
    final String slug = toSlug(name);
    return slug.isEmpty() ? null : new Tag(name, slug);
  }

  public static String toSlug(String text) {
    return text.toLowerCase(Locale.ROOT)
      .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", "-")
      .replaceAll("^-+|-+$", "");
  }

  static Tag fromJson(JSONObject json) {
    return new Tag(json.optString("name"), json.optString("slug"));
  }

  JSONObject toJson() throws JSONException {
    return new JSONObject().put("name", name).put("slug", slug);
  }

  @Override
  public boolean equals(Object other) {
    return (other instanceof Tag) && ((Tag) other).slug.equals(slug);
  }

  @Override
  public int hashCode() {
    return slug.hashCode();
  }

  @Override
  public String toString() {
    return name;
  }
}
