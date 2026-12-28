// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Lan;
import com.damsmcfly.wakescrobble.service.Speakers;
import com.damsmcfly.wakescrobble.upnp.Device;

import java.util.List;

// Where the music plays: this phone, or a UPnP/DLNA speaker
class SpeakersPage extends Page {
  @NonNull
  private final Speakers speakers;
  @NonNull
  private final ActivityResultLauncher<String> permissionLauncher;
  private boolean isAsked = false;

  SpeakersPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_speakers, R.string.title_speakers);
    speakers = Speakers.getInstance(activity);
    permissionLauncher = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
      if (isGranted) {
        speakers.search();
      }
      show();
    });
    view.findViewById(R.id.speakers_search_button).setOnClickListener(v -> {
      if (isAllowed()) {
        speakers.search();
      } else {
        ask();
      }
    });
  }

  // Android 17 asks before an app may use the home network
  private boolean isAllowed() {
    return (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) ||
      (activity.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED);
  }

  private void ask() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
      permissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
    }
  }

  @Override
  void onOpen() {
    if (isAllowed()) {
      speakers.search();
    } else if (!isAsked) {
      isAsked = true;
      ask();
    }
  }

  @Override
  void onShow() {
    show();
  }

  private void show() {
    final ViewGroup list = view.findViewById(R.id.speakers_layout);
    list.removeAllViews();
    final Device selected = speakers.getSelected();
    addRow(list, null, activity.getString(R.string.this_phone), selected == null);
    final List<Device> devices = speakers.getDevices();
    if ((selected != null) && !devices.contains(selected)) {
      devices.add(0, selected);
    }
    for (final Device device : devices) {
      addRow(list, device, device.getDisplayString(), device.equals(selected));
    }
    final TextView statusTextView = view.findViewById(R.id.speakers_status_text_view);
    statusTextView.setText(!isAllowed() ? R.string.speakers_not_allowed :
      !Lan.isOn(activity) ? R.string.speakers_no_wifi : R.string.speakers_searching);
    statusTextView.setVisibility(devices.isEmpty() ? View.VISIBLE : View.GONE);
  }

  private void addRow(@NonNull ViewGroup list, @Nullable Device device, @NonNull String name, boolean isSelected) {
    final View row = activity.getLayoutInflater().inflate(R.layout.row_speaker, list, false);
    final ImageView imageView = row.findViewById(R.id.speaker_icon);
    final Bitmap icon = (device == null) ? null : device.getIcon();
    if (icon == null) {
      imageView.setImageResource((device == null) ? R.drawable.ic_phone_24dp : R.drawable.ic_speaker_24dp);
      imageView.setColorFilter(activity.getColor(R.color.text));
    } else {
      imageView.setImageBitmap(icon);
    }
    ((TextView) row.findViewById(R.id.speaker_name)).setText(name);
    ((RadioButton) row.findViewById(R.id.speaker_radio_button)).setChecked(isSelected);
    row.setOnClickListener(v -> speakers.select(device));
    list.addView(row);
  }
}
