package dev.nihongocraft.client;

import dev.nihongocraft.PrefsPayload;
import dev.nihongocraft.SentencePayload;

/**
 * What is on screen, per line. Deliberately free of Minecraft client classes.
 *
 * Each line has a lasting {@code state} (mining, running) and a short {@code flash} (placing,
 * jumping). A visible flash covers the state; when the flash runs out, the state shows again.
 */
public final class HudState {
    /** A sentence and how visible it is right now (0..1). */
    public record Visible(SentencePayload sentence, float alpha) {}

    private static final class Line {
        SentencePayload state;
        long stateAt;
        SentencePayload flash;
        long flashAt;
        long flashPing; // last time the same flash was received again (keeps it up while bunny-hopping)
        SentencePayload fading;
        long fadingAt;
        SentencePayload side;   // the previous sentence, kept a moment beside the new one
        long sideAt;
        SentencePayload lastDrawn; // what visible() returned last time (for the history)
    }

    /**
     * Recent hand actions, like a stream chat: when a sentence leaves the hands box it is added
     * here, drawn smaller elsewhere on screen, and fades away after a while. The same sentence
     * twice in a row becomes one line with a count (草を壊す ×3).
     */
    public static final class History {
        public record Entry(SentencePayload sentence, long at, int count) {}

        public static final int MAX = 5;
        private static final java.util.ArrayDeque<Entry> ENTRIES = new java.util.ArrayDeque<>();

        private History() {}

        static void push(SentencePayload s, long now) {
            if (s.japanese().isEmpty()) return;
            Entry last = ENTRIES.peekLast();
            if (last != null && sameText(last.sentence(), s)) {
                ENTRIES.pollLast();
                ENTRIES.addLast(new Entry(s, now, last.count() + 1));
                return;
            }
            ENTRIES.addLast(new Entry(s, now, 1));
            while (ENTRIES.size() > MAX) ENTRIES.pollFirst();
        }

        /** Entries still on screen, oldest first, with their alpha. */
        public static java.util.List<Visible> visible(long lifeMs) {
            long now = now();
            ENTRIES.removeIf(e -> now - e.at() > lifeMs);
            java.util.List<Visible> out = new java.util.ArrayList<>();
            for (Entry e : ENTRIES) {
                long age = now - e.at();
                float alpha = Math.min(ramp(age, FADE_IN * 2), ramp(lifeMs - age, 1500));
                SentencePayload s = e.count() < 2 ? e.sentence() : withCount(e.sentence(), e.count());
                out.add(new Visible(s, alpha));
            }
            return out;
        }

        private static SentencePayload withCount(SentencePayload s, int count) {
            java.util.List<dev.nihongocraft.Run> ja = new java.util.ArrayList<>(s.japanese());
            ja.add(new dev.nihongocraft.Run(" ×" + count, "", false));
            return new SentencePayload(s.slot(), s.mode(), ja, s.translation());
        }

        static void clear() {
            ENTRIES.clear();
        }
    }

    private static final Line[] LINES = new Line[SentencePayload.SLOTS];
    static {
        for (int i = 0; i < LINES.length; i++) LINES[i] = new Line();
    }
    private static final long FADE_IN = 120, FADE_OUT = 300, CLEAR_FADE = 200;

    /** Learning settings from the server; null if the server does not have the mod. */
    public static PrefsPayload serverPrefs;

    private HudState() {}

    public static void accept(SentencePayload p) {
        if (p.slot() < 0 || p.slot() >= LINES.length) return;
        Line line = LINES[p.slot()];
        long now = now();
        SentencePayload before = p.slot() == SentencePayload.MOVE ? shown(line, now) : null;
        apply(line, p, now);
        if (before != null) {
            SentencePayload after = shown(line, now);
            if (after != null && !sameText(before, after) && !mentions(after, before)) {
                // running -> crouching: keep 走る beside しゃがむ for a moment
                line.side = before;
                line.sideAt = now;
            }
            if (line.side != null && after != null && sameText(line.side, after)) line.side = null;
        }
    }

    /** What a line shows right now (flash over state), without fading. */
    private static SentencePayload shown(Line line, long now) {
        if (line.flash != null && now - line.flashPing < durationMs()) return line.flash;
        return line.state;
    }

    /**
     * True if {@code combined} already contains {@code part}: 歩きながらジャンプする after 歩く.
     * Then a side box would just repeat it.
     */
    private static boolean mentions(SentencePayload combined, SentencePayload part) {
        String c = text(combined), p = text(part);
        if (c.contains("ながら")) return true;
        return !p.isEmpty() && c.contains(p);
    }

    private static String text(SentencePayload p) {
        StringBuilder b = new StringBuilder();
        p.japanese().forEach(r -> b.append(r.text()));
        return b.toString();
    }

    private static void apply(Line line, SentencePayload p, long now) {
        switch (p.mode()) {
            case SentencePayload.FLASH -> {
                if (p.japanese().isEmpty()) {
                    line.flash = null; // server asked to remove it
                } else if (line.flash != null && sameText(line.flash, p) && now - line.flashPing < durationMs()) {
                    line.flashPing = now; // same message again: just keep it up, no new fade-in
                } else {
                    line.flash = p;
                    line.flashAt = now;
                    line.flashPing = now;
                }
            }
            case SentencePayload.STATE -> {
                line.state = p;
                line.stateAt = now;
                line.flash = null;
                line.fading = null;
            }
            case SentencePayload.CLEAR -> {
                if (line.state != null) {
                    line.fading = line.state;
                    line.fadingAt = now;
                }
                line.state = null;
            }
            default -> { }
        }
    }

    /** What to draw for a line right now, or null. */
    public static Visible visible(int slot) {
        Line line = LINES[slot];
        long now = now();
        Visible v = current(line, now);
        if (slot == SentencePayload.ACTION) {
            // whatever just left the hands box goes to the history, like a chat line
            SentencePayload drawn = v == null || v.sentence() == line.fading ? null : v.sentence();
            if (line.lastDrawn != null && (drawn == null || !sameText(drawn, line.lastDrawn))) {
                History.push(line.lastDrawn, now);
            }
            line.lastDrawn = drawn;
        }
        return v;
    }

    private static Visible current(Line line, long now) {
        long duration = durationMs();
        if (line.flash != null) {
            long shown = now - line.flashAt;
            long left = duration - (now - line.flashPing);
            if (left > 0) {
                return new Visible(line.flash, Math.min(ramp(shown, FADE_IN), ramp(left, FADE_OUT)));
            }
            line.flash = null;
        }
        if (line.state != null) {
            return new Visible(line.state, ramp(now - line.stateAt, FADE_IN));
        }
        if (line.fading != null && now - line.fadingAt < CLEAR_FADE) {
            return new Visible(line.fading, 1f - (now - line.fadingAt) / (float) CLEAR_FADE);
        }
        line.fading = null;
        return null;
    }

    /** The previous sentence of a line, shown small beside it for a moment, or null. */
    public static Visible side(int slot) {
        Line line = LINES[slot];
        if (line.side == null) return null;
        long age = now() - line.sideAt;
        long left = durationMs() - age;
        if (left <= 0) {
            line.side = null;
            return null;
        }
        return new Visible(line.side, Math.min(ramp(age, FADE_IN), ramp(left, FADE_OUT)));
    }

    public static void reset() {
        for (int i = 0; i < LINES.length; i++) LINES[i] = new Line();
        History.clear();
        serverPrefs = null;
    }

    private static boolean sameText(SentencePayload a, SentencePayload b) {
        return a.japanese().equals(b.japanese()) && a.translation().equals(b.translation());
    }

    private static float ramp(long ms, long over) {
        return Math.max(0f, Math.min(1f, ms / (float) over));
    }

    private static long durationMs() {
        return ClientConfig.DURATION_TICKS.get() * 50L;
    }

    private static long now() {
        return System.nanoTime() / 1_000_000L;
    }
}
