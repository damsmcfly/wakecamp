// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.SearchResult;
import com.damsmcfly.wakescrobble.service.Bandcamp;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Releases of an artist or label
class BandReleasesPage extends Page {
  private static final String LOG_TAG = BandReleasesPage.class.getSimpleName();
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ReleaseAdapter adapter;
  private final RecyclerView recyclerView;
  private final TextView statusTextView;
  private final View retryButton;
  private final View randomButton;
  private final List<SearchResult> results = new ArrayList<>();
  @Nullable
  private BandPage band = null;
  private int loadId = 0;

  BandReleasesPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_band, R.string.title_pages);
    adapter = new ReleaseAdapter(activity);
    recyclerView = view.findViewById(R.id.band_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(adapter);
    statusTextView = view.findViewById(R.id.band_status_text_view);
    retryButton = view.findViewById(R.id.band_retry_button);
    retryButton.setOnClickListener(v -> load());
    randomButton = view.findViewById(R.id.band_random_button);
    randomButton.setOnClickListener(v -> {
      if (band != null) {
        activity.setRandomAlarm(band.toQuery(), results);
      }
    });
  }

  @Override
  @NonNull
  String getTitle() {
    return (band == null) ? super.getTitle() : band.name;
  }

  // With its releases if they were just found
  void setBand(@NonNull BandPage newBand, @Nullable List<SearchResult> found) {
    // Opened again: already here
    if ((band != null) && band.url.equals(newBand.url) && !results.isEmpty()) {
      return;
    }
    band = newBand;
    results.clear();
    recyclerView.scrollToPosition(0);
    if (found == null) {
      load();
    } else {
      loadId++;
      showResults(found);
    }
  }

  private void showResults(@NonNull List<SearchResult> found) {
    results.addAll(found);
    statusTextView.setText(activity.getResources().getQuantityString(
      R.plurals.search_count, results.size(), NumberFormat.getInstance().format(results.size())));
    retryButton.setVisibility(View.GONE);
    randomButton.setVisibility(View.VISIBLE);
    onShow();
  }

  private void load() {
    if (band == null) {
      return;
    }
    final BandPage loadedBand = band;
    final int id = ++loadId;
    statusTextView.setText(R.string.loading);
    retryButton.setVisibility(View.GONE);
    randomButton.setVisibility(View.GONE);
    onShow();
    executor.execute(() -> {
      List<SearchResult> loaded = null;
      try {
        loaded = Bandcamp.search(loadedBand.toQuery(), "").results;
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Page could not be read", exception);
      }
      final List<SearchResult> answer = loaded;
      handler.post(() -> {
        if (id != loadId) {
          return;
        }
        if (answer == null) {
          statusTextView.setText(activity.getString(R.string.page_failed, loadedBand.getAddress()));
          retryButton.setVisibility(View.VISIBLE);
          return;
        }
        showResults(answer);
      });
    });
  }

  @Override
  void onShow() {
    adapter.setRows(activity.toRows(results));
  }
}
