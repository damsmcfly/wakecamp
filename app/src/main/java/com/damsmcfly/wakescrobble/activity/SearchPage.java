// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.SearchQuery;
import com.damsmcfly.wakescrobble.model.SearchResult;
import com.damsmcfly.wakescrobble.model.Tag;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.SavedPages;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Releases of a Bandcamp page, or having all the chosen genres
class SearchPage extends Page {
  private static final String LOG_TAG = SearchPage.class.getSimpleName();
  private static final String[] GENRES = {
    "electronic", "ambient", "rock", "metal", "alternative", "hip-hop/rap", "experimental", "punk", "folk", "pop", "jazz",
    "soundtrack", "world", "acoustic", "funk", "r&b/soul", "classical", "reggae", "country", "blues", "latin", "devotional",
    "spoken word"};
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final EditText inputEditText;
  private final ViewGroup tagsLayout;
  private final View tagsScrollView;
  private final TextView statusTextView;
  private final Button moreButton;
  private final Button randomButton;
  private final ReleaseAdapter adapter;
  private final View sortRadioGroup;
  private final View bandLayout;
  private final ImageButton saveBandButton;
  // Artist or label listed, null otherwise
  private BandPage band = null;
  private SearchQuery query = new SearchQuery();
  private final List<SearchResult> results = new ArrayList<>();
  private String cursor = "";
  // Only the latest search is shown
  private int searchId = 0;

  SearchPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_search, R.string.title_search);
    inputEditText = view.findViewById(R.id.search_edit_text);
    tagsLayout = view.findViewById(R.id.tags_layout);
    tagsScrollView = view.findViewById(R.id.tags_scroll_view);
    statusTextView = view.findViewById(R.id.search_status_text_view);
    moreButton = view.findViewById(R.id.more_button);
    randomButton = view.findViewById(R.id.random_button);
    inputEditText.setOnEditorActionListener((textView, actionId, event) -> {
      if ((actionId == EditorInfo.IME_ACTION_SEARCH) || (actionId == EditorInfo.IME_NULL)) {
        addText();
        return true;
      }
      return false;
    });
    view.findViewById(R.id.search_button).setOnClickListener(v -> addText());
    final ViewGroup genresLayout = view.findViewById(R.id.genres_layout);
    for (final String genre : GENRES) {
      final TextView chip = newChip(genresLayout, genre);
      chip.setOnClickListener(v -> addTag(Tag.fromText(genre)));
    }
    // Order
    final RadioGroup radioGroup = view.findViewById(R.id.sort_radio_group);
    sortRadioGroup = radioGroup;
    radioGroup.check(R.id.sort_top_radio_button);
    radioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      query.sort = (checkedId == R.id.sort_new_radio_button) ? SearchQuery.SORT_NEW :
        (checkedId == R.id.sort_random_radio_button) ? SearchQuery.SORT_RANDOM : SearchQuery.SORT_TOP;
      search();
    });
    // Results
    adapter = new ReleaseAdapter(activity);
    final RecyclerView recyclerView = view.findViewById(R.id.search_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(adapter);
    moreButton.setOnClickListener(v -> load(cursor));
    randomButton.setOnClickListener(v -> activity.setRandomAlarm(query, results));
    bandLayout = view.findViewById(R.id.search_band_layout);
    saveBandButton = view.findViewById(R.id.save_band_button);
    saveBandButton.setOnClickListener(v -> {
      if (band != null) {
        SavedPages.getInstance(activity).add(0, band);
        activity.tell(activity.getString(R.string.page_saved, band.name));
      }
    });
    showTags();
    search();
  }

  @Override
  void onShow() {
    showResults();
  }

  private void showResults() {
    adapter.setRows(activity.toRows(results));
    // Artist or label found: may be saved
    bandLayout.setVisibility((band == null) ? View.GONE : View.VISIBLE);
    if (band != null) {
      SavedPagesPage.bind(bandLayout, band);
      final boolean isSaved = SavedPages.getInstance(activity).contains(band.url);
      saveBandButton.setImageResource(isSaved ? R.drawable.ic_done_white_24dp : R.drawable.ic_save_24dp);
      saveBandButton.setColorFilter(activity.getColor(isSaved ? R.color.accent_text : R.color.text));
      saveBandButton.setContentDescription(activity.getString(isSaved ? R.string.saved : R.string.save_page));
      saveBandButton.setEnabled(!isSaved);
    }
  }

  private void addTag(Tag tag) {
    if ((tag != null) && !query.tags.contains(tag)) {
      // Tags or page, not both
      query.url = "";
      query.tags.add(tag);
      showTags();
      search();
    }
  }

  // Link of a Bandcamp page, or its handle
  private void addText() {
    final SearchQuery inputQuery = SearchQuery.fromInput(inputEditText.getText().toString());
    if (inputQuery == null) {
      activity.tell(activity.getString(R.string.link_not_supported));
      return;
    }
    inputEditText.setText("");
    activity.hideKeyboard(inputEditText);
    query = inputQuery.with(query.sort);
    showTags();
    search();
  }

  private void showTags() {
    tagsLayout.removeAllViews();
    sortRadioGroup.setVisibility(query.url.isEmpty() ? View.VISIBLE : View.GONE);
    if (!query.url.isEmpty()) {
      final TextView chip = newChip(tagsLayout, query.getLabel() + "  ×");
      chip.setContentDescription(activity.getString(R.string.remove_tag, query.getLabel()));
      chip.setBackgroundResource(R.drawable.page_button_background);
      chip.setTextColor(activity.getColor(R.color.white));
      chip.setOnClickListener(v -> {
        query.url = "";
        showTags();
        search();
      });
    }
    for (final Tag tag : query.tags) {
      final TextView chip = newChip(tagsLayout, tag.name + "  ×");
      chip.setContentDescription(activity.getString(R.string.remove_tag, tag.name));
      chip.setBackgroundResource(R.drawable.page_button_background);
      chip.setTextColor(activity.getColor(R.color.white));
      chip.setOnClickListener(v -> {
        query.tags.remove(tag);
        showTags();
        search();
      });
    }
    tagsScrollView.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
  }

  @NonNull
  private TextView newChip(@NonNull ViewGroup parent, @NonNull String text) {
    final TextView chip = (TextView) activity.getLayoutInflater().inflate(R.layout.view_chip, parent, false);
    chip.setText(text);
    parent.addView(chip);
    return chip;
  }

  private void search() {
    results.clear();
    band = null;
    cursor = "";
    showResults();
    moreButton.setVisibility(View.GONE);
    randomButton.setVisibility(View.GONE);
    if (query.isEmpty()) {
      searchId++;
      statusTextView.setText(R.string.search_help);
    } else {
      load("");
    }
  }

  private void load(@NonNull String fromCursor) {
    final int id = ++searchId;
    final SearchQuery copy = query.with(query.sort);
    statusTextView.setText(R.string.searching);
    moreButton.setEnabled(false);
    executor.execute(() -> {
      try {
        final com.damsmcfly.wakescrobble.model.SearchPage answer = Bandcamp.search(copy, fromCursor);
        handler.post(() -> {
          if (id == searchId) {
            onResults(answer);
          }
        });
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Search failed", exception);
        handler.post(() -> {
          if (id == searchId) {
            moreButton.setEnabled(true);
            statusTextView.setText(copy.url.isEmpty() ? activity.getString(R.string.search_failed, exception.getMessage()) :
              activity.getString(R.string.page_failed, copy.getLabel()));
          }
        });
      }
    });
  }

  private void onResults(@NonNull com.damsmcfly.wakescrobble.model.SearchPage answer) {
    boolean isPlayable = false;
    for (final SearchResult result : answer.results) {
      boolean isKnown = false;
      for (final SearchResult other : results) {
        isKnown |= other.url.equals(result.url);
      }
      if (!isKnown) {
        results.add(result);
      }
    }
    for (final SearchResult result : results) {
      isPlayable |= result.isPlayable;
    }
    cursor = answer.cursor;
    band = answer.band;
    final int total = Math.max(answer.total, results.size());
    statusTextView.setText(results.isEmpty() ? activity.getString(R.string.search_nothing) :
      activity.getResources().getQuantityString(R.plurals.search_count, total, NumberFormat.getInstance().format(total)));
    moreButton.setEnabled(true);
    moreButton.setVisibility((cursor.isEmpty() || answer.results.isEmpty()) ? View.GONE : View.VISIBLE);
    randomButton.setVisibility(isPlayable ? View.VISIBLE : View.GONE);
    showResults();
  }
}
