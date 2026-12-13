package dev.nihongocraft;

import dev.nihongocraft.Options.Reading;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * The FALLBACK renderer: turns a sentence into a plain chat Component for players whose client
 * cannot draw real furigana (vanilla Java clients, Bedrock via Geyser).
 *
 * Clients with the mod never use this: they receive the {@link Run}s and draw true ruby themselves.
 */
public final class Furigana {
    private Furigana() {}

    /** The Japanese line. The key word (object) is colored so it stands out. */
    public static MutableComponent render(List<Run> runs, Reading reading) {
        MutableComponent out = Component.empty();
        for (Run run : runs) {
            MutableComponent piece;
            if (run.ruby().isEmpty()) {
                piece = Component.literal(run.text());
            } else {
                piece = switch (reading) {
                    case NONE -> Component.literal(run.text());
                    case HIRAGANA -> Component.literal(run.ruby());
                    case FURIGANA -> formatRuby(run.text(), run.ruby());
                };
            }
            out.append(run.highlight() ? piece.withStyle(ChatFormatting.LIGHT_PURPLE) : piece);
        }
        return out;
    }

    /** The translation line, with the key word colored. */
    public static MutableComponent renderTranslation(List<Run> runs) {
        MutableComponent out = Component.empty();
        for (Run run : runs) {
            out.append(Component.literal(run.text())
                    .withStyle(run.highlight() ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.GRAY));
        }
        return out;
    }

    /**
     * How one annotated piece looks in FURIGANA mode, e.g. kanji="木", kana="き".
     * The returned component is appended inside a white sentence, so it can override the
     * color/style of the reading to make it stand out from the kanji.
     */
    static MutableComponent formatRuby(String kanji, String kana) {
        // 木(き): the reading in dim gray brackets right after the word, the common way to write
        // furigana inline when ruby cannot be drawn. Gray keeps the kanji as the focus.
        return Component.literal(kanji)
                .append(Component.literal("(" + kana + ")").withStyle(ChatFormatting.GRAY));
    }
}
