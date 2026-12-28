// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Turns what labels typed on Bandcamp into clean artist / title / album tags.
// Only fixes what is certain; anything else is left to the user (release page).
public final class Tagger {
  private static final Pattern VARIOUS = Pattern.compile(
    "(?i)^(various(\\s+artists?)?|v\\s*[./]?\\s*a\\.?|divers|artistes\\s+vari[ée]s|varios(\\s+artistas)?|vv\\.?\\s*aa\\.?)$");
  // "Artist - Title", with any dash, spaces needed on both sides
  private static final Pattern ARTIST_TITLE = Pattern.compile("^(.+?)\\s+[-\u2013\u2014]\\s+(.+)$");
  private static final Pattern NUMBERED = Pattern.compile("^0*(\\d{1,3})\\s*(?:[.)\\-\u2013\u2014:]\\s*|\\s+)(\\S.*)$");

  private Tagger() {
  }

  // Trimmed, single ordinary spaces, no invisible characters
  public static String clean(String text) {
    return (text == null) ? "" : text
      .replaceAll("[\u200B-\u200D\u2060\uFEFF\\p{Cc}&&[^\\s]]", "")
      .replaceAll("[\\s\u00A0\u2000-\u200A\u202F\u3000]+", " ")
      .trim();
  }

  public static boolean isVariousArtists(String artist) {
    return VARIOUS.matcher(clean(artist)).matches();
  }

  // {artist, title}, or null if the title is not in that form
  public static String[] split(String title) {
    final Matcher matcher = ARTIST_TITLE.matcher(clean(title));
    return matcher.matches() ? new String[]{matcher.group(1).trim(), matcher.group(2).trim()} : null;
  }

  // Tags every track of a release just read from Bandcamp
  static void tag(Release release) {
    release.title = clean(release.title);
    release.artist = clean(release.artist);
    release.label = clean(release.label);
    if (release.label.equalsIgnoreCase(release.artist)) {
      release.label = "";
    }
    for (final Track track : release.tracks) {
      track.title = clean(track.title);
      track.artist = clean(track.artist);
    }
    removeNumbers(release.tracks);
    final boolean isVarious = isVariousArtists(release.artist);
    for (final Track track : release.tracks) {
      final String[] parts = split(track.title);
      if (track.artist.isEmpty() || isVariousArtists(track.artist)) {
        // Compilation without a separate artist field: it is in the title
        if (isVarious && (parts != null)) {
          track.artist = parts[0];
          track.title = parts[1];
        } else {
          track.artist = release.artist;
        }
      }
      // Artist repeated in front of the title
      final String[] rest = split(track.title);
      if ((rest != null) && rest[0].equalsIgnoreCase(track.artist)) {
        track.title = rest[1];
      }
    }
  }

  // "01. Title", "02. Title"...: only if every title starts with its own track number
  private static void removeNumbers(List<Track> tracks) {
    if (tracks.size() < 2) {
      return;
    }
    for (final Track track : tracks) {
      final Matcher matcher = NUMBERED.matcher(track.title);
      if (!matcher.matches() || (Integer.parseInt(matcher.group(1)) != track.number)) {
        return;
      }
    }
    for (final Track track : tracks) {
      final Matcher matcher = NUMBERED.matcher(track.title);
      if (matcher.matches()) {
        track.title = matcher.group(2).trim();
      }
    }
  }
}
