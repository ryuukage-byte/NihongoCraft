package dev.nihongocraft;

import dev.nihongocraft.Options.Reading;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * One piece of a sentence.
 *
 * @param text      what is written (kanji, kana, a particle, or a word of the translation)
 * @param ruby      the reading shown above {@code text}; empty when there is none
 * @param highlight true for the key word of the sentence (the object), shown in another color
 */
public record Run(String text, String ruby, boolean highlight) {

    /**
     * Name markers. For a thing the dictionary does not know, the server sends
     *   [KEY_START + translation key] [fallback word runs: 動物] [KEY_END]
     * A client with the mod swaps the whole group for the game's own Japanese name of that key
     * (ツキノワグマ, from the mod's ja_jp.json) when it has one; otherwise it keeps the fallback.
     */
    public static final String KEY_START = "\u0001", KEY_END = "\u0002";

    public boolean isMarker() {
        return text.startsWith(KEY_START) || text.equals(KEY_END);
    }

    /** The runs without name markers (keeps the fallback word): for plain-text clients. */
    public static java.util.List<Run> withoutMarkers(java.util.List<Run> runs) {
        return runs.stream().filter(r -> !r.isMarker()).toList();
    }

    public static final StreamCodec<ByteBuf, Run> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, Run::text,
            ByteBufCodecs.STRING_UTF8, Run::ruby,
            ByteBufCodecs.BOOL, Run::highlight,
            Run::new);

    /** Applies the player's reading preference, for clients that draw the sentence themselves. */
    public Run forReading(Reading reading) {
        return switch (reading) {
            case FURIGANA -> this;
            case NONE -> new Run(text, "", highlight);
            case HIRAGANA -> ruby.isEmpty() ? this : new Run(ruby, "", highlight);
        };
    }
}
