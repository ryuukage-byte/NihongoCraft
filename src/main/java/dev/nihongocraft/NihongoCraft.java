package dev.nihongocraft;

import com.mojang.logging.LogUtils;
import dev.nihongocraft.client.ClientHandler;
import dev.nihongocraft.client.ClientInit;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.DirectionalPayloadHandler;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.slf4j.Logger;

/**
 * Nihongo Craft: shows what the player is doing in Japanese.
 *
 * Works on a server alone (vanilla Java and Bedrock players get plain text). Players who also
 * install the mod get a proper HUD with real furigana. No blocks, items or registries are added,
 * and the network channel is optional, so nobody is ever forced to install it.
 */
@Mod(NihongoCraft.MODID)
public final class NihongoCraft {
    public static final String MODID = "nihongocraft";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NihongoCraft(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        modBus.addListener(NihongoCraft::registerPayloads);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientInit.init(modBus, container);
        }
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> NihongoCommand.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerStartingEvent e) -> Dictionary.load());
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> UnknownWords.tick(e.getServer().getTickCount()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> UnknownWords.save());
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        // optional(): a client or server without this mod can still connect.
        PayloadRegistrar registrar = event.registrar("2").optional();
        registrar.playToClient(SentencePayload.TYPE, SentencePayload.STREAM_CODEC, ClientHandler::handleSentence);
        registrar.playToServer(SwingPayload.TYPE, SwingPayload.STREAM_CODEC, ServerNet::handleSwing);
        registrar.playBidirectional(PrefsPayload.TYPE, PrefsPayload.STREAM_CODEC,
                new DirectionalPayloadHandler<>(ClientHandler::handlePrefs, ServerNet::handlePrefs));
    }
}
