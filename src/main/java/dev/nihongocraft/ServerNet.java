package dev.nihongocraft;

import dev.nihongocraft.Options.Language;
import dev.nihongocraft.Options.NameStyle;
import dev.nihongocraft.Options.Reading;
import dev.nihongocraft.PlayerPrefs.Prefs;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Server side of the optional network channel. */
@EventBusSubscriber(modid = NihongoCraft.MODID)
public final class ServerNet {
    private ServerNet() {}

    static void handleSwing(SwingPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            LifeListener.markSwing(player);
        }
    }

    /** The settings screen of a modded client changed the learning settings. */
    static void handlePrefs(PrefsPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        PlayerPrefs store = PlayerPrefs.get(player.server);
        Prefs current = store.of(player.getUUID());
        Prefs next = current
                .withEnabled(payload.enabled())
                .withMeaning(payload.meaning())
                .withReading(parse(Reading.class, payload.reading(), current.reading()))
                .withNames(parse(NameStyle.class, payload.names(), current.names()))
                .withLang(parse(Language.class, payload.lang(), current.lang()));
        store.set(player.getUUID(), next);
        Announcer.reset(player);
        sync(player);
    }

    /** Tells a modded client the current learning settings, so its settings screen can show them. */
    public static void sync(ServerPlayer player) {
        if (player.connection.hasChannel(PrefsPayload.TYPE)) {
            PacketDistributor.sendToPlayer(player, PrefsPayload.of(PlayerPrefs.get(player.server).of(player.getUUID())));
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String raw, E fallback) {
        try {
            return Enum.valueOf(type, raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
