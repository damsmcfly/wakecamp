// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.service;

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
import androidx.media3.exoplayer.source.ShuffleOrder;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionCommands;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;

import com.damsmcfly.wakecamp.R;
import com.damsmcfly.wakecamp.activity.MainActivity;
import com.damsmcfly.wakecamp.model.ListSync;
import com.damsmcfly.wakecamp.model.Listen;
import com.damsmcfly.wakecamp.model.PlayOrder;
import com.damsmcfly.wakecamp.model.Playlist;
import com.damsmcfly.wakecamp.model.Release;
import com.damsmcfly.wakecamp.model.SearchQuery;
import com.damsmcfly.wakecamp.model.SearchResult;
import com.damsmcfly.wakecamp.model.Track;
import com.damsmcfly.wakecamp.upnp.Device;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

// Plays releases, one after the other, and tells Scrobbler. Main thread, except loading.
@OptIn(markerClass = UnstableApi.class)
public class PlayerService extends MediaSessionService {
  // Plays the release at EXTRA_URL, from EXTRA_TRACK if there is one
  public static final String COMMAND_PLAY = "com.damsmcfly.wakecamp.PLAY";
  public static final String EXTRA_URL = "url";
  // Bandcamp's id of the track
  public static final String EXTRA_TRACK = "track";
  // Plays the releases of the artist or label at EXTRA_URL, or those in EXTRA_RELEASES if they are known
  public static final String COMMAND_PLAY_BAND = "com.damsmcfly.wakecamp.PLAY_BAND";
  public static final String EXTRA_RELEASES = "releases";
  // Plays the playlist EXTRA_PLAYLIST, from the item EXTRA_ITEM
  public static final String COMMAND_PLAY_PLAYLIST = "com.damsmcfly.wakecamp.PLAY_PLAYLIST";
  // Also a session extra: the playlist in the player, none if it plays something else
  public static final String EXTRA_PLAYLIST = "playlist";
  public static final String EXTRA_ITEM = "item";
  // Shuffles the playlist in the player, or not, see EXTRA_SHUFFLE
  public static final String COMMAND_SHUFFLE = "com.damsmcfly.wakecamp.SHUFFLE";
  public static final String EXTRA_SHUFFLE = "shuffle";
  // Plays the alarm's releases, or goes on with them
  static final String COMMAND_ALARM = "com.damsmcfly.wakecamp.ALARM";
  static final String EXTRA_SAME_RELEASE = "same_release";
  static final String COMMAND_PAUSE = "com.damsmcfly.wakecamp.PAUSE";
  static final String COMMAND_STOP = "com.damsmcfly.wakecamp.STOP";
  // Pauses in EXTRA_MINUTES, 0 to cancel
  public static final String COMMAND_SLEEP = "com.damsmcfly.wakecamp.SLEEP";
  public static final String EXTRA_MINUTES = "minutes";
  // Session extra: when it pauses, 0 if it doesn't
  public static final String EXTRA_SLEEP_TIME = "sleep_time";
  // Sent to the app: the speaker doesn't play
  public static final String EVENT_SPEAKER_FAILED = "com.damsmcfly.wakecamp.SPEAKER_FAILED";
  private static final String LOG_TAG = PlayerService.class.getSimpleName();
  private static final String CHANNEL_ID = "player";
  private static final int NOTIFICATION_ID = 9;
  private static final long FADE_STEP_MS = 100;
  // A release whose streams fail again so soon is skipped
  private static final long REFRESH_GAP_MS = 10 * 60_000;
  // Address of a track whose stream is still to be read from Bandcamp: fails without any request
  private static final String NO_STREAM_SCHEME = "wakecamp";
  private static final String NO_STREAM = NO_STREAM_SCHEME + ":none";
  // Not streamed (any more) by Bandcamp: skipped
  private static final String NOT_STREAMED = NO_STREAM_SCHEME + ":never";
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
  private final Runnable playlistsListener = this::syncPlaylist;
  private final Runnable sleepRunnable = () -> {
    setSleep(0);
    player.pause();
  };
  private MediaSession session;
  private Scrobbler scrobbler;
  private AudioManager audioManager;
  private boolean isAlarm;
  // The alarm plays a playlist
  private boolean isPlaylistAlarm;
  // Playlist in the player, which follows its changes; null while it plays something else
  @Nullable
  private String playingId = null;
  // The playlist is shuffled: its own setting, or the alarm's
  private boolean isShuffled = false;
  private final PlayOrder playOrder = new PlayOrder(new Random());
  private long sleepTime = 0;
  // Only the latest request counts
  private int loadId = 0;
  // Changes when the tracks are replaced: what was to be done to the former ones is dropped
  private int contentId = 0;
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
    }

    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
      isOver = false;
      // Same track again after its stream was refreshed
      if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED || !isRefreshing) {
        scrobbler.onTrack(toListen(mediaItem));
      }
      if ((playingId != null) && (mediaItem != null)) {
        Playlists.getInstance(PlayerService.this).setIndex(playingId, getUid(mediaItem));
      }
      appendIfNeeded();
      resolveNext();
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
          .add(new SessionCommand(COMMAND_PLAY_BAND, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_PLAY_PLAYLIST, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_SHUFFLE, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_ALARM, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_PAUSE, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_STOP, Bundle.EMPTY))
          .add(new SessionCommand(COMMAND_SLEEP, Bundle.EMPTY))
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
          final long trackId = args.getLong(EXTRA_TRACK);
          if ((trackId != 0) && seekToTrack(toMediaId(url, trackId))) {
            break;
          }
          return play(() -> Collections.singletonList(url), false, trackId);
        case COMMAND_PLAY_BAND:
          final String bandUrl = args.getString(EXTRA_URL, "");
          final List<String> urls = args.getStringArrayList(EXTRA_RELEASES);
          return play(() -> (urls == null) ? readBand(bandUrl) : urls, false, 0);
        case COMMAND_PLAY_PLAYLIST:
          return playPlaylist(args.getString(EXTRA_PLAYLIST, ""), args.getLong(EXTRA_ITEM), false);
        case COMMAND_SHUFFLE:
          if (playingId != null) {
            isShuffled = args.getBoolean(EXTRA_SHUFFLE);
            Playlists.getInstance(PlayerService.this).setShuffle(playingId, isShuffled);
            playOrder.clear();
            updateShuffle();
          }
          break;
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
      .setMediaSourceFactory(new DefaultMediaSourceFactory(this,
        // Streams have no index: positions are computed
        new DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)).setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy() {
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
    Playlists.getInstance(this).addListener(playlistsListener);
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
    loadCurrentPlaylist();
  }

  @Override
  public void onDestroy() {
    loadId++;
    handler.removeCallbacksAndMessages(null);
    executor.shutdownNow();
    speakers.removeListener(speakersListener);
    Library.getInstance(this).removeListener(libraryListener);
    Playlists.getInstance(this).removeListener(playlistsListener);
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
      setRepeat();
      audioManager.requestAudioFocus(focusRequest);
      player.prepare();
      player.play();
      return success();
    }
    final AlarmSettings settings = new AlarmSettings(this);
    final Playlist playlist = settings.getPlaylist(Playlists.getInstance(this));
    // Rather the other one than silence
    if (settings.getSource() == AlarmSettings.SOURCE_PLAYLIST) {
      return orElse(playPlaylist(playlist.id, getUidToRing(playlist, settings.isShuffle()), true),
        () -> play(() -> AlarmPicker.pick(this, false), true, 0));
    }
    return orElse(play(() -> AlarmPicker.pick(this, isSameRelease), true, 0),
      () -> playPlaylist(playlist.id, getUidToRing(playlist, settings.isShuffle()), true));
  }

  // The second one only if the first one fails, and nothing else was asked in the meantime
  @NonNull
  private ListenableFuture<SessionResult> orElse(
    @NonNull ListenableFuture<SessionResult> first, @NonNull Supplier<ListenableFuture<SessionResult>> second) {
    final int id = loadId;
    return Futures.transformAsync(first, result ->
      ((result.resultCode == SessionResult.RESULT_SUCCESS) || (id != loadId)) ? Futures.immediateFuture(result) : second.get(), handler::post);
  }

  private static long getUidToRing(@NonNull Playlist playlist, boolean isShuffle) {
    return playlist.items.isEmpty() ? 0 :
      playlist.items.get(isShuffle ? (int) (Math.random() * playlist.items.size()) : playlist.index).uid;
  }

  // From this item, or the first one after it that can be played; for an alarm, whatever its release
  @NonNull
  private ListenableFuture<SessionResult> playPlaylist(@NonNull String playlistId, long uid, boolean isForAlarm) {
    final Playlists playlists = Playlists.getInstance(this);
    final Playlist playlist = playlists.get(playlistId);
    final int start = (playlist == null) ? -1 : playlist.indexOf(uid);
    if (start < 0) {
      return Futures.immediateFuture(new SessionResult(SessionError.ERROR_BAD_VALUE));
    }
    // Already in the player. An alarm gives way to normal playback, at the media volume.
    if (!isForAlarm && !isAlarm && !isLoading && playlistId.equals(playingId)) {
      syncPlaylist();
      if (isShuffled) {
        playOrder.jump(getUid(player.getMediaItemAt(player.getCurrentMediaItemIndex())), uid);
        updateShuffle();
      }
      player.seekTo(start, 0);
      player.prepare();
      player.play();
      return success();
    }
    final int id = ++loadId;
    final SettableFuture<SessionResult> result = SettableFuture.create();
    isLoading = true;
    isAppending = false;
    recoveringUrl = null;
    contentId++;
    isAlarm = isForAlarm;
    final Set<String> urls = new LinkedHashSet<>();
    for (int i = 0; i < (isForAlarm ? playlist.items.size() : 1); i++) {
      urls.add(playlist.items.get((start + i) % playlist.items.size()).release.url);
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
        // It may have been changed since
        final Playlist latest = playlists.get(playlistId);
        if ((first == null) || (latest == null)) {
          result.set(new SessionResult(SessionError.ERROR_IO));
          return;
        }
        final int from = Math.max(0, latest.indexOf(uid));
        for (int i = 0; i < latest.items.size(); i++) {
          final int index = (from + i) % latest.items.size();
          final Playlist.Item item = latest.items.get(index);
          final Track track = first.getTrack(item.track.id);
          if (item.release.url.equals(first.url) && (track != null) && !track.streamUrl.isEmpty()) {
            clearContent();
            final List<MediaItem> items = toMediaItems(latest);
            setStreams(first);
            items.replaceAll(this::withStream);
            refreshTimes.put(first.url, System.currentTimeMillis());
            setPlayingId(playlistId);
            start(items, index);
            result.set(new SessionResult(SessionResult.RESULT_SUCCESS));
            return;
          }
        }
        result.set(new SessionResult(SessionError.ERROR_NOT_SUPPORTED));
      });
    });
    return result;
  }

  // In an empty player: ready to be played, stopped
  private void loadCurrentPlaylist() {
    final Playlist playlist = Playlists.getInstance(this).getCurrent();
    if ((player.getMediaItemCount() > 0) || isLoading || playlist.items.isEmpty()) {
      return;
    }
    clearContent();
    isAlarm = false;
    isPlaylistAlarm = false;
    setRepeat();
    player.pause();
    phonePlayer.setAudioAttributes(MEDIA, true);
    choosePlayer();
    startFade();
    setPlayingId(playlist.id);
    player.setMediaItems(toMediaItems(playlist), playlist.index, 0);
    isShuffled = playlist.isShuffle;
    playOrder.clear();
    updateShuffle();
  }

  // The playlist in the player was changed: tracks that stay are left alone
  private void syncPlaylist() {
    final Playlist playlist = (playingId == null) ? null : Playlists.getInstance(this).get(playingId);
    if (playlist != null) {
      final List<Long> current = new ArrayList<>();
      for (int i = 0; i < player.getMediaItemCount(); i++) {
        current.add(getUid(player.getMediaItemAt(i)));
      }
      final List<Long> target = new ArrayList<>();
      for (final Playlist.Item item : playlist.items) {
        target.add(item.uid);
      }
      final boolean isEnded = (player.getPlaybackState() == Player.STATE_ENDED);
      ListSync.sync(current, target, new ListSync.Changes() {
        @Override
        public void remove(int index) {
          player.removeMediaItem(index);
        }

        @Override
        public void move(int from, int to) {
          player.moveMediaItem(from, to);
        }

        @Override
        public void add(int index) {
          player.addMediaItem(index, toMediaItem(playlist.items.get(index)));
        }
      });
      if (!current.equals(target)) {
        updateShuffle();
      }
      if (isEnded && !current.isEmpty() && (player.getMediaItemCount() > current.size())) {
        // Played to the end, then added to: goes on with what is new
        player.pause();
        player.seekTo(current.size(), 0);
        player.prepare();
      }
    } else if (playingId != null) {
      // Deleted
      cancelLoad();
      setPlayingId(null);
      player.stop();
      player.clearMediaItems();
    }
    loadCurrentPlaylist();
  }

  @NonNull
  private List<MediaItem> toMediaItems(@NonNull Playlist playlist) {
    final List<MediaItem> items = new ArrayList<>();
    for (final Playlist.Item item : playlist.items) {
      items.add(toMediaItem(item));
    }
    return items;
  }

  @NonNull
  private MediaItem toMediaItem(@NonNull Playlist.Item item) {
    final String id = toMediaId(item.release.url, item.track.id);
    entries.put(id, new Entry(item.release, item.track));
    if (!streams.containsKey(id)) {
      final String file = Offline.getInstance(this).getUri(item.release, item.track);
      streams.put(id, (file != null) ? file : item.track.streamUrl.isEmpty() ? NO_STREAM : item.track.streamUrl);
    }
    return new MediaItem.Builder()
      .setMediaId(id)
      .setUri(streams.get(id))
      .setTag(item.uid)
      .setMediaMetadata(toMetadata(item.release, item.track))
      .build();
  }

  // Setting of the playlist in the player
  private boolean isPlaylistShuffled() {
    final Playlist playlist = (playingId == null) ? null : Playlists.getInstance(this).get(playingId);
    return (playlist != null) && playlist.isShuffle;
  }

  // Of the playlist's item, 0 without playlist
  private static long getUid(@NonNull MediaItem mediaItem) {
    final Object tag = (mediaItem.localConfiguration == null) ? null : mediaItem.localConfiguration.tag;
    return (tag instanceof Long) ? (Long) tag : 0;
  }

  private void setPlayingId(@Nullable String id) {
    playingId = id;
    updateExtras();
  }

  // Before other tracks are set
  private void clearContent() {
    contentId++;
    queue.clear();
    entries.clear();
    streams.clear();
    refreshTimes.clear();
  }

  // Blocking
  @NonNull
  private static List<String> readBand(@NonNull String url) throws IOException, JSONException {
    final SearchQuery query = new SearchQuery();
    query.url = url;
    final List<String> urls = new ArrayList<>();
    for (final SearchResult result : Bandcamp.search(query, "").results) {
      if (result.isPlayable) {
        urls.add(result.url);
      }
    }
    return urls;
  }

  // Next track of a playlist: its stream is read in time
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
    final int id = contentId;
    resolvingUrl = url;
    executor.execute(() -> {
      final Release release = read(url, false);
      handler.post(() -> {
        resolvingUrl = null;
        if ((id != contentId) || (release == null)) {
          return;
        }
        refreshTimes.put(url, System.currentTimeMillis());
        setStreams(release);
        for (int i = player.getMediaItemCount() - 1; i >= 0; i--) {
          final MediaItem item = player.getMediaItemAt(i);
          if ((i != player.getCurrentMediaItemIndex()) && item.mediaId.startsWith(toMediaId(url, ""))) {
            final MediaItem withStream = withStream(item);
            if (!withStream.equals(item)) {
              player.replaceMediaItem(i, withStream);
            }
          }
        }
        // Replaced tracks lose their place in the order
        updateShuffle();
      });
    });
  }

  private void setStreams(@NonNull Release release) {
    streams.replaceAll((mediaId, stream) -> mediaId.startsWith(toMediaId(release.url, "")) ? NOT_STREAMED : stream);
    toMediaItems(release);
  }

  // Track of the release in the player; false if it isn't there
  private boolean seekToTrack(@NonNull String mediaId) {
    // An alarm gives way to normal playback, at the media volume. A playlist has its own order.
    if (isAlarm || isLoading || (playingId != null)) {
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
    recoveringUrl = null;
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
          return;
        }
        clearContent();
        queue.addAll(urls);
        refreshTimes.put(first.url, System.currentTimeMillis());
        if (isAlarm) {
          new AlarmSettings(this).setLastUrl(first.url);
        }
        setPlayingId(null);
        start(toMediaItems(first), index);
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

  // The playlist of an alarm goes on until it is dismissed, or something else is played:
  // also once the alarm no longer rings
  private void setRepeat() {
    phonePlayer.setRepeatMode(isPlaylistAlarm ? Player.REPEAT_MODE_ALL : Player.REPEAT_MODE_OFF);
    if (player != phonePlayer) {
      ((SpeakerPlayer) player).setRepeating(isPlaylistAlarm);
    }
  }

  // Same order on the phone and on speakers. To be called when the tracks of the player have changed.
  private void updateShuffle() {
    final int count = player.getMediaItemCount();
    ShuffleOrder order = null;
    if (isShuffled && (playingId != null) && (count > 0)) {
      final List<Long> uids = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        uids.add(getUid(player.getMediaItemAt(i)));
      }
      playOrder.update(uids, uids.get(player.getCurrentMediaItemIndex()));
      order = new ShuffleOrder.DefaultShuffleOrder(playOrder.toIndices(uids), System.nanoTime());
    } else {
      playOrder.clear();
    }
    if (player == phonePlayer) {
      if (order != null) {
        phonePlayer.setShuffleOrder(order);
      }
      phonePlayer.setShuffleModeEnabled(order != null);
    } else {
      ((SpeakerPlayer) player).setShuffleOrder(order);
    }
  }

  // Of the tracks after the current one, in the order they are played
  @NonNull
  private List<Integer> getFollowing() {
    final List<Integer> following = new ArrayList<>();
    final int current = player.getCurrentMediaItemIndex();
    int index = current;
    while (following.size() < player.getMediaItemCount() - 1) {
      index = player.getCurrentTimeline().getNextWindowIndex(index, player.getRepeatMode(), player.getShuffleModeEnabled());
      if ((index == C.INDEX_UNSET) || (index == current)) {
        break;
      }
      following.add(index);
    }
    return following;
  }

  private void start(@NonNull List<MediaItem> items, int index) {
    isPlaylistAlarm = isAlarm && (playingId != null);
    isShuffled = isPlaylistAlarm ? new AlarmSettings(this).isShuffle() : isPlaylistShuffled();
    playOrder.clear();
    setRepeat();
    isPausedByFocus = false;
    // Set while stopped: focus is not handled the same way
    player.stop();
    if (isAlarm) {
      setSleep(0);
      phonePlayer.setAudioAttributes(ALARM, false);
      audioManager.requestAudioFocus(focusRequest);
    } else {
      audioManager.abandonAudioFocusRequest(focusRequest);
      phonePlayer.setAudioAttributes(MEDIA, true);
    }
    choosePlayer();
    startFade();
    player.setMediaItems(items, index, 0);
    updateShuffle();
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
    if (player != phonePlayer) {
      ((SpeakerPlayer) player).setRepeating(isPlaylistAlarm);
    }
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
    updateShuffle();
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
    if (minutes > 0) {
      handler.postDelayed(sleepRunnable, minutes * 60_000L);
    }
    sleepTime = (minutes > 0) ? (System.currentTimeMillis() + minutes * 60_000L) : 0;
    updateExtras();
  }

  private void updateExtras() {
    final Bundle extras = new Bundle();
    if (sleepTime > 0) {
      extras.putLong(EXTRA_SLEEP_TIME, sleepTime);
    }
    if (playingId != null) {
      extras.putString(EXTRA_PLAYLIST, playingId);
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
    contentId++;
    queue.clear();
    handler.removeCallbacks(fadeStep);
    player.stop();
    audioManager.abandonAudioFocusRequest(focusRequest);
    if (playingId == null) {
      isAlarm = false;
      player.clearMediaItems();
      loadCurrentPlaylist();
      return;
    }
    // Stays, back to the media volume
    player.pause();
    if (isPlaylistAlarm && (player.getMediaItemCount() > 0)) {
      // Another track tomorrow
      player.seekTo((player.getCurrentMediaItemIndex() + 1) % player.getMediaItemCount(), 0);
    }
    isAlarm = false;
    isPlaylistAlarm = false;
    setRepeat();
    if (isShuffled != isPlaylistShuffled()) {
      isShuffled = !isShuffled;
      playOrder.clear();
      updateShuffle();
    }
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
    if (NOT_STREAMED.equals(streams.get(item.mediaId))) {
      skipTrack();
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
    final boolean isForAlarm = isAlarm && !isPlaylistAlarm;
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
          final boolean isOffline = (getSystemService(ConnectivityManager.class).getActiveNetwork() == null);
          if (isOffline && skipToFile()) {
            refreshTimes.remove(url);
          } else if (!isAlarm && isOffline) {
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
        final List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < player.getMediaItemCount(); i++) {
          items.add(withStream(player.getMediaItemAt(i)));
        }
        // Same track for the scrobbler
        isRefreshing = true;
        player.setMediaItems(items, player.getCurrentMediaItemIndex(), position);
        updateShuffle();
        player.prepare();
        // The player's events come after this call
        handler.post(() -> isRefreshing = false);
      });
    });
  }

  @NonNull
  private MediaItem withStream(@NonNull MediaItem item) {
    final String stream = streams.get(item.mediaId);
    return (stream == null) ? item : item.buildUpon().setUri(stream).build();
  }

  // Next track kept on the phone, false without any
  private boolean skipToFile() {
    for (final int i : getFollowing()) {
      final String stream = streams.get(player.getMediaItemAt(i).mediaId);
      if ((stream != null) && stream.startsWith("file:")) {
        player.seekTo(i, 0);
        player.prepare();
        return true;
      }
    }
    return false;
  }

  private void skipTrack() {
    for (final int i : getFollowing()) {
      if (!NOT_STREAMED.equals(streams.get(player.getMediaItemAt(i).mediaId))) {
        player.seekTo(i, 0);
        player.prepare();
        return;
      }
    }
  }

  private void skipRelease(@NonNull String url) {
    for (final int i : getFollowing()) {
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
    final Offline offline = Offline.getInstance(this);
    final Release kept = offline.read(url, true);
    if (kept != null) {
      return kept;
    }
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
        offline.addFiles(merged);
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
      // The tracks that are here, if any
      return offline.read(url, false);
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
