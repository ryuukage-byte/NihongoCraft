package dev.nihongocraft;

import dev.nihongocraft.Options.DisplayPosition;
import dev.nihongocraft.Options.Language;
import dev.nihongocraft.Options.NameStyle;
import dev.nihongocraft.Options.Reading;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Per-player settings, saved with the world (data/nihongocraft_prefs.dat).
 * Stored on the server, so Bedrock players (who cannot run mods) get their own settings too.
 */
public class PlayerPrefs extends SavedData {
    private static final String NAME = "nihongocraft_prefs";

    public record Prefs(boolean enabled, Reading reading, boolean meaning,
                        NameStyle names, Language lang, DisplayPosition position) {

        /** Server defaults from the config file. */
        public static Prefs defaults() {
            return new Prefs(Config.DEFAULT_ENABLED.get(), Config.DEFAULT_READING.get(),
                    Config.DEFAULT_MEANING.get(), Config.DEFAULT_NAME_STYLE.get(),
                    Config.DEFAULT_LANGUAGE.get(), Config.DEFAULT_POSITION.get());
        }

        public Prefs withEnabled(boolean v) { return new Prefs(v, reading, meaning, names, lang, position); }
        public Prefs withReading(Reading v) { return new Prefs(enabled, v, meaning, names, lang, position); }
        public Prefs withMeaning(boolean v) { return new Prefs(enabled, reading, v, names, lang, position); }
        public Prefs withNames(NameStyle v) { return new Prefs(enabled, reading, meaning, v, lang, position); }
        public Prefs withLang(Language v) { return new Prefs(enabled, reading, meaning, names, v, position); }
        public Prefs withPosition(DisplayPosition v) { return new Prefs(enabled, reading, meaning, names, lang, v); }
    }

    private final Map<UUID, Prefs> players = new HashMap<>();

    public static PlayerPrefs get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(new SavedData.Factory<>(PlayerPrefs::new, PlayerPrefs::load, null), NAME);
    }

    /** Settings of one player; the server defaults if they never changed anything. */
    public Prefs of(UUID id) {
        return players.getOrDefault(id, Prefs.defaults());
    }

    public void set(UUID id, Prefs prefs) {
        players.put(id, prefs);
        setDirty();
    }

    private static PlayerPrefs load(CompoundTag tag, HolderLookup.Provider registries) {
        PlayerPrefs data = new PlayerPrefs();
        CompoundTag saved = tag.getCompound("players");
        Prefs fallback = Prefs.defaults();
        for (String key : saved.getAllKeys()) {
            try {
                UUID id = UUID.fromString(key);
                CompoundTag t = saved.getCompound(key);
                data.players.put(id, new Prefs(
                        t.getBoolean("enabled"),
                        parse(Reading.class, t.getString("reading"), fallback.reading()),
                        t.getBoolean("meaning"),
                        parse(NameStyle.class, t.getString("names"), fallback.names()),
                        parse(Language.class, t.getString("lang"), fallback.lang()),
                        parse(DisplayPosition.class, t.getString("position"), fallback.position())));
            } catch (IllegalArgumentException ignored) {
                // not a UUID: skip the broken entry instead of failing the whole world
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag saved = new CompoundTag();
        players.forEach((id, p) -> {
            CompoundTag t = new CompoundTag();
            t.putBoolean("enabled", p.enabled());
            t.putString("reading", Options.key(p.reading()));
            t.putBoolean("meaning", p.meaning());
            t.putString("names", Options.key(p.names()));
            t.putString("lang", Options.key(p.lang()));
            t.putString("position", Options.key(p.position()));
            saved.put(id.toString(), t);
        });
        tag.put("players", saved);
        return tag;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String raw, E fallback) {
        try {
            return Enum.valueOf(type, raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
