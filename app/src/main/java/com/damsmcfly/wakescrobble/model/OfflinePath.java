// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import java.util.Locale;

// "artist/artist - date - release/01 - title.mp3"
public final class OfflinePath {
  private static final int MAX_LENGTH = 80;

  private OfflinePath() {
  }

  public static String of(Release release, Track track) {
    final String artist = clean(release.artist, MAX_LENGTH / 2);
    final String folder = artist + (release.date.isEmpty() ? "" : " - " + release.date) + " - " + clean(release.title, MAX_LENGTH / 2);
    return artist + "/" + folder + "/" +
      String.format(Locale.ROOT, "%02d", Math.max(1, track.number)) + " - " + clean(track.title, MAX_LENGTH) + ".mp3";
  }

  // Without what files can't be named
  private static String clean(String text, int maxLength) {
    String name = text.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
    if (name.length() > maxLength) {
      // Not in the middle of an emoji
      name = name.substring(0, Character.isHighSurrogate(name.charAt(maxLength - 1)) ? (maxLength - 1) : maxLength);
    }
    // Hidden, or refused by Windows
    name = name.replaceFirst("^\\.+", "_").replaceFirst("[. ]+$", "");
    return name.isEmpty() ? "_" : name;
  }
}
