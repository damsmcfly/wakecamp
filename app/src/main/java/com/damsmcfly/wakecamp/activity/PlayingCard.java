// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.activity;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;

import com.damsmcfly.wakecamp.R;
import com.damsmcfly.wakecamp.model.Listen;
import com.damsmcfly.wakecamp.model.Release;
import com.damsmcfly.wakecamp.service.Images;
import com.damsmcfly.wakecamp.service.Scrobbler;
import com.damsmcfly.wakecamp.service.TrackStats;

import java.text.NumberFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Full card over the page: artwork, on itself blurred, track and Last.fm stats.
// Shows what is playing, or a listen of the history.
class PlayingCard {
  private static final String LOG_TAG = PlayingCard.class.getSimpleName();
  private static final long POSITION_PERIOD_MS = 500;
  @NonNull
  private final MainActivity activity;
  private final View cardView;
  private final ImageView backgroundImageView;
  private final ImageView coverImageView;
  private final TextView statsTextView;
  private final TextView shuffleTextView;
  private final View positionLayout;
  private final SeekBar seekBar;
  private final TextView positionTextView;
  private final TextView durationTextView;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  // Current track of the player, null without one
  @Nullable
  private Listen playing = null;
  // Listen of the history shown instead, if any
  @Nullable
  private Listen past = null;
  // Being moved by the user
  private boolean isSeeking = false;
  private final Runnable positionRefresher = this::showPosition;
  // Answers about an older track are dropped
  private int showId = 0;

  PlayingCard(@NonNull MainActivity activity) {
    this.activity = activity;
    cardView = activity.findViewById(R.id.playing_card);
    backgroundImageView = cardView.findViewById(R.id.playing_background);
    coverImageView = cardView.findViewById(R.id.playing_cover);
    statsTextView = cardView.findViewById(R.id.playing_stats);
    shuffleTextView = cardView.findViewById(R.id.playing_shuffle);
    shuffleTextView.setOnClickListener(v -> {
      final String playlistId = activity.getPlayingPlaylist();
      if (playlistId != null) {
        activity.setShuffle(playlistId, !activity.isShuffled(playlistId));
      }
    });
    positionLayout = cardView.findViewById(R.id.playing_position_layout);
    seekBar = cardView.findViewById(R.id.playing_seek_bar);
    positionTextView = cardView.findViewById(R.id.playing_position);
    durationTextView = cardView.findViewById(R.id.playing_duration);
    seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override
      public void onProgressChanged(SeekBar bar, int progress, boolean isFromUser) {
        positionTextView.setText(DateUtils.formatElapsedTime(progress / 1000));
        // Keyboard, screen reader
        if (isFromUser && !isSeeking) {
          seek(progress);
        }
      }

      @Override
      public void onStartTrackingTouch(SeekBar bar) {
        isSeeking = true;
      }

      @Override
      public void onStopTrackingTouch(SeekBar bar) {
        isSeeking = false;
        seek(bar.getProgress());
      }
    });
    final GradientDrawable rounded = new GradientDrawable();
    rounded.setCornerRadius(5 * activity.getResources().getDisplayMetrics().density);
    coverImageView.setBackground(rounded);
    coverImageView.setClipToOutline(true);
  }

  boolean isShowing() {
    return cardView.getVisibility() == View.VISIBLE;
  }

  // Player bar tapped
  void toggle() {
    if (isShowing() && (past == null)) {
      hide();
    } else if (playing != null) {
      past = null;
      show(playing);
    }
  }

  void showPast(@NonNull Listen listen) {
    past = listen;
    show(listen);
  }

  void hide() {
    past = null;
    showId++;
    cardView.setVisibility(View.GONE);
    activity.updateBack();
  }

  // Null when nothing is loaded
  void setPlayer(@Nullable Player player) {
    final Listen listen = (player == null) ? null : toListen(player);
    final boolean isSame = (listen == null) ? (playing == null) :
      ((playing != null) && listen.url.equals(playing.url) && listen.hasSameTags(playing));
    showPosition();
    showShuffle();
    if (isSame) {
      return;
    }
    playing = listen;
    if (isShowing() && (past == null)) {
      if (playing == null) {
        hide();
      } else {
        show(playing);
      }
    }
  }

  private void showShuffle() {
    final String playlistId = (past == null) ? activity.getPlayingPlaylist() : null;
    shuffleTextView.setVisibility((playlistId == null) ? View.GONE : View.VISIBLE);
    if (playlistId != null) {
      final boolean isShuffled = activity.isShuffled(playlistId);
      final int color = activity.getColor(isShuffled ? R.color.accent : R.color.white);
      shuffleTextView.setText(isShuffled ? R.string.shuffle_on : R.string.shuffle_off);
      shuffleTextView.setTextColor(color);
      shuffleTextView.setCompoundDrawableTintList(ColorStateList.valueOf(color));
      shuffleTextView.setAlpha(isShuffled ? 1f : 0.8f);
    }
  }

  private void seek(long positionMs) {
    final Player player = activity.getController();
    if ((player != null) && (past == null)) {
      player.seekTo(positionMs);
    }
  }

  // Of the current track, then again as it plays; nothing for a listen of the history
  private void showPosition() {
    handler.removeCallbacks(positionRefresher);
    final Player player = activity.getController();
    if (!isShowing() || (past != null) || (player == null)) {
      positionLayout.setVisibility(View.GONE);
      return;
    }
    final Long tagged = player.getMediaMetadata().durationMs;
    final long duration = (player.getDuration() != C.TIME_UNSET) ? player.getDuration() : (tagged == null) ? 0 : tagged;
    positionLayout.setVisibility((duration > 0) ? View.VISIBLE : View.GONE);
    durationTextView.setText(DateUtils.formatElapsedTime(duration / 1000));
    if (!isSeeking) {
      seekBar.setMax((int) duration);
      seekBar.setProgress((int) Math.max(0, Math.min(duration, player.getCurrentPosition())));
      seekBar.setEnabled(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM));
    }
    if (player.isPlaying()) {
      handler.postDelayed(positionRefresher, POSITION_PERIOD_MS);
    }
  }

  @Nullable
  private static Listen toListen(@NonNull Player player) {
    final MediaItem mediaItem = player.getCurrentMediaItem();
    if (mediaItem == null) {
      return null;
    }
    final MediaMetadata metadata = player.getMediaMetadata();
    final Listen listen = new Listen();
    listen.title = toString(metadata.title);
    listen.artist = toString(metadata.artist);
    listen.album = toString(metadata.albumTitle);
    listen.artworkUrl = (metadata.artworkUri == null) ? "" : metadata.artworkUri.toString();
    // "address of the release#track", see PlayerService
    listen.url = mediaItem.mediaId;
    listen.releaseUrl = mediaItem.mediaId.replaceFirst("#.*$", "");
    return listen;
  }

  @NonNull
  private static String toString(@Nullable CharSequence text) {
    return (text == null) ? "" : text.toString();
  }

  private void show(@NonNull Listen listen) {
    final int id = ++showId;
    if (!isShowing()) {
      cardView.setVisibility(View.VISIBLE);
      cardView.setAlpha(0f);
      cardView.animate().alpha(1f).setDuration(150).start();
    }
    activity.updateBack();
    showPosition();
    showShuffle();
    setLine(R.id.playing_title, listen.title);
    setLine(R.id.playing_artist, listen.artist);
    setLine(R.id.playing_album, listen.album);
    setLine(R.id.playing_time, (listen.startedAt == 0) ? "" :
      activity.getString(R.string.listened_at, HistoryPage.formatTime(activity, listen.startedAt * 1000)));
    setLine(R.id.playing_scrobbled, listen.scrobbledTo.isEmpty() ? "" :
      activity.getString(R.string.scrobbled_to, String.join(", ", listen.scrobbledTo)));
    final View releaseButton = cardView.findViewById(R.id.playing_release_button);
    releaseButton.setVisibility(listen.releaseUrl.isEmpty() ? View.GONE : View.VISIBLE);
    releaseButton.setOnClickListener(v -> activity.onOpen(listen.releaseUrl));
    // Artwork
    coverImageView.setImageBitmap(null);
    backgroundImageView.setImageBitmap(null);
    if (!listen.artworkUrl.isEmpty()) {
      Images.load(Release.resize(listen.artworkUrl, Images.LARGE), bitmap -> {
        if ((id == showId) && (bitmap != null)) {
          coverImageView.setImageBitmap(bitmap);
          // Cheap strong blur: tiny copy, scaled up with filtering
          backgroundImageView.setImageBitmap(Bitmap.createScaledBitmap(bitmap, 8, 8, true));
        }
      });
    }
    showStats(listen, id);
  }

  private void showStats(@NonNull Listen listen, int id) {
    final String apiKey = Scrobbler.getPreferences(activity).getString(Scrobbler.KEY_LASTFM_API_KEY, "").trim();
    final TrackStats cached = TrackStats.getCached(listen.artist, listen.title);
    if (cached != null) {
      setStats(cached);
    } else if (apiKey.isEmpty()) {
      statsTextView.setText(R.string.stats_no_key);
    } else {
      statsTextView.setText("…");
      executor.execute(() -> {
        TrackStats loaded = null;
        try {
          loaded = TrackStats.load(apiKey, listen.artist, listen.title);
        } catch (Exception exception) {
          Log.d(LOG_TAG, "No stats", exception);
        }
        final TrackStats stats = loaded;
        handler.post(() -> {
          if (id == showId) {
            if (stats == null) {
              statsTextView.setText(R.string.stats_failed);
            } else {
              setStats(stats);
            }
          }
        });
      });
    }
  }

  private void setStats(@NonNull TrackStats stats) {
    final NumberFormat numberFormat = NumberFormat.getInstance();
    statsTextView.setText(stats.isKnown() ?
      activity.getString(R.string.stats, numberFormat.format(stats.listeners), numberFormat.format(stats.plays)) :
      activity.getString(R.string.stats_unknown));
  }

  private void setLine(int id, @NonNull String text) {
    final TextView textView = cardView.findViewById(id);
    textView.setText(text);
    textView.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
  }
}
