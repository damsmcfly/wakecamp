// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.damsmcfly.wakescrobble.BuildConfig;
import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Http;
import com.damsmcfly.wakescrobble.service.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// The app isn't on a store: tells when a newer GitHub release is out
final class UpdateChecker {
  private static final String LOG_TAG = UpdateChecker.class.getSimpleName();
  private static final String LATEST_URL = "https://api.github.com/repos/damsmcfly/wakescrobble/releases/latest";
  private static final String KEY_LAST = "update_last_check";
  private static final String KEY_SKIPPED = "update_skipped";
  private static final long INTERVAL_MS = 24 * 3600 * 1000L;
  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());

  private UpdateChecker() {
  }

  // At launch, at most once a day, if allowed
  static void checkIfDue(@NonNull MainActivity activity) {
    final SharedPreferences preferences = Settings.get(activity);
    if (preferences.getBoolean(Settings.KEY_UPDATE_CHECK, true) &&
      (System.currentTimeMillis() - preferences.getLong(KEY_LAST, 0) > INTERVAL_MS)) {
      check(activity, false);
    }
  }

  // Manual: also tells when up to date or failed, and shows a skipped version again
  static void check(@NonNull MainActivity activity, boolean isManual) {
    EXECUTOR.execute(() -> {
      String version = null;
      String url = "";
      try {
        final JSONObject json = new JSONObject(Http.get(LATEST_URL, null));
        version = json.optString("tag_name").replaceFirst("^[vV]", "");
        url = json.optString("html_url");
        final JSONArray assets = json.optJSONArray("assets");
        for (int i = 0; (assets != null) && (i < assets.length()); i++) {
          if (assets.getJSONObject(i).optString("name").endsWith(".apk")) {
            url = assets.getJSONObject(i).optString("browser_download_url", url);
          }
        }
      } catch (Http.HttpException exception) {
        // No release published yet
        version = (exception.code == 404) ? "0" : null;
      } catch (Exception exception) {
        Log.d(LOG_TAG, "Update check failed", exception);
      }
      final String latest = version;
      final String latestUrl = url;
      HANDLER.post(() -> show(activity, isManual, latest, latestUrl));
    });
  }

  private static void show(@NonNull MainActivity activity, boolean isManual, String version, @NonNull String url) {
    if (activity.isFinishing() || activity.isDestroyed()) {
      return;
    }
    if (version == null) {
      if (isManual) {
        activity.tell(activity.getString(R.string.update_failed));
      }
      return;
    }
    final SharedPreferences preferences = Settings.get(activity);
    preferences.edit().putLong(KEY_LAST, System.currentTimeMillis()).apply();
    if (compare(version, BuildConfig.VERSION_NAME) <= 0) {
      if (isManual) {
        activity.tell(activity.getString(R.string.update_none));
      }
      return;
    }
    if (!isManual && version.equals(preferences.getString(KEY_SKIPPED, ""))) {
      return;
    }
    new AlertDialog.Builder(activity)
      .setTitle(R.string.update_title)
      .setMessage(activity.getString(R.string.update_message, version, BuildConfig.VERSION_NAME))
      .setPositiveButton(R.string.update_download, (dialog, which) -> UiUtils.openWeb(activity, url))
      .setNegativeButton(R.string.update_later, null)
      .setNeutralButton(R.string.update_skip, (dialog, which) -> preferences.edit().putString(KEY_SKIPPED, version).apply())
      .show();
  }

  // Number by number: "1.10.0" is newer than "1.9.0"
  private static int compare(@NonNull String version, @NonNull String other) {
    final String[] parts = version.split("\\D+");
    final String[] otherParts = other.split("\\D+");
    for (int i = 0; i < Math.max(parts.length, otherParts.length); i++) {
      final int result = Integer.compare(toInt(parts, i), toInt(otherParts, i));
      if (result != 0) {
        return result;
      }
    }
    return 0;
  }

  private static int toInt(@NonNull String[] parts, int index) {
    try {
      return (index < parts.length) ? Integer.parseInt(parts[index]) : 0;
    } catch (NumberFormatException exception) {
      return 0;
    }
  }
}
