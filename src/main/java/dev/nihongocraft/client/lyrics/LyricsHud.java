package dev.nihongocraft.client.lyrics;

import dev.nihongocraft.Run;
import dev.nihongocraft.client.ClientConfig;
import dev.nihongocraft.client.HudRenderer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The lyrics box, bottom centre above the hotbar:
 *
 *        きみ    な まえ
 *        君 の 名前 を 呼ぶ          <- current line, furigana from kuromoji
 *     Memanggil namamu              <- translation
 *        つぎ の ことば              <- next line, small and dim (no furigana)
 *
 * Only for songs that are mostly Japanese. The song comes from LyricsPlus when that mod is used,
 * else from the built-in reader (Windows media controls + LRCLIB), see {@link BuiltinLyrics}.
 */
public final class LyricsHud {
    /** A song counts as Japanese when at least this share of its lines has kana. */
    private static final float JAPANESE_SHARE = 0.2f;
    private static final long FADE_MS = 160;

    private static List<LyricsBridge.Line> judgedLines;
    private static boolean judgedJapanese;
    private static int shownIndex = -2;
    private static long shownAt;
    private static boolean started;
    /**
     * The song as read on the last client tick. LyricsPlus is read through reflection (about nine
     * calls), so we do it 20 times a second here instead of every frame; a line change shows at
     * most one tick (50 ms) late, which the 160 ms fade hides anyway.
     */
    private static volatile LyricsBridge.Snapshot current;

    private LyricsHud() {}

    /** Every client tick: decide whether we are showing lyrics, hand the song to the worker. */
    public static void tick() {
        if (!started) {
            started = true;
            LyricsBridge.repairAfterCrash();
        }
        boolean fromLyricsPlus = useLyricsPlus();
        LyricsBridge.Snapshot snap = active(fromLyricsPlus);
        current = snap;
        LyricsBridge.hideLyricsPlusLine(fromLyricsPlus && snap != null && ClientConfig.LYRICS_HIDE_LYRICSPLUS.get());
        if (snap != null) LyricsAnnotator.observe(snap, ClientConfig.LYRICS_TRANSLATION.get().code);
    }

    private static boolean useLyricsPlus() {
        return switch (ClientConfig.LYRICS_SOURCE.get()) {
            case LYRICSPLUS -> true;
            case BUILTIN -> false;
            case AUTO -> LyricsBridge.available() || !BuiltinLyrics.available();
        };
    }

    /** The song, when our lyrics box should be in use; otherwise null. */
    private static LyricsBridge.Snapshot active(boolean fromLyricsPlus) {
        if (!ClientConfig.ENABLED.get() || !ClientConfig.LYRICS_ENABLED.get()) return null;
        LyricsBridge.Snapshot snap;
        if (fromLyricsPlus) {
            snap = LyricsBridge.available() ? LyricsBridge.snapshot() : null;
        } else {
            snap = BuiltinLyrics.available() ? BuiltinLyrics.snapshot(ClientConfig.LYRICS_DELAY_MS.get()) : null;
        }
        return snap != null && isJapanese(snap.lines()) ? snap : null;
    }

    private static boolean isJapanese(List<LyricsBridge.Line> lines) {
        if (lines != judgedLines) {
            int text = 0, kana = 0;
            for (LyricsBridge.Line l : lines) {
                if (l.text().isBlank()) continue;
                text++;
                if (JapaneseReader.hasKana(l.text())) kana++;
            }
            judgedLines = lines;
            judgedJapanese = text > 0 && kana >= Math.max(1, Math.round(text * JAPANESE_SHARE));
        }
        return judgedJapanese;
    }

    /** Called from the HUD layer every frame. */
    public static void render(GuiGraphics g, Minecraft mc) {
        LyricsBridge.Snapshot snap = current;
        if (snap == null) return;
        int i = snap.index();
        long now = System.currentTimeMillis();
        if (i != shownIndex) {
            shownIndex = i;
            shownAt = now;
        }
        if (i < 0 || i >= snap.lines().size()) return;
        String text = snap.lines().get(i).text().trim();
        if (text.isEmpty()) return; // instrumental gap

        Font font = mc.font;
        float alpha = Math.min(1f, (now - shownAt) / (float) FADE_MS);
        float x = g.guiWidth() / 2f + ClientConfig.LYRICS_OFFSET_X.get();
        float y = g.guiHeight() - ClientConfig.LYRICS_OFFSET_Y.get();
        float size = ClientConfig.LYRICS_SIZE.get().floatValue();

        // next line first, at the bottom; the current line sits on top of it
        if (ClientConfig.LYRICS_NEXT_LINE.get() && i + 1 < snap.lines().size()) {
            String next = snap.lines().get(i + 1).text().trim();
            if (!next.isEmpty()) {
                List<Run> nextRuns = List.of(new Run(next, "", false));
                float s = fit(font, nextRuns, size * 0.7f, g.guiWidth());
                HudRenderer.Bounds b = HudRenderer.draw(g, font, nextRuns, List.of(), x, y,
                        HudRenderer.Align.CENTER, true, 0.55f, s);
                if (b != null) y = b.minY() + 2;
            }
        }

        List<Run> ja = LyricsAnnotator.furigana(text);
        if (ja == null) ja = List.of(new Run(text, "", false)); // still being read: plain for now
        ja = withReading(ja);
        String tr = LyricsAnnotator.translation(text, ClientConfig.LYRICS_TRANSLATION.get().code);
        List<Run> trRuns = tr == null ? List.of() : List.of(new Run(tr, "", false));
        float s = Math.min(fit(font, ja, size, g.guiWidth()), trRuns.isEmpty() ? size
                : fit(font, trRuns, size * ClientConfig.TRANSLATION_RATIO.get().floatValue(), g.guiWidth())
                  / ClientConfig.TRANSLATION_RATIO.get().floatValue());
        HudRenderer.draw(g, font, ja, trRuns, x, y, HudRenderer.Align.CENTER, true, alpha, s);
    }

    private static List<Run> withReading(List<Run> runs) {
        var reading = ClientConfig.LYRICS_READING.get();
        if (reading == dev.nihongocraft.Options.Reading.FURIGANA) return runs;
        List<Run> out = new ArrayList<>(runs.size());
        for (Run r : runs) out.add(r.forReading(reading));
        return out;
    }

    /** Shrinks the size so a long line still fits on the screen. */
    private static float fit(Font font, List<Run> runs, float size, int screenW) {
        float w = 0;
        for (Run r : runs) w += HudRenderer.width(font, r.text());
        float px = w * (float) (ClientConfig.SCALE.get() * size);
        float max = screenW * 0.92f;
        return px <= max || px == 0 ? size : size * max / px;
    }
}
