// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.service.Library;

import java.util.ArrayList;
import java.util.List;

// Saved releases; the alarm button chooses those to wake up to, a right swipe deletes
class LibraryPage extends Page {
  private final ReleaseAdapter adapter;

  LibraryPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_library, R.string.title_library);
    adapter = new ReleaseAdapter(activity);
    final RecyclerView recyclerView = view.findViewById(R.id.library_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(adapter);
    SwipeToDelete.attach(recyclerView, position -> {
      final Library library = Library.getInstance(activity);
      final Release release = library.get(adapter.getRow(position).url);
      if (release != null) {
        final int index = library.remove(release.url);
        activity.tellWithUndo(activity.getString(R.string.deleted, release.title), () -> library.restore(index, release));
      }
    });
  }

  @Override
  void onShow() {
    final List<ReleaseAdapter.Row> rows = new ArrayList<>();
    for (final Release release : Library.getInstance(activity).getAll()) {
      final int count = release.tracks.size();
      final String tracks = activity.getResources().getQuantityString(R.plurals.track_count, count, count);
      rows.add(new ReleaseAdapter.Row(
        release.url,
        release.title,
        release.artist,
        release.isAuto ? activity.getString(R.string.found_by_alarm, tracks) : tracks,
        release.artworkUrl,
        true,
        release.isAlarm ? ReleaseAdapter.Action.ALARM_ON : ReleaseAdapter.Action.ALARM_OFF));
    }
    adapter.setRows(rows);
    view.findViewById(R.id.library_empty_text_view).setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
  }
}
