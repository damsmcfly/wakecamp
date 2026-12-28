// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;

// Home network: Wi-Fi, else Ethernet, also behind a VPN
public final class Lan {
  private Lan() {
  }

  public static boolean isOn(@NonNull Context context) {
    return getProperties(context) != null;
  }

  @Nullable
  static NetworkInterface getInterface(@NonNull Context context) {
    final LinkProperties properties = getProperties(context);
    final String name = (properties == null) ? null : properties.getInterfaceName();
    try {
      return (name == null) ? null : NetworkInterface.getByName(name);
    } catch (SocketException exception) {
      return null;
    }
  }

  // Phone's address, as speakers see it
  @Nullable
  static String getAddress(@NonNull Context context) {
    final LinkProperties properties = getProperties(context);
    if (properties != null) {
      for (final LinkAddress linkAddress : properties.getLinkAddresses()) {
        final InetAddress address = linkAddress.getAddress();
        if ((address instanceof Inet4Address) && !address.isLoopbackAddress() && !address.isLinkLocalAddress()) {
          return address.getHostAddress();
        }
      }
    }
    return null;
  }

  @Nullable
  private static LinkProperties getProperties(@NonNull Context context) {
    final ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    final Network wifi = find(manager, NetworkCapabilities.TRANSPORT_WIFI);
    final Network network = (wifi == null) ? find(manager, NetworkCapabilities.TRANSPORT_ETHERNET) : wifi;
    return (network == null) ? null : manager.getLinkProperties(network);
  }

  // getAllNetworks() is deprecated in favor of callbacks, but still works and is needed behind a VPN
  @SuppressWarnings("deprecation")
  @Nullable
  private static Network find(@NonNull ConnectivityManager manager, int transport) {
    for (final Network network : manager.getAllNetworks()) {
      final NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
      if ((capabilities != null) && capabilities.hasTransport(transport) &&
        !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
        return network;
      }
    }
    return null;
  }
}
