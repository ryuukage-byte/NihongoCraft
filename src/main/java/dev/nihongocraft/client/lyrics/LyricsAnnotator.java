package dev.nihongocraft.client.lyrics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.logging.LogUtils;
import dev.nihongocraft.Run;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

/**
 * Works out furigana and translations for the lines of the song that is playing, on one
 * background thread, so the game never waits for the analyzer or the network.
 *
 * Order of work: lines from the current one onwards, so what you are about to hear is ready
 * first; furigana (fast, local) before translation (network). Results are cached per line text:
 * furigana in memory, translations also on disk (config/nihongocraft/lyrics_cache.json), so a
 * song played again needs no network at all.
 */
public final class LyricsAnnotator {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int MAX_DISK_ENTRIES = 4000, MAX_FURIGANA = 600;
    private static final long REQUEST_GAP_MS = 150, BUSY_PAUSE_MS = 30_000, SAVE_EVERY_MS = 15_000;

    private static final Map<String, List<Run>> FURIGANA = new ConcurrentHashMap<>();
    /**
     * lang + '\0' + line -> translation. Access-ordered and capped: the line used longest ago is
     * dropped first, so songs you play often keep their translations. Synchronized because the
     * render thread reads it while the worker writes it (a read moves the entry to the back).
     */
    private static final Map<String, String> TRANSLATED = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_DISK_ENTRIES;
                }
            });
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    private static volatile List<LyricsBridge.Line> lines = List.of();
    private static volatile int index = -1;
    private static volatile String language = "id"; // "" = no translation
    private static volatile String trackKey = "";

    private static Thread worker;
    private static boolean diskLoaded;
    private static volatile boolean dirty;
    private static long busyUntil, lastSave;

    private LyricsAnnotator() {}

    /** Called every client tick with the song that is playing (Japanese songs only). */
    public static void observe(LyricsBridge.Snapshot snap, String lang) {
        if (!snap.trackKey().equals(trackKey)) {
            trackKey = snap.trackKey();
            FAILED.clear();
            if (FURIGANA.size() > MAX_FURIGANA) FURIGANA.clear();
        }
        lines = snap.lines();
        index = snap.index();
        language = lang;
        startWorker();
    }

    /** The line with furigana, or null while it is still being worked out. */
    public static List<Run> furigana(String line) {
        return FURIGANA.get(line);
    }

    /** The translation of the line, or null while it is not there (yet). */
    public static String translation(String line, String lang) {
        return lang.isEmpty() ? null : TRANSLATED.get(lang + '\0' + line);
    }

    // ---- worker ------------------------------------------------------------------------------------

    private static synchronized void startWorker() {
        if (worker != null) return;
        worker = new Thread(LyricsAnnotator::loop, "NihongoCraft-Lyrics");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
        // the worker is a daemon thread: the JVM just stops it on exit, so save from a hook,
        // otherwise translations from the last SAVE_EVERY_MS before quitting are lost
        Runtime.getRuntime().addShutdownHook(new Thread(() -> saveIfNeeded(true), "NihongoCraft-LyricsSave"));
    }

    private static void loop() {
        loadDisk();
        while (true) {
            try {
                if (!step()) Thread.sleep(250);
                saveIfNeeded(false);
            } catch (InterruptedException e) {
                saveIfNeeded(true);
                return;
            } catch (Throwable t) {
                LOG.warn("Nihongo Craft: lyric worker error", t);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /** Does one piece of work. False if there was nothing to do. */
    private static boolean step() throws InterruptedException {
        List<LyricsBridge.Line> ls = lines;
        int n = ls.size();
        if (n == 0) return false;
        int from = Math.max(0, Math.min(index, n - 1));

        // 1. furigana for the next few lines (local, a few milliseconds each)
        for (int k = 0; k < Math.min(n, 6); k++) {
            String t = ls.get((from + k) % n).text();
            if (needsFurigana(t)) {
                FURIGANA.put(t, readSafe(t));
                return true;
            }
        }
        // 2. translation, from the current line onwards
        String lang = language;
        if (!lang.isEmpty() && System.currentTimeMillis() >= busyUntil) {
            for (int k = 0; k < n; k++) {
                String t = ls.get((from + k) % n).text();
                if (needsTranslation(t, lang)) {
                    translate(t, lang);
                    Thread.sleep(REQUEST_GAP_MS);
                    return true;
                }
            }
        }
        // 3. furigana for the rest of the song
        for (int k = 0; k < n; k++) {
            String t = ls.get((from + k) % n).text();
            if (needsFurigana(t)) {
                FURIGANA.put(t, readSafe(t));
                return true;
            }
        }
        return false;
    }

    private static boolean readerBroken;

    /** Furigana for a line; if the analyzer cannot load, the line is kept as plain text. */
    private static List<Run> readSafe(String t) {
        if (!readerBroken) {
            try {
                return JapaneseReader.read(t);
            } catch (Throwable e) {
                readerBroken = true;
                LOG.warn("Nihongo Craft: Japanese analyzer failed to load, lyrics shown without furigana", e);
            }
        }
        return List.of(new Run(t, "", false));
    }

    private static boolean worthIt(String t) {
        return !t.isBlank() && (JapaneseReader.hasKana(t) || JapaneseReader.hasKanji(t));
    }

    private static boolean needsFurigana(String t) {
        return worthIt(t) && !FURIGANA.containsKey(t);
    }

    private static boolean needsTranslation(String t, String lang) {
        String key = lang + '\0' + t;
        return worthIt(t) && !TRANSLATED.containsKey(key) && !FAILED.contains(key);
    }

    private static void translate(String t, String lang) throws InterruptedException {
        String key = lang + '\0' + t;
        try {
            String tr = Translator.translate(t, lang);
            if (tr.isEmpty()) {
                FAILED.add(key);
            } else {
                TRANSLATED.put(key, tr);
                dirty = true;
            }
        } catch (Translator.BusyException e) {
            busyUntil = System.currentTimeMillis() + BUSY_PAUSE_MS; // asked to slow down: wait, keep the line for later
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            // offline or an odd answer: do not hammer the network with this line again this song
            FAILED.add(key);
            busyUntil = System.currentTimeMillis() + 3000;
        }
    }

    // ---- disk cache --------------------------------------------------------------------------------

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static Path cacheFile() {
        return FMLPaths.CONFIGDIR.get().resolve("nihongocraft").resolve("lyrics_cache.json");
    }

    private static void loadDisk() {
        if (diskLoaded) return;
        diskLoaded = true;
        Path f = cacheFile();
        if (!Files.exists(f)) return;
        try {
            Map<String, Map<String, String>> byLang = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, Map<String, String>>>() {}.getType());
            if (byLang == null) return;
            byLang.forEach((lang, m) -> m.forEach((ja, tr) -> TRANSLATED.put(lang + '\0' + ja, tr)));
        } catch (Exception e) {
            LOG.warn("Nihongo Craft: could not read {}, starting a new one", f, e);
        }
    }

    private static synchronized void saveIfNeeded(boolean force) {
        long now = System.currentTimeMillis();
        if (!dirty || (!force && now - lastSave < SAVE_EVERY_MS)) return;
        dirty = false;
        lastSave = now;
        Map<String, Map<String, String>> byLang = new LinkedHashMap<>();
        synchronized (TRANSLATED) { // iterating a synchronizedMap needs its lock
            // least recently used first: loading the file back in this order keeps the LRU order
            for (Map.Entry<String, String> e : TRANSLATED.entrySet()) {
                int cut = e.getKey().indexOf('\0');
                byLang.computeIfAbsent(e.getKey().substring(0, cut), k -> new LinkedHashMap<>())
                        .put(e.getKey().substring(cut + 1), e.getValue());
            }
        }
        try {
            Path f = cacheFile();
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling("lyrics_cache.json.tmp");
            Files.writeString(tmp, GSON.toJson(byLang), StandardCharsets.UTF_8);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOG.warn("Nihongo Craft: could not save lyric translations", e);
        }
    }
}
