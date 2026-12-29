// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.service;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.source.ForwardingTimeline;
import androidx.media3.exoplayer.source.ShuffleOrder;

// Media3's base player has no play order of its own
@OptIn(markerClass = UnstableApi.class)
final class ShuffledTimeline extends ForwardingTimeline {
  @NonNull
  private final ShuffleOrder order;

  ShuffledTimeline(@NonNull Timeline timeline, @NonNull ShuffleOrder order) {
    super(timeline);
    this.order = order;
  }

  @Override
  public int getNextWindowIndex(int windowIndex, @Player.RepeatMode int repeatMode, boolean isShuffled) {
    if (!isShuffled || (repeatMode == Player.REPEAT_MODE_ONE)) {
      return super.getNextWindowIndex(windowIndex, repeatMode, isShuffled);
    }
    final int next = order.getNextIndex(windowIndex);
    return ((next == C.INDEX_UNSET) && (repeatMode == Player.REPEAT_MODE_ALL)) ? order.getFirstIndex() : next;
  }

  @Override
  public int getPreviousWindowIndex(int windowIndex, @Player.RepeatMode int repeatMode, boolean isShuffled) {
    if (!isShuffled || (repeatMode == Player.REPEAT_MODE_ONE)) {
      return super.getPreviousWindowIndex(windowIndex, repeatMode, isShuffled);
    }
    final int previous = order.getPreviousIndex(windowIndex);
    return ((previous == C.INDEX_UNSET) && (repeatMode == Player.REPEAT_MODE_ALL)) ? order.getLastIndex() : previous;
  }

  @Override
  public int getFirstWindowIndex(boolean isShuffled) {
    return isShuffled ? order.getFirstIndex() : super.getFirstWindowIndex(false);
  }

  @Override
  public int getLastWindowIndex(boolean isShuffled) {
    return isShuffled ? order.getLastIndex() : super.getLastWindowIndex(false);
  }
}
