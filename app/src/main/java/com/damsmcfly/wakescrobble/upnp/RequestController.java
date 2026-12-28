// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.upnp;

import androidx.annotation.NonNull;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Runs requests strictly one at a time, in submission order.
// A plain ThreadPoolExecutor (not Executors.newSingleThreadExecutor()) is used so that
// release() can reach into the pending queue via getQueue().
public class RequestController {
  private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());

  public void release(@NonNull Device device) {
    executor.getQueue().removeIf(task -> ((Request) task).hasDevice(device));
  }

  public void schedule(@NonNull Request request) {
    executor.execute(request);
  }

  // Requests already given, such as the final Stop, are still sent
  public void shutdownWhenDone() {
    executor.shutdown();
  }

  public void shutdown() {
    executor.shutdownNow();
  }
}