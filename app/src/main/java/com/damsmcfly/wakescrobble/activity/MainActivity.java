// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;
import androidx.media3.session.SessionToken;

import com.damsmcfly.wakescrobble.R;
import com.damsmcfly.wakescrobble.model.BandPage;
import com.damsmcfly.wakescrobble.model.Release;
import com.damsmcfly.wakescrobble.model.SearchQuery;
import com.damsmcfly.wakescrobble.model.SearchResult;
import com.damsmcfly.wakescrobble.service.AlarmService;
import com.damsmcfly.wakescrobble.service.AlarmSettings;
import com.damsmcfly.wakescrobble.service.Bandcamp;
import com.damsmcfly.wakescrobble.service.History;
import com.damsmcfly.wakescrobble.service.Images;
import com.damsmcfly.wakescrobble.service.Library;
import com.damsmcfly.wakescrobble.service.PlayerService;
import com.damsmcfly.wakescrobble.service.SavedPages;
import com.damsmcfly.wakescrobble.service.Settings;
import com.damsmcfly.wakescrobble.service.Speakers;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Tabs above the player (search, pages, library, history, speakers), and a side menu for the rest
public class MainActivity extends AppCompatActivity implements ReleaseAdapter.Listener {
  private static final String LOG_TAG = MainActivity.class.getSimpleName();
  private static final String KEY_TAB = "tab";
  private static final String KEY_MENU = "menu";
  private static final String DONATION_URL =
    "https://www.paypal.com/cgi-bin/webscr?cmd=_donations&business=daaams%40laposte.net&currency_code=EUR&item_name=wakescrobble%20beer%20fund";
  private static final int[] TABS = {R.id.nav_search, R.id.nav_pages, R.id.nav_library, R.id.nav_history, R.id.nav_speakers};
  private static final int TAB_PAGES = 1;
  private static final int TAB_LIBRARY = 2;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  // Releases being read to be saved
  private final Set<String> saving = new HashSet<>();
  private final Runnable pageListener = this::showPage;
  // By side menu item; opened over the tabs
  private final Map<Integer, Page> menuPages = new HashMap<>();
  private Page page;
  private DrawerLayout drawerLayout;
  private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
    @Override
    public void handleOnBackPressed() {
      goBack();
    }
  };
  private Page[] pages;
  // Opened from the Pages tab
  private BandReleasesPage bandReleasesPage;
  // Opened from any list, over it
  private ReleasePage releasePage;
  private Page releaseParent;
  private int tab = 0;
  private boolean isVisible = false;
  private ViewGroup contentView;
  private PlayingCard playingCard;
  private View playerView;
  private ImageView playerCoverImageView;
  private TextView playerTitleTextView;
  private TextView playerArtistTextView;
  private ImageButton playButton;
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  @Nullable
  private MediaController controller;
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
      showPlayer();
    }
  };

  private final MediaController.Listener controllerListener = new MediaController.Listener() {
    // Sleep timer set or over
    @Override
    public void onExtrasChanged(@NonNull MediaController mediaController, @NonNull Bundle extras) {
      showPage();
    }

    @Override
    @NonNull
    public ListenableFuture<SessionResult> onCustomCommand(
      @NonNull MediaController mediaController, @NonNull SessionCommand command, @NonNull Bundle args) {
      if (command.customAction.equals(PlayerService.EVENT_SPEAKER_FAILED)) {
        tell(getString(R.string.speaker_failed));
      }
      return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
    }
  };

  @Override
  protected void onCreate(@Nullable Bundle savedInstanceState) {
    Settings.applyTheme(this);
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_main);
    drawerLayout = findViewById(R.id.drawer);
    final View mainView = findViewById(R.id.main);
    final NavigationView navigationView = findViewById(R.id.navigation_view);
    final View header = navigationView.getHeaderView(0);
    ViewCompat.setOnApplyWindowInsetsListener(drawerLayout, (view, windowInsets) -> {
      final Insets insets = windowInsets.getInsets(
        WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
      mainView.setPadding(insets.left, insets.top, insets.right, insets.bottom);
      header.setPadding(0, insets.top, 0, 0);
      return WindowInsetsCompat.CONSUMED;
    });
    contentView = findViewById(R.id.content);
    pages = new Page[]{new SearchPage(this), new SavedPagesPage(this), new LibraryPage(this), new HistoryPage(this), new SpeakersPage(this)};
    bandReleasesPage = new BandReleasesPage(this);
    releasePage = new ReleasePage(this);
    final Files files = new Files(this);
    menuPages.put(R.id.menu_alarm, new AlarmPage(this));
    menuPages.put(R.id.menu_sleep, new SleepPage(this));
    menuPages.put(R.id.menu_scrobble, new ScrobblePage(this));
    menuPages.put(R.id.menu_settings, new SettingsPage(this));
    menuPages.put(R.id.menu_export, new TextPage(this, R.string.title_export, R.string.export_text, R.string.export_button, files::askExport));
    menuPages.put(R.id.menu_import, new TextPage(this, R.string.title_import, R.string.import_text, R.string.import_button, files::askImport));
    menuPages.put(R.id.menu_about, new AboutPage(this));
    menuPages.put(R.id.menu_donate, new TextPage(this, R.string.title_donate, R.string.donate_text, R.string.donate_button,
      () -> UiUtils.openWeb(this, DONATION_URL)));
    menuPages.put(R.id.menu_report, new TextPage(this, R.string.title_report, R.string.report_text, R.string.report_button, files::report));
    navigationView.setNavigationItemSelectedListener(item -> {
      setPage(menuPages.get(item.getItemId()));
      drawerLayout.closeDrawer(GravityCompat.START);
      return false;
    });
    findViewById(R.id.menu_button).setOnClickListener(v -> {
      if (isTab()) {
        drawerLayout.openDrawer(GravityCompat.START);
      } else {
        goBack();
      }
    });
    drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
      @Override
      public void onDrawerOpened(@NonNull View drawerView) {
        updateBack();
      }

      @Override
      public void onDrawerClosed(@NonNull View drawerView) {
        updateBack();
      }
    });
    getOnBackPressedDispatcher().addCallback(this, backCallback);
    for (int i = 0; i < TABS.length; i++) {
      final int index = i;
      findViewById(TABS[i]).setOnClickListener(v -> setTab(index));
    }
    playingCard = new PlayingCard(this);
    playerView = findViewById(R.id.player);
    playerView.setOnClickListener(v -> playingCard.toggle());
    playerCoverImageView = findViewById(R.id.player_cover);
    playerTitleTextView = findViewById(R.id.player_title);
    playerArtistTextView = findViewById(R.id.player_artist);
    playButton = findViewById(R.id.player_play);
    playButton.setOnClickListener(v -> {
      if (controller == null) {
        return;
      }
      if (controller.getPlayWhenReady() && (controller.getPlaybackState() != Player.STATE_ENDED) &&
        (controller.getPlaybackState() != Player.STATE_IDLE)) {
        controller.pause();
        return;
      }
      if (controller.getPlaybackState() == Player.STATE_ENDED) {
        controller.seekTo(0, 0);
      }
      controller.prepare();
      controller.play();
    });
    findViewById(R.id.player_next).setOnClickListener(v -> {
      if (controller != null) {
        controller.seekToNextMediaItem();
      }
    });
    // Alarm screen, also when Android doesn't open it (phone in use, notifications off)
    AlarmService.isRinging().observe(this, isRinging -> {
      if (isRinging) {
        startActivity(new Intent(this, AlarmRingingActivity.class));
      }
    });
    setTab((savedInstanceState == null) ? 0 : savedInstanceState.getInt(KEY_TAB));
    if (savedInstanceState != null) {
      final Page menuPage = menuPages.get(savedInstanceState.getInt(KEY_MENU));
      if (menuPage != null) {
        setPage(menuPage);
      }
    } else {
      UpdateChecker.checkIfDue(this);
    }
  }

  @Override
  protected void onSaveInstanceState(@NonNull Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt(KEY_TAB, tab);
    menuPages.forEach((id, menuPage) -> {
      if (menuPage == page) {
        outState.putInt(KEY_MENU, id);
      }
    });
  }

  @Override
  protected void onStart() {
    super.onStart();
    isVisible = true;
    Library.getInstance(this).addListener(pageListener);
    SavedPages.getInstance(this).addListener(pageListener);
    History.getInstance(this).addListener(pageListener);
    Speakers.getInstance(this).addListener(pageListener);
    Speakers.getInstance(this).start();
    showPage();
    final ListenableFuture<MediaController> future =
      new MediaController.Builder(this, new SessionToken(this, new ComponentName(this, PlayerService.class))).setListener(controllerListener).buildAsync();
    controllerFuture = future;
    future.addListener(() -> {
      if (future != controllerFuture) {
        return;
      }
      try {
        controller = future.get();
        controller.addListener(playerListener);
        showPlayer();
        showPage();
      } catch (Exception exception) {
        Log.e(LOG_TAG, "Player not available", exception);
      }
    }, handler::post);
  }

  @Override
  protected void onStop() {
    super.onStop();
    isVisible = false;
    Library.getInstance(this).removeListener(pageListener);
    SavedPages.getInstance(this).removeListener(pageListener);
    History.getInstance(this).removeListener(pageListener);
    Speakers.getInstance(this).removeListener(pageListener);
    Speakers.getInstance(this).stop();
    if (controller != null) {
      controller.removeListener(playerListener);
      controller = null;
    }
    if (controllerFuture != null) {
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
    }
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    executor.shutdown();
  }

  // Null while connecting
  @Nullable
  MediaController getController() {
    return controller;
  }

  @NonNull
  PlayingCard getPlayingCard() {
    return playingCard;
  }

  void showReleases() {
    setTab(TAB_LIBRARY);
  }

  void hideKeyboard(@NonNull View view) {
    view.clearFocus();
    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(view.getWindowToken(), 0);
  }

  // Shown again with the imported settings
  void resetPages() {
    recreate();
  }

  boolean isVisible() {
    return isVisible;
  }

  // Releases of a list, with a button to save them
  @NonNull
  List<ReleaseAdapter.Row> toRows(@NonNull List<SearchResult> results) {
    final Library library = Library.getInstance(this);
    final List<ReleaseAdapter.Row> rows = new ArrayList<>();
    for (final SearchResult result : results) {
      rows.add(new ReleaseAdapter.Row(
        result.url,
        result.title,
        result.artist,
        result.isPlayable ? result.location : getString(R.string.no_stream),
        result.artworkUrl,
        result.isPlayable,
        (library.get(result.url) != null) ? ReleaseAdapter.Action.SAVED :
          saving.contains(result.url) ? ReleaseAdapter.Action.SAVING :
            result.isPlayable ? ReleaseAdapter.Action.SAVE : ReleaseAdapter.Action.NONE));
    }
    return rows;
  }

  void openBand(@NonNull BandPage band) {
    bandReleasesPage.setBand(band);
    setPage(bandReleasesPage);
  }

  // Each alarm picks one of these
  void setRandomAlarm(@NonNull SearchQuery query, @NonNull List<SearchResult> results) {
    final AlarmSettings settings = new AlarmSettings(this);
    settings.setQuery(query, results);
    settings.setSource(AlarmSettings.SOURCE_SEARCH);
    tell(getString(query.url.isEmpty() ? R.string.search_random_set : R.string.search_random_page_set, query.getLabel()));
  }

  void tellWithUndo(@NonNull String message, @NonNull Runnable undo) {
    newSnackbar(message, Snackbar.LENGTH_LONG).setAction(R.string.undo, v -> undo.run()).show();
  }

  void tell(@NonNull String message) {
    newSnackbar(message, Snackbar.LENGTH_LONG).show();
  }

  // Message with a button to Android's settings
  void hint(int message, @NonNull Runnable action) {
    newSnackbar(getString(message), Snackbar.LENGTH_INDEFINITE).setAction(R.string.settings, v -> action.run()).show();
  }

  @Override
  public void onOpen(@NonNull String url) {
    if (page != releasePage) {
      releaseParent = page;
    }
    releasePage.setRelease(url);
    setPage(releasePage);
  }

  @Override
  public void onPlay(@NonNull String url) {
    play(url, 0);
  }

  @Override
  public void onQueue(@NonNull ReleaseAdapter.Row row) {
    queue(row.url, row.title);
  }

  // Whole release, after what is already there
  void queue(@NonNull String url, @NonNull String title) {
    if (controller != null) {
      final Bundle args = new Bundle();
      args.putString(PlayerService.EXTRA_URL, url);
      controller.sendCustomCommand(new SessionCommand(PlayerService.COMMAND_QUEUE, Bundle.EMPTY), args);
      tell(getString(R.string.release_queued, title));
    }
  }

  // From this track, 0 for the first one
  void play(@NonNull String url, long trackId) {
    if (controller == null) {
      return;
    }
    final Bundle args = new Bundle();
    args.putString(PlayerService.EXTRA_URL, url);
    args.putLong(PlayerService.EXTRA_TRACK, trackId);
    final ListenableFuture<SessionResult> result =
      controller.sendCustomCommand(new SessionCommand(PlayerService.COMMAND_PLAY, Bundle.EMPTY), args);
    result.addListener(() -> {
      try {
        if ((result.get().resultCode != SessionResult.RESULT_SUCCESS) && isVisible) {
          tell(getString((result.get().resultCode == SessionError.ERROR_NOT_SUPPORTED) ? R.string.no_stream : R.string.play_failed));
        }
      } catch (Exception exception) {
        Log.d(LOG_TAG, "No result", exception);
      }
    }, handler::post);
  }

  @Override
  public void onAction(@NonNull ReleaseAdapter.Row row) {
    switch (row.action) {
      case SAVE:
        save(row.url);
        break;
      case ALARM_OFF:
        // The alarm plays what was just chosen
        new AlarmSettings(this).setSource(AlarmSettings.SOURCE_RELEASES);
        Library.getInstance(this).setAlarm(row.url, true);
        break;
      case ALARM_ON:
        Library.getInstance(this).setAlarm(row.url, false);
        break;
      default:
    }
  }

  // In the library, with its tags
  private void save(@NonNull String url) {
    final Library library = Library.getInstance(this);
    if (!saving.add(url)) {
      return;
    }
    executor.execute(() -> {
      Release release = null;
      try {
        release = Bandcamp.getRelease(url);
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Release could not be read", exception);
      }
      final Release result = release;
      handler.post(() -> {
        saving.remove(url);
        if (result == null) {
          tell(getString(R.string.save_failed));
        } else if (result.getPlayable().isEmpty()) {
          tell(getString(R.string.no_stream));
        } else {
          library.put(result);
          tell(getString(R.string.release_saved, result.title));
        }
        showPage();
      });
    });
    showPage();
  }

  private void setTab(int newTab) {
    tab = Math.max(0, Math.min(TABS.length - 1, newTab));
    setPage(pages[tab]);
  }

  private boolean isTab() {
    return page == pages[tab];
  }

  private void setPage(@Nullable Page newPage) {
    if (newPage == null) {
      return;
    }
    playingCard.hide();
    page = newPage;
    contentView.removeAllViews();
    contentView.addView(page.view);
    ((TextView) findViewById(R.id.title)).setText(page.getTitle());
    final ImageButton menuButton = findViewById(R.id.menu_button);
    menuButton.setImageResource(isTab() ? R.drawable.ic_menu_24dp : R.drawable.ic_back_24dp);
    menuButton.setContentDescription(getString(isTab() ? R.string.menu : R.string.back));
    updateBack();
    page.onOpen();
    showPage();
  }

  private void showPage() {
    page.onShow();
    final Page shown = (page == releasePage) ? releaseParent : page;
    // Pages and library: once there is something in them, or while they are open (undo)
    for (int i = 0; i < TABS.length; i++) {
      final boolean isCurrent = (shown == pages[i]) || ((i == TAB_PAGES) && (shown == bandReleasesPage));
      final boolean isEmpty = ((i == TAB_PAGES) && SavedPages.getInstance(this).getAll().isEmpty()) ||
        ((i == TAB_LIBRARY) && Library.getInstance(this).getAll().isEmpty());
      final View item = findViewById(TABS[i]);
      item.setVisibility((isEmpty && !isCurrent) ? View.GONE : View.VISIBLE);
      item.setSelected(isCurrent);
    }
  }

  // Side menu first, then the playing card, then the page
  private void goBack() {
    if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
      drawerLayout.closeDrawer(GravityCompat.START);
    } else if (playingCard.isShowing()) {
      playingCard.hide();
    } else if (page == releasePage) {
      setPage(releaseParent);
    } else {
      setTab(tab);
    }
  }

  void updateBack() {
    backCallback.setEnabled(!isTab() || playingCard.isShowing() || drawerLayout.isDrawerOpen(GravityCompat.START));
  }

  @NonNull
  Snackbar newSnackbar(@NonNull String message, int duration) {
    return Snackbar.make(findViewById(R.id.snackbar), message, duration).setTextMaxLines(5);
  }

  private void showPlayer() {
    final boolean isShown = (controller != null) && (controller.getMediaItemCount() > 0);
    playerView.setVisibility(isShown ? View.VISIBLE : View.GONE);
    playingCard.setPlayer(isShown ? controller : null);
    final MediaItem mediaItem = isShown ? controller.getCurrentMediaItem() : null;
    releasePage.setPlaying((mediaItem == null) ? "" : mediaItem.mediaId);
    if (!isShown) {
      return;
    }
    final MediaMetadata metadata = controller.getMediaMetadata();
    playerTitleTextView.setText(metadata.title);
    playerArtistTextView.setText(metadata.artist);
    Images.show(playerCoverImageView, (metadata.artworkUri == null) ? null : metadata.artworkUri.toString(), Images.SMALL);
    final boolean isPlaying = controller.getPlayWhenReady() && (controller.getPlaybackState() != Player.STATE_ENDED) &&
      (controller.getPlaybackState() != Player.STATE_IDLE);
    playButton.setImageResource(isPlaying ? R.drawable.ic_pause_white_24dp : R.drawable.ic_play_arrow_white_24dp);
    playButton.setContentDescription(getString(isPlaying ? R.string.pause : R.string.play));
  }
}
