package dev.nihongocraft;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns dictionary text into {@link Run}s.
 *
 * Markup: {漢字|かんじ} is a piece with a reading; everything else is plain text.
 * Sentence templates additionally contain %obj% and %tool% placeholders.
 */
public final class Markup {
    private static final Pattern RUBY = Pattern.compile("\\{([^|}]+)\\|([^}]+)\\}");

    private Markup() {}

    /** Parses one text with {kanji|kana} markup. All resulting runs get the given highlight flag. */
    public static List<Run> parse(String markup, boolean highlight) {
        List<Run> runs = new ArrayList<>();
        Matcher m = RUBY.matcher(markup);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) runs.add(new Run(markup.substring(last, m.start()), "", highlight));
            runs.add(new Run(m.group(1), m.group(2), highlight));
            last = m.end();
        }
        if (last < markup.length()) runs.add(new Run(markup.substring(last), "", highlight));
        return runs;
    }

    /**
     * Fills a sentence template. {@code object} is highlighted, {@code tool} is not.
     * Both are texts with the same {kanji|kana} markup (or plain text for translations).
     */
    public static List<Run> sentence(String template, String object, String tool) {
        return sentence(template, object, tool, null);
    }

    /**
     * @param objectKey translation key of the object when it is only a fallback word ("動物"),
     *                  so the client may replace it with the real name; null for dictionary words
     */
    public static List<Run> sentence(String template, String object, String tool, String objectKey) {
        List<Run> out = new ArrayList<>();
        // a template that is only the noun (the "looking at" box) needs no highlight: it IS the key word
        boolean highlightObject = !template.equals("%obj%");
        int i = 0;
        while (i < template.length()) {
            int obj = template.indexOf("%obj%", i);
            int tl = template.indexOf("%tool%", i);
            boolean objNext = obj >= 0 && (tl < 0 || obj < tl);
            int next = objNext ? obj : tl;
            if (next < 0) {
                out.addAll(parse(template.substring(i), false));
                break;
            }
            if (next > i) out.addAll(parse(template.substring(i, next), false));
            if (objNext) {
                if (objectKey != null) out.add(new Run(Run.KEY_START + objectKey, "", highlightObject));
                out.addAll(parse(object, highlightObject));
                if (objectKey != null) out.add(new Run(Run.KEY_END, "", false));
                i = next + "%obj%".length();
            } else {
                out.addAll(parse(tool, false));
                i = next + "%tool%".length();
            }
        }
        return out;
    }
}
