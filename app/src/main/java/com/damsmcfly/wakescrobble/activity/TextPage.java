// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.R;

// Explanation and one button: export, import, report, donation
class TextPage extends Page {
  TextPage(@NonNull MainActivity activity, int title, int text, int buttonText, @NonNull Runnable action) {
    super(activity, R.layout.page_text, title);
    ((TextView) view.findViewById(R.id.page_text_view)).setText(text);
    final Button button = view.findViewById(R.id.page_button);
    button.setText(buttonText);
    button.setOnClickListener(v -> action.run());
  }
}
