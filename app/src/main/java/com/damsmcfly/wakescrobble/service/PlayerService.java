// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionCommands;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.activity.MainActivity;
import com.damsmcfly.wakescrobble.model.Listen;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.Track;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Plays releases, one after the other, and tells Scrobbler. Main thread, except loading.
@OptIn(markerClass = UnstableApi.class)
public class PlayerService extends MediaSessionService {
  // Plays the release at EXTRA_URL
  public static final String COMMAND_PLAY = "com.damsmcfly.wakescrobble.PLAY";
  public static final String EXTRA_URL = "url";
  // Plays the alarm's releases, or goes on with them
  static final String COMMAND_ALARM = "com.damsmcfly.wakescrobble.ALARM";
  static final String EXTRA_SAME_RELEASE = "same_release";
  static final String COMMAND_PAUSE = "com.damsmcfly.wakescrobble.PAUSE";
  static final String COMMAND_STOP = "com.damsmcfly.wakescrobble.STOP";
  private static final String LOG_TAG = PlayerService.class.getSimpleName();
  private static final String CHANNEL_ID = "player";
  private static final int NOTIFICATION_ID = 9;
  private static final long FADE_STEP_MS = 100;
  // A release whose streams fail again so soon is skipped
  private static final long REFRESH_GAP_MS = 10 * 60_000;
  private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build();
  // Alarm volume. Also, Android 17 mutes playback started in the background, except alarms.
  private static final AudioAttributes ALARM = new AudioAttributes.Builder()
    .setUsage(C.USAGE_ALARM).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  // Tracks in the player, by media id
  private final Map<String, Entry> entries = new HashMap<>();
  // Addresses of the releases to play next
  private final Deque<String> queue = new ArrayDeque<>();
  private final Map<String, Long> refreshTimes = new HashMap<>();
  private ExoPlayer player;
  private MediaSession session;
  private Scrobbler scrobbler;
  private AudioManager audioManager;
  private boolean isAlarm;
  // Only the latest request counts
  private int loadId = 0;
  private boolean isLoading;
  // Release coming next is being read
  private boolean isAppending;
  private long fadeMs = 0;
  private long fadeStart = 0;
  private final Runnable fadeStep = new Runnable() {
    @Override
    public void run() {
      final float progress = Math.min(1f, (System.currentTimeMillis() - fadeStart) / (float) fadeMs);
      // Squared: gentle start, as loudness is perceived
      player.setVolume(progress * progress);
      if (progress < 1f) {
        handler.postDelayed(this, FADE_STEP_MS);
      } else {
        fadeMs = 0;
      }
    }
  };
  private boolean isPausedByFocus;
  // ExoPlayer handles audio focus for media, not for alarms
  private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
    if (change == AudioManager.AUDIOFOCUS_GAIN) {
      if (isPausedByFocus) {
        player.play();
      }
      isPausedByFocus = false;
    } else if (change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
      // E.g. phone call
      isPausedByFocus = (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) && player.getPlayWhenReady();
      player.pause();
    }
  };
  private AudioFocusRequest focusRequest;
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
      // Same track again after its stream was refreshed
      if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED || !isRefreshing) {
        final Entry entry = (mediaItem == null) ? null : entries.get(mediaItem.mediaId);
        scrobbler.onTrack((entry == null) ? null : Listen.of(entry.release, entry.track));
      }
      appendIfNeeded();
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
      scrobbler.onPlaying(isPlaying);
      // Fade-in starts with the sound
      if (isPlaying && (fadeMs > 0) && (fadeStart == 0)) {
        fadeStart = System.currentTimeMillis();
        handler.post(fadeStep);
      }
    }

    @Override
    public void onPlaybackStateChanged(int state) {
      if (state == Player.STATE_ENDED) {
        scrobbler.onTrack(null);
      }
    }

    @Override
    public void onPlayerError(@NonNull PlaybackException error) {
      Log.w(LOG_TAG, "Playback failed", error);
      recover();
    }
  };
  private boolean isRefreshing;
  private final MediaSession.Callback sessionCallback = new MediaSession.Callback() {
    @Override
    @NonNull
    public MediaSession.ConnectionResult onConnect(@NonNull MediaSession mediaSession, @NonNull MediaSession.ControllerInfo info) {
      SessionCommands commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS;
      // Other apps (headset, watch, car) only get play, pause...
      if (info.getPackageName().equals(getPackageName())) {
        commands = commands.buildUpon()
          .add(new SessionCommand(COMMAND_PLAY, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_ALARM, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_PAUSE, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_STOP, Bundle.EMPTY))
          .build();
      }
      return MediaSession.ConnectionResult.accept(commands, MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS);
    }

    @Override
    @NonNull
    public ListenableFuture<SessionResult> onCustomCommand(
      @NonNull MediaSession mediaSession, @NonNull MediaSession.ControllerInfo info, @NonNull SessionCommand command, @NonNull Bundle args) {
      switch (command.customAction) {
        case COMMAND_PLAY:
          final String url = args.getString(EXTRA_URL, "");
          return play(() -> Collections.singletonList(url), false);
        case COMMAND_ALARM:
          return playAlarm(args.getBoolean(EXTRA_SAME_RELEASE));
        case COMMAND_PAUSE:
          cancelLoad();
          player.pause();
          break;
        case COMMAND_STOP:
          stop();
          break;
        default:
          return Futures.immediateFuture(new SessionResult(SessionError.ERROR_NOT_SUPPORTED));
      }
      return success();
    }
  };

  @NonNull
  private static ListenableFuture<SessionResult> success() {
    return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
  }

  @Override
  public void onCreate() {
    super.onCreate();
    scrobbler = Scrobbler.getInstance(this);
    audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
      .setAudioAttributes(new android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_ALARM)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
        .build())
      .setOnAudioFocusChangeListener(focusListener, handler)
      .build();
    player = new ExoPlayer.Builder(this).build();
    player.setAudioAttributes(MEDIA, true);
    player.setHandleAudioBecomingNoisy(true);
    player.setWakeMode(C.WAKE_MODE_NETWORK);
    player.addListener(playerListener);
    session = new MediaSession.Builder(this, player)
      .setCallback(sessionCallback)
      .setSessionActivity(PendingIntent.getActivity(
        this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
      .build();
    final DefaultMediaNotificationProvider provider = new DefaultMediaNotificationProvider.Builder(this)
      .setNotificationId(NOTIFICATION_ID)
      .setChannelId(CHANNEL_ID)
      .setChannelName(R.string.player_channel)
      .build();
    provider.setSmallIcon(R.drawable.ic_album_white_24dp);
    setMediaNotificationProvider(provider);
  }

  @Override
  public void onDestroy() {
    loadId++;
    handler.removeCallbacksAndMessages(null);
    executor.shutdownNow();
    scrobbler.onPlaying(false);
    scrobbler.onTrack(null);
    audioManager.abandonAudioFocusRequest(focusRequest);
    session.release();
    player.release();
    super.onDestroy();
  }

  @Override
  @Nullable
  public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo info) {
    return session;
  }

  // Snoozed, or asked again by AlarmService: goes on where it was
  @NonNull
  private ListenableFuture<SessionResult> playAlarm(boolean isSameRelease) {
    if (isLoading && isAlarm) {
      return success();
    }
    if (isSameRelease && isAlarm && (player.getMediaItemCount() > 0) && (player.getPlaybackState() != Player.STATE_ENDED)) {
      startFade();
      audioManager.requestAudioFocus(focusRequest);
      player.prepare();
      player.play();
      return success();
    }
    return play(() -> AlarmPicker.pick(this, isSameRelease), true);
  }

  // The first release that can be played, then the others. The supplier may block.
  @NonNull
  private ListenableFuture<SessionResult> play(@NonNull Callable<List<String>> urlsSupplier, boolean isForAlarm) {
    final int id = ++loadId;
    final SettableFuture<SessionResult> result = SettableFuture.create();
    isLoading = true;
    isAlarm = isForAlarm;
    executor.execute(() -> {
      final Deque<String> urls = new ArrayDeque<>();
      Release release = null;
      try {
        urls.addAll(urlsSupplier.call());
        while ((release == null) && !urls.isEmpty() && (id == loadId)) {
          release = read(urls.remove(), isForAlarm);
        }
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Nothing to play", exception);
      }
      final Release first = release;
      handler.post(() -> {
        // Replaced by a newer request, which gives its own result
        if (id != loadId) {
          result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
          return;
        }
        isLoading = false;
        if (first == null) {
          result.set(new SessionResult(SessionError.ERROR_IO));
          return;
        }
        queue.clear();
        queue.addAll(urls);
        start(first);
        result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
      });
    });
    return result;
  }

  private void start(@NonNull Release release) {
    entries.clear();
    refreshTimes.clear();
    refreshTimes.put(release.url, System.currentTimeMillis());
    isPausedByFocus = false;
    // Set while stopped: focus is not handled the same way
    player.stop();
    if (isAlarm) {
      new AlarmSettings(this).setLastUrl(release.url);
      player.setAudioAttributes(ALARM, false);
      audioManager.requestAudioFocus(focusRequest);
    } else {
      audioManager.abandonAudioFocusRequest(focusRequest);
      player.setAudioAttributes(MEDIA, true);
    }
    startFade();
    player.setMediaItems(toMediaItems(release));
    player.prepare();
    player.play();
  }

  // From silence for an alarm, else full volume
  private void startFade() {
    handler.removeCallbacks(fadeStep);
    fadeMs = isAlarm ? new AlarmSettings(this).getFadeSeconds() * 1000L : 0;
    fadeStart = 0;
    player.setVolume((fadeMs > 0) ? 0f : 1f);
  }

  private void stop() {
    cancelLoad();
    queue.clear();
    handler.removeCallbacks(fadeStep);
    player.stop();
    player.clearMediaItems();
    audioManager.abandonAudioFocusRequest(focusRequest);
  }

  private void cancelLoad() {
    loadId++;
    isLoading = false;
    isAppending = false;
    isRefreshing = false;
  }

  // Last track of the release: the next release is read in time
  private void appendIfNeeded() {
    if (isAppending || isLoading || queue.isEmpty() || (player.getCurrentMediaItemIndex() < player.getMediaItemCount() - 1)) {
      return;
    }
    isAppending = true;
    final int id = loadId;
    final String url = queue.remove();
    final boolean isForAlarm = isAlarm;
    executor.execute(() -> {
      final Release release = read(url, isForAlarm);
      handler.post(() -> {
        if (id != loadId) {
          return;
        }
        isAppending = false;
        if (release == null) {
          appendIfNeeded();
          return;
        }
        refreshTimes.put(url, System.currentTimeMillis());
        final boolean isOver = (player.getPlaybackState() == Player.STATE_ENDED) || (player.getPlayerError() != null);
        final int index = player.getMediaItemCount();
        player.addMediaItems(toMediaItems(release));
        if (isOver) {
          player.seekTo(index, 0);
          player.prepare();
        }
      });
    });
  }

  // Stream addresses expire, e.g. after a long pause: read them again, once, then give up on this release
  private void recover() {
    final MediaItem item = player.getCurrentMediaItem();
    final Entry entry = (item == null) ? null : entries.get(item.mediaId);
    if (entry == null) {
      return;
    }
    final String url = entry.release.url;
    final long position = player.getCurrentPosition();
    final Long lastRefresh = refreshTimes.get(url);
    if ((lastRefresh != null) && (System.currentTimeMillis() - lastRefresh < REFRESH_GAP_MS)) {
      skipRelease(url);
      return;
    }
    refreshTimes.put(url, System.currentTimeMillis());
    final int id = ++loadId;
    isAppending = false;
    isLoading = true;
    executor.execute(() -> {
      final Release release = read(url, isAlarm);
      handler.post(() -> {
        if (id != loadId) {
          return;
        }
        isLoading = false;
        if (release == null) {
          skipRelease(url);
          return;
        }
        final List<MediaItem> items = toMediaItems(release);
        int index = 0;
        for (int i = 0; i < items.size(); i++) {
          if (items.get(i).mediaId.equals(item.mediaId)) {
            index = i;
          }
        }
        // Same track for the scrobbler, if it is still there
        isRefreshing = items.get(index).mediaId.equals(item.mediaId);
        player.setMediaItems(items, index, isRefreshing ? position : 0);
        player.prepare();
        // The player's events come after this call
        handler.post(() -> isRefreshing = false);
      });
    });
  }

  private void skipRelease(@NonNull String url) {
    for (int i = player.getCurrentMediaItemIndex() + 1; i < player.getMediaItemCount(); i++) {
      final Entry entry = entries.get(player.getMediaItemAt(i).mediaId);
      if ((entry != null) && !entry.release.url.equals(url)) {
        player.seekTo(i, 0);
        player.prepare();
        return;
      }
    }
    // Remaining tracks of this release are dropped, the next release is added after them
    if (player.getMediaItemCount() > player.getCurrentMediaItemIndex() + 1) {
      player.removeMediaItems(player.getCurrentMediaItemIndex() + 1, player.getMediaItemCount());
    }
    appendIfNeeded();
  }

  // Release with its streams, null if it can't be played. Executor thread.
  @Nullable
  private Release read(@NonNull String url, boolean isForAlarm) {
    try {
      final Library library = Library.getInstance(this);
      final Release fresh = Bandcamp.getRelease(url);
      if (fresh.getPlayable().isEmpty()) {
        return null;
      }
      final Release saved = library.get(url);
      if (saved != null) {
        final Release merged = saved.withStreams(fresh);
        if (merged.tracks.size() != saved.tracks.size()) {
          library.put(merged);
        }
        return merged;
      }
      // Found by the alarm: kept, so that it can be found again
      if (isForAlarm) {
        fresh.isAuto = true;
        library.put(fresh);
      }
      return fresh;
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Release could not be read: " + url, exception);
      return null;
    }
  }

  @NonNull
  private List<MediaItem> toMediaItems(@NonNull Release release) {
    final List<MediaItem> items = new ArrayList<>();
    for (final Track track : release.getPlayable()) {
      final String id = release.url + "#" + track.id;
      entries.put(id, new Entry(release, track));
      final MediaMetadata.Builder metadata = new MediaMetadata.Builder()
        .setTitle(track.title)
        .setArtist(track.artist)
        .setAlbumTitle(release.getAlbum())
        .setAlbumArtist(release.artist)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC);
      if (track.number > 0) {
        metadata.setTrackNumber(track.number);
      }
      if (!release.artworkUrl.isEmpty()) {
        metadata.setArtworkUri(Uri.parse(Release.resize(release.artworkUrl, Images.LARGE)));
      }
      items.add(new MediaItem.Builder()
        .setMediaId(id)
        .setUri(track.streamUrl)
        .setMediaMetadata(metadata.build())
        .build());
    }
    return items;
  }

  private static final class Entry {
    @NonNull
    final Release release;
    @NonNull
    final Track track;

    Entry(@NonNull Release release, @NonNull Track track) {
      this.release = release;
      this.track = track;
    }
  }
}
