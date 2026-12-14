package dev.nihongocraft.client.lyrics;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

/**
 * Lyrics without any other mod: the song comes from Windows ({@link NowPlaying}), the timed lyrics
 * from LRCLIB ({@link Lrclib}). Lyrics are saved per song in config/nihongocraft/lyrics/, so a song
 * played again needs no network. When LRCLIB has nothing, that is remembered for a day.
 */
final class BuiltinLyrics {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new Gson();
    private static final long NOT_FOUND_RETRY_MS = 24 * 3_600_000L, FAILED_RETRY_MS = 60_000;

    private static volatile String loadedKey = "";
    private static volatile List<LyricsBridge.Line> loadedLines = List.of();
    private static volatile String wantedKey = "";
    private static volatile NowPlaying.Track wanted;
    private static Thread worker;
    private static long retryAt;

    private BuiltinLyrics() {}

    static boolean available() {
        return NowPlaying.supported();
    }

    /** The current song and line, or null when nothing with lyrics is playing. */
    static LyricsBridge.Snapshot snapshot(int offsetMs) {
        NowPlaying.Track t = NowPlaying.current();
        if (t == null) return null;
        String key = t.key();
        if (!key.equals(wantedKey)) {
            wantedKey = key;
            wanted = t;
            retryAt = 0;
        }
        if (!key.equals(loadedKey)) {
            startWorker();
            return null;
        }
        List<LyricsBridge.Line> lines = loadedLines;
        if (lines.isEmpty()) return null;
        // positive offset = lyrics later, as on the website
        long pos = t.positionNow(System.currentTimeMillis()) - offsetMs;
        return new LyricsBridge.Snapshot(key, lines, indexAt(lines, pos));
    }

    /** Index of the last line that started at or before {@code pos}, -1 before the first. */
    static int indexAt(List<LyricsBridge.Line> lines, long pos) {
        int lo = 0, hi = lines.size() - 1, found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs() <= pos) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }

    private static synchronized void startWorker() {
        if (worker != null && worker.isAlive()) return;
        if (System.currentTimeMillis() < retryAt) return;
        worker = new Thread(BuiltinLyrics::work, "NihongoCraft-Lyrics-Fetch");
        worker.setDaemon(true);
        worker.start();
    }

    private static void work() {
        NowPlaying.Track t = wanted;
        String key = wantedKey;
        if (t == null) return;
        try {
            List<LyricsBridge.Line> lines = fromDisk(key);
            if (lines == null) {
                lines = Lrclib.find(t.title(), t.artist(), t.album(), t.durationMs());
                toDisk(key, t, lines);
            }
            if (key.equals(wantedKey)) {
                loadedLines = lines;
                loadedKey = key;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // offline or LRCLIB down: show nothing for this song, ask again in a minute
            LOG.debug("Nihongo Craft: lyrics for '{}' not fetched", t.title(), e);
            synchronized (BuiltinLyrics.class) {
                retryAt = System.currentTimeMillis() + FAILED_RETRY_MS;
            }
        }
    }

    // ---- disk cache -----------------------------------------------------------------------------

    private record Saved(String title, String artist, long savedAt, List<LyricsBridge.Line> lines) {}

    private static Path file(String key) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        return FMLPaths.CONFIGDIR.get().resolve("nihongocraft").resolve("lyrics")
                .resolve(HexFormat.of().formatHex(hash, 0, 12) + ".json");
    }

    /** The saved lyrics, an empty list for "LRCLIB has none" (recently), or null: ask LRCLIB. */
    private static List<LyricsBridge.Line> fromDisk(String key) {
        try {
            Path f = file(key);
            if (!Files.exists(f)) return null;
            Saved s = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), new TypeToken<Saved>() {}.getType());
            if (s == null || s.lines() == null) return null;
            if (s.lines().isEmpty() && System.currentTimeMillis() - s.savedAt() > NOT_FOUND_RETRY_MS) return null;
            return List.copyOf(s.lines());
        } catch (Exception e) {
            return null;
        }
    }

    private static void toDisk(String key, NowPlaying.Track t, List<LyricsBridge.Line> lines) {
        try {
            Path f = file(key);
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(new Saved(t.title(), t.artist(), System.currentTimeMillis(), lines)),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOG.debug("Nihongo Craft: could not save lyrics", e);
        }
    }

}
