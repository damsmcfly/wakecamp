// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.SearchResult;
import com.damsmcfly.wakescrobble.service.Images;
import com.damsmcfly.wakescrobble.service.SavedPages;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;

// Saved artists and labels, A to Z; tapped, one lists its releases; a right swipe deletes
class SavedPagesPage extends Page {
  private final List<BandPage> bands = new ArrayList<>();
  private final RecyclerView.Adapter<RowHolder> adapter = new RecyclerView.Adapter<RowHolder>() {
    @Override
    @NonNull
    public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      return new RowHolder(activity.getLayoutInflater().inflate(R.layout.row_band, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RowHolder holder, int position) {
      final BandPage band = bands.get(position);
      bind(activity, holder.itemView, band, null);
    }

    @Override
    public int getItemCount() {
      return bands.size();
    }
  };

  SavedPagesPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_library, R.string.title_pages);
    ((TextView) view.findViewById(R.id.library_empty_text_view)).setText(R.string.pages_empty);
    final RecyclerView recyclerView = view.findViewById(R.id.library_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(adapter);
    SwipeToDelete.attach(recyclerView, position -> {
      final SavedPages savedPages = SavedPages.getInstance(activity);
      final BandPage band = bands.get(position);
      final int index = savedPages.remove(band.url);
      activity.tellWithUndo(activity.getString(R.string.deleted, band.name), () -> savedPages.add(index, band));
    });
  }

  // Row of an artist or label, also at the top of the search results
  // With its releases if they are known
  static void bind(@NonNull MainActivity activity, @NonNull View row, @NonNull BandPage band, @Nullable List<SearchResult> releases) {
    row.setOnClickListener(v -> activity.openBand(band, releases));
    row.findViewById(R.id.band_add_button).setOnClickListener(v -> activity.addToPlaylist(band, releases));
    row.findViewById(R.id.band_play_button).setOnClickListener(v -> activity.play(band, releases));
    Images.show((ImageView) row.findViewById(R.id.band_image), band.imageUrl, Images.SMALL);
    ((TextView) row.findViewById(R.id.band_name)).setText(band.name);
    ((TextView) row.findViewById(R.id.band_details)).setText(
      band.location.isEmpty() ? band.getAddress() : (band.location + " · " + band.getAddress()));
  }

  @Override
  void onShow() {
    bands.clear();
    bands.addAll(SavedPages.getInstance(activity).getAll());
    // A to Z, whatever the case and accents
    final Collator collator = Collator.getInstance();
    collator.setStrength(Collator.PRIMARY);
    bands.sort((a, b) -> collator.compare(a.name, b.name));
    adapter.notifyDataSetChanged();
    view.findViewById(R.id.library_empty_text_view).setVisibility(bands.isEmpty() ? View.VISIBLE : View.GONE);
  }

  private static final class RowHolder extends RecyclerView.ViewHolder {
    RowHolder(@NonNull View view) {
      super(view);
    }
  }
}
