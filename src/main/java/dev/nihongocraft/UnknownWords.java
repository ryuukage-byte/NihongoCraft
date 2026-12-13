package dev.nihongocraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.language.IModFileInfo;

/**
 * Layer 4: a notebook of things the dictionary does not know yet.
 *
 * Every block, item or mob that a player meets and that has no dictionary entry is written to
 * config/nihongocraft/unknown_words.json, together with its English name and, when the mod that
 * adds it ships a Japanese translation (assets/<mod>/lang/ja_jp.json), that Japanese name too.
 * Copy an entry into config/nihongocraft/dictionary.json (adding furigana), run /nihon reload,
 * and it disappears from this list.
 */
public final class UnknownWords {
    /** One unknown thing. {@code ja} is the mod's own Japanese name, without furigana ("" if none). */
    public record Unknown(String kind, String en, String ja, String shownAs, int seen) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int SAVE_EVERY_TICKS = 20 * 30;

    private static final Map<String, Unknown> WORDS = new TreeMap<>();
    private static final Map<String, Map<String, String>> JA_LANG = new HashMap<>();
    private static boolean dirty;

    private UnknownWords() {}

    public static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("nihongocraft").resolve("unknown_words.json");
    }

    public static int size() {
        return WORDS.size();
    }

    /** Reads the notebook and drops what the dictionary knows now (after /nihon reload). */
    static void load() {
        WORDS.clear();
        Path file = file();
        if (Files.exists(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(in).getAsJsonObject();
                Map<String, Unknown> read = GSON.fromJson(root.get("words"),
                        new TypeToken<Map<String, Unknown>>() {}.getType());
                if (read != null) WORDS.putAll(read);
            } catch (Exception e) {
                NihongoCraft.LOGGER.warn("Could not read {}, starting a new list", file, e);
            }
        }
        int before = WORDS.size();
        WORDS.entrySet().removeIf(e -> isKnownNow(e.getKey(), e.getValue()));
        dirty = WORDS.size() != before;
        save();
    }

    private static boolean isKnownNow(String id, Unknown u) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return true;
        Target t = new Target(u.kind().equals("entity"), rl.getNamespace(), rl.getPath(), null);
        return Dictionary.exact(t, Options.NameStyle.COMMON).isPresent();
    }

    /** Called when {@code target} had no dictionary entry. Cheap after the first time. */
    static void record(Target target) {
        if (target.path().startsWith("_")) return; // our own keys ("_time_day"), not real things
        String id = target.id();
        Unknown old = WORDS.get(id);
        if (old != null) {
            if (old.seen() < Integer.MAX_VALUE) WORDS.put(id, new Unknown(old.kind(), old.en(), old.ja(), old.shownAs(), old.seen() + 1));
            dirty = true;
            return;
        }
        String key = descriptionId(target);
        String en = key == null ? "" : Language.getInstance().getOrDefault(key, "");
        String ja = key == null ? "" : japaneseName(target.namespace(), key);
        String kind = target.entity() ? "entity" : "object";
        WORDS.put(id, new Unknown(kind, en, ja, target.fallback() == null ? "" : target.fallback(), 1));
        dirty = true;
    }

    /** Saves now and then, not on every sighting. */
    public static void tick(int serverTick) {
        if (dirty && serverTick % SAVE_EVERY_TICKS == 0) save();
    }

    public static void save() {
        if (!dirty) return;
        dirty = false;
        JsonObject root = new JsonObject();
        root.addProperty("_help", "Benda yang belum ada di kamus. 'ja' = nama Jepang dari mod itu sendiri (tanpa furigana). "
                + "Salin ke dictionary.json lalu /nihon reload.");
        root.add("words", GSON.toJsonTree(WORDS));
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            NihongoCraft.LOGGER.warn("Could not write {}", file(), e);
        }
    }

    // ---- names ---------------------------------------------------------------------------------

    /** Translation key of a thing ("block.minecraft.grass_block"), or null if it is not a real thing. */
    static String descriptionId(Target t) {
        if (t.path().startsWith("_")) return null;
        ResourceLocation rl = ResourceLocation.tryBuild(t.namespace(), t.path());
        if (rl == null) return null;
        if (t.entity()) {
            return BuiltInRegistries.ENTITY_TYPE.getOptional(rl).map(e -> e.getDescriptionId()).orElse(null);
        }
        var item = BuiltInRegistries.ITEM.getOptional(rl).filter(i -> i != Items.AIR);
        if (item.isPresent()) return item.get().getDescriptionId();
        return BuiltInRegistries.BLOCK.getOptional(rl).map(b -> b.getDescriptionId()).orElse(null);
    }

    /** The mod's own Japanese name for a translation key, read from its ja_jp.json, or "". */
    private static String japaneseName(String namespace, String key) {
        Map<String, String> lang = JA_LANG.computeIfAbsent(namespace, UnknownWords::readJapanese);
        return lang.getOrDefault(key, "");
    }

    private static Map<String, String> readJapanese(String namespace) {
        // usually the mod id is the namespace; if not, look through every mod
        IModFileInfo owner = ModList.get().getModFileById(namespace);
        Map<String, String> found = owner == null ? null : readJapanese(owner, namespace);
        if (found != null) return found;
        for (IModFileInfo info : ModList.get().getModFiles()) {
            found = readJapanese(info, namespace);
            if (found != null) return found;
        }
        return Map.of();
    }

    private static Map<String, String> readJapanese(IModFileInfo info, String namespace) {
        try {
            Path path = info.getFile().findResource("assets", namespace, "lang", "ja_jp.json");
            if (!Files.exists(path)) return null;
            try (Reader in = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                Map<String, String> map = new HashMap<>();
                JsonParser.parseReader(in).getAsJsonObject().entrySet().forEach(e -> {
                    if (e.getValue().isJsonPrimitive()) map.put(e.getKey(), e.getValue().getAsString());
                });
                return map;
            }
        } catch (Exception e) {
            return null;
        }
    }
}
