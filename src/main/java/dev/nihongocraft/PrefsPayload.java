package dev.nihongocraft;

import dev.nihongocraft.PlayerPrefs.Prefs;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * The player's learning settings (stored on the server), sent both ways:
 * server to client so the settings screen can show them, client to server when they are changed there.
 * Enum values travel as lower-case names ("furigana", "common", "id").
 */
public record PrefsPayload(boolean enabled, String reading, boolean meaning, String names, String lang)
        implements CustomPacketPayload {

    public static final Type<PrefsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(NihongoCraft.MODID, "prefs"));

    public static final StreamCodec<ByteBuf, PrefsPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, PrefsPayload::enabled,
            ByteBufCodecs.STRING_UTF8, PrefsPayload::reading,
            ByteBufCodecs.BOOL, PrefsPayload::meaning,
            ByteBufCodecs.STRING_UTF8, PrefsPayload::names,
            ByteBufCodecs.STRING_UTF8, PrefsPayload::lang,
            PrefsPayload::new);

    public static PrefsPayload of(Prefs p) {
        return new PrefsPayload(p.enabled(), Options.key(p.reading()), p.meaning(),
                Options.key(p.names()), Options.key(p.lang()));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
