// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.text.format.DateFormat;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionToken;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.activity.AlarmRingingActivity;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Date;

// Runs while the alarm rings: asks PlayerService for music, plays the phone's alarm sound if none comes
public class AlarmService extends Service {
  public static final String ACTION_RING = "com.damsmcfly.wakescrobble.RING";
  public static final String ACTION_RING_AGAIN = "com.damsmcfly.wakescrobble.RING_AGAIN";
  public static final String ACTION_SNOOZE = "com.damsmcfly.wakescrobble.SNOOZE";
  public static final String ACTION_DISMISS = "com.damsmcfly.wakescrobble.DISMISS";
  // Stops ringing, the music goes on
  public static final String ACTION_KEEP = "com.damsmcfly.wakescrobble.KEEP";
  private static final String LOG_TAG = AlarmService.class.getSimpleName();
  private static final String CHANNEL_ID = "alarm";
  private static final int RINGING_NOTIFICATION_ID = 10;
  private static final int SNOOZE_NOTIFICATION_ID = 11;
  // Backup sound: when no music plays for this long
  private static final long BACKUP_DELAY_MS = 30_000;
  // Music is asked for again at this pace while the backup sound plays
  private static final long RETRY_MS = 60_000;
  // Nobody there: the alarm ends by itself, and its music
  private static final long MAX_RINGING_MS = 2 * 60 * 60_000;
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  private static final MutableLiveData<Boolean> RINGING = new MutableLiveData<>(false);
  private final Runnable backupCheck = this::checkMusic;
  private final Runnable timeout = () -> end(true);
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  @Nullable
  private MediaController controller;
  @Nullable
  private MediaPlayer backupPlayer;
  @Nullable
  private PowerManager.WakeLock wakeLock;
  // Same release again: after a snooze, or once it has started
  private boolean isSameRelease;
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
      HANDLER.removeCallbacks(backupCheck);
      if (isPlaying) {
        isSameRelease = true;
        stopBackupSound();
      } else {
        HANDLER.postDelayed(backupCheck, BACKUP_DELAY_MS);
      }
    }
  };

  // True from the alarm time until snoozed, dismissed or left alone
  @NonNull
  public static LiveData<Boolean> isRinging() {
    return RINGING;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    final NotificationChannel channel = new NotificationChannel(
      CHANNEL_ID, getString(R.string.alarm_channel), NotificationManager.IMPORTANCE_HIGH);
    channel.setDescription(getString(R.string.alarm_channel_description));
    // The alarm makes its own sound
    channel.setSound(null, null);
    channel.enableVibration(false);
    channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
    getNotificationManager().createNotificationChannel(channel);
  }

  @Override
  public void onDestroy() {
    super.onDestroy();
    release();
  }

  @Override
  @Nullable
  public IBinder onBind(Intent intent) {
    return null;
  }

  // InlinedApi: FOREGROUND_SERVICE_TYPE_* are compile-time constants, ignored by ServiceCompat before API 29
  @SuppressLint("InlinedApi")
  @Override
  public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
    final String action = (intent == null) ? null : intent.getAction();
    Log.d(LOG_TAG, "onStartCommand: " + action);
    // Android requires it for every start. The full screen is only for an alarm that rings.
    final boolean isRinging = ACTION_RING.equals(action) || ACTION_RING_AGAIN.equals(action) || Boolean.TRUE.equals(RINGING.getValue());
    ServiceCompat.startForeground(
      this, RINGING_NOTIFICATION_ID, getNotification(isRinging), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    if (action == null) {
      end(false);
      return START_NOT_STICKY;
    }
    switch (action) {
      case ACTION_RING:
        ring(false);
        break;
      case ACTION_RING_AGAIN:
        ring(true);
        break;
      case ACTION_SNOOZE:
        snooze();
        break;
      case ACTION_KEEP:
        end(false);
        break;
      default:
        end(true);
    }
    return START_NOT_STICKY;
  }

  private void ring(boolean isAfterSnooze) {
    // Only one at a time: a new alarm ends a snoozed one
    AlarmScheduler.cancelSnooze(this);
    getNotificationManager().cancel(SNOOZE_NOTIFICATION_ID);
    release();
    isSameRelease = isAfterSnooze;
    RINGING.setValue(true);
    final PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
    wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wakescrobble:alarm");
    wakeLock.acquire(MAX_RINGING_MS + BACKUP_DELAY_MS);
    HANDLER.postDelayed(backupCheck, BACKUP_DELAY_MS);
    HANDLER.postDelayed(timeout, MAX_RINGING_MS);
    final ListenableFuture<MediaController> future = buildController();
    controllerFuture = future;
    future.addListener(() -> {
      if (future != controllerFuture) {
        return;
      }
      try {
        controller = future.get();
        controller.addListener(playerListener);
        askForMusic();
      } catch (Exception exception) {
        // Backup sound will do
        Log.e(LOG_TAG, "Player not available", exception);
      }
    }, HANDLER::post);
  }

  private void askForMusic() {
    if (controller != null) {
      final Bundle args = new Bundle();
      args.putBoolean(PlayerService.EXTRA_SAME_RELEASE, isSameRelease);
      controller.sendCustomCommand(new SessionCommand(PlayerService.COMMAND_ALARM, Bundle.EMPTY), args);
    }
  }

  private void checkMusic() {
    if (!Boolean.TRUE.equals(RINGING.getValue())) {
      return;
    }
    if (controller != null) {
      // Playing, or paused by the user (headset, media notification): they are awake
      if (controller.isPlaying() ||
        ((controller.getPlaybackState() == Player.STATE_READY) && !controller.getPlayWhenReady())) {
        return;
      }
      askForMusic();
    }
    startBackupSound();
    HANDLER.postDelayed(backupCheck, RETRY_MS);
  }

  private void snooze() {
    final long time = System.currentTimeMillis() + new AlarmSettings(this).getSnoozeMinutes() * 60_000L;
    // Paused, to go on with the same track
    stopMusic(true);
    if (AlarmScheduler.snooze(this, time)) {
      getNotificationManager().notify(SNOOZE_NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_alarm_white_24dp)
        .setContentTitle(getString(R.string.title_alarm))
        .setContentText(getString(R.string.alarm_snoozed_until, DateFormat.getTimeFormat(this).format(new Date(time))))
        .setOngoing(true)
        .setSilent(true)
        .addAction(R.drawable.ic_stop_white_24dp, getString(R.string.alarm_dismiss), getServiceIntent(ACTION_DISMISS))
        .build());
    }
    end(false);
  }

  // The service ends with the alarm
  private void end(boolean isMusicStopped) {
    if (isMusicStopped) {
      stopMusic(false);
      AlarmScheduler.cancelSnooze(this);
      getNotificationManager().cancel(SNOOZE_NOTIFICATION_ID);
    }
    release();
    RINGING.setValue(false);
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
    stopSelf();
  }

  // With a controller of its own, as the alarm's one is released at once
  private void stopMusic(boolean isPause) {
    final ListenableFuture<MediaController> future = buildController();
    future.addListener(() -> {
      try {
        final MediaController musicController = future.get();
        musicController.sendCustomCommand(
          new SessionCommand(isPause ? PlayerService.COMMAND_PAUSE : PlayerService.COMMAND_STOP, Bundle.EMPTY), Bundle.EMPTY)
          .addListener(musicController::release, HANDLER::post);
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Player not available", exception);
      }
    }, HANDLER::post);
  }

  @NonNull
  private ListenableFuture<MediaController> buildController() {
    // Application context: may outlive the service
    final Context context = getApplicationContext();
    return new MediaController.Builder(context, new SessionToken(context, new ComponentName(context, PlayerService.class))).buildAsync();
  }

  private void release() {
    HANDLER.removeCallbacks(backupCheck);
    HANDLER.removeCallbacks(timeout);
    stopBackupSound();
    if (controller != null) {
      controller.removeListener(playerListener);
      controller = null;
    }
    if (controllerFuture != null) {
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
    }
    if ((wakeLock != null) && wakeLock.isHeld()) {
      wakeLock.release();
    }
    wakeLock = null;
  }

  // Phone's default alarm sound
  private void startBackupSound() {
    if (backupPlayer != null) {
      return;
    }
    Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
    if (uri == null) {
      uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
    }
    if (uri == null) {
      Log.e(LOG_TAG, "No backup sound on this phone");
      return;
    }
    final MediaPlayer mediaPlayer = new MediaPlayer();
    try {
      mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build());
      mediaPlayer.setDataSource(this, uri);
      mediaPlayer.setLooping(true);
      mediaPlayer.prepare();
      mediaPlayer.start();
      backupPlayer = mediaPlayer;
    } catch (Exception exception) {
      Log.e(LOG_TAG, "Backup sound failed", exception);
      mediaPlayer.release();
    }
  }

  private void stopBackupSound() {
    if (backupPlayer != null) {
      backupPlayer.release();
      backupPlayer = null;
    }
  }

  // Full screen over the lock screen; at the top of the screen when the phone is in use
  @NonNull
  private Notification getNotification(boolean isRinging) {
    final PendingIntent ringingIntent = PendingIntent.getActivity(
      this,
      0,
      new Intent(this, AlarmRingingActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION),
      PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    final NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_alarm_white_24dp)
      .setContentTitle(getString(R.string.title_alarm))
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .setOngoing(true);
    if (!isRinging) {
      return builder.setSilent(true).build();
    }
    return builder
      .setFullScreenIntent(ringingIntent, true)
      .setContentIntent(ringingIntent)
      .addAction(R.drawable.ic_alarm_white_24dp, getString(R.string.alarm_snooze), getServiceIntent(ACTION_SNOOZE))
      .addAction(R.drawable.ic_stop_white_24dp, getString(R.string.alarm_dismiss), getServiceIntent(ACTION_DISMISS))
      .build();
  }

  @NonNull
  private PendingIntent getServiceIntent(@NonNull String action) {
    return PendingIntent.getForegroundService(
      this, 0, new Intent(action, null, this, AlarmService.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  @NonNull
  private NotificationManager getNotificationManager() {
    return getSystemService(NotificationManager.class);
  }
}
