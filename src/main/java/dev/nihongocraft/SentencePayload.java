package dev.nihongocraft;

import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: a ready-made sentence for clients that have the mod and draw real furigana.
 * Registered as an OPTIONAL channel, so clients without the mod (and Bedrock via Geyser) can still
 * join; they get plain action bar text instead.
 *
 * @param slot ACTION (what your hands do) or MOVE (what your body does); each is its own line
 * @param mode FLASH = short message, STATE = stays until CLEAR (mining, eating, running...)
 */
public record SentencePayload(byte slot, byte mode, List<Run> japanese, List<Run> translation)
        implements CustomPacketPayload {

    /**
     * The boxes: hands (above the crosshair), body (bottom left), situation (top left),
     * environment (top right), look (top centre: the name of what the crosshair is on),
     * held (above the hotbar: the name of the item just selected, in place of the vanilla one).
     */
    public static final byte ACTION = 0, MOVE = 1, SITUATION = 2, ENVIRONMENT = 3, LOOK = 4, HELD = 5;
    public static final int SLOTS = 6;
    public static final byte FLASH = 0, STATE = 1, CLEAR = 2;

    public static final Type<SentencePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(NihongoCraft.MODID, "sentence"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SentencePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BYTE, SentencePayload::slot,
            ByteBufCodecs.BYTE, SentencePayload::mode,
            Run.STREAM_CODEC.apply(ByteBufCodecs.list(64)), SentencePayload::japanese,
            Run.STREAM_CODEC.apply(ByteBufCodecs.list(64)), SentencePayload::translation,
            SentencePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
