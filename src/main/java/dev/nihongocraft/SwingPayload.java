package dev.nihongocraft;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client to server: "I swung at the air".
 *
 * Combat mods such as Better Combat replace the vanilla arm-swing packet with their own, so the
 * server cannot see a swing that hits nothing. A client with this mod notices the attack click
 * itself and reports it here.
 */
public record SwingPayload() implements CustomPacketPayload {
    public static final SwingPayload INSTANCE = new SwingPayload();

    public static final Type<SwingPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(NihongoCraft.MODID, "swing"));

    public static final StreamCodec<ByteBuf, SwingPayload> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
