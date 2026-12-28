// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Images;

import java.util.ArrayList;
import java.util.List;

// Tracks of the player: tapped, one is played; they can be moved, and deleted by a right swipe
class QueuePage extends Page implements SwipeToDelete.Reorder {
  private static final int NONE = -1;
  private final List<MediaItem> items = new ArrayList<>();
  private final TextView countTextView;
  private final View emptyTextView;
  private final ItemTouchHelper touchHelper;
  private int currentIndex = NONE;
  // Place of the dragged track before and now
  private int dragFrom = NONE;
  private int dragTo = NONE;
  private final RecyclerView.Adapter<RowHolder> adapter = new RecyclerView.Adapter<RowHolder>() {
    @Override
    @NonNull
    @SuppressLint("ClickableViewAccessibility")
    public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      final RowHolder holder = new RowHolder(activity.getLayoutInflater().inflate(R.layout.row_queue, parent, false));
      holder.itemView.setOnClickListener(v -> play(holder.getBindingAdapterPosition()));
      holder.handleView.setOnTouchListener((v, event) -> {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
          touchHelper.startDrag(holder);
        }
        return false;
      });
      return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull RowHolder holder, int position) {
      final MediaMetadata metadata = items.get(position).mediaMetadata;
      final boolean isCurrent = (position == currentIndex);
      Images.show(holder.coverImageView, (metadata.artworkUri == null) ? null : metadata.artworkUri.toString(), Images.SMALL);
      holder.playingView.setVisibility(isCurrent ? View.VISIBLE : View.GONE);
      holder.titleTextView.setText(metadata.title);
      holder.titleTextView.setTextColor(activity.getColor(isCurrent ? R.color.accent_text : R.color.text));
      holder.artistTextView.setText(metadata.artist);
    }

    @Override
    public int getItemCount() {
      return items.size();
    }
  };

  QueuePage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_queue, R.string.title_queue);
    countTextView = view.findViewById(R.id.queue_count_text_view);
    emptyTextView = view.findViewById(R.id.queue_empty_text_view);
    final RecyclerView recyclerView = view.findViewById(R.id.queue_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(adapter);
    touchHelper = SwipeToDelete.attach(recyclerView, this::delete, this);
  }

  // From the current track
  @Override
  void onOpen() {
    if (currentIndex != NONE) {
      final RecyclerView recyclerView = view.findViewById(R.id.queue_recycler_view);
      recyclerView.scrollToPosition(currentIndex);
    }
  }

  // Null when nothing is loaded
  @SuppressLint("NotifyDataSetChanged")
  void setPlayer(@Nullable Player player) {
    // Shown once dropped
    if (dragFrom != NONE) {
      return;
    }
    final int count = (player == null) ? 0 : player.getMediaItemCount();
    boolean isSame = (count == items.size());
    for (int i = 0; isSame && (i < count); i++) {
      final MediaItem item = player.getMediaItemAt(i);
      isSame = item.mediaId.equals(items.get(i).mediaId) && item.mediaMetadata.equals(items.get(i).mediaMetadata);
    }
    final int newIndex = (count == 0) ? NONE : player.getCurrentMediaItemIndex();
    if (!isSame) {
      items.clear();
      for (int i = 0; i < count; i++) {
        items.add(player.getMediaItemAt(i));
      }
      currentIndex = newIndex;
      adapter.notifyDataSetChanged();
    } else if (newIndex != currentIndex) {
      final int oldIndex = currentIndex;
      currentIndex = newIndex;
      notifyRow(oldIndex);
      notifyRow(newIndex);
    }
    countTextView.setText(activity.getResources().getQuantityString(R.plurals.track_count, count, count));
    countTextView.setVisibility((count == 0) ? View.GONE : View.VISIBLE);
    emptyTextView.setVisibility((count == 0) ? View.VISIBLE : View.GONE);
  }

  @Override
  public void onStart(int position) {
    dragFrom = position;
    dragTo = position;
  }

  @Override
  public void onMove(int from, int to) {
    items.add(to, items.remove(from));
    if (from == currentIndex) {
      currentIndex = to;
    } else if ((from < currentIndex) && (to >= currentIndex)) {
      currentIndex--;
    } else if ((from > currentIndex) && (to <= currentIndex)) {
      currentIndex++;
    }
    dragTo = to;
    adapter.notifyItemMoved(from, to);
  }

  @Override
  public void onEnd() {
    if (dragFrom == NONE) {
      return;
    }
    final int from = dragFrom;
    final int to = dragTo;
    dragFrom = NONE;
    final Player player = activity.getController();
    // Unless the playlist changed in the meantime
    if ((from != to) && isAt(player, from, items.get(to)) && (player.getMediaItemCount() == items.size())) {
      player.moveMediaItem(from, to);
    }
    // Once the list is at rest
    view.post(this::refresh);
  }

  private void refresh() {
    final Player player = activity.getController();
    setPlayer(((player == null) || (player.getMediaItemCount() == 0)) ? null : player);
  }

  private void play(int position) {
    final Player player = activity.getController();
    if ((position != RecyclerView.NO_POSITION) && isAt(player, position, items.get(position))) {
      player.seekTo(position, 0);
      player.prepare();
      player.play();
    }
  }

  private void delete(int position) {
    final Player player = activity.getController();
    final MediaItem item = items.get(position);
    if (!isAt(player, position, item)) {
      adapter.notifyItemChanged(position);
      return;
    }
    items.remove(position);
    adapter.notifyItemRemoved(position);
    if (position < currentIndex) {
      currentIndex--;
    } else if (position == currentIndex) {
      // Set by the player
      currentIndex = NONE;
    }
    player.removeMediaItem(position);
    activity.tellWithUndo(activity.getString(R.string.deleted, item.mediaMetadata.title), () -> {
      final Player undoPlayer = activity.getController();
      if (undoPlayer != null) {
        undoPlayer.addMediaItem(Math.min(position, undoPlayer.getMediaItemCount()), item);
      }
    });
  }

  private static boolean isAt(@Nullable Player player, int index, @NonNull MediaItem item) {
    return (player != null) && (index < player.getMediaItemCount()) && player.getMediaItemAt(index).mediaId.equals(item.mediaId);
  }

  private void notifyRow(int index) {
    if ((index >= 0) && (index < items.size())) {
      adapter.notifyItemChanged(index);
    }
  }

  private static final class RowHolder extends RecyclerView.ViewHolder {
    final ImageView coverImageView;
    final View playingView;
    final TextView titleTextView;
    final TextView artistTextView;
    final View handleView;

    RowHolder(@NonNull View view) {
      super(view);
      coverImageView = view.findViewById(R.id.queue_cover);
      playingView = view.findViewById(R.id.queue_playing);
      titleTextView = view.findViewById(R.id.queue_title);
      artistTextView = view.findViewById(R.id.queue_artist);
      handleView = view.findViewById(R.id.queue_handle);
    }
  }
}
