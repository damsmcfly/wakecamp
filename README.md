# wakescrobble

Alarm clock for Android that wakes you up to Bandcamp releases, and scrobbles them to Last.fm and/or ListenBrainz with the right tags. Sister app of [radioscrobble](https://github.com/damsmcfly/radioscrobble).

## Features

- **Search**: the page of an artist or label, by name (`smuv`) or link; the link of a release; or a combination of genres, by sales, date or at random
- **Pages and library**: save artists, labels and releases; swipe right to delete
- **Playlist**: a release opens as a playlist; tap a track to play it, queue whole releases from the library; in the queue, drag tracks to reorder them and swipe right to delete
- **Your choice**: choose one or more releases of the library; each alarm plays the next one, or shuffles them
- **My queue**: or wake up to the player's queue, which is kept when the app is closed
- **Random**: or let each alarm pick a new release from a search
- **Clean tags**: artist, title, album, album artist, track number and duration are saved with each release, and can be corrected before they are scrobbled
- **Scrobbling**: Last.fm and ListenBrainz (official or compatible server), by Last.fm's rules (half the track, or 4 minutes); without connection, scrobbles wait and are sent later
- **A real alarm**: full screen over the lock screen, snooze, fade-in, repeat days; survives reboots; the phone's alarm sound takes over if no music plays within 30 seconds
- **Keep listening**: stop the alarm without stopping the music
- **Playing card**: blurred artwork, track, Last.fm listeners and plays
- **Speakers**: play on UPnP/DLNA speakers of your network (alarms always ring on the phone)
- **Sleep timer**, **history** of your last 500 tracks, **backup** to a file (export and import)
- English and French, light and dark

## Build

`./gradlew assembleDebug`, or push to GitHub: the *Build APK* workflow runs the tests and builds the APK (Actions > latest run > *test-build*).

For signed releases, add the same four secrets as in radioscrobble: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.

## About Bandcamp

wakescrobble is not made by or linked to Bandcamp, which has no public API for this. It reads the same addresses as bandcamp.com, one request per action or alarm, and streams what Bandcamp streams for free. It does not download music. If Bandcamp changes its site, `model/BandcampParser.java` and `service/Bandcamp.java` are the files to fix.

Bandcamp's [acceptable use policy](https://get.bandcamp.help/articles/15263124-bandcamp-s-acceptable-use-and-moderation-policy) forbids automated extraction of its content. Read it before you distribute this app.

If you like what wakes you up, buy it: every release has an *Open on Bandcamp* button.

## Credits

- [radioscrobble](https://github.com/damsmcfly/radioscrobble), and through it [RadioUpnp](https://github.com/watea/RadioUpnp) by Stéphane Treuchot: alarm, scrobbling, sleep timer and UPnP/DLNA speakers
- [AndroidSsdpClient](https://github.com/watea/AndroidSsdpClient) by Stéphane Treuchot: speaker discovery
- [bandcamp-fetch](https://github.com/patrickkfkan/bandcamp-fetch): documentation of Bandcamp's search

## License

MIT, see [LICENSE](LICENSE).
