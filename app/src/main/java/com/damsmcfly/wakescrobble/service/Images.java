// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.service;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.Release;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

// Covers, loaded in the background and kept in memory
public final class Images {
  public static final int SMALL = 7;
  public static final int LARGE = 16;
  private static final String LOG_TAG = Images.class.getSimpleName();
  private static final LruCache<String, Bitmap> CACHE = new LruCache<>(24 * 1024 * 1024) {
    @Override
    protected int sizeOf(@NonNull String url, @NonNull Bitmap bitmap) {
      return bitmap.getByteCount();
    }
  };
  private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(3);
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());

  private Images() {
  }

  // Main thread. The view may be recycled meanwhile: its tag tells which cover it wants.
  public static void show(@NonNull ImageView imageView, @Nullable String artworkUrl, int size) {
    final String url = ((artworkUrl == null) || artworkUrl.isEmpty()) ? "" : Release.resize(artworkUrl, size);
    imageView.setTag(R.id.image_url, url);
    final Bitmap cached = url.isEmpty() ? null : CACHE.get(url);
    imageView.setImageBitmap(cached);
    if (!url.isEmpty() && (cached == null)) {
      load(url, bitmap -> {
        if (url.equals(imageView.getTag(R.id.image_url))) {
          imageView.setImageBitmap(bitmap);
        }
      });
    }
  }

  // Called back on the main thread, with null if there is no image
  public static void load(@NonNull String url, @NonNull Consumer<Bitmap> consumer) {
    EXECUTOR.execute(() -> {
      Bitmap bitmap = CACHE.get(url);
      if (bitmap == null) {
        try {
          final byte[] bytes = Http.getBytes(url, null);
          bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
          if (bitmap != null) {
            CACHE.put(url, bitmap);
          }
        } catch (Exception exception) {
          Log.d(LOG_TAG, "No image", exception);
        }
      }
      final Bitmap result = bitmap;
      HANDLER.post(() -> consumer.accept(result));
    });
  }
}
