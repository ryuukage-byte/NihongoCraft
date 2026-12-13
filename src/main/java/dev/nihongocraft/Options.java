package dev.nihongocraft;

import java.util.Locale;

/** Small enums shared by the config, the per-player preferences and the /nihon command. */
public final class Options {
    private Options() {}

    /** How kanji are shown. */
    public enum Reading {
        /** Kanji only: 木を置く */
        NONE,
        /** Kanji with furigana: 木(き)を置(お)く (exact look is decided in {@link Furigana}) */
        FURIGANA,
        /** Hiragana only: きをおく */
        HIRAGANA
    }

    /** COMMON = "kayu", FULL = "kayu acacia" / "batu berkerak". */
    public enum NameStyle { COMMON, FULL }

    /** Language of the translation shown next to the Japanese. */
    public enum Language { ID, EN }

    /** Where the text appears. ACTIONBAR is the line just above the hotbar. */
    public enum DisplayPosition { ACTIONBAR, TITLE, SUBTITLE, CHAT }

    /** Lower-case name used in commands and in the saved data. */
    public static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
