// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.activity.MainActivity;

// Sets the alarm in Android, which shows it in the status bar and on the lock screen
public final class AlarmScheduler {
  // Button of the notification
  static final String ACTION_TURN_OFF = "com.damsmcfly.wakescrobble.TURN_OFF";
  private static final String LOG_TAG = AlarmScheduler.class.getSimpleName();

  private AlarmScheduler() {
  }

  public static boolean isAllowed(@NonNull Context context) {
    return (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) || getAlarmManager(context).canScheduleExactAlarms();
  }

  // False if Android refuses
  public static boolean turnOn(@NonNull Context context) {
    return turnOn(context, false);
  }

  // Turned on by the user: the notification pops up
  public static boolean turnOn(@NonNull Context context, boolean isByUser) {
    final AlarmSettings settings = new AlarmSettings(context);
    final boolean isSet = set(context, AlarmService.ACTION_RING, settings.getNext().getTimeInMillis());
    settings.setOn(isSet);
    AlarmNotification.update(context, isByUser);
    return isSet;
  }

  public static void turnOff(@NonNull Context context) {
    new AlarmSettings(context).setOn(false);
    getAlarmManager(context).cancel(getIntent(context, AlarmService.ACTION_RING));
    AlarmNotification.update(context);
  }

  static boolean snooze(@NonNull Context context, long time) {
    return set(context, AlarmService.ACTION_RING_AGAIN, time);
  }

  static void cancelSnooze(@NonNull Context context) {
    getAlarmManager(context).cancel(getIntent(context, AlarmService.ACTION_RING_AGAIN));
  }

  private static boolean set(@NonNull Context context, @NonNull String action, long time) {
    if (!isAllowed(context)) {
      return false;
    }
    try {
      getAlarmManager(context).setAlarmClock(new AlarmManager.AlarmClockInfo(time, getShowIntent(context)), getIntent(context, action));
      return true;
    } catch (SecurityException exception) {
      Log.e(LOG_TAG, "Alarm refused", exception);
      return false;
    }
  }

  // Opens the alarm page
  @NonNull
  static PendingIntent getShowIntent(@NonNull Context context) {
    return PendingIntent.getActivity(
      context,
      0,
      new Intent(MainActivity.ACTION_ALARM, null, context, MainActivity.class),
      PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  @NonNull
  static PendingIntent getIntent(@NonNull Context context, @NonNull String action) {
    return PendingIntent.getBroadcast(
      context,
      0,
      new Intent(action, null, context, AlarmReceiver.class),
      PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  @NonNull
  private static AlarmManager getAlarmManager(@NonNull Context context) {
    return (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
  }

  // Alarm time, or end of a snooze
  public static class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
      if (ACTION_TURN_OFF.equals(intent.getAction())) {
        turnOff(context);
        return;
      }
      if (AlarmService.ACTION_RING.equals(intent.getAction())) {
        // Next one first: it must be set whatever happens now
        if (new AlarmSettings(context).getDays() == 0) {
          turnOff(context);
        } else {
          turnOn(context);
        }
      }
      context.startForegroundService(new Intent(intent.getAction(), null, context, AlarmService.class));
    }
  }

  // Android drops alarms when it restarts and when the app is updated, and the clock may be changed
  public static class RearmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
      final String action = intent.getAction();
      if ((Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) ||
        Intent.ACTION_TIMEZONE_CHANGED.equals(action) || Intent.ACTION_TIME_CHANGED.equals(action)) &&
        new AlarmSettings(context).isOn()) {
        final boolean isSet = turnOn(context);
        Log.d(LOG_TAG, "Alarm set again: " + isSet);
      }
    }
  }
}
