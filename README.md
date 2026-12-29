<p align="center">
  <img width="128" height="128" alt="wakecamp logo" src="docs/logo.png" />
</p>

# wakecamp

Alarm clock for Android that wakes you up to Bandcamp releases, and scrobbles them to Last.fm and/or ListenBrainz with the right tags. Sister app of [radioscrobble](https://github.com/damsmcfly/radioscrobble).

## Features

- **Search**: the page of an artist or label, by name (`smuv`) or link; the link of a release; or a combination of genres, by sales, date or at random
- **Pages and library**: save artists, labels and releases; swipe right to delete
- **Playlists**: add releases, or the latest ones of an artist, with +; drag tracks to reorder them, swipe right to delete; shuffle keeps your order
- **Your own music offline**: on the page of your band or label, switch on *Store bookmarked releases on the phone*; those in the library are kept in `Music/wakecamp/artist/artist - date - release/01 - title.mp3`
- **Wake up to a playlist**: in turn or shuffled, each alarm goes on from the last track
- **Random**: or let each alarm pick a release from the library, a saved page, or the latest tags searched
- **Clean tags**: artist, title, album, album artist, track number and duration are saved with each release, and can be corrected before they are scrobbled
- **Scrobbling**: Last.fm and ListenBrainz (official or compatible server), by Last.fm's rules (half the track, or 4 minutes); without connection, scrobbles wait and are sent later
- **A real alarm**: full screen over the lock screen, snooze, fade-in, repeat days; survives reboots; the phone's alarm sound takes over if no music plays within 30 seconds
- **Keep listening**: stop the alarm without stopping the music
- **Playing card**: blurred artwork, track, Last.fm listeners and plays
- **Speakers**: play on UPnP/DLNA speakers of your network (alarms always ring on the phone)
- **Sleep timer**, **history** of your last 500 tracks, **backup** to a file (export and import)
- English and French, light and dark

## Get the app

Download the latest APK from the [Releases page](https://github.com/damsmcfly/wakecamp/releases/latest) and open it on your phone. Android may ask you to allow installing apps from your browser or file manager.

To build it yourself: `./gradlew assembleDebug`

## Staying up to date

wakecamp checks for a new release once a day and tells you when one is out. You can turn this off in Settings, or check yourself from the About page.

To get updates installed for you, use [Obtainium](https://github.com/ImranR98/Obtainium):

1. Install Obtainium.
2. Tap **Add App** and paste `https://github.com/damsmcfly/wakecamp`.
3. Tap **Add**.

Obtainium will then install each new release as it comes out.

If you already installed wakecamp from the Releases page, Obtainium updates it in place, and your library, playlists and settings are kept.

## Build

`./gradlew assembleDebug`, or push to GitHub: the *Build APK* workflow runs the tests and builds the APK (Actions > latest run > *test-build*).

For signed releases, add the same four secrets as in radioscrobble: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.

## About Bandcamp

wakecamp is not made by or linked to Bandcamp, which has no public API for this. It reads the same addresses as bandcamp.com, one request per action or alarm (adding an artist to a playlist reads its 20 latest releases at most), and streams what Bandcamp streams for free. It does not download music, except from the pages whose rights you state you own. If Bandcamp changes its site, `model/BandcampParser.java` and `service/Bandcamp.java` are the files to fix.

Bandcamp's [acceptable use policy](https://get.bandcamp.help/articles/15263124-bandcamp-s-acceptable-use-and-moderation-policy) forbids automated extraction of its content. Read it before you distribute this app.

If you like what wakes you up, buy it: every release has an *Open on Bandcamp* button.

## Credits

- [radioscrobble](https://github.com/damsmcfly/radioscrobble), and through it [RadioUpnp](https://github.com/watea/RadioUpnp) by Stéphane Treuchot: alarm, scrobbling, sleep timer and UPnP/DLNA speakers
- [AndroidSsdpClient](https://github.com/watea/AndroidSsdpClient) by Stéphane Treuchot: speaker discovery
- [bandcamp-fetch](https://github.com/patrickkfkan/bandcamp-fetch): documentation of Bandcamp's search

## License

MIT, see [LICENSE](LICENSE).
