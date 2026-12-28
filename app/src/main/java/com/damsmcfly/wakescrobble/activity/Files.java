// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;

import com.damsmcfly.wakescrobble.BuildConfig;
import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.service.Backup;
import com.damsmcfly.wakescrobble.service.Settings;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Export and import of the backup, and problem report
class Files {
  private static final String LOG_TAG = Files.class.getSimpleName();
  @NonNull
  private final MainActivity activity;
  @NonNull
  private final ActivityResultLauncher<String> exportLauncher;
  @NonNull
  private final ActivityResultLauncher<String[]> importLauncher;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  // Must be called before the activity is started
  Files(@NonNull MainActivity activity) {
    this.activity = activity;
    exportLauncher = activity.registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
      if (uri != null) {
        exportTo(uri);
      }
    });
    importLauncher = activity.registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
      if (uri != null) {
        importFrom(uri);
      }
    });
  }

  void askExport() {
    try {
      exportLauncher.launch("wakescrobble-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()) + ".json");
    } catch (ActivityNotFoundException exception) {
      activity.tell(activity.getString(R.string.no_file_picker));
    }
  }

  void askImport() {
    try {
      // Some file managers don't know .json files
      importLauncher.launch(new String[]{"*/*"});
    } catch (ActivityNotFoundException exception) {
      activity.tell(activity.getString(R.string.no_file_picker));
    }
  }

  private void exportTo(@NonNull Uri uri) {
    executor.execute(() -> {
      int message = R.string.export_done;
      try (OutputStream outputStream = activity.getContentResolver().openOutputStream(uri, "wt")) {
        if (outputStream == null) {
          throw new IOException("No file");
        }
        outputStream.write(Backup.save(activity).getBytes(StandardCharsets.UTF_8));
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Export failed", exception);
        message = R.string.export_failed;
      }
      tell(activity.getString(message));
    });
  }

  private void importFrom(@NonNull Uri uri) {
    executor.execute(() -> {
      try (InputStream inputStream = activity.getContentResolver().openInputStream(uri)) {
        if (inputStream == null) {
          throw new IOException("No file");
        }
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[16 * 1024];
        int length;
        while ((length = inputStream.read(buffer)) >= 0) {
          bytes.write(buffer, 0, length);
        }
        final int count = Backup.restore(activity, bytes.toString("UTF-8"));
        handler.post(() -> {
          if (!activity.isDestroyed()) {
            // Stays when the screen starts again
            Toast.makeText(activity, activity.getResources().getQuantityString(R.plurals.import_done, count, count), Toast.LENGTH_LONG).show();
            activity.resetPages();
            Settings.applyTheme(activity);
          }
        });
      } catch (JSONException exception) {
        Log.e(LOG_TAG, "Not a backup", exception);
        tell(activity.getString(R.string.import_not_valid));
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Import failed", exception);
        tell(activity.getString(R.string.import_failed));
      }
    });
  }

  // Technical log of the app, shared with the app and recipient the user chooses
  void report() {
    executor.execute(() -> {
      try {
        final File directory = new File(activity.getCacheDir(), "report");
        final File file = new File(directory, "wakescrobble-report.txt");
        if (!directory.isDirectory() && !directory.mkdirs()) {
          throw new IOException("No directory");
        }
        final Process process = new ProcessBuilder("logcat", "-d", "-v", "threadtime").redirectErrorStream(true).start();
        try (OutputStream outputStream = new FileOutputStream(file); InputStream inputStream = process.getInputStream()) {
          outputStream.write(("wakescrobble " + BuildConfig.VERSION_NAME + "\nAndroid " + Build.VERSION.RELEASE + "\n" +
            Build.MANUFACTURER + " " + Build.MODEL + "\n\n").getBytes(StandardCharsets.UTF_8));
          final byte[] buffer = new byte[16 * 1024];
          int length;
          while ((length = inputStream.read(buffer)) >= 0) {
            outputStream.write(buffer, 0, length);
          }
        } finally {
          process.destroy();
        }
        final Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", file);
        handler.post(() -> activity.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
          .setType("text/plain")
          .putExtra(Intent.EXTRA_SUBJECT, "wakescrobble report")
          .putExtra(Intent.EXTRA_STREAM, uri)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)));
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Report failed", exception);
        tell(activity.getString(R.string.report_failed));
      }
    });
  }

  private void tell(@NonNull String message) {
    handler.post(() -> {
      if (!activity.isDestroyed()) {
        activity.tell(message);
      }
    });
  }
}
