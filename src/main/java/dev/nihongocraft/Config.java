package dev.nihongocraft;

import dev.nihongocraft.Options.DisplayPosition;
import dev.nihongocraft.Options.Language;
import dev.nihongocraft.Options.NameStyle;
import dev.nihongocraft.Options.Reading;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Server-wide defaults (config/nihongocraft-common.toml).
 * Every player can override the "default*" values for themselves with /nihon.
 */
public final class Config {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    static {
        B.push("defaults");
    }

    public static final ModConfigSpec.BooleanValue DEFAULT_ENABLED = B
            .comment("Show the Japanese text to players who never changed their settings.")
            .define("enabled", true);

    public static final ModConfigSpec.EnumValue<DisplayPosition> DEFAULT_POSITION = B
            .comment("ACTIONBAR (just above the hotbar), TITLE, SUBTITLE or CHAT.")
            .defineEnum("position", DisplayPosition.ACTIONBAR);

    public static final ModConfigSpec.EnumValue<Reading> DEFAULT_READING = B
            .comment("NONE = kanji only, FURIGANA = kanji with reading, HIRAGANA = reading only.")
            .defineEnum("reading", Reading.FURIGANA);

    public static final ModConfigSpec.BooleanValue DEFAULT_MEANING = B
            .comment("Also show the translation after the Japanese sentence.")
            .define("showMeaning", true);

    public static final ModConfigSpec.EnumValue<NameStyle> DEFAULT_NAME_STYLE = B
            .comment("COMMON = general name (wood, stone). FULL = exact name (acacia log, cobblestone).")
            .defineEnum("nameStyle", NameStyle.COMMON);

    public static final ModConfigSpec.EnumValue<Language> DEFAULT_LANGUAGE = B
            .comment("Language of the translation: ID (Indonesian) or EN (English).")
            .defineEnum("language", Language.ID);

    static {
        B.pop();
        B.push("behaviour");
    }

    public static final ModConfigSpec.IntValue COOLDOWN_TICKS = B
            .comment("Minimum ticks between two messages for the same player (20 ticks = 1 second).",
                    "Stops the text from flickering while mining or swinging a sword.")
            .defineInRange("cooldownTicks", 10, 0, 200);

    public static final ModConfigSpec.IntValue TITLE_STAY_TICKS = B
            .comment("How long TITLE / SUBTITLE text stays on screen, in ticks.")
            .defineInRange("titleStayTicks", 30, 5, 200);

    public static final ModConfigSpec.BooleanValue LOG_MISSING_WORDS = B
            .comment("Log every block/mob that has no entry in the dictionary (once each).",
                    "Useful while you are growing the dictionary.")
            .define("logMissingWords", false);

    static {
        B.pop();
    }

    public static final ModConfigSpec SPEC = B.build();

    private Config() {}
}
