// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextClock;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.AlarmService;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Images;
import com.damsmcfly.wakescrobble.service.PlayerService;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Locale;

// Ringing alarm, over the lock screen: time, what's playing, Snooze / Dismiss slider
public class AlarmRingingActivity extends AppCompatActivity {
  private static final String LOG_TAG = AlarmRingingActivity.class.getSimpleName();
  private static final long SCREEN_ON_MS = 10 * 60_000;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private ImageView backgroundImageView;
  private ImageView coverImageView;
  private TextView titleTextView;
  private TextView artistTextView;
  @NonNull
  private String artworkUrl = "";
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  @Nullable
  private MediaController controller;
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
      show(player);
    }
  };

  @Override
  protected void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    // Over the lock screen, screen on
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    } else {
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
    }
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    // Then as usual: the alarm may ring for long
    handler.postDelayed(() -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON), SCREEN_ON_MS);
    WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    setContentView(R.layout.activity_alarm_ringing);
    UiUtils.applyInsets(findViewById(R.id.ringing_content));
    backgroundImageView = findViewById(R.id.ringing_background);
    coverImageView = findViewById(R.id.ringing_cover);
    titleTextView = findViewById(R.id.ringing_title);
    artistTextView = findViewById(R.id.ringing_artist);
    final GradientDrawable rounded = new GradientDrawable();
    rounded.setCornerRadius(14 * getResources().getDisplayMetrics().density);
    coverImageView.setBackground(rounded);
    coverImageView.setClipToOutline(true);
    // Date in the locale order, e.g. "Tuesday 29 December"
    final TextClock dateTextClock = findViewById(R.id.ringing_date);
    final String datePattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM");
    dateTextClock.setFormat12Hour(datePattern);
    dateTextClock.setFormat24Hour(datePattern);
    final AlarmSlider slider = findViewById(R.id.ringing_slider);
    slider.setLabels(
      getString(R.string.alarm_snooze),
      getString(R.string.in_minutes, new AlarmSettings(this).getSnoozeMinutes()),
      getString(R.string.alarm_dismiss));
    slider.setListener(new AlarmSlider.Listener() {
      @Override
      public void onSnooze() {
        tellService(AlarmService.ACTION_SNOOZE);
      }

      @Override
      public void onDismiss() {
        tellService(AlarmService.ACTION_DISMISS);
      }
    });
    findViewById(R.id.ringing_keep_button).setOnClickListener(v -> tellService(AlarmService.ACTION_KEEP));
    // Closed when the alarm stops ringing, whatever stopped it
    AlarmService.isRinging().observe(this, isRinging -> {
      if (!isRinging) {
        finish();
      }
    });
  }

  @Override
  protected void onStart() {
    super.onStart();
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
        show(controller);
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Player not available", exception);
      }
    }, handler::post);
  }

  @Override
  protected void onStop() {
    super.onStop();
    if (controller != null) {
      controller.removeListener(playerListener);
      controller = null;
    }
    if (controllerFuture != null) {
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
    }
  }

  private void tellService(@NonNull String action) {
    startForegroundService(new Intent(action, null, this, AlarmService.class));
    finish();
  }

  private void show(@NonNull Player player) {
    if (player.getMediaItemCount() == 0) {
      return;
    }
    final MediaMetadata metadata = player.getMediaMetadata();
    titleTextView.setText(metadata.title);
    final boolean hasAlbum = (metadata.albumTitle != null) && (metadata.albumTitle.length() > 0);
    artistTextView.setText(hasAlbum ? (metadata.artist + "\n" + metadata.albumTitle) : metadata.artist);
    final String newArtworkUrl = (metadata.artworkUri == null) ? "" : metadata.artworkUri.toString();
    if (!newArtworkUrl.isEmpty() && !newArtworkUrl.equals(artworkUrl)) {
      artworkUrl = newArtworkUrl;
      Images.load(newArtworkUrl, bitmap -> {
        if ((bitmap != null) && newArtworkUrl.equals(artworkUrl) && !isDestroyed()) {
          coverImageView.setImageBitmap(bitmap);
          // A tiny copy scaled up is a soft blur
          backgroundImageView.setImageBitmap(Bitmap.createScaledBitmap(bitmap, 12, 26, true));
        }
      });
    }
  }
}
