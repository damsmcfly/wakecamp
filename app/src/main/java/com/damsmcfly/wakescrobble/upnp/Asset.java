// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.upnp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

abstract class Asset {
  private boolean isOnError;

  @NonNull
  static String getTag(@Nullable String tag) {
    return (tag == null) ? "Unknown" : tag;
  }

  public boolean isOnError() {
    return isOnError;
  }

  void setOnError() {
    isOnError = true;
  }

  void endParseAccept(@NonNull URLService uRLService) {
  }

  void startAccept(@NonNull URLService uRLService, @NonNull String currentTag) {
  }

  void endAccept(@NonNull URLService uRLService, @NonNull String currentTag) {
  }

  void hydrate(@NonNull URLService uRLService) throws IOException, XmlPullParserException {
    uRLService.fetchContent().parseXml(this);
  }
}