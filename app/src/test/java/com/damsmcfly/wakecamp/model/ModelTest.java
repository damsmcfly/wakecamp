// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakecamp.model;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

// Made-up releases, in the form of Bandcamp's pages
public class ModelTest {
  private static JSONObject track(long id, Integer number, String artist, String title, double duration, boolean isFree) throws JSONException {
    return new JSONObject()
      .put("track_id", id)
      .put("track_num", (number == null) ? JSONObject.NULL : number)
      .put("artist", (artist == null) ? JSONObject.NULL : artist)
      .put("title", title)
      .put("duration", duration)
      .put("title_link", "/track/t" + id)
      .put("file", isFree ? new JSONObject().put("mp3-128", "https://t4.bcbits.com/stream/" + id) : JSONObject.NULL);
  }

  private static String page(String type, String artist, String title, String albumUrl, String linked, JSONObject... tracks) throws JSONException {
    final JSONObject data = new JSONObject()
      .put("id", 42)
      .put("item_type", type)
      .put("artist", artist)
      .put("url", "http://label.example/album/x")
      .put("album_url", (albumUrl == null) ? JSONObject.NULL : albumUrl)
      .put("art_id", 76513327)
      .put("album_release_date", "24 Dec 2026 00:00:00 GMT")
      .put("current", new JSONObject().put("title", title))
      .put("trackinfo", new JSONArray(tracks));
    return "<html><script type=\"application/ld+json\">\n" + linked + "\n</script><script data-tralbum=\"" +
      data.toString().replace("&", "&amp;").replace("\"", "&quot;").replace("'", "&#39;") + "\"></script></html>";
  }

  @Test
  public void album() throws Exception {
    final Release release = BandcampParser.parseRelease(page("album", "Zoë & The \"Owls\"", " Night\u00A0 Birds ", null,
      "{\"publisher\":{\"name\":\"Hoot Records\"},\"keywords\":[\"ambient\",\"drone\"]}",
      track(1, 1, null, "Dusk &amp; Dawn", 100.4, true), track(2, 2, null, "It's Late", 29, false)));
    assertEquals("Zoë & The \"Owls\"", release.artist);
    assertEquals("Night Birds", release.getAlbum());
    assertEquals("Hoot Records", release.label);
    assertEquals("2026-12-24", release.date);
    assertEquals("https://f4.bcbits.com/img/a0076513327_10.jpg", release.artworkUrl);
    assertEquals("https://f4.bcbits.com/img/a0076513327_7.jpg", Release.resize(release.artworkUrl, 7));
    assertEquals(2, release.tags.size());
    assertEquals(1, release.getPlayable().size());
    assertEquals("It's Late", release.tracks.get(1).title);
    assertEquals("https://label.example/track/t1", release.tracks.get(0).url);
    assertEquals(100, release.tracks.get(0).duration);
  }

  @Test
  public void compilation() throws Exception {
    final Release release = BandcampParser.parseRelease(page("album", "Various Artists", "Comp", null, "not json",
      track(1, 1, null, "Alba - One", 100, true), track(2, 2, "Brio", "Brio – Two", 100, true),
      track(3, 3, "Coda", "Three - Reprise", 100, true)));
    assertEquals("Alba", release.tracks.get(0).artist);
    assertEquals("One", release.tracks.get(0).title);
    assertEquals("Brio", release.tracks.get(1).artist);
    assertEquals("Two", release.tracks.get(1).title);
    assertEquals("Three - Reprise", release.tracks.get(2).title);
    final Map<String, String> params = Listen.of(release, release.tracks.get(0)).toLastFm(true);
    assertEquals("Various Artists", params.get("albumArtist"));
    assertEquals("Alba", params.get("artist"));
    assertFalse(params.containsKey("timestamp"));
  }

  @Test
  public void titlesAreLeftAloneWhenUnsure() throws Exception {
    final Release release = BandcampParser.parseRelease(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "Part 1 - Rain", 100, true), track(2, 2, null, "99 Reasons", 100, true)));
    assertEquals("Part 1 - Rain", release.tracks.get(0).title);
    assertEquals("Solo", release.tracks.get(0).artist);
    assertEquals("99 Reasons", release.tracks.get(1).title);
  }

  @Test
  public void numbersAndArtistInTitles() throws Exception {
    final Release release = BandcampParser.parseRelease(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "01. Solo - Rain", 100, true), track(2, 2, null, "02 Sun", 100, true)));
    assertEquals("Rain", release.tracks.get(0).title);
    assertEquals("Sun", release.tracks.get(1).title);
  }

  @Test
  public void singleAndAlbumTrack() throws Exception {
    final Release single = BandcampParser.parseRelease(page("track", "Solo", "Song", null,
      "{\"inAlbum\":{\"name\":\"Song\"}}", track(1, null, null, "Song", 200, true)));
    assertEquals("", single.getAlbum());
    assertFalse(Listen.of(single, single.tracks.get(0)).toLastFm(false).containsKey("album"));
    final Release track = BandcampParser.parseRelease(page("track", "Solo", "Song", "/album/lp",
      "{\"inAlbum\":{\"name\":\"The LP\"}}", track(1, 4, null, "Song", 200, true)));
    assertEquals("The LP", track.getAlbum());
  }

  @Test
  public void offlineNames() {
    final Release release = new Release();
    release.artist = "AC/DC";
    release.date = "2026-12-24";
    release.title = "What? Now...";
    final Track track = new Track();
    track.number = 3;
    track.title = "...And: \"Rain\"";
    assertEquals("AC_DC/AC_DC - 2026-12-24 - What_ Now/03 - _And_ _Rain_.mp3", OfflinePath.of(release, track));
    release.date = "";
    release.artist = "..";
    release.title = "\uD83C\uDFB5".repeat(60);
    track.number = 0;
    track.title = "x".repeat(300);
    final String path = OfflinePath.of(release, track);
    assertEquals(3, path.split("/").length);
    assertTrue(path.startsWith("_/_ - \uD83C\uDFB5"));
    for (final String name : path.split("/")) {
      assertTrue(name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 255);
    }
    assertTrue(path.contains("/01 - x"));
  }

  @Test
  public void byteRanges() {
    assertEquals("[0, 99]", java.util.Arrays.toString(ByteRange.parse(null, 100)));
    assertEquals("[0, 99]", java.util.Arrays.toString(ByteRange.parse("bytes=0-", 100)));
    assertEquals("[10, 19]", java.util.Arrays.toString(ByteRange.parse("bytes=10-19", 100)));
    assertEquals("[90, 99]", java.util.Arrays.toString(ByteRange.parse("bytes=90-500", 100)));
    assertEquals("[95, 99]", java.util.Arrays.toString(ByteRange.parse("bytes=-5", 100)));
    assertEquals("null", java.util.Arrays.toString(ByteRange.parse("bytes=100-", 100)));
    assertEquals("[0, 99]", java.util.Arrays.toString(ByteRange.parse("lines=1-2", 100)));
  }

  @Test
  public void myMusic() throws Exception {
    BandPage band = new BandPage();
    band.url = "https://label.bandcamp.com/music";
    assertFalse(band.isMine("https://label.bandcamp.com/album/a"));
    band.isMine = true;
    band.releases.add("https://artist.bandcamp.com/album/b");
    band = BandPage.fromJson(band.toJson());
    assertTrue(band.isMine("https://label.bandcamp.com/album/a"));
    assertTrue(band.isMine("https://artist.bandcamp.com/album/b"));
    assertFalse(band.isMine("https://artist.bandcamp.com/album/c"));
    assertFalse(band.isMine("https://other.bandcamp.com/album/a"));
  }

  @Test
  public void playlists() throws Exception {
    final Release release = BandcampParser.parseRelease(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "Rain", 100, true), track(2, 2, null, "Sun", 100, true), track(3, 3, null, "Snow", 100, true)));
    final Playlist playlist = new Playlist("a", "Morning");
    for (final Track track : release.tracks) {
      playlist.items.add(new Playlist.Item(release, track));
    }
    playlist.index = 1;
    playlist.isShuffle = true;
    // Goes on with the same track whatever is moved
    playlist.move(0, 2);
    assertEquals(0, playlist.index);
    playlist.move(0, 1);
    assertEquals("Sun", playlist.items.get(playlist.index).track.title);
    final Playlist.Item first = playlist.items.get(0);
    playlist.remove(0);
    assertEquals("Sun", playlist.items.get(playlist.index).track.title);
    playlist.add(0, first);
    assertEquals("Sun", playlist.items.get(playlist.index).track.title);
    // Same track twice
    playlist.add(9, new Playlist.Item(release, release.tracks.get(0)));
    final java.util.List<Playlist> read = Playlist.fromJson(Playlist.toJson(java.util.Arrays.asList(playlist, new Playlist("b", "Empty"))));
    assertEquals(2, read.size());
    assertEquals("Morning", read.get(0).name);
    assertTrue(read.get(0).isShuffle);
    assertFalse(read.get(1).isShuffle);
    assertEquals(4, read.get(0).items.size());
    assertEquals("Sun", read.get(0).items.get(read.get(0).index).track.title);
    assertEquals("Rain", read.get(0).items.get(3).track.title);
    assertEquals(0, read.get(1).items.size());
    // Corrected tags, same place
    final Release corrected = release.copy();
    corrected.tracks.get(0).title = "Rain (Live)";
    final Playlist.Item item = read.get(0).items.get(3);
    assertEquals("Rain (Live)", item.with(corrected).track.title);
    assertEquals(item.uid, item.with(corrected).uid);
    // Removed: last one, then all
    read.get(0).index = 3;
    read.get(0).remove(3);
    assertEquals(2, read.get(0).index);
    while (!read.get(0).items.isEmpty()) {
      read.get(0).remove(0);
    }
    assertEquals(0, read.get(0).index);
  }

  @Test
  public void playOrder() {
    final java.util.Random random = new java.util.Random(3);
    for (int run = 0; run < 2000; run++) {
      final java.util.List<Long> playlist = new java.util.ArrayList<>();
      for (long id = 1; id <= 8; id++) {
        playlist.add(id);
      }
      final PlayOrder order = new PlayOrder(random);
      final long current = 1 + random.nextInt(8);
      order.update(playlist, current);
      java.util.List<Long> played = toPlayed(order, playlist);
      // All of them once, from the current one
      assertEquals(new java.util.HashSet<>(playlist), new java.util.HashSet<>(played));
      assertEquals(8, played.size());
      assertEquals(current, (long) played.get(0));
      // The third one plays; the user moves, removes and adds tracks
      final long now = played.get(2);
      final java.util.List<Long> before = new java.util.ArrayList<>(played);
      java.util.Collections.shuffle(playlist, random);
      final Long removed = before.get(5);
      playlist.remove(removed);
      playlist.add(random.nextInt(8), 9L);
      order.update(playlist, now);
      played = toPlayed(order, playlist);
      assertEquals(8, played.size());
      assertTrue(played.indexOf(9L) > played.indexOf(now));
      before.remove(removed);
      final java.util.List<Long> others = new java.util.ArrayList<>(played);
      others.remove(9L);
      assertEquals(before, others);
      // Tapped: next, and nothing else is lost
      final long chosen = played.get(random.nextInt(8));
      final java.util.Set<Long> toCome = new java.util.HashSet<>(played.subList(played.indexOf(now) + 1, 8));
      toCome.remove(chosen);
      order.jump(now, chosen);
      played = toPlayed(order, playlist);
      assertEquals(8, new java.util.HashSet<>(played).size());
      assertTrue(played.subList(played.indexOf(chosen) + 1, 8).containsAll(toCome));
    }
    final PlayOrder empty = new PlayOrder(random);
    empty.update(new java.util.ArrayList<>(), 0);
    assertEquals(0, empty.toIndices(new java.util.ArrayList<>()).length);
  }

  private static java.util.List<Long> toPlayed(PlayOrder order, java.util.List<Long> playlist) {
    final java.util.List<Long> played = new java.util.ArrayList<>();
    for (final int index : order.toIndices(playlist)) {
      played.add(playlist.get(index));
    }
    return played;
  }

  @Test
  public void listSync() {
    final java.util.Random random = new java.util.Random(7);
    for (int run = 0; run < 3000; run++) {
      final java.util.List<Long> current = new java.util.ArrayList<>();
      final java.util.List<Long> target = new java.util.ArrayList<>();
      for (long id = 0; id < 9; id++) {
        if (random.nextInt(4) > 0) {
          current.add(id);
        }
        if (random.nextInt(4) > 0) {
          target.add(id);
        }
      }
      java.util.Collections.shuffle(current, random);
      java.util.Collections.shuffle(target, random);
      final java.util.List<Long> before = new java.util.ArrayList<>(current);
      final int[] moves = {0};
      sync(current, target, moves, before);
      assertEquals(target, current);
    }
    // One track dragged: one move, up or down
    for (int from = 0; from < 6; from++) {
      for (int to = 0; to < 6; to++) {
        final java.util.List<Long> current = new java.util.ArrayList<>(java.util.Arrays.asList(0L, 1L, 2L, 3L, 4L, 5L));
        final java.util.List<Long> target = new java.util.ArrayList<>(current);
        target.add(to, target.remove(from));
        final int[] moves = {0};
        sync(current, target, moves, new java.util.ArrayList<>(current));
        assertEquals(target, current);
        assertEquals((from == to) ? 0 : 1, moves[0]);
      }
    }
  }

  private static void sync(java.util.List<Long> current, java.util.List<Long> target, int[] moves, java.util.List<Long> before) {
    ListSync.sync(before, target, new ListSync.Changes() {
      @Override
      public void remove(int index) {
        // Only what is not wanted: the current track is never interrupted otherwise
        assertFalse(target.contains(current.remove(index)));
      }

      @Override
      public void move(int from, int to) {
        moves[0]++;
        current.add(to, current.remove(from));
      }

      @Override
      public void add(int index) {
        assertFalse(before.contains(target.get(index)));
        current.add(index, target.get(index));
      }
    });
  }

  @Test
  public void correctedNames() throws Exception {
    Release release = BandcampParser.parseRelease(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "Rain", 100, true), track(2, 2, "Guest", "Sun", 100, true)));
    // For the release only
    release.rename("Suite (Deluxe)", false, false);
    release.setArtist("Duo", false);
    release = release.copy();
    assertEquals("Suite (Deluxe)", release.getAlbum());
    assertEquals("Suite", Listen.of(release, release.tracks.get(0)).album);
    assertEquals("Solo", Listen.of(release, release.tracks.get(0)).artist);
    assertEquals("Duo", Listen.of(release, release.tracks.get(0)).albumArtist);
    assertEquals("Guest", release.tracks.get(1).artist);
    // For all tracks
    release.rename("Suite II", false, true);
    release.setArtist("Trio", true);
    release = release.copy();
    assertEquals("Suite II", Listen.of(release, release.tracks.get(1)).album);
    assertEquals("Trio", Listen.of(release, release.tracks.get(1)).artist);
    // One track, then back to the release's
    release.setAlbum(release.tracks.get(0), "");
    release = release.copy();
    assertEquals("", Listen.of(release, release.tracks.get(0)).album);
    release.setAlbum(release.tracks.get(0), "Suite II");
    release.rename("Suite II", true, false);
    assertEquals("Suite II", release.getAlbum(release.tracks.get(0)));
    release.rename("Suite II", true, true);
    assertEquals("", release.getAlbum(release.tracks.get(0)));
  }

  @Test
  public void correctedTagsSurviveRefresh() throws Exception {
    final Release first = BandcampParser.parseRelease(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "Rain", 100, false)));
    first.isAlarm = true;
    first.tracks.get(0).title = "Rain (Live)";
    final Release fresh = BandcampParser.parseRelease(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "Rain", 100, true), track(2, 2, null, "Sun", 100, true)));
    final Release merged = first.withStreams(fresh);
    assertTrue(merged.isAlarm);
    assertEquals("Rain (Live)", merged.tracks.get(0).title);
    assertEquals(2, merged.getPlayable().size());
    assertEquals("", merged.copy().tracks.get(0).streamUrl);
  }

  @Test(expected = org.json.JSONException.class)
  public void otherPage() throws Exception {
    BandcampParser.parseRelease("<html></html>");
  }

  @Test
  public void scrobbleRule() {
    final Listen listen = new Listen();
    listen.artist = "A";
    listen.title = "T";
    assertEquals(240, listen.getNeededSeconds());
    listen.duration = 30;
    assertEquals(-1, listen.getNeededSeconds());
    listen.duration = 101;
    assertEquals(51, listen.getNeededSeconds());
    listen.duration = 3600;
    assertEquals(240, listen.getNeededSeconds());
  }

  @Test
  public void listenBrainz() throws Exception {
    final Listen listen = new Listen();
    listen.artist = "A";
    listen.title = "T";
    listen.album = "L";
    listen.albumArtist = "A";
    listen.duration = 100;
    listen.startedAt = 1_800_000_000L;
    listen.tags.add("ambient");
    final JSONObject payload = Listen.fromJson(listen.toJson()).toListenBrainz(false, "app", "1").getJSONArray("payload").getJSONObject(0);
    assertEquals(1_800_000_000L, payload.getLong("listened_at"));
    final JSONObject metadata = payload.getJSONObject("track_metadata");
    assertEquals("L", metadata.getString("release_name"));
    assertEquals(100_000, metadata.getJSONObject("additional_info").getInt("duration_ms"));
    assertFalse(listen.toListenBrainz(true, "app", "1").getJSONArray("payload").getJSONObject(0).has("listened_at"));
  }

  @Test
  public void tagsAndSearch() throws Exception {
    assertEquals("r-b-soul", Tag.fromText(" R&B/Soul ").slug);
    assertEquals("drum-bass", Tag.fromText("drum & bass").slug);
    assertEquals("québec", Tag.fromText("Québec").slug);
    assertNull(Tag.fromText(" & "));
    assertArrayEquals(new String[]{"A-B", "C"}, Tagger.split("A-B — C"));
    final SearchQuery query = new SearchQuery();
    query.tags.add(Tag.fromText("ambient"));
    query.tags.add(Tag.fromText("Black Metal"));
    final SearchQuery copy = SearchQuery.fromJson(query.with(SearchQuery.SORT_RANDOM).toJson());
    assertEquals("ambient + black metal", copy.getLabel());
    final JSONObject request = new JSONObject(copy.toRequest(""));
    assertEquals("black-metal", request.getJSONArray("tag_norm_names").getString(1));
    assertEquals("*", request.getString("cursor"));
    assertEquals("rand", request.getString("slice"));
    final SearchPage page = BandcampParser.parseSearch("{\"result_count\":3,\"cursor\":\"abc\",\"results\":[" +
      "{\"result_type\":\"a\",\"item_id\":1,\"item_url\":\"https://x.bandcamp.com/album/y?from=discover_page\",\"title\":\"Y\"," +
      "\"album_artist\":null,\"band_name\":\"X\",\"primary_image\":{\"image_id\":5},\"featured_track\":{\"stream_url\":\"https://s\"}}," +
      "{\"result_type\":\"a\",\"item_url\":\"https://x.bandcamp.com/album/z\",\"title\":\"Z\",\"band_name\":\"X\",\"featured_track\":null}," +
      "{\"result_type\":\"s\",\"item_url\":\"https://x.bandcamp.com/merch/shirt\"}]}");
    assertEquals(2, page.results.size());
    assertEquals("X", page.results.get(0).artist);
    assertEquals("https://x.bandcamp.com/album/y", page.results.get(0).url);
    assertTrue(page.results.get(0).isPlayable);
    assertFalse(page.results.get(1).isPlayable);
  }

  @Test
  public void newSearchNames() throws Exception {
    final SearchPage page = BandcampParser.parseSearch("{\"resultCount\":2,\"cursor\":\"abc\",\"results\":[" +
      "{\"resultType\":\"a\",\"itemId\":7,\"itemUrl\":\"https://x.bandcamp.com/album/y?from=discover_page\",\"title\":\"Y\"," +
      "\"albumArtist\":\"Z\",\"bandName\":\"X\",\"primaryImage\":{\"imageId\":5},\"playerData\":{\"streamUrl\":\"https://s\"}}," +
      "{\"resultType\":\"a\",\"itemUrl\":\"https://x.bandcamp.com/album/z\",\"title\":\"Z\",\"albumArtist\":null,\"bandName\":\"X\",\"playerData\":null}]}");
    assertEquals(2, page.total);
    assertEquals("https://x.bandcamp.com/album/y", page.results.get(0).url);
    assertEquals("Z", page.results.get(0).artist);
    assertEquals("https://f4.bcbits.com/img/a0000000005_10.jpg", page.results.get(0).artworkUrl);
    assertTrue(page.results.get(0).isPlayable);
    assertEquals("X", page.results.get(1).artist);
    assertFalse(page.results.get(1).isPlayable);
    assertTrue(BandcampParser.parseSearch("{\"results\":[]}").results.isEmpty());
  }

  // Must be told apart from a search without results
  @Test(expected = JSONException.class)
  public void unknownSearchNames() throws Exception {
    BandcampParser.parseSearch("{\"results\":[{\"address\":\"https://x.bandcamp.com/album/y\"}]}");
  }

  @Test
  public void links() throws Exception {
    assertEquals("https://label.bandcamp.com/music", SearchQuery.fromInput("http://Label.bandcamp.com/merch/?from=x").url);
    assertEquals("https://a.bandcamp.com/album/y", SearchQuery.fromInput("a.bandcamp.com/album/y?from=discover_page#z").url);
    assertEquals("label.bandcamp.com", SearchQuery.fromInput("label.bandcamp.com").getLabel());
    assertEquals("https://smuv.bandcamp.com/music", SearchQuery.fromInput(" Smuv ").url);
    assertEquals("https://past-inside.bandcamp.com/music", SearchQuery.fromInput("@past-inside").url);
    assertEquals("https://smuv.bandcamp.com/album/ein-st-ck-wirklichkeit",
      SearchQuery.fromInput("https://smuv.bandcamp.com/album/ein-st-ck-wirklichkeit").url);
    assertEquals("https://music.example.org/music", SearchQuery.fromInput("https://music.example.org").url);
    assertNull(SearchQuery.fromInput(""));
    assertNull(SearchQuery.fromInput("two words"));
    assertNull(SearchQuery.fromInput("r&b/soul"));
    final SearchQuery discover = SearchQuery.fromInput("https://bandcamp.com/discover/ambient+field-recordings?s=new");
    assertEquals("ambient + field recordings", discover.getLabel());
    assertEquals("field-recordings", discover.tags.get(1).slug);
    assertNull(SearchQuery.fromInput("https://bandcamp.com/somefan"));
    assertEquals("https://a.bandcamp.com/album/y",
      SearchQuery.fromJson(SearchQuery.fromInput("a.bandcamp.com/album/y").with(SearchQuery.SORT_NEW).toJson()).url);
  }

  @Test
  public void labelPage() throws Exception {
    final SearchPage page = BandcampParser.parsePage(
      "<img src=\"https://f4.bcbits.com/img/0027990185_21.jpg\" class=\"band-photo\" alt=\"\">" +
        "<p id=\"band-name-location\">\n<span class=\"title\">Hoot &amp; Co</span>\n<span class=\"location secondaryText\">Lyon, France</span></p><ol id=\"music-grid\" data-client-items=\"" +
        "[{&quot;type&quot;:&quot;album&quot;,&quot;id&quot;:3,&quot;page_url&quot;:&quot;/album/three&quot;,&quot;title&quot;:&quot;Three&quot;," +
        "&quot;artist&quot;:null,&quot;art_id&quot;:33},{&quot;type&quot;:&quot;album&quot;,&quot;page_url&quot;:&quot;/album/one&quot;,&quot;title&quot;:&quot;One&quot;}]\">" +
        "<li data-item-id=\"album-1\" class=\"music-grid-item square first-four\"><a href=\"/album/one\"><div class=\"art\">" +
        "<img src=\"https://f4.bcbits.com/img/a0000000011_2.jpg\" alt=\"\"/></div><p class=\"title\">\n One &#39;n&#39; Only " +
        "<br><span class=\"artist-override\">\nZoë\n</span></p></a></li>" +
        "<li class=\"music-grid-item\"><a href=\"https://other.bandcamp.com/track/two?label=1&amp;tab=music\"><img class=\"lazy\" src=\"/img/0.gif\" " +
        "data-original=\"https://f4.bcbits.com/img/a0000000022_2.jpg\"><p class=\"title\">Two</p></a></li>" +
        "<li class=\"music-grid-item\"><a href=\"/merch/shirt\"><p class=\"title\">Shirt</p></a></li></ol>",
      "https://label.example/music");
    assertEquals(3, page.results.size());
    assertEquals("https://label.example/album/one", page.results.get(0).url);
    assertEquals("One 'n' Only", page.results.get(0).title);
    assertEquals("Zoë", page.results.get(0).artist);
    assertEquals("https://f4.bcbits.com/img/a0000000011_10.jpg", page.results.get(0).artworkUrl);
    assertEquals("https://other.bandcamp.com/track/two", page.results.get(1).url);
    assertEquals("Hoot & Co", page.results.get(1).artist);
    assertEquals("https://f4.bcbits.com/img/a0000000022_10.jpg", page.results.get(1).artworkUrl);
    assertEquals("Three", page.results.get(2).title);
    assertEquals("Hoot & Co", page.results.get(2).artist);
    final BandPage band = BandPage.fromJson(page.band.toJson());
    assertEquals("Hoot & Co", band.name);
    assertEquals("Lyon, France", band.location);
    assertEquals("label.example", band.getAddress());
    assertEquals("https://f4.bcbits.com/img/0027990185_7.jpg", Release.resize(band.imageUrl, 7));
  }

  @Test
  public void pageWithOneRelease() throws Exception {
    final SearchPage page = BandcampParser.parsePage(page("album", "Solo", "Suite", null, "{}",
      track(1, 1, null, "Rain", 100, true)), "https://solo.example/music");
    assertEquals(1, page.results.size());
    assertEquals("Suite", page.results.get(0).title);
    assertTrue(page.results.get(0).isPlayable);
  }
}
