package dev.nihongocraft.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.nihongocraft.NihongoCraft;
import dev.nihongocraft.SwingPayload;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** Everything that only exists on the client. Only ever called when running on the client. */
public final class ClientInit {
    /** Opens the settings screen. Y, because J/N/K/H/U are taken in common modpacks. */
    public static final KeyMapping OPEN_SETTINGS = new KeyMapping(
            "key.nihongocraft.settings", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Y, "key.categories.nihongocraft");

    private static boolean attackWasDown;

    private ClientInit() {}

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        // Mods > Nihongo Craft > Config opens our own screen instead of the generic list.
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new NihongoConfigScreen(parent));
        modBus.addListener((RegisterGuiLayersEvent event) -> event.registerAboveAll(
                ResourceLocation.fromNamespaceAndPath(NihongoCraft.MODID, "japanese_hud"), new HudLayer()));
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(OPEN_SETTINGS));
        // a resource pack can swap the font, so measured text widths are no longer right
        modBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener(
                (ResourceManagerReloadListener) manager -> HudRenderer.clearTextCache()));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> tick());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            HudState.reset();
            GameNames.forget(); // a resource pack change between worlds may bring other names
        });
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) -> Harvest.register(event.getDispatcher()));
        NeoForge.EVENT_BUS.addListener(ClientInit::hideVanillaItemName);
    }

    /**
     * Our "held" box replaces vanilla's item name above the hotbar, so the two are not stacked.
     * Only when the server sends the Japanese name (it has the mod) and the box is switched on;
     * otherwise vanilla's English name stays, so there is always some name.
     */
    private static void hideVanillaItemName(RenderGuiLayerEvent.Pre event) {
        if (event.getName().equals(VanillaGuiLayers.SELECTED_ITEM_NAME)
                && ClientConfig.ENABLED.get() && ClientConfig.HELD.enabled.get() && HudState.serverPrefs != null) {
            event.setCanceled(true);
        }
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        while (OPEN_SETTINGS.consumeClick()) {
            if (mc.screen == null) mc.setScreen(new NihongoConfigScreen(null));
        }
        reportAirSwing(mc);
        dev.nihongocraft.client.lyrics.LyricsHud.tick();
    }

    /**
     * Combat mods like Better Combat replace the vanilla swing packet, so the server cannot tell
     * that a sword was swung at nothing. We see the attack click here and tell the server.
     */
    private static void reportAirSwing(Minecraft mc) {
        boolean down = mc.options.keyAttack.isDown();
        boolean pressedNow = down && !attackWasDown;
        attackWasDown = down;
        if (!pressedNow || mc.player == null || mc.screen != null || mc.getConnection() == null) return;
        if (mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS) return; // a block or mob: handled on the server
        if (mc.getConnection().hasChannel(SwingPayload.TYPE)) {
            PacketDistributor.sendToServer(SwingPayload.INSTANCE);
        }
    }
}
