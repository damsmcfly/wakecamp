// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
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

import com.damsmcfly.wakecamp.R;
import com.damsmcfly.wakecamp.model.BandPage;
import com.damsmcfly.wakecamp.model.Playlist;
import com.damsmcfly.wakecamp.model.Release;
import com.damsmcfly.wakecamp.model.SearchQuery;
import com.damsmcfly.wakecamp.model.SearchResult;
import com.damsmcfly.wakecamp.service.AlarmService;
import com.damsmcfly.wakecamp.service.AlarmSettings;
import com.damsmcfly.wakecamp.service.Bandcamp;
import com.damsmcfly.wakecamp.service.History;
import com.damsmcfly.wakecamp.service.Images;
import com.damsmcfly.wakecamp.service.Library;
import com.damsmcfly.wakecamp.service.Offline;
import com.damsmcfly.wakecamp.service.PlayerService;
import com.damsmcfly.wakecamp.service.Playlists;
import com.damsmcfly.wakecamp.service.SavedPages;
import com.damsmcfly.wakecamp.service.Settings;
import com.damsmcfly.wakecamp.service.Speakers;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Tabs above the player (search, pages, library, playlists, history, speakers), and a side menu for the rest
public class MainActivity extends AppCompatActivity implements ReleaseAdapter.Listener {
  private static final String LOG_TAG = MainActivity.class.getSimpleName();
  // Opens the alarm page
  public static final String ACTION_ALARM = "com.damsmcfly.wakecamp.ALARM_PAGE";
  private static final String KEY_TAB = "tab";
  private static final String KEY_MENU = "menu";
  private static final String DONATION_URL =
    "https://www.paypal.com/cgi-bin/webscr?cmd=_donations&business=daaams%40laposte.net&currency_code=EUR&item_name=wakecamp%20beer%20fund";
  private static final int[] TABS = {R.id.nav_search, R.id.nav_pages, R.id.nav_library, R.id.nav_playlists, R.id.nav_history, R.id.nav_speakers};
  // In the same order, as saved for the launch page
  private static final String[] TAB_NAMES = {"search", "pages", "library", "playlists", "history", "speakers"};
  private static final int TAB_PAGES = 1;
  private static final int TAB_LIBRARY = 2;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  // Artists have many: not all are added at once
  private static final int MAX_ADDED = 20;
  // Apart from the others: adding an artist takes a while
  private final ExecutorService playlistExecutor = Executors.newSingleThreadExecutor();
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
  // Opened from any list
  private ReleasePage releasePage;
  private PlaylistPage playlistPage;
  // Pages to go back to, the latest one last; each only once
  private final List<Page> backPages = new ArrayList<>();
  // Shown, or below the page shown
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
    playlistPage = new PlaylistPage(this);
    pages = new Page[]{new SearchPage(this), new SavedPagesPage(this), new LibraryPage(this), playlistPage, new HistoryPage(this), new SpeakersPage(this)};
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
      openPage(menuPages.get(item.getItemId()));
      drawerLayout.closeDrawer(GravityCompat.START);
      return false;
    });
    findViewById(R.id.menu_button).setOnClickListener(v -> {
      if (isTab(page)) {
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
        // Played to the end: from the start, in the order it is played
        controller.seekTo(Math.max(0, controller.getCurrentTimeline().getFirstWindowIndex(controller.getShuffleModeEnabled())), 0);
      }
      controller.prepare();
      controller.play();
    });
    findViewById(R.id.player_previous).setOnClickListener(v -> {
      if (controller != null) {
        controller.seekToPreviousMediaItem();
      }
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
    setTab((savedInstanceState == null) ? getLaunchTab() : savedInstanceState.getInt(KEY_TAB));
    if (savedInstanceState != null) {
      final Page menuPage = menuPages.get(savedInstanceState.getInt(KEY_MENU));
      if (menuPage != null) {
        openPage(menuPage);
      }
    } else {
      if (ACTION_ALARM.equals(getIntent().getAction())) {
        openPage(menuPages.get(R.id.menu_alarm));
      }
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
    Playlists.getInstance(this).addListener(pageListener);
    Offline.getInstance(this).addListener(pageListener);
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

  // Already open
  @Override
  protected void onNewIntent(@NonNull Intent intent) {
    super.onNewIntent(intent);
    if (ACTION_ALARM.equals(intent.getAction())) {
      openPage(menuPages.get(R.id.menu_alarm));
    }
  }

  @Override
  protected void onStop() {
    super.onStop();
    isVisible = false;
    Library.getInstance(this).removeListener(pageListener);
    Playlists.getInstance(this).removeListener(pageListener);
    Offline.getInstance(this).removeListener(pageListener);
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
    playlistExecutor.shutdownNow();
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

  // As it is played now, or its setting
  boolean isShuffled(@NonNull String playlistId) {
    if (playlistId.equals(getPlayingPlaylist())) {
      return controller.getShuffleModeEnabled();
    }
    final Playlist playlist = Playlists.getInstance(this).get(playlistId);
    return (playlist != null) && playlist.isShuffle;
  }

  void setShuffle(@NonNull String playlistId, boolean isShuffle) {
    if (playlistId.equals(getPlayingPlaylist())) {
      final Bundle args = new Bundle();
      args.putBoolean(PlayerService.EXTRA_SHUFFLE, isShuffle);
      controller.sendCustomCommand(new SessionCommand(PlayerService.COMMAND_SHUFFLE, Bundle.EMPTY), args);
    } else {
      Playlists.getInstance(this).setShuffle(playlistId, isShuffle);
    }
  }

  // In the player, null if it plays something else
  @Nullable
  String getPlayingPlaylist() {
    return ((controller == null) || (controller.getMediaItemCount() == 0)) ? null :
      controller.getSessionExtras().getString(PlayerService.EXTRA_PLAYLIST);
  }

  // Current track of the player in this playlist, -1 if it plays something else
  int getPlayingIndex(@NonNull String playlistId) {
    return playlistId.equals(getPlayingPlaylist()) ? controller.getCurrentMediaItemIndex() : -1;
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

  // With its releases if they were just found
  void openBand(@NonNull BandPage band, @Nullable List<SearchResult> found) {
    bandReleasesPage.setBand(band, found);
    openPage(bandReleasesPage);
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
    releasePage.setRelease(url);
    openPage(releasePage);
  }

  @Override
  public void onPlay(@NonNull String url) {
    play(url, 0);
  }

  @Override
  public void onAdd(@NonNull ReleaseAdapter.Row row) {
    addToPlaylist(row.url, row.title);
  }

  // Whole release, at the end of the current playlist
  void addToPlaylist(@NonNull String url, @NonNull String title) {
    final Playlist playlist = Playlists.getInstance(this).getCurrent();
    playlistExecutor.execute(() -> {
      final int message = addNow(playlist.id, url);
      handler.post(() -> tellIfVisible((message == 0) ? getString(R.string.added_to_playlist, title, playlist.name) : getString(message)));
    });
  }

  // Its latest releases, one after the other
  void addToPlaylist(@NonNull BandPage band, @Nullable List<SearchResult> releases) {
    final Playlist playlist = Playlists.getInstance(this).getCurrent();
    tell(getString(R.string.adding_to_playlist, band.name, playlist.name));
    playlistExecutor.execute(() -> {
      int count = 0;
      int total = 0;
      try {
        for (final SearchResult result : (releases == null) ? Bandcamp.search(band.toQuery(), "").results : releases) {
          if (Thread.interrupted()) {
            return;
          }
          if (result.isPlayable && (total < MAX_ADDED)) {
            total++;
            count += (addNow(playlist.id, result.url) == 0) ? 1 : 0;
          }
        }
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Page could not be read", exception);
      }
      final int added = count;
      handler.post(() -> tellIfVisible((added == 0) ? getString(R.string.page_failed, band.getAddress()) :
        getResources().getQuantityString(R.plurals.releases_added, added, added, band.name, playlist.name)));
    });
  }

  // Blocking. Returns the error, 0 without any.
  private int addNow(@NonNull String playlistId, @NonNull String url) {
    try {
      final Release kept = Offline.getInstance(this).read(url, true);
      if (kept != null) {
        return Playlists.getInstance(this).add(playlistId, kept) ? 0 : R.string.playlist_gone;
      }
      final Release fresh = Bandcamp.getRelease(url);
      final Release saved = Library.getInstance(this).get(url);
      // With the user's corrections
      final Release release = (saved == null) ? fresh : saved.withStreams(fresh);
      if (release.getPlayable().isEmpty()) {
        return R.string.no_stream;
      }
      return Playlists.getInstance(this).add(playlistId, release) ? 0 : R.string.playlist_gone;
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Release could not be read", exception);
      return R.string.save_failed;
    }
  }

  private void tellIfVisible(@NonNull String message) {
    if (isVisible) {
      tell(message);
    }
  }

  // Releases of an artist or label, from the latest one
  void play(@NonNull BandPage band, @Nullable List<SearchResult> releases) {
    final Bundle args = new Bundle();
    args.putString(PlayerService.EXTRA_URL, band.url);
    if (releases != null) {
      final ArrayList<String> urls = new ArrayList<>();
      for (final SearchResult result : releases) {
        if (result.isPlayable) {
          urls.add(result.url);
        }
      }
      args.putStringArrayList(PlayerService.EXTRA_RELEASES, urls);
    }
    send(PlayerService.COMMAND_PLAY_BAND, args);
  }

  void playPlaylist(@NonNull String id, long itemUid) {
    final Bundle args = new Bundle();
    args.putString(PlayerService.EXTRA_PLAYLIST, id);
    args.putLong(PlayerService.EXTRA_ITEM, itemUid);
    send(PlayerService.COMMAND_PLAY_PLAYLIST, args);
  }

  // From this track, 0 for the first one
  void play(@NonNull String url, long trackId) {
    final Bundle args = new Bundle();
    args.putString(PlayerService.EXTRA_URL, url);
    args.putLong(PlayerService.EXTRA_TRACK, trackId);
    send(PlayerService.COMMAND_PLAY, args);
  }

  private void send(@NonNull String command, @NonNull Bundle args) {
    if (controller == null) {
      return;
    }
    // Up, and playing something else: not to be stopped with the alarm
    if (Boolean.TRUE.equals(AlarmService.isRinging().getValue())) {
      startForegroundService(new Intent(AlarmService.ACTION_KEEP, null, this, AlarmService.class));
    }
    final ListenableFuture<SessionResult> result = controller.sendCustomCommand(new SessionCommand(command, Bundle.EMPTY), args);
    result.addListener(() -> {
      try {
        final int code = result.get().resultCode;
        if (isVisible && (code != SessionResult.RESULT_SUCCESS)) {
          tell(getString((code == SessionError.ERROR_NOT_SUPPORTED) ? R.string.no_stream : R.string.play_failed));
        }
      } catch (Exception exception) {
        Log.d(LOG_TAG, "No result", exception);
      }
    }, handler::post);
  }

  @Override
  public void onAction(@NonNull ReleaseAdapter.Row row) {
    if (row.action == ReleaseAdapter.Action.SAVE) {
      save(row.url);
    } else if (row.action == ReleaseAdapter.Action.SAVED) {
      removeRelease(row.url);
    }
  }

  // From the library
  void removeRelease(@NonNull String url) {
    final Library library = Library.getInstance(this);
    final Release release = library.get(url);
    if (release != null) {
      final int index = library.remove(url);
      tellWithUndo(getString(R.string.deleted, release.title), () -> library.restore(index, release));
    }
  }

  // From the saved ones
  void removePage(@NonNull String url) {
    final SavedPages savedPages = SavedPages.getInstance(this);
    final BandPage band = savedPages.get(url);
    if (band != null) {
      final int index = savedPages.remove(url);
      tellWithUndo(getString(R.string.deleted, band.name), () -> savedPages.add(index, band));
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

  // Chosen in the settings; search instead of an empty tab
  private int getLaunchTab() {
    final SharedPreferences preferences = Settings.get(this);
    final String chosen = preferences.getString(Settings.KEY_LAUNCH_PAGE, TAB_NAMES[0]);
    final int index = Arrays.asList(TAB_NAMES).indexOf(
      chosen.equals(Settings.LAUNCH_LAST) ? preferences.getString(Settings.KEY_LAST_PAGE, TAB_NAMES[0]) : chosen);
    return ((index < 0) || isEmpty(index)) ? 0 : index;
  }

  private boolean isEmpty(int index) {
    return ((index == TAB_PAGES) && SavedPages.getInstance(this).getAll().isEmpty()) ||
      ((index == TAB_LIBRARY) && Library.getInstance(this).getAll().isEmpty());
  }

  // From the bottom bar: the pages opened over the tabs are left
  private void setTab(int newTab) {
    final Page newPage = pages[Math.max(0, Math.min(TABS.length - 1, newTab))];
    if ((page != null) && (page != newPage)) {
      backPages.add(page);
    }
    backPages.removeIf(backPage -> (backPage == newPage) || !isTab(backPage));
    setPage(newPage);
  }

  // Going back returns to the current page
  private void openPage(@Nullable Page newPage) {
    if (newPage == null) {
      return;
    }
    if (page != newPage) {
      backPages.remove(newPage);
      backPages.add(page);
    }
    setPage(newPage);
  }

  private boolean isTab(@NonNull Page tested) {
    return Arrays.asList(pages).contains(tested);
  }

  private void setPage(@NonNull Page newPage) {
    playingCard.hide();
    page = newPage;
    // Its tab, or the one it was opened from
    int index = Arrays.asList(pages).indexOf(page);
    for (int i = backPages.size() - 1; (index < 0) && (i >= 0); i--) {
      index = Arrays.asList(pages).indexOf(backPages.get(i));
    }
    tab = Math.max(0, index);
    if (isTab(page)) {
      Settings.get(this).edit().putString(Settings.KEY_LAST_PAGE, TAB_NAMES[tab]).apply();
    }
    contentView.removeAllViews();
    contentView.addView(page.view);
    // The search and playlist pages have their own top bar
    final boolean isSearch = (page == pages[0]);
    final boolean isPlaylist = (page == playlistPage);
    final TextView titleTextView = findViewById(R.id.title);
    titleTextView.setText(page.getTitle());
    titleTextView.setVisibility((isSearch || isPlaylist) ? View.GONE : View.VISIBLE);
    findViewById(R.id.search_mode_radio_group).setVisibility(isSearch ? View.VISIBLE : View.GONE);
    findViewById(R.id.playlist_spinner).setVisibility(isPlaylist ? View.VISIBLE : View.GONE);
    findViewById(R.id.new_playlist_button).setVisibility(isPlaylist ? View.VISIBLE : View.GONE);
    final ImageButton menuButton = findViewById(R.id.menu_button);
    menuButton.setImageResource(isTab(page) ? R.drawable.ic_menu_24dp : R.drawable.ic_back_24dp);
    menuButton.setContentDescription(getString(isTab(page) ? R.string.menu : R.string.back));
    updateBack();
    page.onOpen();
    showPage();
  }

  private void showPage() {
    page.onShow();
    final boolean isOverTab = isTab(page) || (page == bandReleasesPage) || (page == releasePage);
    // Pages and library: once there is something in them, or while they are open (undo)
    for (int i = 0; i < TABS.length; i++) {
      final boolean isCurrent = isOverTab && (i == tab);
      final View item = findViewById(TABS[i]);
      item.setVisibility((isEmpty(i) && !isCurrent) ? View.GONE : View.VISIBLE);
      item.setSelected(isCurrent);
    }
  }

  // Side menu first, then the playing card, then the page
  private void goBack() {
    if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
      drawerLayout.closeDrawer(GravityCompat.START);
    } else if (playingCard.isShowing()) {
      playingCard.hide();
    } else if (!backPages.isEmpty()) {
      setPage(backPages.remove(backPages.size() - 1));
    }
  }

  // Without a page to go back to, Android leaves the app
  void updateBack() {
    backCallback.setEnabled(!backPages.isEmpty() || playingCard.isShowing() || drawerLayout.isDrawerOpen(GravityCompat.START));
  }

  @NonNull
  Snackbar newSnackbar(@NonNull String message, int duration) {
    return Snackbar.make(findViewById(R.id.snackbar), message, duration).setTextMaxLines(5);
  }

  private void showPlayer() {
    final boolean isShown = (controller != null) && (controller.getMediaItemCount() > 0);
    playerView.setVisibility(isShown ? View.VISIBLE : View.GONE);
    playingCard.setPlayer(isShown ? controller : null);
    if (page == playlistPage) {
      playlistPage.onShow();
    }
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
    // Only when there is a track to go to. A repeated playlist always has both.
    final boolean hasSeveral = (controller.getMediaItemCount() > 1);
    findViewById(R.id.player_previous).setVisibility((hasSeveral && controller.hasPreviousMediaItem()) ? View.VISIBLE : View.GONE);
    // On the last track, its place stays empty: the play button must not come under the finger
    findViewById(R.id.player_next).setVisibility(!hasSeveral ? View.GONE : controller.hasNextMediaItem() ? View.VISIBLE : View.INVISIBLE);
  }
}
