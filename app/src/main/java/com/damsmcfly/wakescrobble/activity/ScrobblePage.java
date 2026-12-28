// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Http;
import com.damsmcfly.wakescrobble.service.Scrobbler;

import org.json.JSONObject;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Last.fm and ListenBrainz accounts
class ScrobblePage extends Page {
  @NonNull
  private final SharedPreferences preferences;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  ScrobblePage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_scrobble, R.string.title_scrobble);
    preferences = Scrobbler.getPreferences(activity);
    // Last.fm
    final CompoundButton lastFmSwitch = view.findViewById(R.id.lastfm_switch);
    bindSwitch(lastFmSwitch, Scrobbler.KEY_LASTFM_ON);
    final EditText userEditText = view.findViewById(R.id.lastfm_user_edit_text);
    final EditText passwordEditText = view.findViewById(R.id.lastfm_password_edit_text);
    userEditText.setText(get(Scrobbler.KEY_LASTFM_USER));
    bindText(view.findViewById(R.id.lastfm_api_key_edit_text), Scrobbler.KEY_LASTFM_API_KEY);
    bindText(view.findViewById(R.id.lastfm_secret_edit_text), Scrobbler.KEY_LASTFM_SECRET);
    final TextView lastFmTextView = view.findViewById(R.id.lastfm_status_text_view);
    lastFmTextView.setText(get(Scrobbler.KEY_LASTFM_SESSION).isEmpty() ?
      activity.getString(R.string.scrobble_not_connected) :
      activity.getString(R.string.scrobble_connected, get(Scrobbler.KEY_LASTFM_USER)));
    view.findViewById(R.id.lastfm_connect_button).setOnClickListener(v -> {
      final String user = userEditText.getText().toString().trim();
      final String password = passwordEditText.getText().toString();
      final String apiKey = get(Scrobbler.KEY_LASTFM_API_KEY);
      final String secret = get(Scrobbler.KEY_LASTFM_SECRET);
      lastFmTextView.setText(R.string.scrobble_connecting);
      executor.execute(() -> {
        String message;
        boolean isConnected = false;
        try {
          // The password is used once, only the session key is kept
          final Map<String, String> params = new TreeMap<>();
          params.put("method", "auth.getMobileSession");
          params.put("username", user);
          params.put("password", password);
          params.put("api_key", apiKey);
          final JSONObject session = Scrobbler.callLastFm(params, secret).getJSONObject("session");
          final String name = session.optString("name", user);
          preferences.edit()
            .putString(Scrobbler.KEY_LASTFM_SESSION, session.getString("key"))
            .putString(Scrobbler.KEY_LASTFM_USER, name)
            .apply();
          message = activity.getString(R.string.scrobble_connected, name);
          isConnected = true;
        } catch (Exception exception) {
          message = activity.getString(R.string.scrobble_failed, exception.getMessage());
        }
        show(lastFmTextView, message, lastFmSwitch, isConnected);
        handler.post(() -> passwordEditText.setText(""));
      });
    });
    // ListenBrainz
    final CompoundButton listenBrainzSwitch = view.findViewById(R.id.listenbrainz_switch);
    bindSwitch(listenBrainzSwitch, Scrobbler.KEY_LISTENBRAINZ_ON);
    bindText(view.findViewById(R.id.listenbrainz_token_edit_text), Scrobbler.KEY_LISTENBRAINZ_TOKEN);
    bindText(view.findViewById(R.id.listenbrainz_url_edit_text), Scrobbler.KEY_LISTENBRAINZ_URL);
    final TextView listenBrainzTextView = view.findViewById(R.id.listenbrainz_status_text_view);
    view.findViewById(R.id.listenbrainz_check_button).setOnClickListener(v -> {
      listenBrainzTextView.setText(R.string.scrobble_connecting);
      executor.execute(() -> {
        String message;
        boolean isConnected = false;
        try {
          final JSONObject answer = new JSONObject(Http.get(
            Scrobbler.getListenBrainzUrl(preferences) + "validate-token", "Token " + get(Scrobbler.KEY_LISTENBRAINZ_TOKEN)));
          isConnected = answer.optBoolean("valid");
          message = isConnected ?
            activity.getString(R.string.scrobble_connected, answer.optString("user_name")) :
            activity.getString(R.string.scrobble_failed, answer.optString("message"));
        } catch (Exception exception) {
          message = activity.getString(R.string.scrobble_failed, exception.getMessage());
        }
        show(listenBrainzTextView, message, listenBrainzSwitch, isConnected);
      });
    });
  }

  // Last scrobbles
  @Override
  void onShow() {
    showLast(R.id.lastfm_last_text_view, Scrobbler.KEY_LASTFM_STATUS);
    showLast(R.id.listenbrainz_last_text_view, Scrobbler.KEY_LISTENBRAINZ_STATUS);
  }

  private void showLast(int id, @NonNull String key) {
    final String last = get(key);
    ((TextView) view.findViewById(id)).setText(last.isEmpty() ? activity.getString(R.string.scrobble_none) : last);
  }

  // Connected: scrobbling on, and waiting scrobbles are sent
  private void show(@NonNull TextView textView, @NonNull String message, @NonNull CompoundButton button, boolean isConnected) {
    handler.post(() -> {
      textView.setText(message);
      if (isConnected) {
        button.setChecked(true);
        Scrobbler.getInstance(activity).sendWaiting();
      }
    });
  }

  @NonNull
  private String get(@NonNull String key) {
    return preferences.getString(key, "").trim();
  }

  // Saved as typed
  private void bindText(@NonNull EditText editText, @NonNull String key) {
    editText.setText(get(key));
    editText.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence s, int start, int count, int after) {
      }

      @Override
      public void onTextChanged(CharSequence s, int start, int before, int count) {
      }

      @Override
      public void afterTextChanged(Editable text) {
        preferences.edit().putString(key, text.toString().trim()).apply();
      }
    });
  }

  private void bindSwitch(@NonNull CompoundButton button, @NonNull String key) {
    button.setChecked(preferences.getBoolean(key, false));
    button.setOnCheckedChangeListener((v, isChecked) -> preferences.edit().putBoolean(key, isChecked).apply());
  }
}
