// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.damsmcfly.wakescrobble.R;

import java.util.function.BooleanSupplier;

final class UiUtils {
  private static final String LOG_TAG = UiUtils.class.getSimpleName();

  private UiUtils() {
  }

  static int getThemeAttributeColor(@NonNull Context context, int attribute) {
    final TypedArray typedArray = context.obtainStyledAttributes(new int[]{attribute});
    try {
      return typedArray.getColor(0, 0);
    } finally {
      typedArray.recycle();
    }
  }

  // Android draws apps behind its bars: keep content clear of them, and of the keyboard
  static void applyInsets(@NonNull View view) {
    final int left = view.getPaddingLeft();
    final int top = view.getPaddingTop();
    final int right = view.getPaddingRight();
    final int bottom = view.getPaddingBottom();
    ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
      final Insets insets = windowInsets.getInsets(
        WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
      v.setPadding(left + insets.left, top + insets.top, right + insets.right, bottom + insets.bottom);
      return WindowInsetsCompat.CONSUMED;
    });
  }

  // Start icon next to the centered text; Android leaves it at the edge
  static void centerIcon(@NonNull TextView button) {
    button.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
      final Drawable icon = button.getCompoundDrawablesRelative()[0];
      final int content = icon.getIntrinsicWidth() + button.getCompoundDrawablePadding() +
        (int) Math.ceil(button.getPaint().measureText(button.getText().toString()));
      final int padding = Math.max(0, (right - left - content) / 2 - 1);
      if (padding != button.getPaddingStart()) {
        // Not during the layout
        button.post(() -> button.setPaddingRelative(padding, 0, padding, 0));
      }
    });
  }

  static void openWeb(@NonNull Activity activity, @NonNull String url) {
    try {
      activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (ActivityNotFoundException exception) {
      Log.e(LOG_TAG, "No browser", exception);
    }
  }

  // Closed once saved; stays open if something is missing
  static void showForm(@NonNull Activity activity, int title, @NonNull View form, @NonNull EditText firstEditText, @NonNull BooleanSupplier onSave) {
    final AlertDialog dialog = new AlertDialog.Builder(activity)
      .setTitle(title)
      .setView(form)
      .setPositiveButton(R.string.save, null)
      .setNegativeButton(android.R.string.cancel, null)
      .create();
    dialog.show();
    firstEditText.setSelection(firstEditText.length());
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      if (onSave.getAsBoolean()) {
        dialog.dismiss();
      }
    });
  }
}
