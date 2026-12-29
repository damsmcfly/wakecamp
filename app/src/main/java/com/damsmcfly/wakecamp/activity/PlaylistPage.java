// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.activity;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakecamp.R;
import com.damsmcfly.wakecamp.model.Playlist;
import com.damsmcfly.wakecamp.model.Tagger;
import com.damsmcfly.wakecamp.service.Images;
import com.damsmcfly.wakecamp.service.Playlists;

import java.util.ArrayList;
import java.util.List;

// Tracks of the current playlist: tapped, one is played; they can be moved, and deleted by a right swipe.
// The top bar chooses the playlist, or creates one.
class PlaylistPage extends Page implements SwipeToDelete.Reorder {
  private static final int NONE = -1;
  private final List<Playlist.Item> items = new ArrayList<>();
  private final TextView countTextView;
  private final View emptyTextView;
  private final ItemTouchHelper touchHelper;
  private final Spinner spinner;
  private final ImageButton shuffleButton;
  private String playlistId = "";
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
      final Playlist.Item item = items.get(position);
      final boolean isCurrent = (position == currentIndex);
      Images.show(holder.coverImageView, item.release.artworkUrl, Images.SMALL);
      holder.playingView.setVisibility(isCurrent ? View.VISIBLE : View.GONE);
      holder.titleTextView.setText(item.track.title);
      holder.titleTextView.setTextColor(activity.getColor(isCurrent ? R.color.accent_text : R.color.text));
      holder.artistTextView.setText(item.track.artist.isEmpty() ? item.release.artist : item.track.artist);
    }

    @Override
    public int getItemCount() {
      return items.size();
    }
  };

  PlaylistPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_queue, R.string.title_playlists);
    spinner = activity.findViewById(R.id.playlist_spinner);
    activity.findViewById(R.id.new_playlist_button).setOnClickListener(v -> askName(null));
    shuffleButton = view.findViewById(R.id.shuffle_button);
    shuffleButton.setOnClickListener(v -> activity.setShuffle(playlistId, !activity.isShuffled(playlistId)));
    view.findViewById(R.id.rename_playlist_button).setOnClickListener(v -> askName(Playlists.getInstance(activity).getCurrent()));
    view.findViewById(R.id.delete_playlist_button).setOnClickListener(v -> {
      final Playlists playlists = Playlists.getInstance(activity);
      final Playlist deleted = playlists.getCurrent();
      final int index = playlists.delete(deleted.id);
      activity.tellWithUndo(activity.getString(R.string.deleted, deleted.name), () -> playlists.restore(index, deleted));
    });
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

  @SuppressLint("NotifyDataSetChanged")
  @Override
  void onShow() {
    // Shown once dropped
    if (dragFrom != NONE) {
      return;
    }
    final Playlist playlist = Playlists.getInstance(activity).getCurrent();
    boolean isSame = playlist.id.equals(playlistId) && (playlist.items.size() == items.size());
    for (int i = 0; isSame && (i < items.size()); i++) {
      isSame = (playlist.items.get(i) == items.get(i));
    }
    final int newIndex = activity.getPlayingIndex(playlist.id);
    if (!isSame) {
      final boolean isOther = !playlist.id.equals(playlistId);
      playlistId = playlist.id;
      items.clear();
      items.addAll(playlist.items);
      currentIndex = newIndex;
      adapter.notifyDataSetChanged();
      if (isOther) {
        onOpen();
      }
    } else if (newIndex != currentIndex) {
      final int oldIndex = currentIndex;
      currentIndex = newIndex;
      notifyRow(oldIndex);
      notifyRow(newIndex);
    }
    final Playlists playlists = Playlists.getInstance(activity);
    Dropdown.fillPlaylists(spinner, playlists.getAll(), playlist.id, playlists::setCurrent);
    final boolean isShuffled = activity.isShuffled(playlistId);
    shuffleButton.setColorFilter(activity.getColor(isShuffled ? R.color.accent_text : R.color.text));
    shuffleButton.setAlpha(isShuffled ? 1f : 0.7f);
    shuffleButton.setContentDescription(activity.getString(isShuffled ? R.string.shuffle_on : R.string.shuffle_off));
    final int count = items.size();
    countTextView.setText(activity.getResources().getQuantityString(R.plurals.track_count, count, count));
    emptyTextView.setVisibility((count == 0) ? View.VISIBLE : View.GONE);
  }

  // Of a new playlist, or another name for this one
  private void askName(@Nullable Playlist renamed) {
    final View form = activity.getLayoutInflater().inflate(R.layout.dialog_playlist, null);
    final EditText nameEditText = form.findViewById(R.id.playlist_name_edit_text);
    nameEditText.setText((renamed == null) ? "" : renamed.name);
    UiUtils.showForm(activity, (renamed == null) ? R.string.new_playlist : R.string.rename_playlist, form, nameEditText, () -> {
      final String name = Tagger.clean(nameEditText.getText().toString());
      if (name.isEmpty()) {
        nameEditText.setError(activity.getString(R.string.name_missing));
        return false;
      }
      if (renamed == null) {
        Playlists.getInstance(activity).create(name);
      } else {
        Playlists.getInstance(activity).rename(renamed.id, name);
      }
      return true;
    });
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
    if (dragFrom != dragTo) {
      Playlists.getInstance(activity).moveItem(playlistId, items.get(dragTo).uid, dragTo);
    }
    dragFrom = NONE;
    // Once the list is at rest
    view.post(this::onShow);
  }

  private void play(int position) {
    if (position != RecyclerView.NO_POSITION) {
      activity.playPlaylist(playlistId, items.get(position).uid);
    }
  }

  private void delete(int position) {
    final Playlist.Item item = items.remove(position);
    adapter.notifyItemRemoved(position);
    if (position < currentIndex) {
      currentIndex--;
    } else if (position == currentIndex) {
      // Set by the player
      currentIndex = NONE;
    }
    final Playlists playlists = Playlists.getInstance(activity);
    final String id = playlistId;
    playlists.removeItem(id, item.uid);
    activity.tellWithUndo(activity.getString(R.string.deleted, item.track.title), () -> playlists.restoreItem(id, position, item));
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
