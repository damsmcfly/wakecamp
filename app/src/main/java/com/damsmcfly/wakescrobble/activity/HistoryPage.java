// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.Context;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Listen;
import com.damsmcfly.wakescrobble.service.History;
import com.damsmcfly.wakescrobble.service.Images;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

// Tracks listened to; tapped, one opens the playing card
class HistoryPage extends Page {
  private final List<Listen> listens = new ArrayList<>();
  private final RecyclerView.Adapter<RowHolder> adapter = new RecyclerView.Adapter<RowHolder>() {
    @Override
    @NonNull
    public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      return new RowHolder(activity.getLayoutInflater().inflate(R.layout.row_history, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RowHolder holder, int position) {
      final Listen listen = listens.get(position);
      Images.show(holder.coverImageView, listen.artworkUrl, Images.SMALL);
      holder.titleTextView.setText(listen.title);
      holder.artistTextView.setText(listen.album.isEmpty() ? listen.artist : (listen.artist + " – " + listen.album));
      holder.timeTextView.setText(formatTime(activity, listen.startedAt * 1000));
      holder.itemView.setOnClickListener(v -> activity.getPlayingCard().showPast(listen));
    }

    @Override
    public int getItemCount() {
      return listens.size();
    }
  };

  HistoryPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_history, R.string.title_history);
    final RecyclerView recyclerView = view.findViewById(R.id.history_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(adapter);
    SwipeToDelete.attach(recyclerView, position -> {
      final History history = History.getInstance(activity);
      final Listen listen = listens.get(position);
      history.remove(listen);
      activity.tellWithUndo(activity.getString(R.string.deleted, listen.title), () -> history.restore(Collections.singletonList(listen)));
    });
    view.findViewById(R.id.history_clear_button).setOnClickListener(v -> {
      final History history = History.getInstance(activity);
      final List<Listen> cleared = history.getAll();
      history.clear();
      activity.tellWithUndo(activity.getString(R.string.history_cleared), () -> history.restore(cleared));
    });
  }

  @Override
  void onShow() {
    listens.clear();
    listens.addAll(History.getInstance(activity).getAll());
    adapter.notifyDataSetChanged();
    view.findViewById(R.id.history_empty_text_view).setVisibility(listens.isEmpty() ? View.VISIBLE : View.GONE);
    view.findViewById(R.id.history_clear_button).setVisibility(listens.isEmpty() ? View.GONE : View.VISIBLE);
  }

  // Time, plus the date when not today
  @NonNull
  static String formatTime(@NonNull Context context, long time) {
    final Date date = new Date(time);
    final String clock = DateFormat.getTimeFormat(context).format(date);
    return DateUtils.isToday(time) ? clock : clock + "  " + DateFormat.getDateFormat(context).format(date);
  }

  private static final class RowHolder extends RecyclerView.ViewHolder {
    final ImageView coverImageView;
    final TextView titleTextView;
    final TextView artistTextView;
    final TextView timeTextView;

    RowHolder(@NonNull View view) {
      super(view);
      coverImageView = view.findViewById(R.id.history_cover);
      titleTextView = view.findViewById(R.id.history_title);
      artistTextView = view.findViewById(R.id.history_artist);
      timeTextView = view.findViewById(R.id.history_time);
    }
  }
}
