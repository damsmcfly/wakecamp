// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.Manifest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.SearchResult;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.SavedPages;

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
  private final SwitchCompat mineSwitch;
  @NonNull
  private final ActivityResultLauncher<String> filesLauncher;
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
    // Files of a former installation can be used again; works without
    filesLauncher = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> setMine(true));
    mineSwitch = view.findViewById(R.id.band_mine_switch);
    mineSwitch.setOnClickListener(v -> {
      if (mineSwitch.isChecked()) {
        // Until it is confirmed
        mineSwitch.setChecked(false);
        new AlertDialog.Builder(activity)
          .setTitle(R.string.my_music)
          .setMessage(R.string.my_music_text)
          .setPositiveButton(R.string.my_music_confirm, (dialog, which) -> filesLauncher.launch(
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE))
          .setNegativeButton(android.R.string.cancel, null)
          .show();
      } else {
        setMine(false);
      }
    });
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
    // Maybe new ones
    if (isMine()) {
      setMine(true);
    }
    onShow();
  }

  private boolean isMine() {
    final BandPage saved = (band == null) ? null : SavedPages.getInstance(activity).get(band.url);
    return (saved != null) && saved.isMine;
  }

  private void setMine(boolean isMine) {
    if (band == null) {
      return;
    }
    final List<String> urls = new ArrayList<>();
    for (final SearchResult result : results) {
      urls.add(result.url);
    }
    SavedPages.getInstance(activity).setMine(band, isMine, urls);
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
    mineSwitch.setChecked(isMine());
    mineSwitch.setVisibility(results.isEmpty() ? View.GONE : View.VISIBLE);
  }
}
