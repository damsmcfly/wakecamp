// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Brings a list to a target with few changes: the items that stay are not removed, so the music goes on
public final class ListSync {
  private ListSync() {
  }

  // Ids are unique in each list
  public static void sync(List<Long> current, List<Long> target, Changes changes) {
    final List<Long> ids = new ArrayList<>(current);
    final Set<Long> kept = new HashSet<>(target);
    for (int i = ids.size() - 1; i >= 0; i--) {
      if (!kept.contains(ids.get(i))) {
        ids.remove(i);
        changes.remove(i);
      }
    }
    for (int i = 0; i < target.size(); i++) {
      final Long id = target.get(i);
      if ((i < ids.size()) && ids.get(i).equals(id)) {
        continue;
      }
      final int from = ids.indexOf(id);
      if (from < 0) {
        ids.add(i, id);
        changes.add(i);
      } else if (from == i + 1) {
        // The one here was moved down: a single change
        int to = 0;
        for (int j = 0; j < target.indexOf(ids.get(i)); j++) {
          to += ids.contains(target.get(j)) ? 1 : 0;
        }
        ids.add(to, ids.remove(i));
        changes.move(i, to);
      } else {
        ids.add(i, ids.remove(from));
        changes.move(from, i);
      }
    }
  }

  public interface Changes {
    void remove(int index);

    void move(int from, int to);

    // The target's item at this index, at the same index
    void add(int index);
  }
}
