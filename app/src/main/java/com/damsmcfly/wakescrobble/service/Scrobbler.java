// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.BuildConfig;
import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Listen;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Sends "now playing" and scrobbles to Last.fm and ListenBrainz.
// Scrobbles wait on disk until they are accepted: none is lost without connection.
public final class Scrobbler {
  public static final String LAST_FM_URL = "https://ws.audioscrobbler.com/2.0/";
  // Preferences of the Scrobbling page
  public static final String KEY_LASTFM_ON = "lastfm_on";
  public static final String KEY_LASTFM_USER = "lastfm_user";
  public static final String KEY_LASTFM_API_KEY = "lastfm_api_key";
  public static final String KEY_LASTFM_SECRET = "lastfm_secret";
  public static final String KEY_LASTFM_SESSION = "lastfm_session";
  public static final String KEY_LASTFM_STATUS = "lastfm_status";
  public static final String KEY_LISTENBRAINZ_ON = "listenbrainz_on";
  public static final String KEY_LISTENBRAINZ_TOKEN = "listenbrainz_token";
  public static final String KEY_LISTENBRAINZ_URL = "listenbrainz_url";
  public static final String KEY_LISTENBRAINZ_STATUS = "listenbrainz_status";
  private static final String LISTENBRAINZ_URL = "https://api.listenbrainz.org/1/";
  private static final String LOG_TAG = Scrobbler.class.getSimpleName();
  private static final String CLIENT = "wakescrobble";
  private static final int MAX_WAITING = 500;
  // Last.fm refuses older scrobbles
  private static final long MAX_AGE_SECONDS = 14 * 24 * 3600L;
  @Nullable
  private static Scrobbler instance = null;
  @NonNull
  private final Context context;
  @NonNull
  private final SharedPreferences preferences;
  @NonNull
  private final AtomicFile file;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  // Executor thread
  private final List<Listen> waiting = new ArrayList<>();
  // Main thread: current track
  @Nullable
  private Listen listen = null;
  private boolean isScrobbled = false;
  private long playedMs = 0;
  // -1 while not playing
  private long playingSince = -1;
  private final Runnable scrobbleRunnable = this::scrobbleIfDue;

  private Scrobbler(@NonNull Context context) {
    this.context = context;
    preferences = getPreferences(context);
    file = new AtomicFile(new File(context.getFilesDir(), "waiting_scrobbles.json"));
    executor.execute(() -> {
      if (file.getBaseFile().exists()) {
        try {
          final JSONArray array = new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
          for (int i = 0; i < array.length(); i++) {
            waiting.add(Listen.fromJson(array.getJSONObject(i)));
          }
        } catch (Exception exception) {
          Log.e(LOG_TAG, "Waiting scrobbles could not be read", exception);
        }
      }
    });
    sendWaiting();
  }

  @NonNull
  public static synchronized Scrobbler getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new Scrobbler(context.getApplicationContext());
    }
    return instance;
  }

  // Apart from the others: accounts are not part of Android's backup
  @NonNull
  public static SharedPreferences getPreferences(@NonNull Context context) {
    return context.getSharedPreferences("accounts", Context.MODE_PRIVATE);
  }

  // API root, ending with "/": ListenBrainz, or the compatible server given (".../1/" added if missing)
  @NonNull
  public static String getListenBrainzUrl(@NonNull SharedPreferences preferences) {
    String url = preferences.getString(KEY_LISTENBRAINZ_URL, "").trim().replaceAll("/+$", "");
    if (url.isEmpty()) {
      return LISTENBRAINZ_URL;
    }
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
      url = "https://" + url;
    }
    return (url.endsWith("/1") ? url : url + "/1") + "/";
  }

  // Last.fm signature: md5 of sorted name+value pairs, then the shared secret
  @NonNull
  public static String sign(@NonNull Map<String, String> params, @NonNull String secret) throws Exception {
    final StringBuilder builder = new StringBuilder();
    for (final Map.Entry<String, String> entry : new TreeMap<>(params).entrySet()) {
      if (!entry.getKey().equals("format")) {
        builder.append(entry.getKey()).append(entry.getValue());
      }
    }
    final byte[] digest = MessageDigest.getInstance("MD5").digest(builder.append(secret).toString().getBytes(StandardCharsets.UTF_8));
    final StringBuilder hexadecimal = new StringBuilder();
    for (final byte b : digest) {
      hexadecimal.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
    }
    return hexadecimal.toString();
  }

  // Signed request; Last.fm may report an error inside a normal answer, or with an HTTP error
  @NonNull
  public static JSONObject callLastFm(@NonNull Map<String, String> params, @NonNull String secret) throws Exception {
    params.put("api_sig", sign(params, secret));
    params.put("format", "json");
    JSONObject answer;
    try {
      answer = new JSONObject(Http.postForm(LAST_FM_URL, params));
    } catch (Http.HttpException exception) {
      try {
        answer = new JSONObject(exception.body);
      } catch (JSONException jsonException) {
        throw exception;
      }
      if (!answer.has("error")) {
        throw exception;
      }
    }
    if (answer.has("error")) {
      throw new LastFmException(answer.optInt("error"), answer.optString("message"));
    }
    return answer;
  }

  // New track, null at the end. Main thread.
  void onTrack(@Nullable Listen newListen) {
    scrobbleIfDue();
    handler.removeCallbacks(scrobbleRunnable);
    listen = newListen;
    isScrobbled = false;
    playedMs = 0;
    if (playingSince >= 0) {
      playingSince = System.currentTimeMillis();
      startListen();
    }
  }

  // Tags of the current track were corrected; too late once scrobbled. Main thread.
  void onTags(@NonNull Listen corrected) {
    if ((listen == null) || isScrobbled || listen.hasSameTags(corrected)) {
      return;
    }
    listen.setTags(corrected);
    if (listen.startedAt != 0) {
      History.getInstance(context).update();
    }
    if (playingSince >= 0) {
      final Listen current = listen;
      executor.execute(() -> sendNowPlaying(current));
    }
  }

  // Playback started or stopped. Main thread.
  void onPlaying(boolean isPlaying) {
    if (isPlaying && (playingSince < 0)) {
      playingSince = System.currentTimeMillis();
      startListen();
    } else if (!isPlaying && (playingSince >= 0)) {
      scrobbleIfDue();
      playedMs = getPlayedMs();
      playingSince = -1;
      handler.removeCallbacks(scrobbleRunnable);
    }
  }

  // Sends again what is waiting
  public void sendWaiting() {
    executor.execute(this::flush);
  }

  private long getPlayedMs() {
    return playedMs + ((playingSince < 0) ? 0 : System.currentTimeMillis() - playingSince);
  }

  private void startListen() {
    if (listen == null) {
      return;
    }
    if (listen.startedAt == 0) {
      listen.startedAt = System.currentTimeMillis() / 1000;
      History.getInstance(context).add(listen);
    }
    final Listen current = listen;
    executor.execute(() -> sendNowPlaying(current));
    final int needed = listen.getNeededSeconds();
    if (!isScrobbled && (needed >= 0)) {
      handler.removeCallbacks(scrobbleRunnable);
      handler.postDelayed(scrobbleRunnable, Math.max(0, needed * 1000L - getPlayedMs()));
    }
  }

  private void scrobbleIfDue() {
    if ((listen == null) || isScrobbled || (listen.getNeededSeconds() < 0) || (getPlayedMs() < listen.getNeededSeconds() * 1000L)) {
      return;
    }
    isScrobbled = true;
    final Listen done = listen;
    done.isForLastFm = preferences.getBoolean(KEY_LASTFM_ON, false);
    done.isForListenBrainz = preferences.getBoolean(KEY_LISTENBRAINZ_ON, false);
    if (done.isForLastFm || done.isForListenBrainz) {
      executor.execute(() -> {
        waiting.add(done);
        while (waiting.size() > MAX_WAITING) {
          waiting.remove(0);
        }
        save();
        flush();
      });
    }
  }

  @NonNull
  private String get(@NonNull String key) {
    return preferences.getString(key, "").trim();
  }

  // From here: executor thread

  private void sendNowPlaying(@NonNull Listen current) {
    if (current.artist.isEmpty() || current.title.isEmpty()) {
      return;
    }
    // Not important enough to be sent again
    try {
      if (preferences.getBoolean(KEY_LASTFM_ON, false)) {
        sendToLastFm(current, true);
      }
    } catch (Exception exception) {
      Log.d(LOG_TAG, "Last.fm now playing failed", exception);
    }
    try {
      if (preferences.getBoolean(KEY_LISTENBRAINZ_ON, false)) {
        sendToListenBrainz(current, true);
      }
    } catch (Exception exception) {
      Log.d(LOG_TAG, "ListenBrainz now playing failed", exception);
    }
  }

  // Oldest first. A service that fails is left alone until next time.
  private void flush() {
    boolean isLastFmDown = false;
    boolean isListenBrainzDown = false;
    final Iterator<Listen> iterator = waiting.iterator();
    boolean isChanged = false;
    while (iterator.hasNext()) {
      final Listen item = iterator.next();
      final String what = item.artist + " – " + item.title;
      if (item.isForLastFm && !isLastFmDown) {
        try {
          if (System.currentTimeMillis() / 1000 - item.startedAt < MAX_AGE_SECONDS) {
            sendToLastFm(item, false);
            setStatus(KEY_LASTFM_STATUS, true, what);
            History.getInstance(context).setScrobbled(item, "Last.fm");
          }
          item.isForLastFm = false;
          isChanged = true;
        } catch (Exception exception) {
          setStatus(KEY_LASTFM_STATUS, false, what + ": " + exception.getMessage());
          if (isTemporary(exception)) {
            isLastFmDown = true;
          } else {
            item.isForLastFm = false;
            isChanged = true;
          }
        }
      }
      if (item.isForListenBrainz && !isListenBrainzDown) {
        try {
          sendToListenBrainz(item, false);
          setStatus(KEY_LISTENBRAINZ_STATUS, true, what);
          History.getInstance(context).setScrobbled(item, "ListenBrainz");
          item.isForListenBrainz = false;
          isChanged = true;
        } catch (Exception exception) {
          setStatus(KEY_LISTENBRAINZ_STATUS, false, what + ": " + exception.getMessage());
          if (isTemporary(exception)) {
            isListenBrainzDown = true;
          } else {
            item.isForListenBrainz = false;
            isChanged = true;
          }
        }
      }
      if (!item.isForLastFm && !item.isForListenBrainz) {
        iterator.remove();
      }
    }
    if (isChanged) {
      save();
    }
  }

  // Refused for good only when the listen itself is at fault. A login problem can be fixed by the user.
  private static boolean isTemporary(@NonNull Exception exception) {
    if (exception instanceof LastFmException) {
      final int code = ((LastFmException) exception).code;
      // 6: invalid parameters, 7: invalid resource
      return (code != 6) && (code != 7);
    }
    return !(exception instanceof Http.HttpException) || (((Http.HttpException) exception).code != 400);
  }

  private void sendToLastFm(@NonNull Listen item, boolean isNowPlaying) throws Exception {
    final String secret = get(KEY_LASTFM_SECRET);
    final String session = get(KEY_LASTFM_SESSION);
    if (session.isEmpty()) {
      throw new IOException(context.getString(R.string.scrobble_not_connected));
    }
    final Map<String, String> params = item.toLastFm(isNowPlaying);
    params.put("method", isNowPlaying ? "track.updateNowPlaying" : "track.scrobble");
    params.put("api_key", get(KEY_LASTFM_API_KEY));
    params.put("sk", session);
    callLastFm(params, secret);
  }

  private void sendToListenBrainz(@NonNull Listen item, boolean isNowPlaying) throws Exception {
    final String token = get(KEY_LISTENBRAINZ_TOKEN);
    if (token.isEmpty()) {
      throw new IOException(context.getString(R.string.scrobble_not_connected));
    }
    Http.postJson(
      getListenBrainzUrl(preferences) + "submit-listens",
      item.toListenBrainz(isNowPlaying, CLIENT, BuildConfig.VERSION_NAME).toString(),
      "Token " + token);
  }

  private void save() {
    try {
      final JSONArray array = new JSONArray();
      for (final Listen item : waiting) {
        array.put(item.toJson());
      }
      Library.write(file, array.toString());
    } catch (JSONException exception) {
      Log.e(LOG_TAG, "Waiting scrobbles could not be saved", exception);
    }
  }

  // Last result, shown on the Scrobbling page
  private void setStatus(@NonNull String key, boolean isOk, @NonNull String text) {
    final String time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date());
    preferences.edit().putString(key, (isOk ? "✓ " : "✗ ") + time + "  " + text).apply();
  }

  public static final class LastFmException extends Exception {
    final int code;

    LastFmException(int code, @NonNull String message) {
      super(message);
      this.code = code;
    }
  }
}
