// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.lifecycle.Observer;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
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
import com.damsmcfly.wakescrobble.upnp.Device;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Plays releases, one after the other, and tells Scrobbler. Main thread, except loading.
@OptIn(markerClass = UnstableApi.class)
public class PlayerService extends MediaSessionService {
  // Plays the release at EXTRA_URL, from EXTRA_TRACK if there is one. It replaces the queue, unless the track is already in it.
  public static final String COMMAND_PLAY = "com.damsmcfly.wakescrobble.PLAY";
  public static final String EXTRA_URL = "url";
  // Bandcamp's id of the track
  public static final String EXTRA_TRACK = "track";
  // Adds the release at EXTRA_URL after the others; never starts the music by itself
  public static final String COMMAND_QUEUE = "com.damsmcfly.wakescrobble.QUEUE";
  // Plays the alarm's releases, or goes on with them
  static final String COMMAND_ALARM = "com.damsmcfly.wakescrobble.ALARM";
  static final String EXTRA_SAME_RELEASE = "same_release";
  static final String COMMAND_PAUSE = "com.damsmcfly.wakescrobble.PAUSE";
  static final String COMMAND_STOP = "com.damsmcfly.wakescrobble.STOP";
  // Pauses in EXTRA_MINUTES, 0 to cancel
  public static final String COMMAND_SLEEP = "com.damsmcfly.wakescrobble.SLEEP";
  public static final String EXTRA_MINUTES = "minutes";
  // Session extra: when it pauses, 0 if it doesn't
  public static final String EXTRA_SLEEP_TIME = "sleep_time";
  // Sent to the app: the speaker doesn't play
  public static final String EVENT_SPEAKER_FAILED = "com.damsmcfly.wakescrobble.SPEAKER_FAILED";
  private static final String LOG_TAG = PlayerService.class.getSimpleName();
  private static final String CHANNEL_ID = "player";
  private static final int NOTIFICATION_ID = 9;
  private static final long FADE_STEP_MS = 100;
  // A release whose streams fail again so soon is skipped
  private static final long REFRESH_GAP_MS = 10 * 60_000;
  private static final long SAVE_DELAY_MS = 1000;
  // Address of a track whose stream is still to be read from Bandcamp: fails without any request
  private static final String NO_STREAM_SCHEME = "wakescrobble";
  private static final String NO_STREAM = NO_STREAM_SCHEME + ":none";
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
  // Streams of the tracks, by media id
  private final Map<String, String> streams = new HashMap<>();
  private final Map<String, Long> refreshTimes = new HashMap<>();
  private ExoPlayer phonePlayer;
  // On the phone, or on a speaker
  private Player player;
  private Speakers speakers;
  private final Runnable speakersListener = this::onSpeakerChange;
  private final Runnable libraryListener = this::updateTags;
  private final Runnable queueSaver = this::saveQueue;
  // Repeated only while the alarm rings
  private final Observer<Boolean> ringingObserver = isRinging -> {
    if (!isRinging) {
      phonePlayer.setRepeatMode(Player.REPEAT_MODE_OFF);
    }
  };
  private final Runnable sleepRunnable = () -> {
    setSleep(0);
    player.pause();
  };
  private MediaSession session;
  private Scrobbler scrobbler;
  private AudioManager audioManager;
  private boolean isAlarm;
  // The alarm plays the user's queue
  private boolean isQueueAlarm;
  // The playlist was not made by an alarm: not deleted when one is dismissed
  private boolean isUserQueue;
  // Only the latest request counts
  private int loadId = 0;
  // Changes when the playlist is replaced: what was to be added to the former one is dropped
  private int playlistId = 0;
  private boolean isLoading;
  // Release whose streams are being read again, for the current track or the next one
  @Nullable
  private String recoveringUrl = null;
  @Nullable
  private String resolvingUrl = null;
  // Release coming next is being read
  private boolean isAppending;
  private long fadeMs = 0;
  private long fadeStart = 0;
  private final Runnable fadeStep = new Runnable() {
    @Override
    public void run() {
      final float progress = Math.min(1f, (System.currentTimeMillis() - fadeStart) / (float) fadeMs);
      // Squared: gentle start, as loudness is perceived
      phonePlayer.setVolume(progress * progress);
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
    // The current track may have become the last one
    @Override
    public void onTimelineChanged(@NonNull Timeline timeline, int reason) {
      // All deleted by the user: silence, not the alarm's next release
      if (timeline.isEmpty()) {
        queue.clear();
      }
      appendIfNeeded();
      resolveNext();
      saveQueueSoon();
    }

    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
      isOver = false;
      // Same track again after its stream was refreshed
      if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED || !isRefreshing) {
        scrobbler.onTrack(toListen(mediaItem));
      }
      appendIfNeeded();
      resolveNext();
      saveQueueSoon();
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
      scrobbler.onPlaying(isPlaying);
      resolveNext();
      // Fade-in starts with the sound
      if (isPlaying && (fadeMs > 0) && (fadeStart == 0)) {
        fadeStart = System.currentTimeMillis();
        handler.post(fadeStep);
      }
    }

    @Override
    public void onPlaybackStateChanged(int state) {
      if (state == Player.STATE_ENDED) {
        isOver = true;
        scrobbler.onTrack(null);
      } else if (isOver && (state != Player.STATE_IDLE)) {
        // Last track played again: not a transition for the player
        isOver = false;
        scrobbler.onTrack(toListen(player.getCurrentMediaItem()));
      }
    }

    @Override
    public void onPlayerError(@NonNull PlaybackException error) {
      Log.w(LOG_TAG, "Playback failed", error);
      recover();
    }
  };
  private boolean isRefreshing;
  // Everything was played
  private boolean isOver;
  private final MediaSession.Callback sessionCallback = new MediaSession.Callback() {
    @Override
    @NonNull
    public MediaSession.ConnectionResult onConnect(@NonNull MediaSession mediaSession, @NonNull MediaSession.ControllerInfo info) {
      SessionCommands commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS;
      // Other apps (headset, watch, car) only get play, pause...
      if (info.getPackageName().equals(getPackageName())) {
        commands = commands.buildUpon()
          .add(new SessionCommand(COMMAND_PLAY, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_QUEUE, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_ALARM, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_PAUSE, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_STOP, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_SLEEP, Bundle.EMPTY))
          .build();
      }
      return MediaSession.ConnectionResult.accept(commands, MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS);
    }

    // Undo of a deletion: the app only knows the media id, the stream is here
    @Override
    @NonNull
    public ListenableFuture<List<MediaItem>> onAddMediaItems(
      @NonNull MediaSession mediaSession, @NonNull MediaSession.ControllerInfo info, @NonNull List<MediaItem> mediaItems) {
      final List<MediaItem> items = new ArrayList<>();
      for (final MediaItem mediaItem : mediaItems) {
        final Entry entry = entries.get(mediaItem.mediaId);
        final MediaItem withStream = (entry == null) ? null : withStream(mediaItem);
        if (withStream == null) {
          return Futures.immediateFailedFuture(new UnsupportedOperationException());
        }
        items.add(withStream.buildUpon().setMediaMetadata(toMetadata(entry.release, entry.track)).build());
      }
      return Futures.immediateFuture(items);
    }

    @Override
    @NonNull
    public ListenableFuture<SessionResult> onCustomCommand(
      @NonNull MediaSession mediaSession, @NonNull MediaSession.ControllerInfo info, @NonNull SessionCommand command, @NonNull Bundle args) {
      switch (command.customAction) {
        case COMMAND_PLAY:
          final String url = args.getString(EXTRA_URL, "");
          final long trackId = args.getLong(EXTRA_TRACK);
          if ((trackId != 0) && seekToTrack(toMediaId(url, trackId))) {
            break;
          }
          return play(() -> Collections.singletonList(url), false, trackId);
        case COMMAND_QUEUE:
          return addToQueue(args.getString(EXTRA_URL, ""));
        case COMMAND_ALARM:
          return playAlarm(args.getBoolean(EXTRA_SAME_RELEASE));
        case COMMAND_PAUSE:
          cancelLoad();
          player.pause();
          break;
        case COMMAND_STOP:
          stop();
          break;
        case COMMAND_SLEEP:
          setSleep(args.getInt(EXTRA_MINUTES));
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
    phonePlayer = new ExoPlayer.Builder(this)
      .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy() {
        // Expired or missing address: no use trying again, see recover
        @Override
        public long getRetryDelayMsFor(@NonNull LoadErrorInfo info) {
          final boolean isExpired = NO_STREAM_SCHEME.equals(info.loadEventInfo.dataSpec.uri.getScheme()) ||
            ((info.exception instanceof HttpDataSource.InvalidResponseCodeException) &&
              (((HttpDataSource.InvalidResponseCodeException) info.exception).responseCode / 100 == 4));
          return isExpired ? C.TIME_UNSET : super.getRetryDelayMsFor(info);
        }
      }))
      .build();
    phonePlayer.setAudioAttributes(MEDIA, true);
    phonePlayer.setHandleAudioBecomingNoisy(true);
    phonePlayer.setWakeMode(C.WAKE_MODE_NETWORK);
    player = phonePlayer;
    player.addListener(playerListener);
    speakers = Speakers.getInstance(this);
    speakers.addListener(speakersListener);
    Library.getInstance(this).addListener(libraryListener);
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
    restoreQueue();
    AlarmService.isRinging().observeForever(ringingObserver);
  }

  @Override
  public void onDestroy() {
    saveQueue();
    AlarmService.isRinging().removeObserver(ringingObserver);
    loadId++;
    handler.removeCallbacksAndMessages(null);
    executor.shutdownNow();
    speakers.removeListener(speakersListener);
    Library.getInstance(this).removeListener(libraryListener);
    scrobbler.onPlaying(false);
    scrobbler.onTrack(null);
    audioManager.abandonAudioFocusRequest(focusRequest);
    session.release();
    if (player != phonePlayer) {
      player.release();
    }
    phonePlayer.release();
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
    if ((new AlarmSettings(this).getSource() == AlarmSettings.SOURCE_QUEUE) && (player.getMediaItemCount() > 0)) {
      return playQueueAlarm();
    }
    return play(() -> AlarmPicker.pick(this, isSameRelease), true, 0);
  }

  // The user's queue, from its current track, or from the first release after it that can be read
  @NonNull
  private ListenableFuture<SessionResult> playQueueAlarm() {
    final int id = ++loadId;
    final SettableFuture<SessionResult> result = SettableFuture.create();
    isLoading = true;
    isAppending = false;
    isAlarm = true;
    final int count = player.getMediaItemCount();
    final int start = (player.getPlaybackState() == Player.STATE_ENDED) ? 0 : player.getCurrentMediaItemIndex();
    final Set<String> urls = new LinkedHashSet<>();
    for (int i = 0; i < count; i++) {
      final Entry entry = entries.get(player.getMediaItemAt((start + i) % count).mediaId);
      if (entry != null) {
        urls.add(entry.release.url);
      }
    }
    executor.execute(() -> {
      Release release = null;
      for (final String url : urls) {
        if ((release == null) && (id == loadId)) {
          release = read(url, false);
        }
      }
      final Release first = release;
      handler.post(() -> {
        if (id != loadId) {
          result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
          return;
        }
        isLoading = false;
        if ((first != null) && ringQueue(first, start)) {
          result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
        } else {
          // Rather something else than silence
          result.setFuture(play(() -> AlarmPicker.pick(this, false), true, 0));
        }
      });
    });
    return result;
  }

  // False if none of the release's tracks can be played
  private boolean ringQueue(@NonNull Release release, int start) {
    setStreams(release);
    final List<MediaItem> items = new ArrayList<>();
    int index = -1;
    int firstIndex = -1;
    for (int i = 0; i < player.getMediaItemCount(); i++) {
      final MediaItem item = withStream(player.getMediaItemAt(i));
      if (item != null) {
        if (item.mediaId.startsWith(toMediaId(release.url, ""))) {
          firstIndex = (firstIndex < 0) ? items.size() : firstIndex;
          index = ((index < 0) && (i >= start)) ? items.size() : index;
        }
        items.add(item);
      }
    }
    if (firstIndex < 0) {
      return false;
    }
    refreshTimes.put(release.url, System.currentTimeMillis());
    isPausedByFocus = false;
    isQueueAlarm = true;
    isUserQueue = true;
    player.stop();
    setSleep(0);
    phonePlayer.setAudioAttributes(ALARM, false);
    audioManager.requestAudioFocus(focusRequest);
    choosePlayer();
    startFade();
    // Goes on until it is dismissed
    phonePlayer.setRepeatMode(Player.REPEAT_MODE_ALL);
    player.setMediaItems(items, (index < 0) ? firstIndex : index, 0);
    player.prepare();
    player.play();
    return true;
  }

  // As it was when the player was last used, stopped
  private void restoreQueue() {
    final SavedQueue saved = SavedQueue.load(this);
    if (saved.items.isEmpty()) {
      return;
    }
    final List<MediaItem> items = new ArrayList<>();
    for (final SavedQueue.Item item : saved.items) {
      final String id = toMediaId(item.release.url, item.track.id);
      entries.put(id, new Entry(item.release, item.track));
      streams.put(id, NO_STREAM);
      items.add(new MediaItem.Builder().setMediaId(id).setUri(NO_STREAM).setMediaMetadata(toMetadata(item.release, item.track)).build());
    }
    isUserQueue = true;
    player.setMediaItems(items, saved.index, 0);
  }

  private void saveQueueSoon() {
    handler.removeCallbacks(queueSaver);
    handler.postDelayed(queueSaver, SAVE_DELAY_MS);
  }

  private void saveQueue() {
    final SavedQueue saved = new SavedQueue();
    for (int i = 0; i < player.getMediaItemCount(); i++) {
      if (i == player.getCurrentMediaItemIndex()) {
        saved.index = saved.items.size();
      }
      final Entry entry = entries.get(player.getMediaItemAt(i).mediaId);
      if (entry != null) {
        saved.items.add(new SavedQueue.Item(entry.release, entry.track));
      }
    }
    saved.save(this);
  }

  // Next track of a restored queue: its stream is read in time
  private void resolveNext() {
    final int next = player.getNextMediaItemIndex();
    if ((next == C.INDEX_UNSET) || isLoading || !player.getPlayWhenReady() || (player.getPlaybackState() == Player.STATE_IDLE)) {
      return;
    }
    final String mediaId = player.getMediaItemAt(next).mediaId;
    final Entry entry = entries.get(mediaId);
    if ((entry == null) || !NO_STREAM.equals(streams.get(mediaId)) || entry.release.url.equals(resolvingUrl)) {
      return;
    }
    final String url = entry.release.url;
    final int id = playlistId;
    resolvingUrl = url;
    executor.execute(() -> {
      final Release release = read(url, false);
      handler.post(() -> {
        resolvingUrl = null;
        if ((id != playlistId) || (release == null)) {
          return;
        }
        refreshTimes.put(url, System.currentTimeMillis());
        setStreams(release);
        for (int i = player.getMediaItemCount() - 1; i >= 0; i--) {
          final MediaItem item = player.getMediaItemAt(i);
          if ((i != player.getCurrentMediaItemIndex()) && item.mediaId.startsWith(toMediaId(url, ""))) {
            final MediaItem withStream = withStream(item);
            if (withStream == null) {
              player.removeMediaItem(i);
            } else if (!withStream.equals(item)) {
              player.replaceMediaItem(i, withStream);
            }
          }
        }
      });
    });
  }

  private void setStreams(@NonNull Release release) {
    streams.keySet().removeIf(mediaId -> mediaId.startsWith(toMediaId(release.url, "")));
    toMediaItems(release);
  }

  // Track of the playlist, the nearest one if it is there twice; false if it isn't there
  private boolean seekToTrack(@NonNull String mediaId) {
    // An alarm gives way to normal playback, at the media volume
    if (isAlarm || isLoading) {
      return false;
    }
    final int count = player.getMediaItemCount();
    for (int i = 0; i < count; i++) {
      final int index = (player.getCurrentMediaItemIndex() + i) % count;
      if (player.getMediaItemAt(index).mediaId.equals(mediaId)) {
        player.seekTo(index, 0);
        player.prepare();
        player.play();
        return true;
      }
    }
    return false;
  }

  // Read now, so that its tracks can be seen, moved and deleted
  @NonNull
  private ListenableFuture<SessionResult> addToQueue(@NonNull String url) {
    final int id = playlistId;
    final SettableFuture<SessionResult> result = SettableFuture.create();
    // After the release being read to be played, if any
    executor.execute(() -> {
      final Release release = read(url, false);
      handler.post(() -> {
        if (id != playlistId) {
          result.set(new SessionResult(SessionResult.RESULT_INFO_SKIPPED));
        } else if (release == null) {
          result.set(new SessionResult(SessionError.ERROR_IO));
        } else {
          append(release);
          result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
        }
      });
    });
    return result;
  }

  private void append(@NonNull Release release) {
    final int index = player.getMediaItemCount();
    final boolean isStuck = (index == 0) || (player.getPlaybackState() == Player.STATE_ENDED) ||
      ((player.getPlayerError() != null) && !isLoading);
    if (index == 0) {
      isAlarm = false;
      isUserQueue = true;
      audioManager.abandonAudioFocusRequest(focusRequest);
      phonePlayer.setAudioAttributes(MEDIA, true);
      choosePlayer();
      startFade();
    }
    if (isStuck) {
      // Ready to be played
      player.pause();
    }
    refreshTimes.put(release.url, System.currentTimeMillis());
    player.addMediaItems(toMediaItems(release));
    if (isStuck) {
      player.seekTo(index, 0);
      player.prepare();
    }
  }

  // Corrected in the library: also in the playlist, and for the scrobble to come
  private void updateTags() {
    for (int i = 0; i < player.getMediaItemCount(); i++) {
      final MediaItem item = player.getMediaItemAt(i);
      final Entry entry = entries.get(item.mediaId);
      final Release saved = (entry == null) ? null : Library.getInstance(this).get(entry.release.url);
      if ((saved == null) || (saved == entry.release)) {
        continue;
      }
      for (final Track track : saved.tracks) {
        if (track.id == entry.track.id) {
          entries.put(item.mediaId, new Entry(saved, track));
          final MediaMetadata metadata = toMetadata(saved, track);
          if (!metadata.equals(item.mediaMetadata)) {
            player.replaceMediaItem(i, item.buildUpon().setMediaMetadata(metadata).build());
          }
        }
      }
    }
    final Listen listen = toListen(player.getCurrentMediaItem());
    if (listen != null) {
      scrobbler.onTags(listen);
    }
  }

  @Nullable
  private Listen toListen(@Nullable MediaItem mediaItem) {
    final Entry entry = (mediaItem == null) ? null : entries.get(mediaItem.mediaId);
    return (entry == null) ? null : Listen.of(entry.release, entry.track);
  }

  // The first release that can be played, then the others. The supplier may block. Track 0: from the first one.
  @NonNull
  private ListenableFuture<SessionResult> play(@NonNull Callable<List<String>> urlsSupplier, boolean isForAlarm, long trackId) {
    final int id = ++loadId;
    final SettableFuture<SessionResult> result = SettableFuture.create();
    isLoading = true;
    isAppending = false;
    playlistId++;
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
        final int index = (first == null) ? -1 : indexOf(first, trackId);
        if (index < 0) {
          result.set(new SessionResult((first == null) ? SessionError.ERROR_IO : SessionError.ERROR_NOT_SUPPORTED));
          appendIfNeeded();
          return;
        }
        queue.clear();
        queue.addAll(urls);
        start(first, index);
        result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
      });
    });
    return result;
  }

  // In its tracks that can be played, -1 if this one can't
  private static int indexOf(@NonNull Release release, long trackId) {
    final List<Track> tracks = release.getPlayable();
    for (int i = 0; i < tracks.size(); i++) {
      if ((trackId == 0) || (tracks.get(i).id == trackId)) {
        return i;
      }
    }
    return -1;
  }

  private void start(@NonNull Release release, int index) {
    entries.clear();
    streams.clear();
    refreshTimes.clear();
    isQueueAlarm = false;
    isUserQueue = !isAlarm;
    phonePlayer.setRepeatMode(Player.REPEAT_MODE_OFF);
    refreshTimes.put(release.url, System.currentTimeMillis());
    isPausedByFocus = false;
    // Set while stopped: focus is not handled the same way
    player.stop();
    if (isAlarm) {
      setSleep(0);
      new AlarmSettings(this).setLastUrl(release.url);
      phonePlayer.setAudioAttributes(ALARM, false);
      audioManager.requestAudioFocus(focusRequest);
    } else {
      audioManager.abandonAudioFocusRequest(focusRequest);
      phonePlayer.setAudioAttributes(MEDIA, true);
    }
    choosePlayer();
    startFade();
    player.setMediaItems(toMediaItems(release), index, 0);
    player.prepare();
    player.play();
  }

  // Alarms ring on the phone: a speaker may be off or out of reach
  private void choosePlayer() {
    final Device device = isAlarm ? null : speakers.getSelected();
    final Device current = (player == phonePlayer) ? null : ((SpeakerPlayer) player).getDevice();
    if (device == current) {
      return;
    }
    Player newPlayer = phonePlayer;
    if (device != null) {
      try {
        newPlayer = new SpeakerPlayer(this, device);
      } catch (IOException exception) {
        Log.e(LOG_TAG, "Speaker not available", exception);
      }
    }
    if (newPlayer == player) {
      return;
    }
    final Player oldPlayer = player;
    oldPlayer.removeListener(playerListener);
    scrobbler.onPlaying(false);
    oldPlayer.stop();
    oldPlayer.clearMediaItems();
    player = newPlayer;
    player.addListener(playerListener);
    session.setPlayer(player);
    if (oldPlayer != phonePlayer) {
      oldPlayer.release();
    }
  }

  // The music moves to the speaker, or back to the phone
  private void onSpeakerChange() {
    final Device current = (player == phonePlayer) ? null : ((SpeakerPlayer) player).getDevice();
    if ((speakers.getSelected() == current) || Boolean.TRUE.equals(AlarmService.isRinging().getValue())) {
      return;
    }
    final List<MediaItem> items = new ArrayList<>();
    for (int i = 0; i < player.getMediaItemCount(); i++) {
      items.add(player.getMediaItemAt(i));
    }
    final int index = player.getCurrentMediaItemIndex();
    final long position = player.getCurrentPosition();
    final boolean isPlaying = player.getPlayWhenReady() && (player.getPlaybackState() != Player.STATE_ENDED);
    if (isAlarm) {
      // Alarm the user went on listening to
      isAlarm = false;
      audioManager.abandonAudioFocusRequest(focusRequest);
      startFade();
    }
    choosePlayer();
    if (player == phonePlayer) {
      phonePlayer.setAudioAttributes(MEDIA, true);
    }
    if (items.isEmpty()) {
      return;
    }
    // Same track for the scrobbler
    isRefreshing = true;
    player.setMediaItems(items, index, position);
    handler.post(() -> isRefreshing = false);
    player.prepare();
    if (isPlaying) {
      player.play();
    } else {
      player.pause();
    }
  }

  private void setSleep(int minutes) {
    handler.removeCallbacks(sleepRunnable);
    final Bundle extras = new Bundle();
    if (minutes > 0) {
      handler.postDelayed(sleepRunnable, minutes * 60_000L);
      extras.putLong(EXTRA_SLEEP_TIME, System.currentTimeMillis() + minutes * 60_000L);
    }
    session.setSessionExtras(extras);
  }

  // From silence for an alarm, else full volume
  private void startFade() {
    handler.removeCallbacks(fadeStep);
    fadeMs = isAlarm ? new AlarmSettings(this).getFadeSeconds() * 1000L : 0;
    fadeStart = 0;
    phonePlayer.setVolume((fadeMs > 0) ? 0f : 1f);
  }

  private void stop() {
    cancelLoad();
    playlistId++;
    queue.clear();
    handler.removeCallbacks(fadeStep);
    player.stop();
    audioManager.abandonAudioFocusRequest(focusRequest);
    if (!isUserQueue) {
      player.clearMediaItems();
      return;
    }
    // Stays, back to the media volume
    player.pause();
    if (isQueueAlarm && (player.getMediaItemCount() > 0)) {
      // Another track tomorrow
      player.seekTo((player.getCurrentMediaItemIndex() + 1) % player.getMediaItemCount(), 0);
    }
    isAlarm = false;
    isQueueAlarm = false;
    phonePlayer.setRepeatMode(Player.REPEAT_MODE_OFF);
    phonePlayer.setAudioAttributes(MEDIA, true);
    startFade();
  }

  private void cancelLoad() {
    loadId++;
    isLoading = false;
    isAppending = false;
    isRefreshing = false;
    recoveringUrl = null;
  }

  // Last track of the release: the next release is read in time
  private void appendIfNeeded() {
    if (isAppending || isLoading || queue.isEmpty() || (player.getCurrentMediaItemIndex() < player.getMediaItemCount() - 1)) {
      return;
    }
    isAppending = true;
    final int id = loadId;
    // Stays in the queue until it is read: this may be interrupted
    final String url = queue.peek();
    final boolean isForAlarm = isAlarm;
    executor.execute(() -> {
      final Release release = read(url, isForAlarm);
      handler.post(() -> {
        if (id != loadId) {
          return;
        }
        isAppending = false;
        queue.poll();
        if (release == null) {
          appendIfNeeded();
          return;
        }
        refreshTimes.put(url, System.currentTimeMillis());
        final int state = player.getPlaybackState();
        final boolean isStuck = (state == Player.STATE_ENDED) || (state == Player.STATE_IDLE) || (player.getPlayerError() != null);
        final int index = player.getMediaItemCount();
        player.addMediaItems(toMediaItems(release));
        if (isStuck) {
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
    // Play tapped again in the meantime
    if (isLoading && url.equals(recoveringUrl)) {
      return;
    }
    final long position = player.getCurrentPosition();
    final Long lastRefresh = refreshTimes.get(url);
    if ((lastRefresh != null) && (System.currentTimeMillis() - lastRefresh < REFRESH_GAP_MS)) {
      // The next release would not play either
      if (player != phonePlayer) {
        session.broadcastCustomCommand(new SessionCommand(EVENT_SPEAKER_FAILED, Bundle.EMPTY), Bundle.EMPTY);
        return;
      }
      skipRelease(url);
      return;
    }
    refreshTimes.put(url, System.currentTimeMillis());
    recoveringUrl = url;
    final boolean isForAlarm = isAlarm && !isQueueAlarm;
    final int id = ++loadId;
    isAppending = false;
    isLoading = true;
    executor.execute(() -> {
      final Release release = read(url, isForAlarm);
      handler.post(() -> {
        if (id != loadId) {
          return;
        }
        isLoading = false;
        recoveringUrl = null;
        if (release == null) {
          if (!isAlarm && (getSystemService(ConnectivityManager.class).getActiveNetwork() == null)) {
            // Offline: stays here, for the user to try again
            refreshTimes.remove(url);
          } else {
            skipRelease(url);
          }
          return;
        }
        final MediaItem current = player.getCurrentMediaItem();
        if ((current == null) || !current.mediaId.equals(item.mediaId)) {
          // The user went on to another track
          appendIfNeeded();
          return;
        }
        // Same tracks in the same order, as the user left them, with new streams
        setStreams(release);
        final List<MediaItem> playlist = new ArrayList<>();
        final int currentIndex = player.getCurrentMediaItemIndex();
        int index = 0;
        for (int i = 0; i < player.getMediaItemCount(); i++) {
          if (i == currentIndex) {
            index = playlist.size();
          }
          final MediaItem withStream = withStream(player.getMediaItemAt(i));
          if (withStream != null) {
            playlist.add(withStream);
          }
        }
        if (index == playlist.size()) {
          skipRelease(url);
          return;
        }
        // Same track for the scrobbler, if it is still there
        isRefreshing = playlist.get(index).mediaId.equals(item.mediaId);
        player.setMediaItems(playlist, index, isRefreshing ? position : 0);
        player.prepare();
        // The player's events come after this call
        handler.post(() -> isRefreshing = false);
      });
    });
  }

  // Null if it can't be played (any more)
  @Nullable
  private MediaItem withStream(@NonNull MediaItem item) {
    final String stream = streams.get(item.mediaId);
    return (stream == null) ? null : item.buildUpon().setUri(stream).build();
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
    // Next release, if any, is added after the last track, and played
    if (!queue.isEmpty()) {
      player.seekTo(player.getMediaItemCount() - 1, 0);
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
  public static String toMediaId(@NonNull String url, long trackId) {
    return toMediaId(url, String.valueOf(trackId));
  }

  @NonNull
  private static String toMediaId(@NonNull String url, @NonNull String trackId) {
    return url + "#" + trackId;
  }

  @NonNull
  private List<MediaItem> toMediaItems(@NonNull Release release) {
    final List<MediaItem> items = new ArrayList<>();
    for (final Track track : release.getPlayable()) {
      final String id = toMediaId(release.url, track.id);
      entries.put(id, new Entry(release, track));
      streams.put(id, track.streamUrl);
      items.add(new MediaItem.Builder()
        .setMediaId(id)
        .setUri(track.streamUrl)
        .setMediaMetadata(toMetadata(release, track))
        .build());
    }
    return items;
  }

  @NonNull
  private static MediaMetadata toMetadata(@NonNull Release release, @NonNull Track track) {
    final MediaMetadata.Builder metadata = new MediaMetadata.Builder()
      .setTitle(track.title)
      .setArtist(track.artist)
      .setAlbumTitle(release.getAlbum(track))
      .setAlbumArtist(release.artist)
      .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC);
    if (track.duration > 0) {
      metadata.setDurationMs(track.duration * 1000L);
    }
    if (track.number > 0) {
      metadata.setTrackNumber(track.number);
    }
    if (!release.artworkUrl.isEmpty()) {
      metadata.setArtworkUri(Uri.parse(Release.resize(release.artworkUrl, Images.LARGE)));
    }
    return metadata.build();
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
