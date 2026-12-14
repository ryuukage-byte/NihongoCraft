package dev.nihongocraft.client.lyrics;

import com.atilika.kuromoji.ipadic.Token;
import com.atilika.kuromoji.ipadic.Tokenizer;
import dev.nihongocraft.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Turns a free Japanese sentence into {@link Run}s with furigana, using the kuromoji analyzer.
 *
 * The analyzer's dictionary is about 50 MB in memory, so it is built only the first time a
 * Japanese song plays, never at game start. Only call from the lyrics worker thread.
 */
final class JapaneseReader {
    private static Tokenizer tokenizer;

    /** Whole words whose dictionary reading is rarely the one sung (明後日: みょうごにち → あさって). */
    private static final Map<String, String> FIXED_READINGS = Map.of("明後日", "アサッテ");

    private JapaneseReader() {}

    static List<Run> read(String line) {
        if (tokenizer == null) tokenizer = new Tokenizer();
        List<Run> out = new ArrayList<>();
        List<Token> tokens = tokenizer.tokenize(line);
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String surface = t.getSurface();
            String reading = FIXED_READINGS.getOrDefault(surface, t.getReading());
            // The analyzer splits 一人/二人 into 一(いち) + 人(にん); in lyrics they are ひとり/ふたり.
            if (i + 1 < tokens.size() && tokens.get(i + 1).getSurface().equals("人")) {
                String people = surface.equals("一") ? "ひとり" : surface.equals("二") ? "ふたり" : null;
                if (people != null) {
                    out.add(new Run(surface + "人", people, false));
                    i++;
                    continue;
                }
            }
            if (!hasKanji(surface) || reading == null || reading.equals("*")) {
                add(out, surface, "");
                continue;
            }
            split(out, surface, toHiragana(reading));
        }
        return out;
    }

    /**
     * Puts the reading only over the kanji part: 食べる/たべる becomes 食(た) + べる, and
     * お弁当/おべんとう becomes お + 弁当(べんとう). Kana that the word and its reading share at
     * the start or end are written plain.
     */
    private static void split(List<Run> out, String surface, String reading) {
        int start = 0, endS = surface.length(), endR = reading.length();
        while (start < endS && start < endR && !isKanji(surface.charAt(start))
                && toHiragana(surface.charAt(start)) == reading.charAt(start)) {
            start++;
        }
        while (endS > start && endR > start && !isKanji(surface.charAt(endS - 1))
                && toHiragana(surface.charAt(endS - 1)) == reading.charAt(endR - 1)) {
            endS--;
            endR--;
        }
        add(out, surface.substring(0, start), "");
        String ruby = reading.substring(start, endR);
        out.add(new Run(surface.substring(start, endS), ruby, false));
        add(out, surface.substring(endS), "");
    }

    /** Adds plain text, joined onto the previous plain run so the line has few pieces. */
    private static void add(List<Run> out, String text, String ruby) {
        if (text.isEmpty()) return;
        if (ruby.isEmpty() && !out.isEmpty()) {
            Run last = out.get(out.size() - 1);
            if (last.ruby().isEmpty()) {
                out.set(out.size() - 1, new Run(last.text() + text, "", false));
                return;
            }
        }
        out.add(new Run(text, ruby, false));
    }

    static boolean hasKanji(String s) {
        for (int i = 0; i < s.length(); i++) if (isKanji(s.charAt(i))) return true;
        return false;
    }

    static boolean isKanji(char c) {
        return (c >= '一' && c <= '鿿') || (c >= '㐀' && c <= '䶿') || c == '々' || c == 'ヶ';
    }

    static boolean hasKana(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'ぁ' && c <= 'ゟ') || (c >= 'ァ' && c <= 'ヺ')) return true;
        }
        return false;
    }

    private static char toHiragana(char c) {
        return c >= 'ァ' && c <= 'ヶ' ? (char) (c - 0x60) : c;
    }

    private static String toHiragana(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) b.append(toHiragana(s.charAt(i)));
        return b.toString();
    }
}
