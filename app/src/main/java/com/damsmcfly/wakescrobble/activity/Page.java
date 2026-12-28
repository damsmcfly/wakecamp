// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.view.View;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.R;

// One tab of the main screen
abstract class Page {
  @NonNull
  final MainActivity activity;
  @NonNull
  final View view;
  final int title;

  Page(@NonNull MainActivity activity, int layout, int title) {
    this.activity = activity;
    this.title = title;
    view = activity.getLayoutInflater().inflate(layout, activity.findViewById(R.id.content), false);
  }

  @NonNull
  String getTitle() {
    return activity.getString(title);
  }

  // Just opened by the user
  void onOpen() {
  }

  // Shown, or something it shows has changed
  void onShow() {
  }
}
