// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.SharedPreferences;
import android.widget.CompoundButton;
import android.widget.RadioGroup;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Settings;

class SettingsPage extends Page {
  // Index is Settings.THEME_*
  private static final int[] THEME_BUTTONS = {R.id.theme_system_radio_button, R.id.theme_dark_radio_button, R.id.theme_light_radio_button};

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
    final CompoundButton updateSwitch = view.findViewById(R.id.update_switch);
    updateSwitch.setChecked(preferences.getBoolean(Settings.KEY_UPDATE_CHECK, true));
    updateSwitch.setOnCheckedChangeListener((button, isChecked) ->
      preferences.edit().putBoolean(Settings.KEY_UPDATE_CHECK, isChecked).apply());
  }
}
