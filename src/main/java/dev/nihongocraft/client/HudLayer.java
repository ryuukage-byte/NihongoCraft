package dev.nihongocraft.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;

/**
 * The in-game HUD: four boxes, each on its own spot.
 *   hands       - above the crosshair
 *   body        - bottom left
 *   situation   - top left
 *   environment - top right
 */
public final class HudLayer implements LayeredDraw.Layer {

    @Override
    public void render(GuiGraphics g, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientConfig.ENABLED.get() || mc.options.hideGui || mc.screen instanceof NihongoConfigScreen) return;
        boolean debug = mc.getDebugOverlay().showDebugScreen(); // F3 text fills both top corners
        for (ClientConfig.Box box : ClientConfig.BOXES) {
            if (!box.enabled.get()) continue;
            if (debug && (box.anchor == ClientConfig.Anchor.TOP_LEFT || box.anchor == ClientConfig.Anchor.TOP_RIGHT)) continue;
            if (box == ClientConfig.HISTORY) {
                drawHistory(g, mc, box);
                continue;
            }
            HudState.Visible v = HudState.visible(box.slot);
            HudState.Visible side = box == ClientConfig.BODY && ClientConfig.MOVEMENT_SIDE.get()
                    ? HudState.side(box.slot) : null;
            if (v == null && side == null) continue;
            ClientConfig.Placement p = box.place(g.guiWidth(), g.guiHeight());
            float size = box.size.get().floatValue();
            HudRenderer.Bounds main = v == null ? null : HudRenderer.draw(g, mc.font, v.sentence().japanese(),
                    v.sentence().translation(), p.x(), p.y(), p.align(), p.fromBottom(), v.alpha(), size);
            if (side != null) drawSide(g, mc, p, main, side, size);
        }
        dev.nihongocraft.client.lyrics.LyricsHud.render(g, mc);
    }

    /** The history box: one small line per finished action, oldest on top, newest at the bottom. */
    static void drawHistory(GuiGraphics g, Minecraft mc, ClientConfig.Box box) {
        var entries = HudState.History.visible(ClientConfig.HISTORY_SECONDS.get() * 1000L);
        if (entries.isEmpty()) return;
        ClientConfig.Placement p = box.place(g.guiWidth(), g.guiHeight());
        float size = box.size.get().floatValue();
        float y = p.y();
        // a bottom-anchored history grows upwards, so draw newest first there
        java.util.List<HudState.Visible> order = new java.util.ArrayList<>(entries);
        if (p.fromBottom()) java.util.Collections.reverse(order);
        for (HudState.Visible v : order) {
            HudRenderer.Bounds b = HudRenderer.draw(g, mc.font, v.sentence().japanese(), v.sentence().translation(),
                    p.x(), y, p.align(), p.fromBottom(), v.alpha(), size);
            if (b == null) continue;
            y = p.fromBottom() ? b.minY() - 1 : b.maxY() + 1;
        }
    }

    /**
     * The previous movement, a little smaller and dimmer, next to the current one: on the side
     * away from the screen edge, bottoms lined up.
     */
    private static void drawSide(GuiGraphics g, Minecraft mc, ClientConfig.Placement p, HudRenderer.Bounds main,
                                 HudState.Visible side, float size) {
        float x = p.x();
        HudRenderer.Align align = p.align();
        if (main != null) {
            boolean right = align != HudRenderer.Align.RIGHT;
            x = right ? main.maxX() + 3 : main.minX() - 3;
            align = right ? HudRenderer.Align.LEFT : HudRenderer.Align.RIGHT;
        }
        float y = main == null ? p.y() : (p.fromBottom() ? main.maxY() : main.minY());
        HudRenderer.draw(g, mc.font, side.sentence().japanese(), side.sentence().translation(),
                x, y, align, p.fromBottom(), side.alpha() * 0.75f, size * 0.8f);
    }
}
