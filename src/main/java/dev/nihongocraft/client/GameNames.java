package dev.nihongocraft.client;

import dev.nihongocraft.PrefsPayload;
import dev.nihongocraft.Run;
import dev.nihongocraft.SentencePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.ClientLanguage;

/**
 * Layer 2: the game's own names, read from the language files on this computer.
 *
 * The launcher downloads every language, so the client has ja_jp (Japanese) and id_id (Indonesian)
 * for all of vanilla, and ja_jp for every mod that ships one. A dedicated server only has en_us,
 * which is why this happens here and not on the server.
 *
 * Words from here have no furigana (language files do not contain readings), so the hand-made
 * dictionary still wins whenever it knows a word; this only replaces fallback words like 動物.
 */
public final class GameNames {
    private static ClientLanguage ja, id, en;

    private GameNames() {}

    /** Loaded once, on first use (a few hundred ms), then kept until the player leaves the world. */
    private static void ensureLoaded() {
        if (ja != null) return;
        var resources = Minecraft.getInstance().getResourceManager();
        ja = ClientLanguage.loadFrom(resources, List.of("ja_jp"), false);
        id = ClientLanguage.loadFrom(resources, List.of("id_id"), false);
        en = ClientLanguage.loadFrom(resources, List.of("en_us"), false);
    }

    public static void forget() {
        ja = id = en = null;
    }

    /** Japanese name, or null if no ja_jp.json has one (or it is just the English name copied). */
    public static String japanese(String key) {
        ensureLoaded();
        if (!ja.has(key)) return null;
        String name = ja.getOrDefault(key, "");
        return name.isBlank() || name.equals(en.getOrDefault(key, "")) ? null : name;
    }

    public static String indonesian(String key) {
        ensureLoaded();
        return id.has(key) ? id.getOrDefault(key, "") : null;
    }

    public static String english(String key) {
        ensureLoaded();
        return en.has(key) ? en.getOrDefault(key, "") : null;
    }

    /** Replaces each [marker key][fallback][end] group with the game's name for that key. */
    public static SentencePayload resolve(SentencePayload p) {
        PrefsPayload prefs = HudState.serverPrefs;
        boolean english = prefs != null && prefs.lang().equals("en");
        List<Run> japanese = replace(p.japanese(), GameNames::japanese);
        List<Run> translation = replace(p.translation(), key -> {
            String name = english ? null : indonesian(key);
            return name != null ? name : english(key);
        });
        return new SentencePayload(p.slot(), p.mode(), japanese, translation);
    }

    private static List<Run> replace(List<Run> runs, java.util.function.Function<String, String> lookup) {
        if (runs.stream().noneMatch(Run::isMarker)) return runs;
        List<Run> out = new ArrayList<>();
        for (int i = 0; i < runs.size(); i++) {
            Run r = runs.get(i);
            if (!r.text().startsWith(Run.KEY_START)) {
                if (!r.text().equals(Run.KEY_END)) out.add(r);
                continue;
            }
            String name = lookup.apply(r.text().substring(Run.KEY_START.length()));
            if (name == null || name.isBlank()) continue; // keep the fallback runs that follow
            out.add(new Run(name, "", r.highlight()));
            while (i + 1 < runs.size() && !runs.get(i + 1).text().equals(Run.KEY_END)) i++; // skip fallback
        }
        return out;
    }
}
