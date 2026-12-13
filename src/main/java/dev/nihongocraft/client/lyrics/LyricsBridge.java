package dev.nihongocraft.client.lyrics;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

/**
 * Reads the song that LyricsPlus is showing, without a compile-time dependency on it: every
 * call goes through reflection, looked up once. If LyricsPlus is missing or changes its insides,
 * {@link #snapshot()} just returns null and the lyrics box stays empty.
 */
public final class LyricsBridge {
    private static final Logger LOG = LogUtils.getLogger();

    /** One lyric line: when it starts and what it says. */
    public record Line(long timeMs, String text) {}

    /** What is playing right now. {@code index} is the current line, -1 before the first one. */
    public record Snapshot(String trackKey, List<Line> lines, int index) {}

    private static boolean tried, ok;
    private static Method mediaGet, mediaCurrent, trackValid, trackKey, trackLyricPos;
    private static Method lyricsGet, lyricsLines, lyricsIndexAt, lyricsStatus;
    private static Method lineTime, lineText, configGet;
    private static Field showLyricsField, offsetField;

    // cache of the converted line list, so we do not copy it every frame
    private static Object lastRawLines;
    private static List<Line> lastLines = List.of();

    private LyricsBridge() {}

    public static boolean available() {
        if (!tried) {
            tried = true;
            ok = ModList.get().isLoaded("lyricsplus") && lookUp();
        }
        return ok;
    }

    private static boolean lookUp() {
        try {
            ClassLoader cl = LyricsBridge.class.getClassLoader();
            Class<?> media = Class.forName("com.lyricsplus.media.MediaManager", false, cl);
            Class<?> track = Class.forName("com.lyricsplus.media.TrackInfo", false, cl);
            Class<?> lyrics = Class.forName("com.lyricsplus.lyrics.LyricsManager", false, cl);
            Class<?> line = Class.forName("com.lyricsplus.lyrics.LyricLine", false, cl);
            Class<?> config = Class.forName("com.lyricsplus.config.Config", false, cl);
            mediaGet = media.getMethod("get");
            mediaCurrent = media.getMethod("current");
            trackValid = track.getMethod("isValid");
            trackKey = track.getMethod("key");
            trackLyricPos = track.getMethod("lyricPosition", int.class);
            lyricsGet = lyrics.getMethod("get");
            lyricsLines = lyrics.getMethod("lines");
            lyricsIndexAt = lyrics.getMethod("indexAt", long.class);
            lyricsStatus = lyrics.getMethod("status");
            lineTime = line.getMethod("timestampMs");
            lineText = line.getMethod("text");
            configGet = config.getMethod("get");
            showLyricsField = config.getField("showLyrics");
            offsetField = config.getField("offsetMs");
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Nihongo Craft: LyricsPlus found but could not be read ({}); lyric furigana is off", e.toString());
            return false;
        }
    }

    /** The current song and line, or null when nothing with lyrics is playing. */
    public static Snapshot snapshot() {
        if (!available()) return null;
        try {
            Object track = mediaCurrent.invoke(mediaGet.invoke(null));
            if (track == null || !(boolean) trackValid.invoke(track)) return null;
            Object manager = lyricsGet.invoke(null);
            if (!"READY".equals(String.valueOf(lyricsStatus.invoke(manager)))) return null;
            Object raw = lyricsLines.invoke(manager);
            if (raw != lastRawLines) {
                List<Line> out = new ArrayList<>();
                for (Object l : (List<?>) raw) out.add(new Line((long) lineTime.invoke(l), (String) lineText.invoke(l)));
                lastRawLines = raw;
                lastLines = List.copyOf(out);
            }
            if (lastLines.isEmpty()) return null;
            int offset = offsetField.getInt(configGet.invoke(null));
            long pos = (long) trackLyricPos.invoke(track, offset);
            int index = (int) lyricsIndexAt.invoke(manager, pos);
            return new Snapshot(String.valueOf(trackKey.invoke(track)), lastLines, index);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    // ---- hiding LyricsPlus's own lyric line while ours is on screen ---------------------------------

    /** Marker so that a crash while the line is hidden cannot leave it hidden for good. */
    private static Path markerFile() {
        return FMLPaths.CONFIGDIR.get().resolve("nihongocraft").resolve("lyricsplus_hidden.flag");
    }

    private static boolean hiddenByUs;

    /** Puts the LyricsPlus line back if an earlier session hid it and never restored it. */
    public static void repairAfterCrash() {
        if (!available() || !Files.exists(markerFile())) return;
        setShowLyrics(true);
        try {
            Files.deleteIfExists(markerFile());
        } catch (Exception ignored) { }
    }

    /** Hides (or shows again) the lyric line LyricsPlus draws, only in memory. */
    public static void hideLyricsPlusLine(boolean hide) {
        if (!available() || hide == hiddenByUs) return;
        try {
            boolean shownNow = showLyricsField.getBoolean(configGet.invoke(null));
            if (hide && !shownNow) return; // the player switched it off themselves: leave it alone
            setShowLyrics(!hide);
            hiddenByUs = hide;
            Path marker = markerFile();
            if (hide) {
                Files.createDirectories(marker.getParent());
                Files.writeString(marker, "LyricsPlus showLyrics was switched off by Nihongo Craft\n");
            } else {
                Files.deleteIfExists(marker);
            }
        } catch (Exception e) {
            LOG.debug("Nihongo Craft: could not toggle LyricsPlus line", e);
        }
    }

    private static void setShowLyrics(boolean value) {
        try {
            showLyricsField.setBoolean(configGet.invoke(null), value);
        } catch (ReflectiveOperationException | RuntimeException ignored) { }
    }
}
