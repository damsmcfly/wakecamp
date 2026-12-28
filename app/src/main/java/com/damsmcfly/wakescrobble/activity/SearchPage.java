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
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ConcatAdapter;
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

// Two searches, chosen in the top bar: by name or link, and by tags. Each keeps its results.
class SearchPage extends Page {
  private static final String LOG_TAG = SearchPage.class.getSimpleName();
  private static final int GENRE_ROWS = 3;
  private static final String[] GENRES = {
    "electronic", "ambient", "rock", "metal", "alternative", "hip-hop/rap", "experimental", "punk", "folk", "pop", "jazz",
    "soundtrack", "world", "acoustic", "funk", "r&b/soul", "classical", "reggae", "country", "blues", "latin", "devotional",
    "spoken word"};
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final RadioGroup modeRadioGroup;
  private final EditText inputEditText;
  private final View inputLayout;
  private final ViewGroup genresLayout;
  private final View genresScrollView;
  private final ViewGroup tagsLayout;
  private final View tagsScrollView;
  private final View sortRadioGroup;
  private final TextView statusTextView;
  private final Button moreButton;
  private final Button randomButton;
  private final RecyclerView recyclerView;
  private final ReleaseAdapter adapter;
  private final BandAdapter bandAdapter = new BandAdapter();
  private final Search pageSearch = new Search();
  private final Search tagSearch = new Search();
  // One of the two
  private Search search = pageSearch;

  SearchPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_search, R.string.title_search);
    modeRadioGroup = activity.findViewById(R.id.search_mode_radio_group);
    inputLayout = view.findViewById(R.id.search_input_layout);
    inputEditText = view.findViewById(R.id.search_edit_text);
    genresLayout = view.findViewById(R.id.genres_layout);
    genresScrollView = view.findViewById(R.id.genres_scroll_view);
    tagsLayout = view.findViewById(R.id.tags_layout);
    tagsScrollView = view.findViewById(R.id.tags_scroll_view);
    statusTextView = view.findViewById(R.id.search_status_text_view);
    moreButton = view.findViewById(R.id.more_button);
    randomButton = view.findViewById(R.id.random_button);
    modeRadioGroup.check(R.id.mode_search_radio_button);
    modeRadioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      activity.hideKeyboard(inputEditText);
      search = (checkedId == R.id.mode_tags_radio_button) ? tagSearch : pageSearch;
      show();
      scrollToTop();
    });
    // By name or link
    inputEditText.setOnEditorActionListener((textView, actionId, event) -> {
      if ((actionId == EditorInfo.IME_ACTION_SEARCH) || (actionId == EditorInfo.IME_NULL)) {
        searchText();
        return true;
      }
      return false;
    });
    view.findViewById(R.id.search_button).setOnClickListener(v -> searchText());
    // By tags
    final int perRow = (GENRES.length + GENRE_ROWS - 1) / GENRE_ROWS;
    for (int i = 0; i < GENRES.length; i++) {
      if (i % perRow == 0) {
        final LinearLayout row = new LinearLayout(activity);
        row.setPadding(0, 0, 0, Math.round(6 * activity.getResources().getDisplayMetrics().density));
        genresLayout.addView(row);
      }
      final Tag tag = Tag.fromText(GENRES[i]);
      final TextView chip = newChip((ViewGroup) genresLayout.getChildAt(i / perRow), GENRES[i]);
      chip.setTag(tag);
      chip.setOnClickListener(v -> toggle(tag));
    }
    final RadioGroup radioGroup = view.findViewById(R.id.sort_radio_group);
    sortRadioGroup = radioGroup;
    radioGroup.check(R.id.sort_top_radio_button);
    radioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      tagSearch.query.sort = (checkedId == R.id.sort_new_radio_button) ? SearchQuery.SORT_NEW :
        (checkedId == R.id.sort_random_radio_button) ? SearchQuery.SORT_RANDOM : SearchQuery.SORT_TOP;
      start(tagSearch);
    });
    // Results
    adapter = new ReleaseAdapter(activity);
    recyclerView = view.findViewById(R.id.search_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(activity));
    recyclerView.setAdapter(new ConcatAdapter(bandAdapter, adapter));
    moreButton.setOnClickListener(v -> load(search, search.cursor));
    randomButton.setOnClickListener(v -> activity.setRandomAlarm(search.query, search.results));
  }

  @Override
  void onShow() {
    show();
  }

  private void searchText() {
    final SearchQuery query = SearchQuery.fromInput(inputEditText.getText().toString());
    if (query == null) {
      activity.tell(activity.getString(R.string.link_not_supported));
      return;
    }
    activity.hideKeyboard(inputEditText);
    if (query.url.isEmpty()) {
      // Link of a tag
      inputEditText.setText("");
      tagSearch.query = query.with(tagSearch.query.sort);
      modeRadioGroup.check(R.id.mode_tags_radio_button);
      start(tagSearch);
    } else {
      pageSearch.query = query;
      start(pageSearch);
    }
  }

  private void toggle(@NonNull Tag tag) {
    if (!tagSearch.query.tags.remove(tag)) {
      tagSearch.query.tags.add(tag);
    }
    start(tagSearch);
  }

  // From the first results
  private void start(@NonNull Search started) {
    started.id++;
    started.results.clear();
    started.band = null;
    started.cursor = "";
    started.status = "";
    scrollToTop();
    if (started.query.isEmpty()) {
      show();
    } else {
      load(started, "");
    }
  }

  private void load(@NonNull Search loaded, @NonNull String fromCursor) {
    final int id = ++loaded.id;
    final SearchQuery query = loaded.query.with(loaded.query.sort);
    loaded.status = activity.getString(R.string.searching);
    loaded.isLoading = true;
    show();
    executor.execute(() -> {
      com.damsmcfly.wakescrobble.model.SearchPage found = null;
      String message = "";
      try {
        found = Bandcamp.search(query, fromCursor);
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Search failed", exception);
        message = query.url.isEmpty() ? activity.getString(R.string.search_failed, exception.getMessage()) :
          activity.getString(R.string.page_failed, query.getLabel());
      }
      final com.damsmcfly.wakescrobble.model.SearchPage answer = found;
      final String error = message;
      handler.post(() -> {
        // Only the latest search is shown
        if (id != loaded.id) {
          return;
        }
        loaded.isLoading = false;
        if (answer == null) {
          loaded.status = error;
        } else {
          loaded.add(answer);
          final int total = Math.max(answer.total, loaded.results.size());
          loaded.status = loaded.results.isEmpty() ? activity.getString(R.string.search_nothing) :
            activity.getResources().getQuantityString(R.plurals.search_count, total, NumberFormat.getInstance().format(total));
        }
        show();
      });
    });
  }

  private void show() {
    final boolean isTags = (search == tagSearch);
    inputLayout.setVisibility(isTags ? View.GONE : View.VISIBLE);
    genresScrollView.setVisibility(isTags ? View.VISIBLE : View.GONE);
    sortRadioGroup.setVisibility((isTags && !search.query.isEmpty()) ? View.VISIBLE : View.GONE);
    showTags();
    statusTextView.setText(!search.query.isEmpty() ? search.status : activity.getString(isTags ? R.string.tags_help : R.string.search_help));
    moreButton.setVisibility((search.cursor.isEmpty() || search.results.isEmpty()) ? View.GONE : View.VISIBLE);
    moreButton.setEnabled(!search.isLoading);
    boolean isPlayable = false;
    for (final SearchResult result : search.results) {
      isPlayable |= result.isPlayable;
    }
    randomButton.setVisibility(isPlayable ? View.VISIBLE : View.GONE);
    bandAdapter.setBand(search.band);
    adapter.setRows(activity.toRows(search.results));
  }

  private void showTags() {
    final List<Tag> tags = tagSearch.query.tags;
    tagsScrollView.setVisibility(((search == tagSearch) && !tags.isEmpty()) ? View.VISIBLE : View.GONE);
    for (int i = 0; i < genresLayout.getChildCount(); i++) {
      final ViewGroup row = (ViewGroup) genresLayout.getChildAt(i);
      for (int j = 0; j < row.getChildCount(); j++) {
        final TextView chip = (TextView) row.getChildAt(j);
        setChosen(chip, tags.contains((Tag) chip.getTag()));
      }
    }
    tagsLayout.removeAllViews();
    for (final Tag tag : tags) {
      final TextView chip = newChip(tagsLayout, tag.name + "  ×");
      chip.setContentDescription(activity.getString(R.string.remove_tag, tag.name));
      setChosen(chip, true);
      chip.setOnClickListener(v -> toggle(tag));
    }
  }

  private void setChosen(@NonNull TextView chip, boolean isChosen) {
    if (chip.isSelected() != isChosen) {
      chip.setSelected(isChosen);
      final int padding = chip.getPaddingLeft();
      chip.setBackgroundResource(isChosen ? R.drawable.page_button_background : R.drawable.input_background);
      chip.setPadding(padding, 0, padding, 0);
      chip.setTextColor(activity.getColor(isChosen ? R.color.on_accent : R.color.text));
    }
  }

  @NonNull
  private TextView newChip(@NonNull ViewGroup parent, @NonNull String text) {
    final TextView chip = (TextView) activity.getLayoutInflater().inflate(R.layout.view_chip, parent, false);
    chip.setText(text);
    parent.addView(chip);
    return chip;
  }

  private void scrollToTop() {
    recyclerView.scrollToPosition(0);
  }

  private static final class Search {
    private final List<SearchResult> results = new ArrayList<>();
    private SearchQuery query = new SearchQuery();
    // Artist or label whose releases these are, null otherwise
    @Nullable
    private BandPage band = null;
    private String cursor = "";
    private String status = "";
    private boolean isLoading = false;
    private int id = 0;

    private void add(@NonNull com.damsmcfly.wakescrobble.model.SearchPage answer) {
      for (final SearchResult result : answer.results) {
        boolean isKnown = false;
        for (final SearchResult other : results) {
          isKnown |= other.url.equals(result.url);
        }
        if (!isKnown) {
          results.add(result);
        }
      }
      cursor = answer.results.isEmpty() ? "" : answer.cursor;
      band = answer.band;
    }
  }

  // First result, when it is an artist or label: opens its page, and may be saved
  private final class BandAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    @Nullable
    private BandPage band = null;
    private boolean isSaved = false;

    private void setBand(@Nullable BandPage newBand) {
      final boolean isNowSaved = (newBand != null) && SavedPages.getInstance(activity).contains(newBand.url);
      if ((newBand == band) && (isNowSaved == isSaved)) {
        return;
      }
      final boolean had = (band != null);
      band = newBand;
      isSaved = isNowSaved;
      if (had && (band != null)) {
        notifyItemChanged(0);
      } else if (had) {
        notifyItemRemoved(0);
      } else {
        notifyItemInserted(0);
      }
    }

    @Override
    @NonNull
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      return new RecyclerView.ViewHolder(activity.getLayoutInflater().inflate(R.layout.row_band_result, parent, false)) {
      };
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
      final BandPage shown = band;
      if (shown == null) {
        return;
      }
      final int color = activity.getColor(R.color.on_accent);
      final View row = holder.itemView.findViewById(R.id.band_row);
      SavedPagesPage.bind(row, shown);
      ((TextView) row.findViewById(R.id.band_name)).setTextColor(color);
      ((TextView) row.findViewById(R.id.band_details)).setTextColor(color);
      row.setOnClickListener(v -> activity.openBand(shown, pageSearch.results));
      final ImageButton saveButton = holder.itemView.findViewById(R.id.save_band_button);
      saveButton.setImageResource(isSaved ? R.drawable.ic_done_white_24dp : R.drawable.ic_save_24dp);
      saveButton.setColorFilter(color);
      saveButton.setContentDescription(activity.getString(isSaved ? R.string.saved : R.string.save_page));
      saveButton.setEnabled(!isSaved);
      saveButton.setOnClickListener(v -> {
        SavedPages.getInstance(activity).add(0, shown);
        activity.tell(activity.getString(R.string.page_saved, shown.name));
      });
    }

    @Override
    public int getItemCount() {
      return (band == null) ? 0 : 1;
    }
  }
}
