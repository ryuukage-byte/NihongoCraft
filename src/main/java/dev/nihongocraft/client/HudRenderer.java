package dev.nihongocraft.client;

import dev.nihongocraft.Run;
import dev.nihongocraft.client.ClientConfig.HighlightStyle;
import dev.nihongocraft.client.ClientConfig.Panel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Draws one sentence box with real furigana. Used by the HUD and by the settings screen.
 *
 *          き       き  たお          <- furigana, small, centered over its word
 *     斧で [木] を 切 り 倒 す        <- Japanese; the key word gets a chip / color / underline
 *   Menebang [kayu] dengan kapak     <- translation, same highlight
 *
 * Each word gets the width of the wider of (word, furigana), so a long reading never runs into
 * the next word. The box is measured first, then placed against its anchor point.
 */
public final class HudRenderer {
    private HudRenderer() {}

    public enum Align { LEFT, CENTER, RIGHT }

    /** Smallest furigana that is still readable with Minecraft's pixel font. */
    private static final float MIN_RUBY_SCALE = 0.6f;

    /** Screen area of a drawn box. */
    public record Bounds(float minX, float minY, float maxX, float maxY) {
        public boolean contains(double x, double y) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY;
        }
    }

    /**
     * @param anchorX    x of the anchor point
     * @param anchorY    y of the anchor point
     * @param align      which side of the box touches anchorX
     * @param fromBottom true: anchorY is the bottom of the box (grows upwards); false: the top
     */
    public static Bounds draw(GuiGraphics g, Font font, List<Run> ja, List<Run> tr, float anchorX, float anchorY,
                              Align align, boolean fromBottom, float alpha, float sizeMul) {
        if (alpha <= 0.02f || ja.isEmpty()) return null;

        float main = (float) (ClientConfig.SCALE.get() * sizeMul);
        float ruby = Math.min(main, Math.max(MIN_RUBY_SCALE, main * ClientConfig.RUBY_RATIO.get().floatValue()));
        float trScale = main * ClientConfig.TRANSLATION_RATIO.get().floatValue();
        boolean showTr = ClientConfig.SHOW_TRANSLATION.get() && !tr.isEmpty();
        boolean shadow = ClientConfig.SHADOW.get();
        HighlightStyle style = ClientConfig.HIGHLIGHT_STYLE.get();
        boolean chip = style == HighlightStyle.CHIP;

        int hiRgb = ClientConfig.rgb(ClientConfig.HIGHLIGHT_COLOR.get());
        int mainRgb = ClientConfig.rgb(ClientConfig.MAIN_COLOR.get());
        int rubyRgb = ClientConfig.rgb(ClientConfig.RUBY_COLOR.get());
        int trRgb = ClientConfig.rgb(ClientConfig.TRANSLATION_COLOR.get());
        int onChipRgb = isLight(hiRgb) ? 0x161616 : 0xFFFFFF;   // readable letters on the chip
        int hiTextRgb = chip ? onChipRgb : hiRgb;
        int hiRubyRgb = mix(hiRgb, 0xFFFFFF, 0.55f);              // softer key-word color above the chip

        // ---- measure ---------------------------------------------------------------------------
        float chipPad = chip ? Math.max(1.5f, 1.5f * main) : 0f;
        float[] cell = new float[ja.size()];
        float jaWidth = 0;
        boolean hasRuby = false;
        for (int i = 0; i < ja.size(); i++) {
            Run r = ja.get(i);
            float w = Math.max(width(font, r.text()) * main, r.ruby().isEmpty() ? 0 : width(font, r.ruby()) * ruby);
            if (r.highlight()) w += 2 * chipPad;
            hasRuby |= !r.ruby().isEmpty();
            cell[i] = w;
            jaWidth += w;
        }
        float trChipPad = chip ? Math.max(1f, 1.5f * trScale) : 0f;
        float trWidth = 0;
        if (showTr) {
            for (Run r : tr) trWidth += width(font, r.text()) * trScale + (r.highlight() ? 2 * trChipPad : 0);
        }

        float glyphH = 8 * main;   // letters are 8 px tall (lineHeight 9 = 8 + spacing)
        float rubyH = hasRuby ? 8 * ruby + padY(main) : 0;
        float trH = showTr ? 8 * trScale : 0;
        float gap = showTr ? Math.max(2f, 2.5f * main) : 0;
        float contentW = Math.max(jaWidth, trWidth);
        float contentH = rubyH + glyphH + gap + trH;
        float pad = Math.max(3f, 3f * main);

        // ---- place -----------------------------------------------------------------------------
        float left = switch (align) {
            case LEFT -> anchorX + pad;
            case RIGHT -> anchorX - pad - contentW;
            case CENTER -> anchorX - contentW / 2f;
        };
        float top = fromBottom ? anchorY - pad - contentH : anchorY + pad;
        Bounds bounds = new Bounds(left - pad, top - pad, left + contentW + pad, top + contentH + pad);

        Panel panel = ClientConfig.PANEL.get();
        if (panel != Panel.NONE) {
            float opacity = panel == Panel.SOFT ? 0.38f : 0.68f;
            roundRect(g, bounds.minX(), bounds.minY(), bounds.maxX(), bounds.maxY(), argb(alpha * opacity, 0x000000));
        }

        float rubyTop = top;
        float mainTop = top + rubyH;
        float trTop = mainTop + glyphH + gap;

        // ---- Japanese + furigana -----------------------------------------------------------------
        float x = left + lineOffset(align, contentW, jaWidth);
        for (int i = 0; i < ja.size(); i++) {
            Run r = ja.get(i);
            float wordW = width(font, r.text()) * main;
            if (r.highlight()) {
                highlight(g, style, x + 0.5f, mainTop - padY(main), x + cell[i] - 0.5f, mainTop + glyphH + padY(main) - 1,
                        main, alpha, hiRgb);
            }
            text(g, font, r.text(), x + (cell[i] - wordW) / 2f, mainTop, main,
                    argb(alpha, r.highlight() ? hiTextRgb : mainRgb), shadow);
            if (!r.ruby().isEmpty()) {
                float rubyW = width(font, r.ruby()) * ruby;
                text(g, font, r.ruby(), x + (cell[i] - rubyW) / 2f, rubyTop, ruby,
                        argb(alpha, r.highlight() ? hiRubyRgb : rubyRgb), shadow);
            }
            x += cell[i];
        }

        // ---- translation -------------------------------------------------------------------------
        if (showTr) {
            x = left + lineOffset(align, contentW, trWidth);
            for (Run r : tr) {
                float w = width(font, r.text()) * trScale;
                if (r.highlight()) {
                    highlight(g, style, x, trTop - padY(trScale), x + w + 2 * trChipPad, trTop + 8 * trScale + padY(trScale) - 1,
                            trScale, alpha, hiRgb);
                    x += trChipPad;
                }
                text(g, font, r.text(), x, trTop, trScale, argb(alpha, r.highlight() ? hiTextRgb : trRgb), shadow);
                x += w + (r.highlight() ? trChipPad : 0);
            }
        }
        return bounds;
    }

    /** Where a line starts inside the box, so lines follow the box's alignment. */
    private static float lineOffset(Align align, float boxW, float lineW) {
        return switch (align) {
            case LEFT -> 0;
            case RIGHT -> boxW - lineW;
            case CENTER -> (boxW - lineW) / 2f;
        };
    }

    // ---- pieces --------------------------------------------------------------------------------------

    private static void highlight(GuiGraphics g, HighlightStyle style, float x0, float y0, float x1, float y1,
                                  float scale, float alpha, int rgb) {
        switch (style) {
            case CHIP -> roundRect(g, x0, y0, x1, y1, argb(alpha * 0.95f, rgb));
            case UNDERLINE -> {
                float t = Math.max(1f, Math.round(scale * 0.75f));
                g.fill(Math.round(x0), Math.round(y1 - t + 1), Math.round(x1), Math.round(y1 + 1), argb(alpha, rgb));
            }
            case COLOR -> { } // only the letters are colored
        }
    }

    private static void text(GuiGraphics g, Font font, String s, float x, float y, float scale, int color, boolean shadow) {
        if (s.isEmpty() || (color >>> 24) < 6) return; // vanilla draws near-zero alpha as fully opaque
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(scale, scale, 1f);
        g.drawString(font, shaped(font, s).seq(), 0, 0, color, shadow);
        g.pose().popPose();
    }

    /** Width of the text as drawn; bold letters are 1 px wider each, so measure the styled text. */
    public static int width(Font font, String s) {
        return s.isEmpty() ? 0 : shaped(font, s).width();
    }

    // ---- text cache ----------------------------------------------------------------------------------
    // Each word is measured two or three times a frame and drawn once. Building the styled text and
    // walking its glyphs every time is wasted work: the same few dozen words stay on screen for
    // seconds. Only the render thread touches this, so a plain HashMap is enough.

    /** A piece of text ready to draw, and its width in unscaled GUI pixels. */
    private record Shaped(FormattedCharSequence seq, int width) {}

    private static final int MAX_CACHED = 1024;
    private static final Map<String, Shaped> PLAIN = new HashMap<>(), BOLD = new HashMap<>();
    private static boolean cachedUnicodeFont;

    private static Shaped shaped(Font font, String s) {
        boolean unicode = Minecraft.getInstance().options.forceUnicodeFont().get();
        if (unicode != cachedUnicodeFont) { // other glyphs, other widths
            cachedUnicodeFont = unicode;
            clearTextCache();
        }
        boolean bold = ClientConfig.BOLD.get();
        Map<String, Shaped> cache = bold ? BOLD : PLAIN;
        Shaped hit = cache.get(s);
        if (hit != null) return hit;
        if (cache.size() >= MAX_CACHED) cache.clear(); // lyrics bring new lines forever; start over
        Component c = bold ? Component.literal(s).withStyle(ChatFormatting.BOLD) : Component.literal(s);
        FormattedCharSequence seq = c.getVisualOrderText();
        Shaped made = new Shaped(seq, font.width(seq));
        cache.put(s, made);
        return made;
    }

    /** Forget measured text; called after a resource reload (a resource pack may change the font). */
    public static void clearTextCache() {
        PLAIN.clear();
        BOLD.clear();
    }

    /** Rectangle with 1-pixel cut corners: reads as "rounded" at GUI scale. */
    static void roundRect(GuiGraphics g, float x0f, float y0f, float x1f, float y1f, int color) {
        if ((color >>> 24) == 0) return;
        int x0 = Math.round(x0f), y0 = Math.round(y0f), x1 = Math.round(x1f), y1 = Math.round(y1f);
        if (x1 - x0 < 3 || y1 - y0 < 3) {
            g.fill(x0, y0, x1, y1, color);
            return;
        }
        g.fill(x0 + 1, y0, x1 - 1, y1, color);
        g.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
        g.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
    }

    private static float padY(float scale) {
        return Math.max(1f, Math.round(1.2f * scale));
    }

    static int argb(float alpha, int rgb) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    static boolean isLight(int rgb) {
        int r = (rgb >> 16) & 0xFF, gr = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        return (0.299 * r + 0.587 * gr + 0.114 * b) > 160;
    }

    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int gr = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return (r << 16) | (gr << 8) | bl;
    }
}
