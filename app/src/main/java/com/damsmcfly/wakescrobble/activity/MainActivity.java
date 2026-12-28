// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import androidx.media3.session.SessionToken;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.service.AlarmService;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.Images;
import com.damsmcfly.wakescrobble.service.Library;
import com.damsmcfly.wakescrobble.service.PlayerService;
import com.google.android.material.snackbar.Snackbar;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Four tabs above the player: alarm, search, releases, scrobbling
public class MainActivity extends AppCompatActivity implements ReleaseAdapter.Listener {
  private static final String LOG_TAG = MainActivity.class.getSimpleName();
  private static final String KEY_TAB = "tab";
  private static final int[] TABS = {R.id.nav_alarm, R.id.nav_search, R.id.nav_library, R.id.nav_scrobble};
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  // Releases being read to be saved
  private final Set<String> saving = new HashSet<>();
  private final Runnable libraryListener = this::showPage;
  private Page[] pages;
  private int tab = 0;
  private boolean isVisible = false;
  private ViewGroup contentView;
  private View playerView;
  private ImageView playerCoverImageView;
  private TextView playerTitleTextView;
  private TextView playerArtistTextView;
  private ImageButton playButton;
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  @Nullable
  private MediaController controller;
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
      showPlayer();
    }
  };

  @Override
  protected void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_main);
    UiUtils.applyInsets(findViewById(R.id.main));
    contentView = findViewById(R.id.content);
    pages = new Page[]{new AlarmPage(this), new SearchPage(this), new LibraryPage(this), new ScrobblePage(this)};
    for (int i = 0; i < TABS.length; i++) {
      final int index = i;
      findViewById(TABS[i]).setOnClickListener(v -> setTab(index));
    }
    playerView = findViewById(R.id.player);
    playerCoverImageView = findViewById(R.id.player_cover);
    playerTitleTextView = findViewById(R.id.player_title);
    playerArtistTextView = findViewById(R.id.player_artist);
    playButton = findViewById(R.id.player_play);
    playButton.setOnClickListener(v -> {
      if (controller == null) {
        return;
      }
      if (controller.getPlayWhenReady() && (controller.getPlaybackState() != Player.STATE_ENDED) &&
        (controller.getPlaybackState() != Player.STATE_IDLE)) {
        controller.pause();
        return;
      }
      if (controller.getPlaybackState() == Player.STATE_ENDED) {
        controller.seekTo(0, 0);
      }
      controller.prepare();
      controller.play();
    });
    findViewById(R.id.player_next).setOnClickListener(v -> {
      if (controller != null) {
        controller.seekToNextMediaItem();
      }
    });
    // Alarm screen, also when Android doesn't open it (phone in use, notifications off)
    AlarmService.isRinging().observe(this, isRinging -> {
      if (isRinging) {
        startActivity(new Intent(this, AlarmRingingActivity.class));
      }
    });
    setTab((savedInstanceState == null) ? 0 : savedInstanceState.getInt(KEY_TAB));
  }

  @Override
  protected void onSaveInstanceState(@NonNull Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt(KEY_TAB, tab);
  }

  @Override
  protected void onStart() {
    super.onStart();
    isVisible = true;
    Library.getInstance(this).addListener(libraryListener);
    showPage();
    final ListenableFuture<MediaController> future =
      new MediaController.Builder(this, new SessionToken(this, new ComponentName(this, PlayerService.class))).buildAsync();
    controllerFuture = future;
    future.addListener(() -> {
      if (future != controllerFuture) {
        return;
      }
      try {
        controller = future.get();
        controller.addListener(playerListener);
        showPlayer();
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Player not available", exception);
      }
    }, handler::post);
  }

  @Override
  protected void onStop() {
    super.onStop();
    isVisible = false;
    Library.getInstance(this).removeListener(libraryListener);
    if (controller != null) {
      controller.removeListener(playerListener);
      controller = null;
    }
    if (controllerFuture != null) {
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
    }
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    executor.shutdown();
  }

  boolean isVisible() {
    return isVisible;
  }

  boolean isSaving(@NonNull String url) {
    return saving.contains(url);
  }

  void tell(@NonNull String message) {
    newSnackbar(message, Snackbar.LENGTH_LONG).show();
  }

  // Message with a button to Android's settings
  void hint(int message, @NonNull Runnable action) {
    newSnackbar(getString(message), Snackbar.LENGTH_INDEFINITE).setAction(R.string.settings, v -> action.run()).show();
  }

  @Override
  public void onOpen(@NonNull String url) {
    startActivity(new Intent(this, ReleaseActivity.class).putExtra(ReleaseActivity.EXTRA_URL, url));
  }

  @Override
  public void onPlay(@NonNull String url) {
    if (controller == null) {
      return;
    }
    final Bundle args = new Bundle();
    args.putString(PlayerService.EXTRA_URL, url);
    final ListenableFuture<SessionResult> result =
      controller.sendCustomCommand(new SessionCommand(PlayerService.COMMAND_PLAY, Bundle.EMPTY), args);
    result.addListener(() -> {
      try {
        if ((result.get().resultCode != SessionResult.RESULT_SUCCESS) && isVisible) {
          tell(getString(R.string.play_failed));
        }
      } catch (Exception exception) {
        Log.d(LOG_TAG, "No result", exception);
      }
    }, handler::post);
  }

  // Checked: saved with its tags, for the alarm
  @Override
  public void onCheck(@NonNull String url, boolean isChecked) {
    final Library library = Library.getInstance(this);
    if (isChecked) {
      new AlarmSettings(this).setSource(AlarmSettings.SOURCE_RELEASES);
    }
    if (library.get(url) != null) {
      library.setAlarm(url, isChecked);
      return;
    }
    if (!isChecked || !saving.add(url)) {
      return;
    }
    executor.execute(() -> {
      Release release = null;
      try {
        release = Bandcamp.getRelease(url);
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Release could not be read", exception);
      }
      final Release result = release;
      handler.post(() -> {
        saving.remove(url);
        if (result == null) {
          tell(getString(R.string.save_failed));
        } else if (result.getPlayable().isEmpty()) {
          tell(getString(R.string.no_stream));
        } else {
          result.isAlarm = true;
          library.put(result);
        }
        showPage();
      });
    });
    showPage();
  }

  private void setTab(int newTab) {
    tab = newTab;
    contentView.removeAllViews();
    contentView.addView(pages[tab].view);
    ((TextView) findViewById(R.id.title)).setText(pages[tab].title);
    for (int i = 0; i < TABS.length; i++) {
      findViewById(TABS[i]).setSelected(i == tab);
    }
    showPage();
  }

  private void showPage() {
    pages[tab].onShow();
  }

  @NonNull
  private Snackbar newSnackbar(@NonNull String message, int duration) {
    return Snackbar.make(findViewById(R.id.snackbar), message, duration).setTextMaxLines(5);
  }

  private void showPlayer() {
    final boolean isShown = (controller != null) && (controller.getMediaItemCount() > 0);
    playerView.setVisibility(isShown ? View.VISIBLE : View.GONE);
    if (!isShown) {
      return;
    }
    final MediaMetadata metadata = controller.getMediaMetadata();
    playerTitleTextView.setText(metadata.title);
    playerArtistTextView.setText(metadata.artist);
    Images.show(playerCoverImageView, (metadata.artworkUri == null) ? null : metadata.artworkUri.toString(), Images.SMALL);
    final boolean isPlaying = controller.getPlayWhenReady() && (controller.getPlaybackState() != Player.STATE_ENDED) &&
      (controller.getPlaybackState() != Player.STATE_IDLE);
    playButton.setImageResource(isPlaying ? R.drawable.ic_pause_white_24dp : R.drawable.ic_play_arrow_white_24dp);
    playButton.setContentDescription(getString(isPlaying ? R.string.pause : R.string.play));
  }
}
