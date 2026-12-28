// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.widget.TextView;

import androidx.annotation.NonNull;

import com.damsmcfly.wakescrobble.BuildConfig;
import com.damsmcfly.wakescrobble.R;

class AboutPage extends Page {
  AboutPage(@NonNull MainActivity activity) {
    super(activity, R.layout.page_about, R.string.title_about);
    ((TextView) view.findViewById(R.id.about_version_text_view)).setText(BuildConfig.VERSION_NAME);
    view.findViewById(R.id.about_update_button).setOnClickListener(v -> UpdateChecker.check(activity, true));
    link(R.id.about_website_button, "https://www.sweeep.fr");
    link(R.id.about_source_button, "https://github.com/damsmcfly/wakescrobble");
    link(R.id.about_radioupnp_button, "https://github.com/watea/RadioUpnp");
  }

  private void link(int id, @NonNull String url) {
    view.findViewById(id).setOnClickListener(v -> UiUtils.openWeb(activity, url));
  }
}
