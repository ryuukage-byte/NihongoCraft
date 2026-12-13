package dev.nihongocraft.client;

import dev.nihongocraft.PrefsPayload;
import dev.nihongocraft.Run;
import dev.nihongocraft.SentencePayload;
import dev.nihongocraft.client.ClientConfig.Box;
import dev.nihongocraft.client.ClientConfig.HighlightStyle;
import dev.nihongocraft.client.ClientConfig.Panel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.UnaryOperator;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Settings, in two modes:
 *
 *   SETTINGS - a centered panel with every option and a live preview inside it.
 *   LAYOUT   - the four boxes drawn exactly where they will be in game:
 *              drag to move, scroll to resize, buttons on top to show/hide each box.
 */
public final class NihongoConfigScreen extends Screen {
    private static final int COL_W = 160, ROW = 22, BTN_H = 20, GAP = 10;
    private static final int PREVIEW_H = 58;

    /** Highlight colors to pick from, so nobody has to type hex codes. */
    private record Swatch(String key, String hex) {}

    private static final List<Swatch> SWATCHES = List.of(
            new Swatch("purple", "#7C4DFF"), new Swatch("blue", "#2979FF"), new Swatch("teal", "#00BFA5"),
            new Swatch("green", "#00C853"), new Swatch("yellow", "#FFD600"), new Swatch("orange", "#FF6D00"),
            new Swatch("red", "#FF1744"), new Swatch("pink", "#F50057"));

    private final Screen parent;
    private boolean layoutMode;

    // panel geometry (settings mode)
    private int panelX, panelY, panelW, panelH;

    // dragging (layout mode)
    private final Map<Box, HudRenderer.Bounds> drawn = new HashMap<>();
    private Box dragBox;
    private double dragStartX, dragStartY;
    private int startOffsetX, startOffsetY;

    public NihongoConfigScreen(Screen parent) {
        super(Component.translatable("nihongocraft.screen.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        if (layoutMode) initLayout();
        else initSettings();
    }

    // ---- SETTINGS mode -----------------------------------------------------------------------------

    private void initSettings() {
        panelW = COL_W * 2 + GAP * 3;
        panelH = 26 + 7 * ROW + PREVIEW_H + BTN_H + GAP * 2;
        panelX = (width - panelW) / 2;
        panelY = Math.max(4, (height - panelH) / 2);
        int lx = panelX + GAP, rx = lx + COL_W + GAP, y = panelY + 26;

        // left: size & timing
        add(CycleButton.onOffBuilder(ClientConfig.ENABLED.get())
                .create(lx, y, COL_W, BTN_H, label("enabled"), (b, v) -> ClientConfig.ENABLED.set(v)));
        add(new Slider(lx, y + ROW, 0.5, 4.0, 0.1, ClientConfig.SCALE.get(),
                v -> label("scale").copy().append(": " + fmt(v)), ClientConfig.SCALE::set));
        add(new Slider(lx, y + ROW * 2, 0.3, 1.0, 0.05, ClientConfig.RUBY_RATIO.get(),
                v -> label("ruby").copy().append(": " + pct(v)), ClientConfig.RUBY_RATIO::set));
        add(new Slider(lx, y + ROW * 3, 0.3, 1.5, 0.05, ClientConfig.TRANSLATION_RATIO.get(),
                v -> label("translation_size").copy().append(": " + pct(v)), ClientConfig.TRANSLATION_RATIO::set));
        add(new Slider(lx, y + ROW * 4, 10, 200, 5, ClientConfig.DURATION_TICKS.get(),
                v -> label("duration").copy().append(": " + fmt(v / 20.0) + " s"), v -> ClientConfig.DURATION_TICKS.set((int) v)));
        add(CycleButton.onOffBuilder(ClientConfig.SHADOW.get())
                .create(lx, y + ROW * 5, COL_W, BTN_H, label("shadow"), (b, v) -> ClientConfig.SHADOW.set(v)));
        add(CycleButton.onOffBuilder(ClientConfig.BOLD.get())
                .create(lx, y + ROW * 6, COL_W, BTN_H, label("bold"), (b, v) -> ClientConfig.BOLD.set(v)));

        // right: look & learning
        add(CycleButton.<HighlightStyle>builder(s -> option("style", s))
                .withValues(HighlightStyle.values()).withInitialValue(ClientConfig.HIGHLIGHT_STYLE.get())
                .create(rx, y, COL_W, BTN_H, label("highlight_style"), (b, v) -> ClientConfig.HIGHLIGHT_STYLE.set(v)));
        add(swatchButton(rx, y + ROW));
        add(CycleButton.<Panel>builder(p -> option("panel", p))
                .withValues(Panel.values()).withInitialValue(ClientConfig.PANEL.get())
                .create(rx, y + ROW * 2, COL_W, BTN_H, label("panel"), (b, v) -> ClientConfig.PANEL.set(v)));

        PrefsPayload prefs = HudState.serverPrefs;
        PrefsPayload shown = prefs != null ? prefs : new PrefsPayload(true, "furigana", true, "common", "id");
        AbstractWidget reading = add(CycleButton.<String>builder(v -> option("reading", v))
                .withValues("furigana", "none", "hiragana").withInitialValue(shown.reading())
                .create(rx, y + ROW * 3, COL_W, BTN_H, label("reading"),
                        (b, v) -> sendPrefs(p -> new PrefsPayload(p.enabled(), v, p.meaning(), p.names(), p.lang()))));
        AbstractWidget names = add(CycleButton.<String>builder(v -> option("names", v))
                .withValues("common", "full").withInitialValue(shown.names())
                .create(rx, y + ROW * 4, COL_W, BTN_H, label("names"),
                        (b, v) -> sendPrefs(p -> new PrefsPayload(p.enabled(), p.reading(), p.meaning(), v, p.lang()))));
        AbstractWidget lang = add(CycleButton.<String>builder(v -> option("lang", v))
                .withValues("id", "en", "off").withInitialValue(shown.meaning() ? shown.lang() : "off")
                .create(rx, y + ROW * 5, COL_W, BTN_H, label("lang"), (b, v) -> sendPrefs(p -> v.equals("off")
                        ? new PrefsPayload(p.enabled(), p.reading(), false, p.names(), p.lang())
                        : new PrefsPayload(p.enabled(), p.reading(), true, p.names(), v))));
        if (prefs == null) { // these live on the server; without the mod there, they cannot be changed here
            reading.active = names.active = lang.active = false;
        }

        // bottom row
        int by = panelY + panelH - GAP - BTN_H, bw = (panelW - GAP * 4) / 3;
        add(Button.builder(label("arrange"), b -> setMode(true)).bounds(panelX + GAP, by, bw, BTN_H).build());
        add(Button.builder(label("reset_all"), b -> resetAll()).bounds(panelX + GAP * 2 + bw, by, bw, BTN_H).build());
        add(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(panelX + GAP * 3 + bw * 2, by, bw, BTN_H).build());
    }

    // ---- LAYOUT mode --------------------------------------------------------------------------------

    private void initLayout() {
        // one on/off button per box, four per row, below the crosshair
        int perRow = 4, bw = 100;
        int y = height / 2 + 24;
        List<Box> boxes = ClientConfig.BOXES;
        for (int i = 0; i < boxes.size(); i++) {
            Box box = boxes.get(i);
            int inRow = Math.min(perRow, boxes.size() - (i / perRow) * perRow);
            int rowStart = (width - (inRow * bw + (inRow - 1) * 4)) / 2;
            add(CycleButton.onOffBuilder(box.enabled.get())
                    .create(rowStart + (i % perRow) * (bw + 4), y + (i / perRow) * ROW, bw, BTN_H,
                            boxName(box), (b, v) -> box.enabled.set(v)));
        }
        layoutButtonsBottom = y + ((boxes.size() + perRow - 1) / perRow) * ROW;
        int y2 = layoutButtonsBottom;
        add(Button.builder(label("reset_position"), b -> ClientConfig.BOXES.forEach(Box::resetPosition))
                .bounds(width / 2 - 154, y2, 100, BTN_H).build());
        add(CycleButton.onOffBuilder(ClientConfig.MOVEMENT_SIDE.get())
                .create(width / 2 - 50, y2, 130, BTN_H, label("movement_side"), (b, v) -> ClientConfig.MOVEMENT_SIDE.set(v)));
        add(Button.builder(Component.translatable("gui.done"), b -> setMode(false)).bounds(width / 2 + 84, y2, 70, BTN_H).build());
    }

    private int layoutButtonsBottom;

    private void setMode(boolean layout) {
        layoutMode = layout;
        dragBox = null;
        rebuildWidgets();
    }

    // ---- drawing --------------------------------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null || minecraft.level == null) {
            super.renderBackground(g, mouseX, mouseY, partialTick); // title screen: normal background
        } else if (!layoutMode) {
            g.fill(0, 0, width, height, 0x50000000);                 // world stays visible behind the panel
        }
        if (!layoutMode) {
            HudRenderer.roundRect(g, panelX, panelY, panelX + panelW, panelY + panelH, 0xE0101018);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (layoutMode) renderLayout(g, mouseX, mouseY);
        else renderSettings(g);
    }

    private void renderSettings(GuiGraphics g) {
        g.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), width / 2, panelY + 8, 0xFFFFFF);
        // live preview of the hands box, inside the panel
        int top = panelY + 26 + 7 * ROW + 2, bottom = top + PREVIEW_H;
        g.fill(panelX + GAP, top, panelX + panelW - GAP, bottom, 0x40FFFFFF);
        g.enableScissor(panelX + GAP, top, panelX + panelW - GAP, bottom);
        HudRenderer.draw(g, font, sample(SentencePayload.ACTION), sampleTr(SentencePayload.ACTION),
                width / 2f, (top + bottom) / 2f + 14, HudRenderer.Align.CENTER, true, 1f, 1f);
        g.disableScissor();
        if (HudState.serverPrefs == null) {
            g.drawCenteredString(font, label("no_server_mod"), width / 2, bottom + 2, 0xA0A0A0);
        }
    }

    private void renderLayout(GuiGraphics g, int mouseX, int mouseY) {
        // crosshair stand-in, so "above the crosshair" makes sense here
        int cx = width / 2, cy = height / 2;
        g.fill(cx - 4, cy, cx + 5, cy + 1, 0xC0FFFFFF);
        g.fill(cx, cy - 4, cx + 1, cy + 5, 0xC0FFFFFF);

        drawn.clear();
        for (Box box : ClientConfig.BOXES) {
            ClientConfig.Placement p = box.place(width, height);
            float alpha = box.enabled.get() ? 1f : 0.35f;
            HudRenderer.Bounds b = HudRenderer.draw(g, font, sample(box.slot), sampleTr(box.slot),
                    p.x(), p.y(), p.align(), p.fromBottom(), alpha, box.size.get().floatValue());
            if (b == null) continue;
            drawn.put(box, b);
            boolean active = box == dragBox || b.contains(mouseX, mouseY);
            g.renderOutline(Math.round(b.minX()) - 1, Math.round(b.minY()) - 1,
                    Math.round(b.maxX() - b.minX()) + 2, Math.round(b.maxY() - b.minY()) + 2,
                    active ? 0xFFFFFFFF : 0x80FFFFFF);
            Component tag = boxName(box).copy().append(" · " + Math.round(box.size.get() * 100) + "%");
            int tx = Math.round(b.minX());
            int ty = p.fromBottom() ? Math.round(b.minY()) - 10 : Math.round(b.maxY()) + 2;
            g.drawString(font, tag, Math.max(2, Math.min(tx, width - font.width(tag) - 2)), ty, active ? 0xFFFF80 : 0xC0C0C0);
        }
        g.drawCenteredString(font, label("layout_hint"), width / 2, layoutButtonsBottom + ROW + 2, 0xE0E0E0);
    }

    // ---- mouse (layout mode) -------------------------------------------------------------------------

    private Box boxAt(double x, double y) {
        for (Map.Entry<Box, HudRenderer.Bounds> e : drawn.entrySet()) {
            if (e.getValue().contains(x, y)) return e.getKey();
        }
        return null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) return true;
        if (layoutMode && button == 0) {
            dragBox = boxAt(x, y);
            if (dragBox != null) {
                dragStartX = x;
                dragStartY = y;
                startOffsetX = dragBox.offsetX.get();
                startOffsetY = dragBox.offsetY.get();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (layoutMode && dragBox != null) {
            dragBox.drag(startOffsetX, startOffsetY, x - dragStartX, y - dragStartY);
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        dragBox = null;
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (layoutMode) {
            Box box = boxAt(x, y);
            if (box != null && scrollY != 0) {
                double next = Math.round((box.size.get() + Math.signum(scrollY) * 0.05) * 100) / 100.0;
                box.size.set(Math.max(0.4, Math.min(2.0, next)));
                return true;
            }
        }
        return super.mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    public void onClose() {
        if (layoutMode) { // Esc in layout mode goes back to the settings panel
            setMode(false);
            return;
        }
        ClientConfig.SPEC.save();
        if (minecraft != null) minecraft.setScreen(parent);
    }

    // ---- actions ---------------------------------------------------------------------------------------

    private CycleButton<Swatch> swatchButton(int x, int y) {
        List<Swatch> values = new ArrayList<>(SWATCHES);
        String current = ClientConfig.HIGHLIGHT_COLOR.get().toUpperCase(Locale.ROOT);
        Swatch initial = values.stream().filter(s -> s.hex().equals(current)).findFirst().orElse(null);
        if (initial == null) {
            initial = new Swatch("custom", current); // a hex color typed into the config file
            values.add(0, initial);
        }
        return CycleButton.<Swatch>builder(s -> Component.literal("■ ").withColor(ClientConfig.rgb(s.hex()))
                        .append(Component.translatable("nihongocraft.color." + s.key()).withStyle(ChatFormatting.WHITE)))
                .withValues(values).withInitialValue(initial)
                .create(x, y, COL_W, BTN_H, label("highlight_color"), (b, v) -> ClientConfig.HIGHLIGHT_COLOR.set(v.hex()));
    }

    private void sendPrefs(UnaryOperator<PrefsPayload> change) {
        PrefsPayload current = HudState.serverPrefs;
        if (current == null) return;
        PrefsPayload next = change.apply(current);
        HudState.serverPrefs = next;  // show the change at once; the server confirms with a sync
        PacketDistributor.sendToServer(next);
    }

    private void resetAll() {
        ClientConfig.SCALE.set(ClientConfig.SCALE.getDefault());
        ClientConfig.RUBY_RATIO.set(ClientConfig.RUBY_RATIO.getDefault());
        ClientConfig.TRANSLATION_RATIO.set(ClientConfig.TRANSLATION_RATIO.getDefault());
        ClientConfig.DURATION_TICKS.set(ClientConfig.DURATION_TICKS.getDefault());
        ClientConfig.HIGHLIGHT_STYLE.set(ClientConfig.HIGHLIGHT_STYLE.getDefault());
        ClientConfig.HIGHLIGHT_COLOR.set(ClientConfig.HIGHLIGHT_COLOR.getDefault());
        ClientConfig.PANEL.set(ClientConfig.PANEL.getDefault());
        ClientConfig.SHADOW.set(true);
        ClientConfig.BOLD.set(true);
        ClientConfig.SHOW_TRANSLATION.set(true);
        ClientConfig.ENABLED.set(true);
        for (Box box : ClientConfig.BOXES) {
            box.resetPosition();
            box.enabled.set(true);
        }
        rebuildWidgets();
    }

    // ---- sample sentences --------------------------------------------------------------------------------

    private static PrefsPayload prefs() {
        PrefsPayload p = HudState.serverPrefs;
        return p != null ? p : new PrefsPayload(true, "furigana", true, "common", "id");
    }

    private static Run r(String text, String ruby, boolean hi) {
        return new Run(text, ruby, hi);
    }

    private static List<Run> sample(int slot) {
        List<Run> runs = switch (slot) {
            case SentencePayload.MOVE -> List.of(r("走", "はし", false), r("りながらジャンプする", "", false));
            case SentencePayload.LOOK -> List.of(r("タンポポ", "", false));
            case SentencePayload.HELD -> List.of(r("苗木", "なえぎ", false));
            case SentencePayload.SITUATION -> List.of(r("ゾンビ", "", true), r("に", "", false),
                    r("攻撃", "こうげき", false), r("されている", "", false));
            case SentencePayload.ENVIRONMENT -> List.of(r("夜", "よる", true), r("、", "", false),
                    r("雨", "あめ", false), r("が", "", false), r("降", "ふ", false), r("っている", "", false));
            default -> List.of(r("斧", "おの", false), r("で", "", false), r("木", "き", true), r("を", "", false),
                    r("切", "き", false), r("り", "", false), r("倒", "たお", false), r("す", "", false));
        };
        String mode = prefs().reading();
        return runs.stream().map(x -> x.ruby().isEmpty() ? x : switch (mode) {
            case "none" -> r(x.text(), "", x.highlight());
            case "hiragana" -> r(x.ruby(), "", x.highlight());
            default -> x;
        }).toList();
    }

    private static List<Run> sampleTr(int slot) {
        PrefsPayload p = prefs();
        if (!p.meaning()) return List.of();
        boolean en = p.lang().equals("en");
        return switch (slot) {
            case SentencePayload.MOVE -> List.of(r(en ? "Jump while running" : "Melompat sambil berlari", "", false));
            case SentencePayload.LOOK -> List.of(r("dandelion", "", false));
            case SentencePayload.HELD -> List.of(r(en ? "sapling" : "bibit pohon", "", false));
            case SentencePayload.SITUATION -> en
                    ? List.of(r("Attacked by ", "", false), r("zombie", "", true))
                    : List.of(r("Diserang ", "", false), r("zombi", "", true));
            case SentencePayload.ENVIRONMENT -> en
                    ? List.of(r("Raining in the ", "", false), r("night", "", true))
                    : List.of(r("Hujan turun di waktu ", "", false), r("malam", "", true));
            default -> en
                    ? List.of(r("Chop ", "", false), r("wood", "", true), r(" with axe", "", false))
                    : List.of(r("Menebang ", "", false), r("kayu", "", true), r(" dengan kapak", "", false));
        };
    }

    // ---- helpers -----------------------------------------------------------------------------------------

    private <T extends AbstractWidget> T add(T widget) {
        return addRenderableWidget(widget);
    }

    private static Component boxName(Box box) {
        return Component.translatable("nihongocraft.box." + box.name);
    }

    private static Component label(String key) {
        return Component.translatable("nihongocraft.screen." + key);
    }

    private static Component option(String group, Object value) {
        String v = value instanceof Enum<?> e ? e.name().toLowerCase(Locale.ROOT) : value.toString();
        return Component.translatable("nihongocraft.option." + group + "." + v);
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String pct(double v) {
        return Math.round(v * 100) + "%";
    }

    /** Slider over a real number range, snapped to {@code step}. */
    private static final class Slider extends AbstractSliderButton {
        private final double min, max, step;
        private final DoubleFunction<Component> text;
        private final DoubleConsumer setter;

        Slider(int x, int y, double min, double max, double step, double current,
               DoubleFunction<Component> text, DoubleConsumer setter) {
            super(x, y, COL_W, BTN_H, Component.empty(), (current - min) / (max - min));
            this.min = min;
            this.max = max;
            this.step = step;
            this.text = text;
            this.setter = setter;
            updateMessage();
        }

        private double real() {
            return Math.round((min + value * (max - min)) / step) * step;
        }

        @Override
        protected void updateMessage() {
            if (text != null) setMessage(text.apply(real()));
        }

        @Override
        protected void applyValue() {
            setter.accept(real());
        }
    }
}
