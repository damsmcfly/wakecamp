// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.Tagger;
import com.damsmcfly.wakescrobble.model.Track;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.Images;
import com.damsmcfly.wakescrobble.service.Library;
import com.damsmcfly.wakescrobble.service.PlayerService;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

// A release as a playlist: a tapped track is played, a pencil corrects its tags.
// A correction saves the release in the library.
class ReleasePage extends Page {
  private static final String LOG_TAG = ReleasePage.class.getSimpleName();
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ScrollView scrollView;
  private final View statusLayout;
  private final TextView statusTextView;
  private final View retryButton;
  private final ViewGroup tracksLayout;
  private final ImageButton actionButton;
  private String url = "";
  // From the library, or from Bandcamp if it isn't saved; never modified
  @Nullable
  private Release release = null;
  private boolean isSaved = false;
  // Just read from Bandcamp. Streams are not saved: the player reads them again.
  private boolean areStreamsKnown = false;
  // Media id of the current track of the player
  private String playingId = "";
  private int loadId = 0;

  ReleasePage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_release, R.string.title_release);
    scrollView = view.findViewById(R.id.release_scroll_view);
    statusLayout = view.findViewById(R.id.release_status_layout);
    statusTextView = view.findViewById(R.id.release_status_text_view);
    retryButton = view.findViewById(R.id.release_retry_button);
    tracksLayout = view.findViewById(R.id.release_tracks_layout);
    actionButton = view.findViewById(R.id.release_action_button);
    retryButton.setOnClickListener(v -> load());
    view.findViewById(R.id.release_web_button).setOnClickListener(v -> UiUtils.openWeb(activity, url));
    view.findViewById(R.id.release_play_button).setOnClickListener(v -> activity.play(url, 0));
    view.findViewById(R.id.release_queue_button).setOnClickListener(v -> {
      if (release != null) {
        activity.queue(url, release.title);
      }
    });
    actionButton.setOnClickListener(v -> onAction());
    view.findViewById(R.id.release_edit_title_button).setOnClickListener(v -> editTitle());
    view.findViewById(R.id.release_edit_artist_button).setOnClickListener(v -> editArtist());
    view.findViewById(R.id.release_split_button).setOnClickListener(v -> split());
  }

  void setRelease(@NonNull String newUrl) {
    if (newUrl.equals(url) && (release != null)) {
      return;
    }
    url = newUrl;
    release = null;
    isSaved = false;
    loadId++;
    scrollView.scrollTo(0, 0);
    // Otherwise shown by onShow
    if (Library.getInstance(activity).get(url) == null) {
      load();
    }
  }

  void setPlaying(@NonNull String mediaId) {
    if (!mediaId.equals(playingId)) {
      playingId = mediaId;
      showPlaying();
    }
  }

  @Override
  void onShow() {
    final Release saved = Library.getInstance(activity).get(url);
    // Deleted since: still shown
    final Release shown = (saved == null) ? release : saved;
    if ((shown != null) && ((shown != release) || (isSaved != (saved != null)))) {
      release = shown;
      isSaved = (saved != null);
      areStreamsKnown &= !isSaved;
      show(shown);
    }
    scrollView.setVisibility((release == null) ? View.GONE : View.VISIBLE);
    statusLayout.setVisibility((release == null) ? View.VISIBLE : View.GONE);
  }

  private void load() {
    final int id = ++loadId;
    final String loadedUrl = url;
    statusTextView.setText(R.string.loading);
    retryButton.setVisibility(View.GONE);
    executor.execute(() -> {
      Release loaded = null;
      try {
        loaded = Bandcamp.getRelease(loadedUrl);
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Release could not be read", exception);
      }
      final Release fresh = loaded;
      handler.post(() -> {
        if (id != loadId) {
          return;
        }
        if (fresh == null) {
          statusTextView.setText(R.string.save_failed);
          retryButton.setVisibility(View.VISIBLE);
          return;
        }
        release = fresh;
        areStreamsKnown = true;
        show(fresh);
        onShow();
      });
    });
  }

  private void show(@NonNull Release shown) {
    Images.show((ImageView) view.findViewById(R.id.release_cover), shown.artworkUrl, Images.LARGE);
    ((TextView) view.findViewById(R.id.release_title)).setText(shown.title);
    ((TextView) view.findViewById(R.id.release_artist)).setText(shown.artist);
    final List<String> details = new ArrayList<>();
    if (!shown.label.isEmpty()) {
      details.add(activity.getString(R.string.published_by, shown.label));
    }
    if (!shown.date.isEmpty()) {
      details.add(shown.date);
    }
    details.addAll(shown.tags);
    final TextView detailsTextView = view.findViewById(R.id.release_details_text_view);
    detailsTextView.setText(TextUtils.join(" · ", details));
    detailsTextView.setVisibility(details.isEmpty() ? View.GONE : View.VISIBLE);
    final boolean isPlayable = !areStreamsKnown || !shown.getPlayable().isEmpty();
    view.findViewById(R.id.release_buttons_layout).setVisibility(isPlayable ? View.VISIBLE : View.GONE);
    view.findViewById(R.id.release_no_stream).setVisibility(isPlayable ? View.GONE : View.VISIBLE);
    final ReleaseAdapter.Action action = !isSaved ? ReleaseAdapter.Action.SAVE :
      shown.isAlarm ? ReleaseAdapter.Action.ALARM_ON : ReleaseAdapter.Action.ALARM_OFF;
    actionButton.setImageResource(action.icon);
    actionButton.setColorFilter(activity.getColor(action.color));
    actionButton.setAlpha((action == ReleaseAdapter.Action.ALARM_OFF) ? 0.45f : 1f);
    actionButton.setContentDescription(activity.getString(action.description));
    // Tracks
    tracksLayout.removeAllViews();
    boolean isSplittable = false;
    for (final Track track : shown.tracks) {
      final View row = activity.getLayoutInflater().inflate(R.layout.row_track, tracksLayout, false);
      row.setTag(PlayerService.toMediaId(shown.url, track.id));
      ((TextView) row.findViewById(R.id.track_number)).setText((track.number > 0) ? String.valueOf(track.number) : "");
      ((TextView) row.findViewById(R.id.track_title)).setText(track.title);
      // Only what differs from the release
      final List<String> differences = new ArrayList<>();
      if (!track.artist.isEmpty() && !track.artist.equals(shown.artist)) {
        differences.add(track.artist);
      }
      if ((track.album != null) && !track.album.isEmpty()) {
        differences.add(track.album);
      }
      final TextView differencesTextView = row.findViewById(R.id.track_details);
      differencesTextView.setText(TextUtils.join(" · ", differences));
      differencesTextView.setVisibility(differences.isEmpty() ? View.GONE : View.VISIBLE);
      ((TextView) row.findViewById(R.id.track_duration)).setText((track.duration > 0) ? DateUtils.formatElapsedTime(track.duration) : "");
      final boolean isTrackPlayable = !areStreamsKnown || !track.streamUrl.isEmpty();
      row.findViewById(R.id.track_main).setAlpha(isTrackPlayable ? 1f : 0.45f);
      row.setOnClickListener(v -> {
        if (isTrackPlayable) {
          activity.play(shown.url, track.id);
        } else {
          activity.tell(activity.getString(R.string.no_stream));
        }
      });
      final View editButton = row.findViewById(R.id.track_edit_button);
      editButton.setContentDescription(activity.getString(R.string.edit, track.title));
      editButton.setOnClickListener(v -> editTrack(track.id));
      tracksLayout.addView(row);
      isSplittable |= (Tagger.split(track.title) != null);
    }
    view.findViewById(R.id.release_split_button).setVisibility(isSplittable ? View.VISIBLE : View.GONE);
    showPlaying();
  }

  private void showPlaying() {
    for (int i = 0; i < tracksLayout.getChildCount(); i++) {
      final View row = tracksLayout.getChildAt(i);
      final boolean isPlaying = playingId.equals(row.getTag());
      row.findViewById(R.id.track_playing).setVisibility(isPlaying ? View.VISIBLE : View.GONE);
      row.findViewById(R.id.track_number).setVisibility(isPlaying ? View.GONE : View.VISIBLE);
      ((TextView) row.findViewById(R.id.track_title)).setTextColor(activity.getColor(isPlaying ? R.color.accent_text : R.color.text));
      row.setSelected(isPlaying);
    }
  }

  // Saves it; once saved, wakes up to it or not
  private void onAction() {
    if (release == null) {
      return;
    }
    final Library library = Library.getInstance(activity);
    if (!isSaved) {
      library.put(release.copy());
      activity.tell(activity.getString(R.string.release_saved, release.title));
    } else {
      if (!release.isAlarm) {
        new AlarmSettings(activity).setSource(AlarmSettings.SOURCE_RELEASES);
      }
      library.setAlarm(release.url, !release.isAlarm);
    }
  }

  private void put(@NonNull Release corrected) {
    // Kept by the user from now on
    corrected.isAuto = false;
    if (!isSaved) {
      activity.tell(activity.getString(R.string.release_saved, corrected.title));
    }
    Library.getInstance(activity).put(corrected);
  }

  private void editTitle() {
    if (release == null) {
      return;
    }
    final Release corrected = release.copy();
    final View form = activity.getLayoutInflater().inflate(R.layout.dialog_name, null);
    final EditText nameEditText = form.findViewById(R.id.name_edit_text);
    final CheckBox singleCheckBox = form.findViewById(R.id.name_single_check_box);
    final CheckBox allCheckBox = form.findViewById(R.id.name_all_check_box);
    nameEditText.setText(corrected.title);
    singleCheckBox.setChecked(corrected.isSingle);
    boolean isSame = true;
    for (final Track track : corrected.tracks) {
      isSame &= (track.album == null);
    }
    allCheckBox.setChecked(isSame);
    showDialog(R.string.edit_release, form, nameEditText, () -> {
      final String title = getText(nameEditText);
      if (title.isEmpty()) {
        nameEditText.setError(activity.getString(R.string.name_missing));
        return false;
      }
      corrected.rename(title, singleCheckBox.isChecked(), allCheckBox.isChecked());
      put(corrected);
      return true;
    });
  }

  private void editArtist() {
    if (release == null) {
      return;
    }
    final Release corrected = release.copy();
    final View form = activity.getLayoutInflater().inflate(R.layout.dialog_name, null);
    final EditText nameEditText = form.findViewById(R.id.name_edit_text);
    final CheckBox allCheckBox = form.findViewById(R.id.name_all_check_box);
    form.findViewById(R.id.name_single_check_box).setVisibility(View.GONE);
    nameEditText.setText(corrected.artist);
    // Not proposed for a compilation, whose tracks have their own artists
    boolean isSame = true;
    for (final Track track : corrected.tracks) {
      isSame &= track.artist.isEmpty() || track.artist.equals(corrected.artist);
    }
    allCheckBox.setChecked(isSame);
    showDialog(R.string.edit_artist, form, nameEditText, () -> {
      final String artist = getText(nameEditText);
      if (artist.isEmpty()) {
        nameEditText.setError(activity.getString(R.string.name_missing));
        return false;
      }
      corrected.setArtist(artist, allCheckBox.isChecked());
      put(corrected);
      return true;
    });
  }

  private void editTrack(long trackId) {
    if (release == null) {
      return;
    }
    final Release corrected = release.copy();
    for (final Track track : corrected.tracks) {
      if (track.id == trackId) {
        final View form = activity.getLayoutInflater().inflate(R.layout.dialog_track, null);
        final EditText titleEditText = form.findViewById(R.id.track_title_edit_text);
        final EditText artistEditText = form.findViewById(R.id.track_artist_edit_text);
        final EditText albumEditText = form.findViewById(R.id.track_album_edit_text);
        titleEditText.setText(track.title);
        artistEditText.setText(track.artist.isEmpty() ? corrected.artist : track.artist);
        albumEditText.setText(corrected.getAlbum(track));
        showDialog(R.string.edit_track, form, titleEditText, () -> {
          final String title = getText(titleEditText);
          final String artist = getText(artistEditText);
          if (title.isEmpty() || artist.isEmpty()) {
            (title.isEmpty() ? titleEditText : artistEditText).setError(activity.getString(R.string.name_missing));
            return false;
          }
          track.title = title;
          track.artist = artist;
          corrected.setAlbum(track, getText(albumEditText));
          put(corrected);
          return true;
        });
        return;
      }
    }
  }

  // For compilations: "Artist - Title" typed in the titles
  private void split() {
    if (release == null) {
      return;
    }
    final Release corrected = release.copy();
    for (final Track track : corrected.tracks) {
      final String[] parts = Tagger.split(track.title);
      if (parts != null) {
        track.artist = parts[0];
        track.title = parts[1];
      }
    }
    put(corrected);
  }

  @NonNull
  private static String getText(@NonNull EditText editText) {
    return Tagger.clean(editText.getText().toString());
  }

  // Closed once saved; stays open if something is missing
  private void showDialog(int title, @NonNull View form, @NonNull EditText firstEditText, @NonNull BooleanSupplier onSave) {
    final AlertDialog dialog = new AlertDialog.Builder(activity)
      .setTitle(title)
      .setView(form)
      .setPositiveButton(R.string.save, null)
      .setNegativeButton(android.R.string.cancel, null)
      .create();
    dialog.show();
    firstEditText.setSelection(firstEditText.length());
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      if (onSave.getAsBoolean()) {
        dialog.dismiss();
      }
    });
  }
}
