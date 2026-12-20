package com.xigaigai.syncglance.lyric;

import com.xigaigai.syncglance.media.MediaSource;
import com.xigaigai.syncglance.model.NowPlaying;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class MediaSourceTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private NowPlaying song(String pkg) {
        NowPlaying song = new NowPlaying();
        song.sourcePackage = pkg;
        song.title = "同名曲目";
        song.artist = "歌手";
        song.mediaId = "123";
        return song;
    }

    @Test public void onlyExactMusicPackagesCanQuery() {
        assertEquals(MediaSource.NETEASE, MediaSource.fromPackage("com.netease.cloudmusic"));
        for (String pkg : new String[]{"com.tencent.qqmusic", "com.kugou.android",
                "com.spotify.music", "com.google.android.apps.youtube.music"}) {
            assertEquals(MediaSource.OTHER_MUSIC, MediaSource.fromPackage(pkg));
        }
        for (String pkg : new String[]{null, "", "tv.danmaku.bili", "com.netease.cloudmusic.extra"}) {
            assertEquals(MediaSource.UNKNOWN, MediaSource.fromPackage(pkg));
        }
    }

    @Test public void changingPlayerInvalidatesSongAndCache() {
        NowPlaying song = song("com.netease.cloudmusic");
        NowPlaying copy = new NowPlaying();
        copy.copyFrom(song);
        assertTrue(copy.sameSong(song));
        copy.sourcePackage = "com.tencent.qqmusic";
        assertFalse(copy.sameSong(song));
        assertNotEquals(LyricManager.cacheKey(copy), LyricManager.cacheKey(song));
    }

    private void cache(NowPlaying song) throws Exception {
        String key = LyricManager.cacheKey(song);
        String lrc = "[00:01.00]测试歌词\n[00:03.00]第二句\n";
        Files.write(new File(temp.getRoot(), key + ".lrc").toPath(), lrc.getBytes(StandardCharsets.UTF_8));
        SyncLyric.write(SyncLyric.fileFor(temp.getRoot(), key), SyncLyric.build(lrc));
    }

    @Test public void switchingToVideoClearsLyricsEvenWithMatchingDiskCache() throws Exception {
        LyricManager manager = new LyricManager(temp.getRoot());
        NowPlaying music = song("com.netease.cloudmusic");
        NowPlaying video = song("tv.danmaku.bili");
        cache(music);
        cache(video);
        manager.load(music, null);
        assertNotNull(manager.getCurrent());
        int[] calls = {0};
        manager.load(video, (track, lines) -> {
            assertNull(lines);
            calls[0]++;
        });
        assertEquals(1, calls[0]);
        assertNull(manager.getCurrent());
    }
}
