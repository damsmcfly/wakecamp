// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

// Order in which a shuffled playlist is played: every track once, the current one first when it starts
public final class PlayOrder {
  // Unique ids: tracks played, current one, then those to come
  private final List<Long> ids = new ArrayList<>();
  private final Random random;

  public PlayOrder(Random random) {
    this.random = random;
  }

  public void clear() {
    ids.clear();
  }

  // Follows the playlist: what stays keeps its place, what is new comes somewhere after the current track
  public void update(List<Long> playlist, long current) {
    final Set<Long> wanted = new HashSet<>(playlist);
    ids.removeIf(id -> !wanted.contains(id));
    if (ids.isEmpty() && wanted.contains(current)) {
      ids.add(current);
    }
    final List<Long> added = new ArrayList<>(playlist);
    added.removeAll(new HashSet<>(ids));
    Collections.shuffle(added, random);
    for (final Long id : added) {
      final int first = ids.indexOf(current) + 1;
      ids.add(first + random.nextInt(ids.size() - first + 1), id);
    }
  }

  // The user chose a track: it comes now, and those to come still do
  public void jump(long current, long chosen) {
    if ((current != chosen) && ids.remove(chosen)) {
      ids.add(ids.indexOf(current) + 1, chosen);
    }
  }

  // Positions in the playlist, in the order they are played
  public int[] toIndices(List<Long> playlist) {
    final int[] indices = new int[ids.size()];
    for (int i = 0; i < indices.length; i++) {
      indices[i] = playlist.indexOf(ids.get(i));
    }
    return indices;
  }
}
