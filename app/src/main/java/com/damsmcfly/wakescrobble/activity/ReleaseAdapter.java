// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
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

// Releases with a cover to play them and a box to wake up to them: search results and saved releases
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

  @Override
  public int getItemCount() {
    return rows.size();
  }

  interface Listener {
    void onOpen(@NonNull String url);

    void onPlay(@NonNull String url);

    void onCheck(@NonNull String url, boolean isChecked);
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
    final boolean isChecked;
    // Being saved
    final boolean isBusy;

    Row(@NonNull String url, @NonNull String title, @NonNull String artist, @NonNull String details,
        @NonNull String artworkUrl, boolean isPlayable, boolean isChecked, boolean isBusy) {
      this.url = url;
      this.title = title;
      this.artist = artist;
      this.details = details;
      this.artworkUrl = artworkUrl;
      this.isPlayable = isPlayable;
      this.isChecked = isChecked;
      this.isBusy = isBusy;
    }

    boolean isSame(@NonNull Row other) {
      return Objects.equals(title, other.title) && Objects.equals(artist, other.artist) && Objects.equals(details, other.details) &&
        Objects.equals(artworkUrl, other.artworkUrl) && (isPlayable == other.isPlayable) && (isChecked == other.isChecked) &&
        (isBusy == other.isBusy);
    }
  }

  class ViewHolder extends RecyclerView.ViewHolder {
    private final ImageView coverImageView;
    private final View playView;
    private final TextView titleTextView;
    private final TextView artistTextView;
    private final TextView detailsTextView;
    private final CheckBox checkBox;

    ViewHolder(@NonNull View view) {
      super(view);
      coverImageView = view.findViewById(R.id.row_cover);
      playView = view.findViewById(R.id.row_play);
      titleTextView = view.findViewById(R.id.row_title);
      artistTextView = view.findViewById(R.id.row_artist);
      detailsTextView = view.findViewById(R.id.row_details);
      checkBox = view.findViewById(R.id.row_check);
    }

    void bind(@NonNull Row row) {
      Images.show(coverImageView, row.artworkUrl, Images.SMALL);
      titleTextView.setText(row.title);
      artistTextView.setText(row.artist);
      detailsTextView.setText(row.details);
      detailsTextView.setVisibility(row.details.isEmpty() ? View.GONE : View.VISIBLE);
      playView.setVisibility(row.isPlayable ? View.VISIBLE : View.GONE);
      coverImageView.setOnClickListener(row.isPlayable ? v -> listener.onPlay(row.url) : null);
      coverImageView.setClickable(row.isPlayable);
      checkBox.setOnCheckedChangeListener(null);
      checkBox.setChecked(row.isChecked || row.isBusy);
      checkBox.setEnabled(!row.isBusy && (row.isPlayable || row.isChecked));
      checkBox.setOnCheckedChangeListener((button, isChecked) -> listener.onCheck(row.url, isChecked));
      itemView.setOnClickListener(v -> listener.onOpen(row.url));
    }
  }
}
