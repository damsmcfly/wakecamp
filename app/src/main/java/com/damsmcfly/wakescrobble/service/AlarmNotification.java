// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.SearchQuery;

import java.util.Calendar;
import java.util.Locale;

// While the alarm is on: when it rings, what it plays, and a button to turn it off
public final class AlarmNotification {
  private static final String CHANNEL_ID = "alarm_on";
  // 0.9.4: could not pop up, and Android does not let the app change that
  private static final String FORMER_CHANNEL_ID = "alarm_set";
  private static final int NOTIFICATION_ID = 12;

  private AlarmNotification() {
  }

  // Shown, changed or removed. Android ignores it without permission.
  public static void update(@NonNull Context context) {
    update(context, false);
  }

  // Pops up at the top of the screen when the user turns the alarm on, not when it only changes
  public static void update(@NonNull Context context, boolean isPopup) {
    final NotificationManager notificationManager = context.getSystemService(NotificationManager.class);
    final AlarmSettings settings = new AlarmSettings(context);
    if (!settings.isOn()) {
      notificationManager.cancel(NOTIFICATION_ID);
      return;
    }
    final NotificationChannel channel = new NotificationChannel(
      CHANNEL_ID, context.getString(R.string.alarm_set_channel), NotificationManager.IMPORTANCE_HIGH);
    channel.setDescription(context.getString(R.string.alarm_set_channel_description));
    channel.setSound(null, null);
    channel.enableVibration(false);
    channel.setShowBadge(false);
    notificationManager.createNotificationChannel(channel);
    notificationManager.deleteNotificationChannel(FORMER_CHANNEL_ID);
    final Calendar next = settings.getNext();
    final String time = next.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.getDefault()) + " " +
      DateFormat.getTimeFormat(context).format(next.getTime());
    final String text = time + " / " + getMusic(context, settings);
    if (isPopup) {
      // Android only pops up a new one
      notificationManager.cancel(NOTIFICATION_ID);
    } else {
      for (final StatusBarNotification shown : notificationManager.getActiveNotifications()) {
        // Left alone if nothing changes: it may be popping up
        if ((shown.getId() == NOTIFICATION_ID) &&
          text.contentEquals(shown.getNotification().extras.getCharSequence(NotificationCompat.EXTRA_TEXT, ""))) {
          return;
        }
      }
    }
    notificationManager.notify(NOTIFICATION_ID, new NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_alarm_white_24dp)
      .setColor(context.getColor(R.color.accent))
      .setContentTitle(context.getString(R.string.title_alarm))
      .setContentText(text)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setSilent(!isPopup)
      .setContentIntent(AlarmScheduler.getShowIntent(context))
      .addAction(
        R.drawable.ic_stop_white_24dp,
        context.getString(android.R.string.cancel),
        AlarmScheduler.getIntent(context, AlarmScheduler.ACTION_TURN_OFF))
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setShowWhen(false)
      .build());
  }

  @NonNull
  private static String getMusic(@NonNull Context context, @NonNull AlarmSettings settings) {
    if (settings.getSource() == AlarmSettings.SOURCE_PLAYLIST) {
      return settings.getPlaylist(Playlists.getInstance(context)).name;
    }
    final SearchQuery query = settings.getQuery();
    final BandPage page = SavedPages.getInstance(context).get(query.url);
    return context.getString(R.string.random_from,
      query.isEmpty() ? context.getString(R.string.random_library) : (page == null) ? query.getLabel() : page.name);
  }
}
