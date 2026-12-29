// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.service;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.common.Timeline;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.source.ShuffleOrder;

import com.damsmcfly.wakecamp.upnp.Action;
import com.damsmcfly.wakecamp.upnp.Device;
import com.damsmcfly.wakecamp.upnp.Request;
import com.damsmcfly.wakecamp.upnp.RequestController;
import com.damsmcfly.wakecamp.upnp.Service;
import com.damsmcfly.wakecamp.upnp.StateVariable;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

// Plays on a UPnP/DLNA speaker, one track after the other. The speaker is asked how it is doing
// every POLL_MS, as few of them tell by themselves. Main thread; requests run one by one in the background.
@OptIn(markerClass = UnstableApi.class)
final class SpeakerPlayer extends SimpleBasePlayer {
  private static final String LOG_TAG = SpeakerPlayer.class.getSimpleName();
  private static final long POLL_MS = 1500;
  // Without sound after this time, the speaker has failed
  private static final long START_TIMEOUT_MS = 25_000;
  // Stopped this close to the end: the track is over. Before: somebody stopped the speaker.
  private static final long END_MARGIN_MS = 10_000;
  private static final int MAX_POLL_FAILURES = 5;
  private static final int MAX_VOLUME = 100;
  private static final int VOLUME_STEP = 4;
  private static final String DLNA = "DLNA.ORG_PN=MP3;DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000";
  private static final Commands COMMANDS = new Commands.Builder()
    .addAll(COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_SET_MEDIA_ITEM, COMMAND_CHANGE_MEDIA_ITEMS,
      COMMAND_SEEK_TO_DEFAULT_POSITION, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM, COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
      COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE,
      COMMAND_GET_METADATA, COMMAND_GET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
      COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS, COMMAND_RELEASE)
    .build();
  private static final DeviceInfo DEVICE_INFO =
    new DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(MAX_VOLUME).build();
  private final Handler handler = new Handler(Looper.getMainLooper());
  @NonNull
  private final Context context;
  @NonNull
  private final Device device;
  @NonNull
  private final StreamRelay relay;
  private final RequestController requests = new RequestController();
  @NonNull
  private final PowerManager.WakeLock wakeLock;
  @NonNull
  private final WifiManager.WifiLock wifiLock;
  // Speaker's own volume scale
  private final int volumeMinimum;
  private final int volumeMaximum;
  private final List<MediaItemData> playlist = new ArrayList<>();
  private long nextUid = 0;
  private int index = 0;
  private int state = STATE_IDLE;
  private boolean isPlayWhenReady = false;
  @Nullable
  private PlaybackException error;
  private int volume = MAX_VOLUME / 2;
  // Position when playing last started or stopped
  private long positionMs = 0;
  // 0 while the speaker makes no sound
  private long playingSince = 0;
  // Only answers about the current track count
  private int trackId = 0;
  private long trackStart;
  private boolean isTrackHeard;
  // The speaker doesn't have the current track (any more)
  private boolean isTrackToSend = true;
  private boolean isRepeating = false;
  // Null when not shuffled
  @Nullable
  private ShuffleOrder shuffleOrder = null;
  // Where to go on once the track plays, e.g. when coming from the phone
  private long resumeMs = 0;
  private int pollFailures;
  private final Runnable poll = this::askState;

  SpeakerPlayer(@NonNull Context context, @NonNull Device device) throws IOException {
    super(Looper.getMainLooper());
    this.context = context;
    this.device = device;
    relay = new StreamRelay();
    wakeLock = ((PowerManager) context.getSystemService(Context.POWER_SERVICE))
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wakecamp:speaker");
    wifiLock = createWifiLock(context);
    wakeLock.setReferenceCounted(false);
    wifiLock.setReferenceCounted(false);
    final Service renderingControl = device.getShortService("RenderingControl");
    final StateVariable range = (renderingControl == null) ? null : renderingControl.getStateVariable("Volume");
    final boolean hasRange = (range != null) && range.hasRange();
    volumeMinimum = hasRange ? range.getMinimum() : 0;
    volumeMaximum = hasRange ? range.getMaximum() : MAX_VOLUME;
    askVolume();
  }

  // The stream goes through the phone: Wi-Fi must stay fully on, with the screen off
  @SuppressWarnings("deprecation")
  @NonNull
  private static WifiManager.WifiLock createWifiLock(@NonNull Context context) {
    return ((WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE))
      .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wakecamp:speaker");
  }

  @NonNull
  Device getDevice() {
    return device;
  }

  @Override
  @NonNull
  protected State getState() {
    final State.Builder builder = new State.Builder()
      .setAvailableCommands(COMMANDS)
      .setPlaybackState(state)
      .setPlayWhenReady(isPlayWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
      .setPlayerError(error)
      .setRepeatMode(isRepeating ? REPEAT_MODE_ALL : REPEAT_MODE_OFF)
      .setDeviceInfo(DEVICE_INFO)
      .setDeviceVolume(volume)
      .setPlaylist(playlist);
    // Being changed if the sizes differ
    if ((shuffleOrder != null) && !playlist.isEmpty() && (shuffleOrder.getLength() == playlist.size())) {
      final Timeline timeline = new State.Builder().setPlaylist(playlist).build().timeline;
      builder
        .setShuffleModeEnabled(true)
        .setPlaylist(new ShuffledTimeline(timeline, shuffleOrder), Tracks.EMPTY, null);
    }
    if (!playlist.isEmpty()) {
      final long position = getPosition();
      builder
        .setCurrentMediaItemIndex(index)
        .setContentPositionMs((playingSince == 0) ? PositionSupplier.getConstant(position) : PositionSupplier.getExtrapolating(position, 1f));
    }
    return builder.build();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleSetMediaItems(@NonNull List<MediaItem> mediaItems, int startIndex, long startPositionMs) {
    playlist.clear();
    for (final MediaItem mediaItem : mediaItems) {
      playlist.add(toData(mediaItem));
    }
    moveTo((startIndex == C.INDEX_UNSET) ? 0 : startIndex, startPositionMs);
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleAddMediaItems(int addIndex, @NonNull List<MediaItem> mediaItems) {
    final boolean wasEmpty = playlist.isEmpty();
    int position = addIndex;
    for (final MediaItem mediaItem : mediaItems) {
      playlist.add(position++, toData(mediaItem));
    }
    if (!wasEmpty && (addIndex <= index)) {
      index += mediaItems.size();
    }
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleMoveMediaItems(int fromIndex, int toIndex, int newIndex) {
    final MediaItemData current = playlist.get(index);
    final List<MediaItemData> range = playlist.subList(fromIndex, toIndex);
    final List<MediaItemData> moved = new ArrayList<>(range);
    range.clear();
    playlist.addAll(newIndex, moved);
    // The same one goes on
    index = playlist.indexOf(current);
    return Futures.immediateVoidFuture();
  }

  // Tags corrected: same streams, so the music goes on
  @Override
  @NonNull
  protected ListenableFuture<?> handleReplaceMediaItems(int fromIndex, int toIndex, @NonNull List<MediaItem> mediaItems) {
    boolean isSame = (mediaItems.size() == toIndex - fromIndex);
    for (int i = 0; isSame && (i < mediaItems.size()); i++) {
      isSame = Objects.equals(playlist.get(fromIndex + i).mediaItem.localConfiguration, mediaItems.get(i).localConfiguration);
    }
    if (!isSame) {
      return super.handleReplaceMediaItems(fromIndex, toIndex, mediaItems);
    }
    for (int i = 0; i < mediaItems.size(); i++) {
      final MediaItem mediaItem = mediaItems.get(i);
      playlist.set(fromIndex + i, playlist.get(fromIndex + i).buildUpon()
        .setMediaItem(mediaItem)
        .setMediaMetadata(mediaItem.mediaMetadata)
        .build());
    }
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleRemoveMediaItems(int fromIndex, int toIndex) {
    playlist.subList(fromIndex, toIndex).clear();
    if (toIndex <= index) {
      index -= toIndex - fromIndex;
    } else if (fromIndex <= index) {
      // Current track removed
      moveTo(Math.max(0, Math.min(fromIndex, playlist.size() - 1)), 0);
    }
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handlePrepare() {
    error = null;
    if (playlist.isEmpty()) {
      state = STATE_ENDED;
    } else if (state == STATE_IDLE) {
      if (isPlayWhenReady) {
        sendTrack();
      } else {
        state = STATE_READY;
      }
    }
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleSetPlayWhenReady(boolean playWhenReady) {
    if (playWhenReady == isPlayWhenReady) {
      return Futures.immediateVoidFuture();
    }
    isPlayWhenReady = playWhenReady;
    if ((state == STATE_READY) || (state == STATE_BUFFERING)) {
      if (!playWhenReady) {
        setPlaying(false);
        final int id = trackId;
        send(Speakers.AV_TRANSPORT, "Pause", request -> {
        }, request -> {
          // Can't pause: stopped, the track is sent again later
          if (id == trackId) {
            isTrackToSend = true;
            resumeMs = positionMs;
          }
          send(Speakers.AV_TRANSPORT, "Stop", null, null);
        });
      } else if (isTrackToSend) {
        sendTrack();
      } else {
        state = STATE_BUFFERING;
        trackStart = System.currentTimeMillis();
        play(trackId);
      }
    }
    updateLocks();
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleStop() {
    stopSpeaker();
    state = STATE_IDLE;
    updateLocks();
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleRelease() {
    stopSpeaker();
    state = STATE_IDLE;
    isPlayWhenReady = false;
    updateLocks();
    handler.removeCallbacksAndMessages(null);
    requests.shutdownWhenDone();
    relay.close();
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleSeek(int mediaItemIndex, long newPositionMs, @Player.Command int seekCommand) {
    if ((mediaItemIndex == index) && (newPositionMs > 0) && (playingSince != 0)) {
      // Same track: goes on from there
      resume(trackId, newPositionMs);
    } else if ((mediaItemIndex >= 0) && (mediaItemIndex < playlist.size())) {
      moveTo(mediaItemIndex, newPositionMs);
      if (state == STATE_READY) {
        // Paused: shown, and used when it plays
        positionMs = resumeMs;
      }
    }
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleSetDeviceVolume(int deviceVolume, @C.VolumeFlags int flags) {
    volume = Math.max(0, Math.min(MAX_VOLUME, deviceVolume));
    final int speakerVolume = volumeMinimum + Math.round(volume * (volumeMaximum - volumeMinimum) / (float) MAX_VOLUME);
    send("RenderingControl", "SetVolume", null, null, "Channel", "Master", "DesiredVolume", Integer.toString(speakerVolume));
    return Futures.immediateVoidFuture();
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleIncreaseDeviceVolume(@C.VolumeFlags int flags) {
    return handleSetDeviceVolume(volume + VOLUME_STEP, flags);
  }

  @Override
  @NonNull
  protected ListenableFuture<?> handleDecreaseDeviceVolume(@C.VolumeFlags int flags) {
    return handleSetDeviceVolume(volume - VOLUME_STEP, flags);
  }

  @NonNull
  private MediaItemData toData(@NonNull MediaItem mediaItem) {
    final Long durationMs = mediaItem.mediaMetadata.durationMs;
    return new MediaItemData.Builder(nextUid++)
      .setMediaItem(mediaItem)
      .setMediaMetadata(mediaItem.mediaMetadata)
      .setIsSeekable(true)
      .setDurationUs((durationMs == null) ? C.TIME_UNSET : durationMs * 1000)
      .build();
  }

  private long getPosition() {
    return positionMs + ((playingSince == 0) ? 0 : System.currentTimeMillis() - playingSince);
  }

  private void setPlaying(boolean isPlaying) {
    positionMs = getPosition();
    playingSince = isPlaying ? System.currentTimeMillis() : 0;
  }

  // Other track, played at once if the player is playing
  // Null to play in the order of the playlist
  void setShuffleOrder(@Nullable ShuffleOrder shuffleOrder) {
    this.shuffleOrder = shuffleOrder;
    invalidateState();
  }

  // From the first track again after the last one
  void setRepeating(boolean isRepeating) {
    this.isRepeating = isRepeating;
    invalidateState();
  }

  private void moveTo(int newIndex, long newPositionMs) {
    index = newIndex;
    trackId++;
    playingSince = 0;
    positionMs = 0;
    resumeMs = (newPositionMs == C.TIME_UNSET) ? 0 : newPositionMs;
    isTrackToSend = true;
    handler.removeCallbacks(poll);
    if (playlist.isEmpty()) {
      if (state != STATE_IDLE) {
        state = STATE_ENDED;
      }
    } else if (state != STATE_IDLE) {
      if (isPlayWhenReady) {
        sendTrack();
      } else {
        state = STATE_READY;
      }
    }
    updateLocks();
  }

  private void stopSpeaker() {
    trackId++;
    handler.removeCallbacks(poll);
    resumeMs = getPosition();
    playingSince = 0;
    if (!isTrackToSend) {
      send(Speakers.AV_TRANSPORT, "Stop", null, null);
    }
    isTrackToSend = true;
  }

  private void sendTrack() {
    final int id = ++trackId;
    final MediaItem mediaItem = playlist.get(index).mediaItem;
    final String address = Lan.getAddress(context);
    state = STATE_BUFFERING;
    playingSince = 0;
    positionMs = 0;
    trackStart = System.currentTimeMillis();
    isTrackHeard = false;
    isTrackToSend = false;
    pollFailures = 0;
    updateLocks();
    if ((address == null) || (mediaItem.localConfiguration == null)) {
      handler.post(() -> fail(id, "Not on the home network"));
      return;
    }
    final String base = "http://" + address + ":" + relay.getPort();
    final String url = base + relay.add(mediaItem.localConfiguration.uri.toString(), ".mp3");
    // Some speakers refuse a new track while playing
    send(Speakers.AV_TRANSPORT, "Stop", null, null);
    send(Speakers.AV_TRANSPORT, "SetAVTransportURI", null, request -> fail(id, "Track refused"),
      "CurrentURI", url, "CurrentURIMetaData", getDescription(mediaItem.mediaMetadata, url, base));
    play(id);
  }

  private void play(int id) {
    send(Speakers.AV_TRANSPORT, "Play", null, request -> fail(id, "Speaker doesn't play"), "Speed", "1");
    handler.removeCallbacks(poll);
    handler.postDelayed(poll, POLL_MS);
  }

  private void askState() {
    final int id = trackId;
    send(Speakers.AV_TRANSPORT, "GetTransportInfo", request -> {
      if (id == trackId) {
        pollFailures = 0;
        onSpeakerState(request.get("CurrentTransportState"));
      }
    }, request -> {
      if ((id == trackId) && (++pollFailures >= MAX_POLL_FAILURES)) {
        fail(id, "Speaker gone");
      }
    });
    handler.postDelayed(poll, POLL_MS);
  }

  private void onSpeakerState(@Nullable String speakerState) {
    if (!isPlayWhenReady || (speakerState == null)) {
      return;
    }
    switch (speakerState) {
      case "PLAYING":
        if (state != STATE_READY) {
          state = STATE_READY;
          setPlaying(true);
          if (!isTrackHeard && (resumeMs > 0)) {
            resume(trackId, resumeMs);
          }
          resumeMs = 0;
          isTrackHeard = true;
          invalidateState();
        }
        break;
      case "PAUSED_PLAYBACK":
        // With the speaker's own button
        if (state == STATE_READY) {
          setPlaying(false);
          isPlayWhenReady = false;
          updateLocks();
          invalidateState();
        }
        break;
      case "STOPPED":
      case "NO_MEDIA_PRESENT":
        onSpeakerStopped();
        break;
      default:
        // TRANSITIONING
        checkStart();
    }
  }

  private void onSpeakerStopped() {
    if (state != STATE_READY) {
      checkStart();
      return;
    }
    final MediaItem mediaItem = playlist.get(index).mediaItem;
    final Long durationMs = mediaItem.mediaMetadata.durationMs;
    if ((mediaItem.localConfiguration != null) && relay.hasFailed(mediaItem.localConfiguration.uri.toString())) {
      fail(trackId, "Stream lost");
    } else if ((durationMs == null) || (getPosition() >= durationMs - END_MARGIN_MS)) {
      // Repeated or shuffled as told by the state
      final int next = getNextMediaItemIndex();
      if (next != C.INDEX_UNSET) {
        moveTo(next, 0);
      } else {
        stopSpeaker();
        state = STATE_ENDED;
        updateLocks();
      }
      invalidateState();
    } else {
      setPlaying(false);
      resumeMs = positionMs;
      isTrackToSend = true;
      isPlayWhenReady = false;
      handler.removeCallbacks(poll);
      updateLocks();
      invalidateState();
    }
  }

  private void checkStart() {
    final MediaItem mediaItem = playlist.get(index).mediaItem;
    if ((state == STATE_BUFFERING) && (mediaItem.localConfiguration != null) &&
      relay.hasFailed(mediaItem.localConfiguration.uri.toString())) {
      fail(trackId, "Stream not available");
    } else if ((state == STATE_BUFFERING) && (System.currentTimeMillis() - trackStart > START_TIMEOUT_MS)) {
      fail(trackId, "No sound from the speaker");
    }
  }

  private void resume(int id, long fromMs) {
    final long seconds = fromMs / 1000;
    send(Speakers.AV_TRANSPORT, "Seek", request -> {
      if ((id == trackId) && (playingSince != 0)) {
        positionMs = fromMs;
        playingSince = System.currentTimeMillis();
        invalidateState();
      }
    }, null, "Unit", "REL_TIME", "Target", String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60));
  }

  private void fail(int id, @NonNull String message) {
    if ((id != trackId) || (state == STATE_IDLE)) {
      return;
    }
    Log.w(LOG_TAG, device.getDisplayString() + ": " + message);
    stopSpeaker();
    state = STATE_IDLE;
    error = new PlaybackException(message, null, PlaybackException.ERROR_CODE_REMOTE_ERROR);
    updateLocks();
    invalidateState();
  }

  private void askVolume() {
    send("RenderingControl", "GetVolume", request -> {
      try {
        volume = Math.max(0, Math.min(MAX_VOLUME,
          Math.round((Integer.parseInt(request.get("CurrentVolume")) - volumeMinimum) * MAX_VOLUME / (float) (volumeMaximum - volumeMinimum))));
        invalidateState();
      } catch (NumberFormatException exception) {
        Log.d(LOG_TAG, "Unknown volume");
      }
    }, null, "Channel", "Master");
  }

  private void updateLocks() {
    final boolean isNeeded = isPlayWhenReady && ((state == STATE_READY) || (state == STATE_BUFFERING));
    if (isNeeded && !wakeLock.isHeld()) {
      // Until released, below
      wakeLock.acquire();
      wifiLock.acquire();
    } else if (!isNeeded && wakeLock.isHeld()) {
      wakeLock.release();
      wifiLock.release();
    }
  }

  // Track as speakers want it described (DIDL-Lite)
  @NonNull
  private String getDescription(@NonNull MediaMetadata metadata, @NonNull String url, @NonNull String base) {
    final StringBuilder description = new StringBuilder(
      "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
        "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"1\" parentID=\"0\" restricted=\"1\">");
    append(description, "dc:title", metadata.title);
    append(description, "dc:creator", metadata.artist);
    append(description, "upnp:artist", metadata.artist);
    append(description, "upnp:album", metadata.albumTitle);
    if (metadata.artworkUri != null) {
      append(description, "upnp:albumArtURI", base + relay.add(metadata.artworkUri.toString(), ".jpg"));
    }
    description.append("<upnp:class>object.item.audioItem.musicTrack</upnp:class><res protocolInfo=\"http-get:*:audio/mpeg:")
      .append(DLNA).append("\"");
    if (metadata.durationMs != null) {
      final long seconds = metadata.durationMs / 1000;
      description.append(String.format(Locale.ROOT, " duration=\"%d:%02d:%02d.000\"", seconds / 3600, (seconds / 60) % 60, seconds % 60));
    }
    return description.append(">").append(Request.escapeXml(url)).append("</res></item></DIDL-Lite>").toString();
  }

  private static void append(@NonNull StringBuilder description, @NonNull String tag, @Nullable CharSequence value) {
    if ((value != null) && (value.length() > 0)) {
      description.append('<').append(tag).append('>').append(Request.escapeXml(value.toString())).append("</").append(tag).append('>');
    }
  }

  // Callbacks on the main thread. Arguments: name, value, name, value...
  private void send(@NonNull String serviceId, @NonNull String name,
                    @Nullable Consumer<Map<String, String>> onDone, @Nullable Consumer<Map<String, String>> onFailed,
                    @NonNull String... arguments) {
    final Service service = device.getShortService(serviceId);
    final Action action = (service == null) ? null : service.getAction(name);
    if (action == null) {
      if (onFailed != null) {
        handler.post(() -> onFailed.accept(new HashMap<>()));
      }
      return;
    }
    final Request request = new Request(action, "0") {
      @Override
      protected void onSuccess() {
        if (onDone != null) {
          final Map<String, String> answer = new HashMap<>();
          for (final String key : new String[]{"CurrentTransportState", "CurrentVolume"}) {
            answer.put(key, getResponse(key));
          }
          handler.post(() -> onDone.accept(answer));
        }
      }

      @Override
      protected void onFailure() {
        if (onFailed != null) {
          handler.post(() -> onFailed.accept(new HashMap<>()));
        }
      }
    };
    for (int i = 0; i < arguments.length; i += 2) {
      request.addArgument(arguments[i], arguments[i + 1]);
    }
    requests.schedule(request);
  }
}
