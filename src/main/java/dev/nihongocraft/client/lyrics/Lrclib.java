package dev.nihongocraft.client.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Timed lyrics from LRCLIB (lrclib.net): a free, open lyrics database that needs no account or key.
 * Only the song title, artist, album and length are sent. Only call from a background thread.
 */
final class Lrclib {
    private static final String API = "https://lrclib.net/api";
    private static final String USER_AGENT = "NihongoCraft (Minecraft mod; https://github.com/ryuukage-byte/NihongoCraft)";
    private static final long LAST_LINE_MS = 4_000;
    private static final int MAX_QUERY = 120;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Lrclib() {}

    /** Thrown when LRCLIB cannot be reached or answers with an error: try again later. */
    static final class UnavailableException extends IOException {
        UnavailableException(String m) {
            super(m);
        }
    }

    /**
     * Finds timed lyrics for the song, or returns an empty list when LRCLIB has none.
     * Exact match on title + artist (+ length) first, then a free search with a cleaned title.
     */
    static List<LyricsBridge.Line> find(String title, String artist, String album, long durationMs)
            throws IOException, InterruptedException {
        String cleanArtist = cleanArtist(artist);
        if (!cleanArtist.isEmpty()) {
            StringBuilder url = new StringBuilder(API).append("/get?track_name=").append(enc(title))
                    .append("&artist_name=").append(enc(cleanArtist));
            if (!album.isBlank()) url.append("&album_name=").append(enc(album));
            if (durationMs > 0) url.append("&duration=").append(Math.round(durationMs / 1000.0));
            JsonElement exact = get(url.toString());
            if (exact != null && exact.isJsonObject()) {
                List<LyricsBridge.Line> lines = parseLrc(str(exact.getAsJsonObject(), "syncedLyrics"));
                if (!lines.isEmpty()) return lines;
            }
        }
        // Browser tabs give the video title ("Artist「Song」MV") and the channel as artist.
        String query = cleanTitle(title, cleanArtist);
        JsonObject best = bestOf(search(query), query, durationMs);
        if (best == null && !cleanArtist.isEmpty()) {
            String plain = cleanTitle(title, "");
            if (!plain.equals(query)) best = bestOf(search(plain), plain, durationMs);
        }
        return best == null ? List.of() : parseLrc(str(best, "syncedLyrics"));
    }

    private static JsonArray search(String query) throws IOException, InterruptedException {
        if (query.isBlank()) return new JsonArray();
        JsonElement e = get(API + "/search?q=" + enc(query));
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    private static JsonElement get(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 404) return null;
        if (res.statusCode() != 200) throw new UnavailableException("HTTP " + res.statusCode());
        return JsonParser.parseString(res.body());
    }

    // ---- choosing among search results ------------------------------------------------------------

    private static final Pattern KANA = Pattern.compile("[\\u3041-\\u309F\\u30A1-\\u30FA]");
    private static final Pattern NOT_ORIGINAL = Pattern.compile(
            "\\b(inst|instrumental|off\\s*vocal|karaoke|remix|cover|ver\\.?)\\b|カラオケ|オフボーカル",
            Pattern.CASE_INSENSITIVE);

    /** The best usable result, or null. Same rules as the SevnQuest website, plus song length. */
    static JsonObject bestOf(JsonArray results, String query, long durationMs) {
        List<JsonObject> usable = new ArrayList<>();
        for (JsonElement e : results) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            boolean instrumental = o.has("instrumental") && !o.get("instrumental").isJsonNull() && o.get("instrumental").getAsBoolean();
            if (!instrumental && !str(o, "syncedLyrics").isBlank()) usable.add(o);
        }
        return usable.stream().max(Comparator.comparingDouble(o -> score(o, query, durationMs))).orElse(null);
    }

    static double score(JsonObject t, String query, long durationMs) {
        String lyrics = str(t, "syncedLyrics");
        if (lyrics.isBlank()) return 0;
        double s = KANA.matcher(lyrics).find() ? 4 : 1;
        String name = str(t, "trackName").toLowerCase(Locale.ROOT);
        if (!name.isEmpty() && query.toLowerCase(Locale.ROOT).contains(name)) s += 2;
        if (NOT_ORIGINAL.matcher(name).find()) s -= 3;
        if (durationMs > 0 && t.has("duration") && !t.get("duration").isJsonNull()) {
            double diff = Math.abs(t.get("duration").getAsDouble() - durationMs / 1000.0);
            // A music video is often longer than the song (intro, outro): only a close length counts.
            if (diff <= 3) s += 2;
            else if (diff <= 15) s += 1;
        }
        return s;
    }

    // ---- LRC ------------------------------------------------------------------------------------

    private static final Pattern TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern WORD_TAG = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");

    /**
     * LRC text to timed lines. A line may carry several time tags (a repeated chorus). Empty lines
     * are kept: they end the line before them (an instrumental gap shows nothing).
     */
    static List<LyricsBridge.Line> parseLrc(String lrc) {
        record Stamp(long ms, String text) {}
        List<Stamp> stamps = new ArrayList<>();
        if (lrc == null) return List.of();
        for (String raw : lrc.split("\\r?\\n")) {
            Matcher m = TAG.matcher(raw);
            List<Long> times = new ArrayList<>();
            int last = 0;
            while (m.find() && m.start() == last) {
                String frac = m.group(3) == null ? "0" : (m.group(3) + "00").substring(0, 3);
                times.add(Long.parseLong(m.group(1)) * 60_000 + Long.parseLong(m.group(2)) * 1000 + Long.parseLong(frac));
                last = m.end();
            }
            if (times.isEmpty()) continue; // [ar:...], [ti:...]
            String text = WORD_TAG.matcher(raw.substring(last)).replaceAll("").trim();
            for (long ms : times) stamps.add(new Stamp(ms, text));
        }
        stamps.sort(Comparator.comparingLong(Stamp::ms));
        List<LyricsBridge.Line> out = new ArrayList<>(stamps.size());
        for (Stamp s : stamps) out.add(new LyricsBridge.Line(s.ms(), s.text()));
        boolean any = out.stream().anyMatch(l -> !l.text().isEmpty());
        if (!any) return List.of();
        // a closing blank line so the last lyric does not stay on screen forever
        long end = out.get(out.size() - 1).timeMs() + LAST_LINE_MS;
        if (!out.get(out.size() - 1).text().isEmpty()) out.add(new LyricsBridge.Line(end, ""));
        return List.copyOf(out);
    }

    // ---- titles ---------------------------------------------------------------------------------

    private static final Pattern[] NOISE = {
            Pattern.compile("official\\s*(music\\s*)?(video|audio|mv|lyric(s)?\\s*video)?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(music\\s*video|lyric(s)?\\s*video|lyrics|full\\s*ver(sion)?\\.?|short\\s*ver(sion)?\\.?|mv|pv|hd|4k|live)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bfeat\\.?\\s.*$", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bft\\.\\s.*$", Pattern.CASE_INSENSITIVE),
    };

    /** Channel names that are not an artist name: "Artist - Topic", "ArtistVEVO", "公式". */
    static String cleanArtist(String artist) {
        return artist.replaceAll("(?i)\\s*-\\s*Topic$", "").replaceAll("(?i)vevo$", "")
                .replaceAll("(?i)official|channel|公式", " ").replaceAll("\\s+", " ").trim();
    }

    /** A video title made into search text; the artist is added when the title does not name it. */
    static String cleanTitle(String title, String artist) {
        String t = title.replaceAll("【[^】]*】|\\[[^]]*]|\\([^)]*\\)|（[^）]*）", " ")
                .replaceAll("[「『]([^」』]+)[」』]", " $1 ");
        for (Pattern p : NOISE) t = p.matcher(t).replaceAll(" ");
        t = t.replaceAll("[／/|｜\\-–—~〜:：]+", " ").replaceAll("\\s+", " ").trim();
        if (!artist.isBlank() && !t.toLowerCase(Locale.ROOT).contains(artist.toLowerCase(Locale.ROOT))) {
            t = t + " " + artist;
        }
        return t.length() > MAX_QUERY ? t.substring(0, MAX_QUERY).trim() : t;
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
