// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.SharedPreferences;
import android.widget.CompoundButton;
import android.widget.RadioGroup;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

class SettingsPage extends Page {
  // Index is Settings.THEME_*
  private static final int[] THEME_BUTTONS = {R.id.theme_system_radio_button, R.id.theme_dark_radio_button, R.id.theme_light_radio_button};
  private static final String[] LAUNCH_PAGES = {Settings.LAUNCH_LAST, "search", "pages", "library", "playlists", "history", "speakers"};
  private static final int[] LAUNCH_LABELS = {R.string.launch_last, R.string.title_search, R.string.title_pages, R.string.title_library,
    R.string.title_playlists, R.string.title_history, R.string.nav_speakers};

  SettingsPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_settings, R.string.title_settings);
    final SharedPreferences preferences = Settings.get(activity);
    final RadioGroup themeRadioGroup = view.findViewById(R.id.theme_radio_group);
    themeRadioGroup.check(THEME_BUTTONS[Math.max(0, Math.min(2, preferences.getInt(Settings.KEY_THEME, Settings.THEME_SYSTEM)))]);
    themeRadioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      for (int i = 0; i < THEME_BUTTONS.length; i++) {
        if (THEME_BUTTONS[i] == checkedId) {
          preferences.edit().putInt(Settings.KEY_THEME, i).apply();
        }
      }
      // Android starts the screen again if it changes
      Settings.applyTheme(activity);
    });
    final List<String> labels = new ArrayList<>();
    for (final int label : LAUNCH_LABELS) {
      labels.add(activity.getString(label));
    }
    final String launchPage = preferences.getString(Settings.KEY_LAUNCH_PAGE, LAUNCH_PAGES[1]);
    Dropdown.fill(view.findViewById(R.id.launch_spinner), labels, Math.max(0, Arrays.asList(LAUNCH_PAGES).indexOf(launchPage)), position ->
      preferences.edit().putString(Settings.KEY_LAUNCH_PAGE, LAUNCH_PAGES[position]).apply());
    final CompoundButton updateSwitch = view.findViewById(R.id.update_switch);
    updateSwitch.setChecked(preferences.getBoolean(Settings.KEY_UPDATE_CHECK, true));
    updateSwitch.setOnCheckedChangeListener((button, isChecked) ->
      preferences.edit().putBoolean(Settings.KEY_UPDATE_CHECK, isChecked).apply());
  }
}
