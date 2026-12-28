// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.Tagger;
import com.damsmcfly.wakescrobble.model.Track;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.Images;
import com.damsmcfly.wakescrobble.service.Library;
import com.damsmcfly.wakescrobble.service.Settings;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Tags of a release, exactly as they are scrobbled; they can be corrected
public class ReleaseActivity extends AppCompatActivity {
  static final String EXTRA_URL = "url";
  private static final String LOG_TAG = ReleaseActivity.class.getSimpleName();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final List<View> trackViews = new ArrayList<>();
  private EditText artistEditText;
  private EditText albumEditText;
  private CheckBox alarmCheckBox;
  @Nullable
  private Release release;

  @Override
  protected void onCreate(@Nullable Bundle savedInstanceState) {
    Settings.applyTheme(this);
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_release);
    UiUtils.applyInsets(findViewById(R.id.release));
    artistEditText = findViewById(R.id.release_artist_edit_text);
    albumEditText = findViewById(R.id.release_album_edit_text);
    alarmCheckBox = findViewById(R.id.release_alarm_check_box);
    final String url = getIntent().getStringExtra(EXTRA_URL);
    if (url == null) {
      finish();
      return;
    }
    findViewById(R.id.release_web_button).setOnClickListener(v -> UiUtils.openWeb(this, url));
    findViewById(R.id.release_save_button).setOnClickListener(v -> save());
    findViewById(R.id.release_split_button).setOnClickListener(v -> split());
    findViewById(R.id.release_remove_button).setOnClickListener(v -> {
      Library.getInstance(this).remove(url);
      finish();
    });
    final Release saved = Library.getInstance(this).get(url);
    findViewById(R.id.release_remove_button).setVisibility((saved == null) ? View.GONE : View.VISIBLE);
    if (saved != null) {
      show(saved.copy());
      return;
    }
    executor.execute(() -> {
      try {
        final Release fresh = Bandcamp.getRelease(url);
        handler.post(() -> show(fresh));
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Release could not be read", exception);
        handler.post(() -> ((TextView) findViewById(R.id.release_status_text_view)).setText(R.string.save_failed));
      }
    });
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    executor.shutdown();
  }

  private void show(@NonNull Release shown) {
    if (isDestroyed()) {
      return;
    }
    release = shown;
    findViewById(R.id.release_status_text_view).setVisibility(View.GONE);
    findViewById(R.id.release_content).setVisibility(View.VISIBLE);
    Images.show((ImageView) findViewById(R.id.release_cover), shown.artworkUrl, Images.LARGE);
    artistEditText.setText(shown.artist);
    albumEditText.setText(shown.getAlbum());
    alarmCheckBox.setChecked(shown.isAlarm);
    final List<String> details = new ArrayList<>();
    if (!shown.label.isEmpty()) {
      details.add(getString(R.string.published_by, shown.label));
    }
    if (!shown.date.isEmpty()) {
      details.add(shown.date);
    }
    details.addAll(shown.tags);
    ((TextView) findViewById(R.id.release_details_text_view)).setText(TextUtils.join(" · ", details));
    final ViewGroup tracksLayout = findViewById(R.id.release_tracks_layout);
    boolean isSplittable = false;
    for (final Track track : shown.tracks) {
      final View trackView = getLayoutInflater().inflate(R.layout.row_track, tracksLayout, false);
      ((TextView) trackView.findViewById(R.id.track_number)).setText((track.number > 0) ? String.valueOf(track.number) : "");
      ((EditText) trackView.findViewById(R.id.track_title)).setText(track.title);
      ((EditText) trackView.findViewById(R.id.track_artist)).setText(track.artist);
      tracksLayout.addView(trackView);
      trackViews.add(trackView);
      isSplittable |= (Tagger.split(track.title) != null);
    }
    findViewById(R.id.release_split_button).setVisibility(isSplittable ? View.VISIBLE : View.GONE);
  }

  // For compilations: "Artist - Title" typed in the titles
  private void split() {
    for (final View trackView : trackViews) {
      final EditText titleEditText = trackView.findViewById(R.id.track_title);
      final String[] parts = Tagger.split(titleEditText.getText().toString());
      if (parts != null) {
        ((EditText) trackView.findViewById(R.id.track_artist)).setText(parts[0]);
        titleEditText.setText(parts[1]);
      }
    }
  }

  private void save() {
    if (release == null) {
      return;
    }
    final String artist = Tagger.clean(artistEditText.getText().toString());
    final String album = Tagger.clean(albumEditText.getText().toString());
    if (artist.isEmpty()) {
      Snackbar.make(findViewById(R.id.release), R.string.artist_missing, Snackbar.LENGTH_LONG).show();
      return;
    }
    release.artist = artist;
    // Without album, a release is a single
    release.isSingle = album.isEmpty();
    if (!album.isEmpty()) {
      release.title = album;
    }
    for (int i = 0; i < trackViews.size(); i++) {
      final Track track = release.tracks.get(i);
      final String title = Tagger.clean(((EditText) trackViews.get(i).findViewById(R.id.track_title)).getText().toString());
      final String trackArtist = Tagger.clean(((EditText) trackViews.get(i).findViewById(R.id.track_artist)).getText().toString());
      // Emptied: as before for the title, the release's one for the artist
      track.title = title.isEmpty() ? track.title : title;
      track.artist = trackArtist.isEmpty() ? artist : trackArtist;
    }
    if (alarmCheckBox.isChecked() && !release.isAlarm) {
      new AlarmSettings(this).setSource(AlarmSettings.SOURCE_RELEASES);
    }
    release.isAlarm = alarmCheckBox.isChecked();
    release.isAuto = false;
    Library.getInstance(this).put(release);
    finish();
  }
}
