package dev.nihongocraft.client;

import dev.nihongocraft.PrefsPayload;
import dev.nihongocraft.SentencePayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Receives packets on the client. Kept tiny so that a dedicated server never needs client classes. */
public final class ClientHandler {
    private ClientHandler() {}

    public static void handleSentence(SentencePayload payload, IPayloadContext context) {
        HudState.accept(GameNames.resolve(payload)); // unknown things get the game's own Japanese name
    }

    public static void handlePrefs(PrefsPayload payload, IPayloadContext context) {
        HudState.serverPrefs = payload;
    }
}
