// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Playlist;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

// Fills drop-down lists
final class Dropdown {
  private Dropdown() {
  }

  // Android may also call the listener for the choice already made
  static void fill(@NonNull Spinner spinner, @NonNull List<String> labels, int chosen, @NonNull IntConsumer onChoice) {
    spinner.setOnItemSelectedListener(null);
    // Left alone if it is the same: it may be open
    if (!labels.equals(spinner.getTag())) {
      spinner.setTag(new ArrayList<>(labels));
      spinner.setAdapter(new ArrayAdapter<>(spinner.getContext(), R.layout.view_spinner_item, labels));
    }
    if (spinner.getSelectedItemPosition() != chosen) {
      spinner.setSelection(chosen, false);
    }
    spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
      @Override
      public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
        onChoice.accept(position);
      }

      @Override
      public void onNothingSelected(AdapterView<?> parent) {
      }
    });
  }

  static void fillPlaylists(@NonNull Spinner spinner, @NonNull List<Playlist> playlists, @NonNull String chosenId, @NonNull Consumer<String> onChoice) {
    final List<String> names = new ArrayList<>();
    int chosen = 0;
    for (final Playlist playlist : playlists) {
      if (playlist.id.equals(chosenId)) {
        chosen = names.size();
      }
      names.add(playlist.name);
    }
    fill(spinner, names, chosen, position -> {
      final String id = playlists.get(position).id;
      if (!id.equals(chosenId)) {
        onChoice.accept(id);
      }
    });
  }
}
