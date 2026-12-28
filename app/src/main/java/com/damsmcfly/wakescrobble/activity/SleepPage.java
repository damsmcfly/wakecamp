// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.NumberPicker;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.PlayerService;
import com.damsmcfly.wakescrobble.service.Settings;

import java.util.Date;

// Sleep timer: pauses the music later
class SleepPage extends Page {
  private static final int MIN = 5;
  private static final int MAX = 120;

  SleepPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_sleep, R.string.title_sleep);
    final SharedPreferences preferences = Settings.get(activity);
    final NumberPicker picker = view.findViewById(R.id.sleep_number_picker);
    picker.setMinValue(MIN);
    picker.setMaxValue(MAX);
    picker.setValue(preferences.getInt(Settings.KEY_SLEEP_MINUTES, 30));
    view.findViewById(R.id.sleep_start_button).setOnClickListener(v -> {
      // A value being typed counts too
      picker.clearFocus();
      preferences.edit().putInt(Settings.KEY_SLEEP_MINUTES, picker.getValue()).apply();
      final MediaController controller = activity.getController();
      if ((controller == null) || !controller.getPlayWhenReady() || (controller.getMediaItemCount() == 0)) {
        activity.tell(activity.getString(R.string.sleep_not_playing));
      } else {
        set(picker.getValue());
      }
    });
    view.findViewById(R.id.sleep_cancel_button).setOnClickListener(v -> set(0));
  }

  @Override
  void onShow() {
    final MediaController controller = activity.getController();
    final long time = (controller == null) ? 0 : controller.getSessionExtras().getLong(PlayerService.EXTRA_SLEEP_TIME);
    final boolean isOn = (time > System.currentTimeMillis());
    ((TextView) view.findViewById(R.id.sleep_status_text_view)).setText(isOn ?
      activity.getString(R.string.sleep_on, DateFormat.getTimeFormat(activity).format(new Date(time))) :
      activity.getString(R.string.sleep_off));
    view.findViewById(R.id.sleep_cancel_button).setVisibility(isOn ? View.VISIBLE : View.GONE);
  }

  private void set(int minutes) {
    final MediaController controller = activity.getController();
    if (controller != null) {
      final Bundle args = new Bundle();
      args.putInt(PlayerService.EXTRA_MINUTES, minutes);
      // The page follows the session's answer
      controller.sendCustomCommand(new SessionCommand(PlayerService.COMMAND_SLEEP, Bundle.EMPTY), args);
    }
  }
}
