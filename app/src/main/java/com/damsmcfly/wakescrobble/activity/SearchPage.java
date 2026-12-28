// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.Filter;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.SearchQuery;
import com.damsmcfly.wakescrobble.model.SearchResult;
import com.damsmcfly.wakescrobble.model.Tag;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.Library;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Bandcamp releases having all the chosen tags
class SearchPage extends Page {
  private static final String LOG_TAG = SearchPage.class.getSimpleName();
  private static final long SUGGESTION_DELAY_MS = 400;
  private static final String[] GENRES = {
    "electronic", "ambient", "rock", "metal", "alternative", "hip-hop/rap", "experimental", "punk", "folk", "pop", "jazz",
    "soundtrack", "world", "acoustic", "funk", "r&b/soul", "classical", "reggae", "country", "blues", "latin", "devotional",
    "spoken word"};
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final AutoCompleteTextView tagEditText;
  private final ViewGroup tagsLayout;
  private final View tagsScrollView;
  private final TextView statusTextView;
  private final Button moreButton;
  private final Button randomButton;
  private final ReleaseAdapter adapter;
  private final View sortRadioGroup;
  private SearchQuery query = new SearchQuery();
  private final List<SearchResult> results = new ArrayList<>();
  private String cursor = "";
  // Only the latest search and suggestions are shown
  private int searchId = 0;
  private int suggestionId = 0;
  private boolean isFirstShow = true;

  SearchPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_search, R.string.title_search);
    tagEditText = view.findViewById(R.id.tag_edit_text);
    tagsLayout = view.findViewById(R.id.tags_layout);
    tagsScrollView = view.findViewById(R.id.tags_scroll_view);
    statusTextView = view.findViewById(R.id.search_status_text_view);
    moreButton = view.findViewById(R.id.more_button);
    randomButton = view.findViewById(R.id.random_button);
    // Suggestions
    final TagAdapter tagAdapter = new TagAdapter();
    tagEditText.setAdapter(tagAdapter);
    tagEditText.setOnItemClickListener((parent, itemView, position, id) -> addTag(tagAdapter.getItem(position)));
    tagEditText.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence s, int start, int count, int after) {
      }

      @Override
      public void onTextChanged(CharSequence s, int start, int before, int count) {
      }

      @Override
      public void afterTextChanged(Editable text) {
        suggest(tagAdapter, text.toString().trim());
      }
    });
    tagEditText.setOnEditorActionListener((textView, actionId, event) -> {
      if ((actionId == EditorInfo.IME_ACTION_DONE) || (actionId == EditorInfo.IME_NULL)) {
        addText();
        return true;
      }
      return false;
    });
    view.findViewById(R.id.add_button).setOnClickListener(v -> addText());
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
    randomButton.setOnClickListener(v -> {
      final AlarmSettings settings = new AlarmSettings(activity);
      settings.setQuery(query, results);
      settings.setSource(AlarmSettings.SOURCE_SEARCH);
      activity.tell(activity.getString(
        query.url.isEmpty() ? R.string.search_random_set : R.string.search_random_page_set, query.getLabel()));
    });
    // Back to the search used by the alarm
    query = new AlarmSettings(activity).getQuery().with(SearchQuery.SORT_TOP);
    showTags();
  }

  @Override
  void onShow() {
    // Bandcamp is not asked before the page is opened
    if (isFirstShow) {
      isFirstShow = false;
      search();
    }
    showResults();
  }

  void showResults() {
    final List<ReleaseAdapter.Row> rows = new ArrayList<>();
    final Library library = Library.getInstance(activity);
    for (final SearchResult result : results) {
      final Release saved = library.get(result.url);
      rows.add(new ReleaseAdapter.Row(
        result.url,
        result.title,
        result.artist,
        result.isPlayable ? result.location : activity.getString(R.string.no_stream),
        result.artworkUrl,
        result.isPlayable,
        (saved != null) && saved.isAlarm,
        activity.isSaving(result.url)));
    }
    adapter.setRows(rows);
  }

  private void addTag(Tag tag) {
    tagEditText.setText("");
    if ((tag != null) && !query.tags.contains(tag)) {
      // Tags or page, not both
      query.url = "";
      query.tags.add(tag);
      showTags();
      search();
    }
  }

  // Tag, or link to a Bandcamp page
  private void addText() {
    final String text = tagEditText.getText().toString().trim();
    if (!SearchQuery.isLink(text)) {
      addTag(Tag.fromText(text));
      return;
    }
    final SearchQuery linkQuery = SearchQuery.fromLink(text);
    if (linkQuery == null) {
      activity.tell(activity.getString(R.string.link_not_supported));
      return;
    }
    tagEditText.setText("");
    query = linkQuery.with(query.sort);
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

  private void suggest(@NonNull TagAdapter tagAdapter, @NonNull String text) {
    final int id = ++suggestionId;
    if ((text.length() < 2) || SearchQuery.isLink(text)) {
      return;
    }
    handler.postDelayed(() -> {
      if (id != suggestionId) {
        return;
      }
      executor.execute(() -> {
        try {
          final List<Tag> tags = Bandcamp.suggestTags(text);
          handler.post(() -> {
            if (id == suggestionId) {
              tagAdapter.setTags(tags);
              if (tagEditText.hasFocus() && tagEditText.isAttachedToWindow() && !tags.isEmpty()) {
                tagEditText.showDropDown();
              }
            }
          });
        } catch (Exception exception) {
          // Any tag can be typed without suggestions
          Log.d(LOG_TAG, "No suggestions", exception);
        }
      });
    }, SUGGESTION_DELAY_MS);
  }

  private void search() {
    results.clear();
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
    final int total = Math.max(answer.total, results.size());
    statusTextView.setText(results.isEmpty() ? activity.getString(R.string.search_nothing) :
      activity.getResources().getQuantityString(R.plurals.search_count, total, NumberFormat.getInstance().format(total)));
    moreButton.setEnabled(true);
    moreButton.setVisibility((cursor.isEmpty() || answer.results.isEmpty()) ? View.GONE : View.VISIBLE);
    randomButton.setVisibility(isPlayable ? View.VISIBLE : View.GONE);
    showResults();
  }

  // Shows what Bandcamp suggests, as is
  private class TagAdapter extends ArrayAdapter<Tag> {
    private final Filter filter = new Filter() {
      @Override
      protected FilterResults performFiltering(CharSequence constraint) {
        return new FilterResults();
      }

      @Override
      protected void publishResults(CharSequence constraint, FilterResults filterResults) {
        notifyDataSetChanged();
      }
    };

    TagAdapter() {
      super(activity, R.layout.view_spinner_item, new ArrayList<>());
    }

    void setTags(@NonNull List<Tag> tags) {
      clear();
      addAll(tags);
    }

    @Override
    @NonNull
    public Filter getFilter() {
      return filter;
    }
  }
}
