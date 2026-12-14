package dev.nihongocraft.client;

import dev.nihongocraft.SentencePayload;
import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * How the HUD looks on THIS computer (config/nihongocraft-client.toml).
 * Normally changed from the in-game settings screen (key Y, or Mods > Nihongo Craft > Config).
 */
public final class ClientConfig {
    /** How the key word (the thing you place, mine, hit) is made to stand out. */
    public enum HighlightStyle { CHIP, COLOR, UNDERLINE }

    /** Box behind each sentence. */
    public enum Panel { NONE, SOFT, DARK }

    /** Where a box is attached on the screen. Offsets always point "inwards" from that spot. */
    public enum Anchor { ABOVE_CROSSHAIR, BOTTOM_LEFT, TOP_LEFT, TOP_RIGHT, TOP_CENTER, BOTTOM_CENTER }

    /** Where to draw a box: anchor point, horizontal alignment, and whether the point is the box's bottom. */
    public record Placement(float x, float y, HudRenderer.Align align, boolean fromBottom) {}

    /** One of the four boxes on screen. */
    public static final class Box {
        public final String name;
        public final int slot;
        public final Anchor anchor;
        public final ModConfigSpec.BooleanValue enabled;
        public final ModConfigSpec.DoubleValue size;
        public final ModConfigSpec.IntValue offsetX;
        public final ModConfigSpec.IntValue offsetY;

        private Box(String name, int slot, Anchor anchor, double size, int x, int y, String what) {
            this.name = name;
            this.slot = slot;
            this.anchor = anchor;
            B.comment(what).push(name);
            this.enabled = B.comment("Show this box.").define("enabled", true);
            this.size = B.comment("Size of this box relative to 'scale'.").defineInRange("size", size, 0.4, 2.0);
            this.offsetX = B.comment("Distance from its screen edge / the crosshair, in GUI pixels.").defineInRange("offsetX", x, -3000, 3000);
            this.offsetY = B.defineInRange("offsetY", y, -3000, 3000);
            B.pop();
        }

        public Placement place(int screenW, int screenH) {
            int ox = offsetX.get(), oy = offsetY.get();
            return switch (anchor) {
                case ABOVE_CROSSHAIR -> new Placement(screenW / 2f + ox, screenH / 2f - 8 - oy, HudRenderer.Align.CENTER, true);
                case BOTTOM_LEFT -> new Placement(ox, screenH - oy, HudRenderer.Align.LEFT, true);
                case TOP_LEFT -> new Placement(ox, oy, HudRenderer.Align.LEFT, false);
                case TOP_RIGHT -> new Placement(screenW - ox, oy, HudRenderer.Align.RIGHT, false);
                case TOP_CENTER -> new Placement(screenW / 2f + ox, oy, HudRenderer.Align.CENTER, false);
                case BOTTOM_CENTER -> new Placement(screenW / 2f + ox, screenH - oy, HudRenderer.Align.CENTER, true);
            };
        }

        /** New offsets after the box was dragged by (dx, dy) screen pixels from (startX, startY). */
        public void drag(int startX, int startY, double dx, double dy) {
            int mx = (int) Math.round(dx), my = (int) Math.round(dy);
            switch (anchor) {
                case ABOVE_CROSSHAIR -> { offsetX.set(startX + mx); offsetY.set(startY - my); }
                case BOTTOM_LEFT -> { offsetX.set(startX + mx); offsetY.set(startY - my); }
                case TOP_LEFT -> { offsetX.set(startX + mx); offsetY.set(startY + my); }
                case TOP_RIGHT -> { offsetX.set(startX - mx); offsetY.set(startY + my); }
                case TOP_CENTER -> { offsetX.set(startX + mx); offsetY.set(startY + my); }
                case BOTTOM_CENTER -> { offsetX.set(startX + mx); offsetY.set(startY - my); }
            }
        }

        public void resetPosition() {
            offsetX.set(offsetX.getDefault());
            offsetY.set(offsetY.getDefault());
            size.set(size.getDefault());
        }
    }

    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    // ---- general -----------------------------------------------------------------------------------

    public static final ModConfigSpec.BooleanValue ENABLED = B
            .comment("Draw the Japanese sentences in the HUD.")
            .define("enabled", true);

    public static final ModConfigSpec.DoubleValue SCALE = B
            .comment("Size of the Japanese text. 1.0 = same size as normal chat text.")
            .defineInRange("scale", 1.5, 0.5, 6.0);

    public static final ModConfigSpec.DoubleValue RUBY_RATIO = B
            .comment("Size of the furigana relative to the Japanese text.")
            .defineInRange("rubyRatio", 0.55, 0.3, 1.0);

    public static final ModConfigSpec.DoubleValue TRANSLATION_RATIO = B
            .comment("Size of the translation relative to the Japanese text, so they shrink and grow together.")
            .defineInRange("translationRatio", 0.65, 0.3, 1.5);

    public static final ModConfigSpec.IntValue DURATION_TICKS = B
            .comment("How long a short message stays on screen, in ticks (20 = 1 second).",
                    "Lasting things (mining, running, burning, rain) stay as long as they last.")
            .defineInRange("durationTicks", 40, 10, 200);

    public static final ModConfigSpec.BooleanValue SHOW_TRANSLATION = B
            .comment("Show the translation under the Japanese text.")
            .define("showTranslation", true);

    public static final ModConfigSpec.BooleanValue SHADOW = B
            .comment("Shadow behind the letters.")
            .define("shadow", true);

    public static final ModConfigSpec.BooleanValue BOLD = B
            .comment("Thick (bold) letters, easier to read over a busy world.")
            .define("bold", true);

    public static final ModConfigSpec.EnumValue<Panel> PANEL = B
            .comment("Box behind each sentence: NONE, SOFT (light) or DARK.")
            .defineEnum("panel", Panel.SOFT);

    public static final ModConfigSpec.EnumValue<HighlightStyle> HIGHLIGHT_STYLE = B
            .comment("Key word: CHIP (colored box behind it), COLOR (colored letters) or UNDERLINE.")
            .defineEnum("highlightStyle", HighlightStyle.CHIP);

    public static final ModConfigSpec.ConfigValue<String> HIGHLIGHT_COLOR = color("highlightColor", "#7C4DFF",
            "Color of the key word (hex, #RRGGBB).");
    public static final ModConfigSpec.ConfigValue<String> MAIN_COLOR = color("mainColor", "#FFFFFF",
            "Color of the Japanese text.");
    public static final ModConfigSpec.ConfigValue<String> RUBY_COLOR = color("rubyColor", "#E8E8E8",
            "Color of the furigana.");
    public static final ModConfigSpec.ConfigValue<String> TRANSLATION_COLOR = color("translationColor", "#D0D0D0",
            "Color of the translation.");

    // ---- the four boxes ---------------------------------------------------------------------------

    public static final Box HANDS = new Box("hands", SentencePayload.ACTION, Anchor.ABOVE_CROSSHAIR, 1.0, 0, 6,
            "What your hands do (mining, hitting, placing). Just above the crosshair.");
    public static final Box BODY = new Box("body", SentencePayload.MOVE, Anchor.BOTTOM_LEFT, 0.85, 6, 6,
            "What your body does (running, swimming, jumping). Bottom left.");
    public static final Box SITUATION = new Box("situation", SentencePayload.SITUATION, Anchor.TOP_LEFT, 0.85, 6, 6,
            "What happens to you (burning, being attacked, hungry). Top left.");
    public static final Box ENVIRONMENT = new Box("environment", SentencePayload.ENVIRONMENT, Anchor.TOP_RIGHT, 0.8, 6, 6,
            "Time, weather and place (night, rain, cave). Top right.");

    public static final Box LOOK = new Box("look", SentencePayload.LOOK, Anchor.TOP_CENTER, 0.8, 0, 40,
            "Name of what the crosshair is on (タンポポ / dandelion). Top centre, below Jade's tooltip.");

    public static final Box HELD = new Box("held", SentencePayload.HELD, Anchor.BOTTOM_CENTER, 0.8, 0, 52,
            "Name of the item you just selected, above the hotbar. Replaces the vanilla item name.");

    public static final Box HISTORY = new Box("history", SentencePayload.ACTION, Anchor.TOP_RIGHT, 0.65, 6, 44,
            "Recent hand actions, like a stream chat: finished sentences move here, smaller, and fade away.");

    public static final List<Box> BOXES = List.of(HANDS, BODY, SITUATION, ENVIRONMENT, LOOK, HELD, HISTORY);

    public static final ModConfigSpec.IntValue HISTORY_SECONDS = B
            .comment("How long a line stays in the history box, in seconds.")
            .defineInRange("historySeconds", 10, 2, 60);

    public static final ModConfigSpec.BooleanValue MOVEMENT_SIDE = B
            .comment("Body box: when a movement quickly follows another (running, then crouching),",
                    "keep the previous one a moment in a small box beside it, so both can be read.")
            .define("movementSideBox", true);

    // ---- lyrics (the song playing on Windows, or the one LyricsPlus is showing) ---------------------

    /** Where the lyrics come from. */
    public enum LyricsSource {
        /** LyricsPlus when it is installed, else the built-in reader. */
        AUTO,
        /** Built-in: the song Windows is playing (Spotify, browser, ...) + lyrics from LRCLIB. */
        BUILTIN,
        /** Only the song LyricsPlus is showing. */
        LYRICSPLUS
    }

    /** Language of the lyric translation. */
    public enum LyricsTranslation {
        ID("id"), EN("en"), OFF("");
        public final String code;
        LyricsTranslation(String code) { this.code = code; }
    }

    static {
        B.comment("Japanese song lyrics, drawn with furigana and a translation.",
                "Works on its own on Windows: it reads the song playing in Spotify, a browser tab (YouTube)",
                "or any other player from the Windows media controls, and gets timed lyrics from LRCLIB",
                "(lrclib.net, free, no account), saved in config/nihongocraft/lyrics/. LyricsPlus is not needed.",
                "Translations come from Google Translate (no key needed) and are saved in",
                "config/nihongocraft/lyrics_cache.json.").push("lyrics");
    }

    public static final ModConfigSpec.BooleanValue LYRICS_ENABLED = B
            .comment("Show Japanese lyrics with furigana.")
            .define("enabled", true);

    public static final ModConfigSpec.EnumValue<LyricsSource> LYRICS_SOURCE = B
            .comment("AUTO = LyricsPlus when installed, else built-in. BUILTIN = always the built-in reader",
                    "(Windows only). LYRICSPLUS = only with the LyricsPlus mod.")
            .defineEnum("source", LyricsSource.AUTO);

    public static final ModConfigSpec.IntValue LYRICS_DELAY_MS = B
            .comment("Built-in reader: shift the lyrics in ms. Positive = lyrics later (they come too early),",
                    "negative = earlier. Music videos with an intro often need a few seconds.")
            .defineInRange("delayMs", 0, -60_000, 60_000);

    public static final ModConfigSpec.EnumValue<LyricsTranslation> LYRICS_TRANSLATION = B
            .comment("Translation under each line: ID (Indonesian), EN (English) or OFF (no network use).")
            .defineEnum("translation", LyricsTranslation.ID);

    public static final ModConfigSpec.EnumValue<dev.nihongocraft.Options.Reading> LYRICS_READING = B
            .comment("FURIGANA = kanji with reading above, HIRAGANA = reading only, NONE = kanji only.")
            .defineEnum("reading", dev.nihongocraft.Options.Reading.FURIGANA);

    public static final ModConfigSpec.BooleanValue LYRICS_HIDE_LYRICSPLUS = B
            .comment("While a Japanese song plays, hide LyricsPlus's own lyric line on the HUD, so the line",
                    "is not shown twice. Its now-playing card and 3D lyrics stay. Other songs are not touched.")
            .define("hideLyricsPlusLine", true);

    public static final ModConfigSpec.BooleanValue LYRICS_NEXT_LINE = B
            .comment("Show the next line, small and dim, under the current one.")
            .define("showNextLine", true);

    public static final ModConfigSpec.DoubleValue LYRICS_SIZE = B
            .comment("Size of the lyrics relative to 'scale'.")
            .defineInRange("size", 0.85, 0.4, 2.0);

    public static final ModConfigSpec.IntValue LYRICS_OFFSET_X = B
            .comment("Position: distance from the bottom centre of the screen, in GUI pixels.")
            .defineInRange("offsetX", 0, -3000, 3000);

    public static final ModConfigSpec.IntValue LYRICS_OFFSET_Y = B
            .defineInRange("offsetY", 72, -3000, 3000);

    static {
        B.pop();
    }

    public static final ModConfigSpec SPEC = B.build();

    private ClientConfig() {}

    private static ModConfigSpec.ConfigValue<String> color(String name, String fallback, String comment) {
        return B.comment(comment).define(name, fallback, o -> o instanceof String s && s.matches("#[0-9a-fA-F]{6}"));
    }

    /** "#RRGGBB" to 0xRRGGBB. Anything unreadable becomes white. */
    public static int rgb(String hex) {
        try {
            return Integer.parseInt(hex.substring(1), 16);
        } catch (RuntimeException e) {
            return 0xFFFFFF;
        }
    }
}
