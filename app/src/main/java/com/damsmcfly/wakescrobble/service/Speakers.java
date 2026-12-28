// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.upnp.Device;
import com.watea.androidssdpclient.SsdpClient;
import com.watea.androidssdpclient.SsdpService;

import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// UPnP/DLNA speakers of the home network, looked for while the app is on screen.
// Main thread, except device reading.
public final class Speakers {
  static final String AV_TRANSPORT = "AVTransport";
  private static final String LOG_TAG = Speakers.class.getSimpleName();
  private static final String RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:";
  @Nullable
  private static Speakers instance = null;
  @NonNull
  private final Context context;
  @NonNull
  private final ConnectivityManager connectivityManager;
  @NonNull
  private final SsdpClient ssdpClient;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final List<Device> devices = new ArrayList<>();
  // Being read
  private final Set<String> pending = new HashSet<>();
  // Speaker playing instead of the phone. Kept when it is no longer announced: only the user changes it.
  @Nullable
  private Device selected = null;
  private boolean isStarted = false;
  private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
    @Override
    public void onAvailable(@NonNull Network network) {
      update();
    }

    @Override
    public void onLost(@NonNull Network network) {
      update();
    }
  };

  private Speakers(@NonNull Context context) {
    this.context = context;
    connectivityManager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    ssdpClient = new SsdpClient(context, RENDERER + "1", new SsdpClient.Listener() {
      @Override
      public void onServiceDiscovered(@NonNull SsdpService service) {
        handler.post(() -> process(service));
      }

      @Override
      public void onServiceAnnouncement(@NonNull SsdpService service) {
        handler.post(() -> process(service));
      }

      @Override
      public void onFatalError() {
        Log.e(LOG_TAG, "Search failed");
      }

      @Override
      public void onStop() {
        handler.post(() -> {
          devices.clear();
          changed();
        });
      }
    });
  }

  @NonNull
  public static synchronized Speakers getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new Speakers(context.getApplicationContext());
    }
    return instance;
  }

  public void start() {
    if (!isStarted) {
      isStarted = true;
      connectivityManager.registerNetworkCallback(
        new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), networkCallback, handler);
    }
  }

  public void stop() {
    if (isStarted) {
      isStarted = false;
      connectivityManager.unregisterNetworkCallback(networkCallback);
      executor.execute(ssdpClient::stop);
    }
  }

  // Again, e.g. when the page is opened or once allowed
  public void search() {
    if (isStarted) {
      update();
      executor.execute(ssdpClient::search);
    }
  }

  @NonNull
  public List<Device> getDevices() {
    return new ArrayList<>(devices);
  }

  @Nullable
  public Device getSelected() {
    return selected;
  }

  // Null for the phone
  public void select(@Nullable Device device) {
    if (selected != device) {
      selected = device;
      changed();
    }
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  private void changed() {
    listeners.forEach(Runnable::run);
  }

  private void update() {
    if (!isStarted) {
      return;
    }
    final NetworkInterface networkInterface = Lan.getInterface(context);
    executor.execute(() -> {
      if (networkInterface == null) {
        ssdpClient.stop();
      } else {
        ssdpClient.start(networkInterface);
      }
    });
  }

  private void process(@NonNull SsdpService service) {
    final String uuid = Device.getUUID(service);
    // Without it, the device can't be recognized later
    if ((uuid == null) || !isStarted) {
      return;
    }
    if (!Device.isAlive(service.getStatus())) {
      if (devices.removeIf(device -> device.hasUUID(uuid))) {
        changed();
      }
      return;
    }
    if (devices.stream().anyMatch(device -> device.hasUUID(uuid)) || !pending.add(uuid)) {
      return;
    }
    executor.execute(() -> {
      final List<Device> found = new ArrayList<>();
      try {
        final Device device = new Device(service);
        found.add(device);
        found.addAll(device.getEmbeddedDevices());
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Speaker could not be read: " + service, exception);
      }
      handler.post(() -> {
        pending.remove(uuid);
        for (final Device device : found) {
          if (!device.isOnError() && device.getDeviceType().startsWith(RENDERER) &&
            (device.getShortService(AV_TRANSPORT) != null) && !devices.contains(device)) {
            // Same speaker, seen again: keep the one that is playing
            devices.add(device.equals(selected) ? selected : device);
          }
        }
        devices.sort(Comparator.comparing(Device::getDisplayString));
        changed();
      });
    });
  }
}
