// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.Manifest;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.icu.text.DateFormatSymbols;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ToggleButton;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.widget.SwitchCompat;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.Playlist;
import com.damsmcfly.wakescrobble.model.SearchQuery;
import com.damsmcfly.wakescrobble.service.AlarmNotification;
import com.damsmcfly.wakescrobble.service.AlarmPicker;
import com.damsmcfly.wakescrobble.service.AlarmScheduler;
import com.damsmcfly.wakescrobble.service.AlarmService;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Library;
import com.damsmcfly.wakescrobble.service.Playlists;
import com.damsmcfly.wakescrobble.service.SavedPages;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Locale;
import java.util.function.IntConsumer;

// When the alarm rings, and what it plays
class AlarmPage extends Page {
  private static final int[] SNOOZE_MINUTES = {5, 10, 15};
  private static final int[] SNOOZE_BUTTONS = {R.id.snooze_5_radio_button, R.id.snooze_10_radio_button, R.id.snooze_15_radio_button};
  private static final int[] FADE_SECONDS = {0, 30, 60};
  private static final int[] FADE_BUTTONS = {R.id.fade_off_radio_button, R.id.fade_30_radio_button, R.id.fade_60_radio_button};
  private static final long REFRESH_MS = 30_000;
  private final Handler handler = new Handler(Looper.getMainLooper());
  @NonNull
  private final AlarmSettings settings;
  @NonNull
  private final ActivityResultLauncher<String> notificationLauncher;
  private final TextView timeTextView;
  private final TextView nextTextView;
  private final TextView musicTextView;
  private final RadioGroup sourceRadioGroup;
  private final Spinner playlistSpinner;
  private final Spinner randomSpinner;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final RadioGroup orderRadioGroup;
  private final SwitchCompat onSwitch;
  // Countdown kept right while the page is shown
  private final Runnable refresher = new Runnable() {
    @Override
    public void run() {
      if (view.isAttachedToWindow() && activity.isVisible()) {
        showNext();
        handler.postDelayed(this, REFRESH_MS);
      }
    }
  };

  AlarmPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_alarm, R.string.title_alarm);
    settings = new AlarmSettings(activity);
    timeTextView = view.findViewById(R.id.alarm_time_text_view);
    nextTextView = view.findViewById(R.id.next_alarm_text_view);
    musicTextView = view.findViewById(R.id.alarm_music_text_view);
    sourceRadioGroup = view.findViewById(R.id.source_radio_group);
    UiUtils.centerIcon(view.findViewById(R.id.source_playlist_radio_button));
    UiUtils.centerIcon(view.findViewById(R.id.source_search_radio_button));
    orderRadioGroup = view.findViewById(R.id.order_radio_group);
    playlistSpinner = view.findViewById(R.id.alarm_playlist_spinner);
    randomSpinner = view.findViewById(R.id.alarm_random_spinner);
    onSwitch = view.findViewById(R.id.alarm_on_switch);
    notificationLauncher = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
      if (isGranted) {
        AlarmNotification.update(activity, true);
      } else {
        activity.hint(R.string.alarm_notifications_off, () -> activity.startActivity(
          new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName())));
      }
    });
    timeTextView.setOnClickListener(v -> new TimePickerDialog(
      activity,
      (dialog, hour, minute) -> {
        settings.setTime(hour, minute);
        onTimeChanged();
      },
      settings.getHour(),
      settings.getMinute(),
      DateFormat.is24HourFormat(activity)).show());
    // Days, in locale order
    final ViewGroup daysLayout = view.findViewById(R.id.days);
    final DateFormatSymbols symbols = DateFormatSymbols.getInstance();
    final String[] narrowDays = symbols.getWeekdays(DateFormatSymbols.STANDALONE, DateFormatSymbols.NARROW);
    final String[] fullDays = symbols.getWeekdays();
    for (int i = 0; i < 7; i++) {
      final int day = AlarmSettings.getDayOfWeek(i);
      final int bit = 1 << (day - 1);
      final ToggleButton button = (ToggleButton) daysLayout.getChildAt(i);
      button.setTextOn(narrowDays[day]);
      button.setTextOff(narrowDays[day]);
      button.setChecked((settings.getDays() & bit) != 0);
      button.setContentDescription(fullDays[day]);
      button.setOnCheckedChangeListener((v, isChecked) -> {
        settings.setDays(isChecked ? (settings.getDays() | bit) : (settings.getDays() & ~bit));
        onTimeChanged();
      });
    }
    bind(R.id.snooze_radio_group, SNOOZE_BUTTONS, SNOOZE_MINUTES, settings.getSnoozeMinutes(), settings::setSnoozeMinutes);
    bind(R.id.fade_radio_group, FADE_BUTTONS, FADE_SECONDS, settings.getFadeSeconds(), settings::setFadeSeconds);
    ((RadioButton) view.findViewById(R.id.fade_off_radio_button)).setText(R.string.off);
    onSwitch.setOnClickListener(v -> {
      if (onSwitch.isChecked()) {
        turnOn();
      } else {
        AlarmScheduler.turnOff(activity);
        showNext();
      }
    });
    // Rings now, as it will
    view.findViewById(R.id.try_button).setOnClickListener(v -> {
      if (hasMusic()) {
        remindFullScreen();
        activity.startForegroundService(new Intent(AlarmService.ACTION_RING, null, activity, AlarmService.class));
      }
    });
  }

  @Override
  void onShow() {
    sourceRadioGroup.setOnCheckedChangeListener(null);
    sourceRadioGroup.check((settings.getSource() == AlarmSettings.SOURCE_SEARCH) ? R.id.source_search_radio_button : R.id.source_playlist_radio_button);
    sourceRadioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      settings.setSource((checkedId == R.id.source_search_radio_button) ? AlarmSettings.SOURCE_SEARCH : AlarmSettings.SOURCE_PLAYLIST);
      showMusic();
    });
    orderRadioGroup.setOnCheckedChangeListener(null);
    orderRadioGroup.check(settings.isShuffle() ? R.id.order_random_radio_button : R.id.order_turn_radio_button);
    orderRadioGroup.setOnCheckedChangeListener((group, checkedId) ->
      settings.setShuffle(checkedId == R.id.order_random_radio_button));
    showMusic();
    // Permission may have been taken away
    if (settings.isOn() && !AlarmScheduler.isAllowed(activity)) {
      AlarmScheduler.turnOff(activity);
    }
    onSwitch.setChecked(settings.isOn());
    handler.removeCallbacks(refresher);
    // Attached to the window only after this call
    handler.post(refresher);
    showNext();
  }

  private void bind(int groupId, @NonNull int[] buttons, @NonNull int[] values, int value, @NonNull IntConsumer setter) {
    final RadioGroup group = view.findViewById(groupId);
    for (int i = 0; i < buttons.length; i++) {
      ((RadioButton) view.findViewById(buttons[i])).setText(String.valueOf(values[i]));
      if (values[i] == value) {
        group.check(buttons[i]);
      }
    }
    group.setOnCheckedChangeListener((radioGroup, checkedId) -> {
      for (int i = 0; i < buttons.length; i++) {
        if (buttons[i] == checkedId) {
          setter.accept(values[i]);
        }
      }
    });
  }

  private void showMusic() {
    final boolean isSearch = (settings.getSource() == AlarmSettings.SOURCE_SEARCH);
    final Playlist playlist = settings.getPlaylist(Playlists.getInstance(activity));
    final int count = isSearch ? 0 : playlist.items.size();
    playlistSpinner.setVisibility(isSearch ? View.GONE : View.VISIBLE);
    Dropdown.fillPlaylists(playlistSpinner, Playlists.getInstance(activity).getAll(), playlist.id, id -> {
      settings.setPlaylist(id);
      showMusic();
    });
    orderRadioGroup.setVisibility((count > 1) ? View.VISIBLE : View.GONE);
    randomSpinner.setVisibility(isSearch ? View.VISIBLE : View.GONE);
    fillRandom();
    // Only when there is nothing to play
    musicTextView.setText(isSearch ? R.string.alarm_no_release : R.string.alarm_no_track);
    musicTextView.setVisibility(hasMusic(isSearch) ? View.GONE : View.VISIBLE);
    // It tells what will play
    AlarmNotification.update(activity);
  }

  // Library, saved pages, latest tags
  private void fillRandom() {
    final List<SearchQuery> queries = new ArrayList<>();
    final List<String> labels = new ArrayList<>();
    queries.add(new SearchQuery());
    labels.add(activity.getString(R.string.title_library));
    for (final BandPage page : SavedPages.getInstance(activity).getSorted()) {
      queries.add(page.toQuery());
      labels.add(page.name);
    }
    final SearchQuery tags = settings.getTagQuery();
    if (!tags.isEmpty()) {
      queries.add(tags);
      labels.add(activity.getString(R.string.random_tags, tags.getLabel()));
    }
    final SearchQuery query = settings.getQuery();
    int chosen = -1;
    for (int i = 0; i < queries.size(); i++) {
      chosen = ((chosen < 0) && queries.get(i).isSame(query)) ? i : chosen;
    }
    if (chosen < 0) {
      // Other tags, or a page no longer saved: still used
      chosen = queries.size();
      queries.add(query);
      labels.add(query.url.isEmpty() ? activity.getString(R.string.random_tags, query.getLabel()) : query.getLabel());
    }
    final int current = chosen;
    Dropdown.fill(randomSpinner, labels, chosen, position -> {
      if (position != current) {
        settings.setQuery(queries.get(position));
        executor.execute(() -> AlarmPicker.prepare(activity.getApplicationContext()));
        showMusic();
      }
    });
  }

  private boolean hasMusic(boolean isSearch) {
    return isSearch ? (!settings.getQuery().isEmpty() || !Library.getInstance(activity).getAll().isEmpty()) :
      !settings.getPlaylist(Playlists.getInstance(activity)).items.isEmpty();
  }

  // Tells the user if there is none
  private boolean hasMusic() {
    final boolean isSearch = (settings.getSource() == AlarmSettings.SOURCE_SEARCH);
    if (!hasMusic(isSearch)) {
      activity.tell(activity.getString(isSearch ? R.string.alarm_no_release : R.string.alarm_no_track));
      return false;
    }
    return true;
  }

  private void turnOn() {
    if (!hasMusic()) {
      onSwitch.setChecked(false);
      return;
    }
    if (!AlarmScheduler.turnOn(activity, true)) {
      onSwitch.setChecked(false);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        activity.hint(R.string.alarm_not_allowed, () -> activity.startActivity(
          new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + activity.getPackageName()))));
      }
      return;
    }
    activity.tell(showNext());
    remindFullScreen();
    if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) &&
      (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) {
      notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
    }
  }

  // Android 14+: the alarm screen over the lock screen may need a permission
  private void remindFullScreen() {
    if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) &&
      !activity.getSystemService(NotificationManager.class).canUseFullScreenIntent()) {
      activity.hint(R.string.alarm_full_screen_off, () -> activity.startActivity(
        new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + activity.getPackageName()))));
    }
  }

  // The alarm follows if it is on
  private void onTimeChanged() {
    if (settings.isOn()) {
      onSwitch.setChecked(AlarmScheduler.turnOn(activity));
    }
    showNext();
  }

  // "Rings tomorrow at 07:00, in 8 h 12 min"; returns the text
  @NonNull
  private String showNext() {
    final Calendar time = Calendar.getInstance();
    time.set(Calendar.HOUR_OF_DAY, settings.getHour());
    time.set(Calendar.MINUTE, settings.getMinute());
    timeTextView.setText(DateFormat.getTimeFormat(activity).format(time.getTime()));
    final String text;
    // A one-time alarm turns itself off
    onSwitch.setChecked(settings.isOn());
    view.findViewById(R.id.days_hint_text_view).setVisibility((settings.getDays() == 0) ? View.VISIBLE : View.GONE);
    if (settings.isOn()) {
      final Calendar next = settings.getNext();
      final String nextTime = DateFormat.getTimeFormat(activity).format(next.getTime());
      // Rounded up: "in 1 min" until it rings
      final int minutes = (int) Math.max(1, (next.getTimeInMillis() - System.currentTimeMillis() + 59_999) / 60_000);
      final String in = (minutes < 60) ? activity.getString(R.string.in_minutes, minutes) :
        (minutes < 24 * 60) ? activity.getString(R.string.in_hours, minutes / 60, minutes % 60) :
          activity.getString(R.string.in_days, minutes / (24 * 60), (minutes / 60) % 24);
      final Calendar tomorrow = Calendar.getInstance();
      tomorrow.add(Calendar.DAY_OF_YEAR, 1);
      if (isSameDay(next, Calendar.getInstance())) {
        text = activity.getString(R.string.next_today, nextTime, in);
      } else if (isSameDay(next, tomorrow)) {
        text = activity.getString(R.string.next_tomorrow, nextTime, in);
      } else {
        text = activity.getString(R.string.next_day,
          next.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.getDefault()), nextTime, in);
      }
    } else {
      text = activity.getString(R.string.next_off);
    }
    nextTextView.setText(text);
    nextTextView.setAlpha(settings.isOn() ? 1f : 0.6f);
    return text;
  }

  private static boolean isSameDay(@NonNull Calendar first, @NonNull Calendar second) {
    return (first.get(Calendar.YEAR) == second.get(Calendar.YEAR)) && (first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR));
  }
}
