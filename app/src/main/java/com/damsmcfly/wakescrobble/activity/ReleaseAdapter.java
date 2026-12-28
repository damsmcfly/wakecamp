// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Images;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

// Releases with a cover to play them, and buttons: to save them (search, pages), or to queue them,
// play them and wake up to them (library)
class ReleaseAdapter extends RecyclerView.Adapter<ReleaseAdapter.ViewHolder> {
  @NonNull
  private final Listener listener;
  private final List<Row> rows = new ArrayList<>();

  ReleaseAdapter(@NonNull Listener listener) {
    this.listener = listener;
  }

  void setRows(@NonNull List<Row> newRows) {
    final List<Row> oldRows = new ArrayList<>(rows);
    final DiffUtil.DiffResult difference = DiffUtil.calculateDiff(new DiffUtil.Callback() {
      @Override
      public int getOldListSize() {
        return oldRows.size();
      }

      @Override
      public int getNewListSize() {
        return newRows.size();
      }

      @Override
      public boolean areItemsTheSame(int oldPosition, int newPosition) {
        return oldRows.get(oldPosition).url.equals(newRows.get(newPosition).url);
      }

      @Override
      public boolean areContentsTheSame(int oldPosition, int newPosition) {
        return oldRows.get(oldPosition).isSame(newRows.get(newPosition));
      }
    });
    rows.clear();
    rows.addAll(newRows);
    difference.dispatchUpdatesTo(this);
  }

  @Override
  @NonNull
  public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.row_release, parent, false));
  }

  @Override
  public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
    holder.bind(rows.get(position));
  }

  @NonNull
  Row getRow(int position) {
    return rows.get(position);
  }

  @Override
  public int getItemCount() {
    return rows.size();
  }

  interface Listener {
    void onOpen(@NonNull String url);

    void onPlay(@NonNull String url);

    void onQueue(@NonNull Row row);

    // Button at the end of the row
    void onAction(@NonNull Row row);
  }

  // Button at the end of the row
  enum Action {
    NONE(0, 0, 0),
    SAVE(R.drawable.ic_save_24dp, R.string.save_release, R.color.text),
    SAVING(R.drawable.ic_save_24dp, R.string.saving, R.color.text),
    SAVED(R.drawable.ic_done_white_24dp, R.string.saved, R.color.accent_text),
    ALARM_OFF(R.drawable.ic_alarm_white_24dp, R.string.use_as_alarm, R.color.text),
    ALARM_ON(R.drawable.ic_alarm_white_24dp, R.string.alarm_release_on, R.color.accent_text);

    final int icon;
    final int description;
    final int color;

    // Row of the library
    boolean isForAlarm() {
      return (this == ALARM_OFF) || (this == ALARM_ON);
    }

    Action(int icon, int description, int color) {
      this.icon = icon;
      this.description = description;
      this.color = color;
    }
  }

  static final class Row {
    @NonNull
    final String url;
    @NonNull
    final String title;
    @NonNull
    final String artist;
    @NonNull
    final String details;
    @NonNull
    final String artworkUrl;
    final boolean isPlayable;
    @NonNull
    final Action action;

    Row(@NonNull String url, @NonNull String title, @NonNull String artist, @NonNull String details,
        @NonNull String artworkUrl, boolean isPlayable, @NonNull Action action) {
      this.url = url;
      this.title = title;
      this.artist = artist;
      this.details = details;
      this.artworkUrl = artworkUrl;
      this.isPlayable = isPlayable;
      this.action = action;
    }

    boolean isSame(@NonNull Row other) {
      return Objects.equals(title, other.title) && Objects.equals(artist, other.artist) && Objects.equals(details, other.details) &&
        Objects.equals(artworkUrl, other.artworkUrl) && (isPlayable == other.isPlayable) && (action == other.action);
    }
  }

  class ViewHolder extends RecyclerView.ViewHolder {
    private final ImageView coverImageView;
    private final View playView;
    private final TextView titleTextView;
    private final TextView artistTextView;
    private final TextView detailsTextView;
    private final View queueButton;
    private final View playButton;
    private final ImageButton actionButton;

    ViewHolder(@NonNull View view) {
      super(view);
      coverImageView = view.findViewById(R.id.row_cover);
      playView = view.findViewById(R.id.row_play);
      titleTextView = view.findViewById(R.id.row_title);
      artistTextView = view.findViewById(R.id.row_artist);
      detailsTextView = view.findViewById(R.id.row_details);
      queueButton = view.findViewById(R.id.row_queue_button);
      playButton = view.findViewById(R.id.row_play_button);
      actionButton = view.findViewById(R.id.row_action);
    }

    void bind(@NonNull Row row) {
      Images.show(coverImageView, row.artworkUrl, Images.SMALL);
      titleTextView.setText(row.title);
      artistTextView.setText(row.artist);
      detailsTextView.setText(row.details);
      detailsTextView.setVisibility(row.details.isEmpty() ? View.GONE : View.VISIBLE);
      final boolean isLibrary = row.action.isForAlarm();
      queueButton.setVisibility(isLibrary ? View.VISIBLE : View.GONE);
      playButton.setVisibility(isLibrary ? View.VISIBLE : View.GONE);
      queueButton.setOnClickListener(v -> listener.onQueue(row));
      playButton.setOnClickListener(v -> listener.onPlay(row.url));
      // Not twice
      playView.setVisibility((row.isPlayable && !isLibrary) ? View.VISIBLE : View.GONE);
      coverImageView.setOnClickListener(row.isPlayable ? v -> listener.onPlay(row.url) : null);
      coverImageView.setClickable(row.isPlayable);
      final boolean isDimmed = (row.action == Action.SAVING) || (row.action == Action.ALARM_OFF);
      actionButton.setVisibility((row.action == Action.NONE) ? View.INVISIBLE : View.VISIBLE);
      if (row.action != Action.NONE) {
        actionButton.setImageResource(row.action.icon);
        actionButton.setColorFilter(actionButton.getContext().getColor(row.action.color));
        actionButton.setContentDescription(actionButton.getContext().getString(row.action.description));
      }
      actionButton.setAlpha(isDimmed ? 0.45f : 1f);
      actionButton.setOnClickListener(((row.action == Action.SAVING) || (row.action == Action.SAVED)) ? null : v -> listener.onAction(row));
      itemView.setOnClickListener(v -> listener.onOpen(row.url));
    }
  }
}
