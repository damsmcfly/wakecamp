// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;

// Settings page
public final class Settings {
  public static final String KEY_THEME = "theme";
  public static final String KEY_SLEEP_MINUTES = "sleep_minutes";
  public static final String KEY_UPDATE_CHECK = "update_check";
  // LAUNCH_LAST, or the name of a tab
  public static final String KEY_LAUNCH_PAGE = "launch_page";
  public static final String KEY_LAST_PAGE = "last_page";
  public static final String LAUNCH_LAST = "last";
  public static final int THEME_SYSTEM = 0;
  public static final int THEME_DARK = 1;
  public static final int THEME_LIGHT = 2;

  private Settings() {
  }

  @NonNull
  public static SharedPreferences get(@NonNull Context context) {
    return context.getSharedPreferences("settings", Context.MODE_PRIVATE);
  }

  public static void applyTheme(@NonNull Context context) {
    final int theme = get(context).getInt(KEY_THEME, THEME_SYSTEM);
    AppCompatDelegate.setDefaultNightMode((theme == THEME_DARK) ? AppCompatDelegate.MODE_NIGHT_YES :
      (theme == THEME_LIGHT) ? AppCompatDelegate.MODE_NIGHT_NO : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
  }
}
