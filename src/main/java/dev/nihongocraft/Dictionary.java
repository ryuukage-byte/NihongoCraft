package dev.nihongocraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nihongocraft.Options.Language;
import dev.nihongocraft.Options.NameStyle;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.neoforged.fml.loading.FMLPaths;

/**
 * The words and sentences, from two places:
 *
 *   1. config/nihongocraft/dictionary.json  - the server owner's own words (checked FIRST, so it
 *      can add words for modded things or replace a built-in one, without rebuilding the mod)
 *   2. /nihongocraft/dictionary.json in the mod jar - the built-in dictionary
 *
 * When neither knows a thing, {@link Target#fallback()} gives a general word guessed from tags
 * ("木", "鉱石", "食べ物"), and the thing is written down by {@link UnknownWords} for later.
 *
 * Japanese text uses a tiny markup: {漢字|かんじ} marks a piece that has a reading.
 * Everything outside the braces (kana, katakana, particles) is plain text.
 */
public final class Dictionary {
    private static final String RESOURCE = "/nihongocraft/dictionary.json";

    /** A noun (block, mob, tool). {@code ja} uses the {kanji|kana} markup. */
    public record Word(String ja, String id, String en) {
        public String meaning(Language lang) {
            return pick(lang, id, en);
        }
    }

    /**
     * A sentence pattern with %obj% / %tool% placeholders, e.g. "%obj%を{置|お}く".
     *
     * @param priority 0 = background action that never hides a normal one; 1 = normal; 2 = important
     * @param stem     masu-stem for state verbs ("{走|はし}り"), used to build "走りながら…"; empty if none
     * @param whileId  "sambil berlari" (Indonesian), used as "Melompat sambil berlari"
     * @param whileEn  "while running"
     * @param canWhile true if this short action may be combined with a state: "走りながらジャンプする"
     */
    public record Verb(String ja, String id, String en, int priority,
                       String stem, String whileId, String whileEn, boolean canWhile) {
        public String meaning(Language lang) {
            return pick(lang, id, en);
        }

        public String whileText(Language lang) {
            return pick(lang, whileId, whileEn);
        }
    }

    /** One dictionary row. An entry may have a common name, a full name, or both. */
    private record Entry(List<String> match, Word common, Word full) {
        boolean matches(String namespace, String path) {
            for (String pattern : match) {
                int colon = pattern.indexOf(':');
                if (colon < 0) {
                    if (glob(pattern, path)) return true;
                } else if (pattern.substring(0, colon).equals(namespace) && glob(pattern.substring(colon + 1), path)) {
                    return true; // "farmersdelight:tomato" or "farmersdelight:*_pie"
                }
            }
            return false;
        }
    }

    private static List<Entry> objects = List.of();
    private static List<Entry> entities = List.of();
    private static Map<String, Word> tools = Map.of();
    private static Map<String, Verb> verbs = Map.of();
    private static int userWords;
    private static final Set<String> MISSING_LOGGED = ConcurrentHashMap.newKeySet();

    private Dictionary() {}

    public static Path userFile() {
        return FMLPaths.CONFIGDIR.get().resolve("nihongocraft").resolve("dictionary.json");
    }

    public static void load() {
        JsonObject builtIn;
        try (var in = Dictionary.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                NihongoCraft.LOGGER.error("Dictionary {} not found in the mod jar", RESOURCE);
                return;
            }
            builtIn = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            NihongoCraft.LOGGER.error("Could not read the dictionary", e);
            return;
        }
        JsonObject user = readUserFile();

        List<Entry> obj = new ArrayList<>(readEntries(user.getAsJsonArray("objects")));
        List<Entry> ent = new ArrayList<>(readEntries(user.getAsJsonArray("entities")));
        userWords = obj.size() + ent.size();
        obj.addAll(readEntries(builtIn.getAsJsonArray("objects")));
        ent.addAll(readEntries(builtIn.getAsJsonArray("entities")));
        Map<String, Word> tl = readWords(builtIn.getAsJsonObject("tools"));
        tl.putAll(readWords(user.getAsJsonObject("tools")));
        Map<String, Verb> vb = readVerbs(builtIn.getAsJsonObject("verbs"));
        vb.putAll(readVerbs(user.getAsJsonObject("verbs")));

        objects = obj;
        entities = ent;
        tools = tl;
        verbs = vb;
        MISSING_LOGGED.clear();
        NihongoCraft.LOGGER.info("Dictionary loaded: {} objects, {} entities, {} tools, {} verbs ({} words from {})",
                objects.size(), entities.size(), tools.size(), verbs.size(), userWords, userFile());
        UnknownWords.load();
    }

    /** Number of entries that came from config/nihongocraft/dictionary.json. */
    public static int userWords() {
        return userWords;
    }

    /** The word for a block / item / entity, or its fallback ("ブロック", "敵", ...) if it is unknown. */
    public static Optional<Word> find(Target target, NameStyle style) {
        Optional<Word> word = exact(target, style);
        if (word.isPresent()) return word;
        UnknownWords.record(target);
        if (Config.LOG_MISSING_WORDS.get() && MISSING_LOGGED.add(target.key())) {
            NihongoCraft.LOGGER.info("No dictionary entry for {} '{}' (using '{}')",
                    target.entity() ? "entity" : "block/item", target.id(), target.fallback());
        }
        if (target.fallback() == null) return Optional.empty();
        List<Entry> list = target.entity() ? entities : objects;
        return find(list, "minecraft", target.fallback(), style);
    }

    /** Only the thing itself, no fallback. */
    public static Optional<Word> exact(Target target, NameStyle style) {
        return find(target.entity() ? entities : objects, target.namespace(), target.path(), style);
    }

    public static Optional<Word> tool(String kind) {
        return Optional.ofNullable(tools.get(kind));
    }

    public static Optional<Verb> verb(String key) {
        return Optional.ofNullable(verbs.get(key));
    }

    /** FULL style prefers an entry with a full name, then falls back to the common name. */
    private static Optional<Word> find(List<Entry> entries, String namespace, String path, NameStyle style) {
        if (style == NameStyle.FULL) {
            for (Entry e : entries) {
                if (e.full() != null && e.matches(namespace, path)) return Optional.of(e.full());
            }
        }
        for (Entry e : entries) {
            if (e.common() != null && e.matches(namespace, path)) return Optional.of(e.common());
        }
        return Optional.empty();
    }

    /** "*_log" = ends with, "stone_*" = starts with, anything else = exact match. */
    private static boolean glob(String pattern, String path) {
        if (pattern.startsWith("*")) return path.endsWith(pattern.substring(1));
        if (pattern.endsWith("*")) return path.startsWith(pattern.substring(0, pattern.length() - 1));
        return pattern.equals(path);
    }

    private static String pick(Language lang, String id, String en) {
        String text = lang == Language.EN ? en : id;
        return text == null || text.isBlank() ? (en == null ? "" : en) : text;
    }

    // ---- the server owner's file ----------------------------------------------------------------

    private static final String TEMPLATE = """
            {
              "_help": [
                "Kamus tambahan Nihongo Craft. Isinya dibaca SEBELUM kamus bawaan, jadi bisa menambah",
                "kata untuk benda dari mod lain, atau mengganti kata bawaan. Setelah mengubah: /nihon reload",
                "Daftar benda yang belum dikenal ada di unknown_words.json (di folder yang sama).",
                "match: 'tomato' = id persis, '*_pie' = berakhiran, 'farmersdelight:tomato' = khusus mod itu.",
                "ja: {漢字|かんじ} = kanji dengan cara bacanya. id = Indonesia, en = Inggris."
              ],
              "objects": [
                { "match": ["contohmod:contoh_blok"], "common": { "ja": "{例|れい}", "id": "contoh", "en": "example" } }
              ],
              "entities": [],
              "tools": {},
              "verbs": {}
            }
            """;

    private static JsonObject readUserFile() {
        Path file = userFile();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, TEMPLATE, StandardCharsets.UTF_8);
            }
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonObject o = JsonParser.parseReader(in).getAsJsonObject();
                for (String key : List.of("objects", "entities")) if (!o.has(key)) o.add(key, new JsonArray());
                for (String key : List.of("tools", "verbs")) if (!o.has(key)) o.add(key, new JsonObject());
                return o;
            }
        } catch (Exception e) {
            NihongoCraft.LOGGER.error("Could not read {} - only the built-in dictionary is used", file, e);
            JsonObject empty = new JsonObject();
            empty.add("objects", new JsonArray());
            empty.add("entities", new JsonArray());
            empty.add("tools", new JsonObject());
            empty.add("verbs", new JsonObject());
            return empty;
        }
    }

    // ---- reading ------------------------------------------------------------------------------------

    private static List<Entry> readEntries(JsonArray array) {
        List<Entry> list = new ArrayList<>();
        for (JsonElement el : array) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("match")) continue;
            List<String> match = new ArrayList<>();
            o.getAsJsonArray("match").forEach(m -> match.add(m.getAsString()));
            list.add(new Entry(match,
                    o.has("common") ? readWord(o.getAsJsonObject("common")) : null,
                    o.has("full") ? readWord(o.getAsJsonObject("full")) : null));
        }
        return list;
    }

    private static Map<String, Word> readWords(JsonObject object) {
        Map<String, Word> map = new HashMap<>();
        object.entrySet().forEach(e -> {
            if (e.getValue().isJsonObject()) map.put(e.getKey(), readWord(e.getValue().getAsJsonObject()));
        });
        return map;
    }

    private static Map<String, Verb> readVerbs(JsonObject object) {
        Map<String, Verb> map = new HashMap<>();
        object.entrySet().forEach(e -> {
            if (!e.getValue().isJsonObject()) return; // skips "_comment_*" keys
            JsonObject v = e.getValue().getAsJsonObject();
            int priority = v.has("priority") ? v.get("priority").getAsInt() : 1;
            boolean canWhile = v.has("can_while") && v.get("can_while").getAsBoolean();
            map.put(e.getKey(), new Verb(str(v, "ja"), str(v, "id"), str(v, "en"), priority,
                    str(v, "stem"), str(v, "while_id"), str(v, "while_en"), canWhile));
        });
        return map;
    }

    private static Word readWord(JsonObject o) {
        return new Word(str(o, "ja"), str(o, "id"), str(o, "en"));
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) ? o.get(key).getAsString() : "";
    }
}
