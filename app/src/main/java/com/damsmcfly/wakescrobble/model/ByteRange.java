// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// "Range" header of a request for part of a file
public final class ByteRange {
  private static final Pattern RANGE = Pattern.compile("(?i)bytes\\s*=\\s*(\\d{0,18})\\s*-\\s*(\\d{0,18})");

  private ByteRange() {
  }

  // First and last bytes; the whole file without a range it understands; null if the file has nothing there
  public static long[] parse(String range, long size) {
    if (size <= 0) {
      return null;
    }
    final Matcher matcher = RANGE.matcher((range == null) ? "" : range.trim());
    if (!matcher.matches() || (matcher.group(1).isEmpty() && matcher.group(2).isEmpty())) {
      return new long[]{0, size - 1};
    }
    if (matcher.group(1).isEmpty()) {
      // Last bytes
      final long length = Long.parseLong(matcher.group(2));
      return (length == 0) ? null : new long[]{Math.max(0, size - length), size - 1};
    }
    final long first = Long.parseLong(matcher.group(1));
    final long last = matcher.group(2).isEmpty() ? (size - 1) : Math.min(size - 1, Long.parseLong(matcher.group(2)));
    return (first > last) ? null : new long[]{first, last};
  }
}
