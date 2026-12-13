package dev.nihongocraft;

import dev.nihongocraft.Dictionary.Verb;
import dev.nihongocraft.Dictionary.Word;
import dev.nihongocraft.Options.DisplayPosition;
import dev.nihongocraft.Options.Language;
import dev.nihongocraft.PlayerPrefs.Prefs;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Decides what each player sees, and delivers it the best way their client allows.
 *
 * Two independent lines ("slots"):
 *   ACTION - what the hands do: mining, placing, eating, hitting...
 *   MOVE   - what the body does: running, swimming, jumping...
 *
 * Two kinds of message:
 *   state - lasts while the action lasts (mining, eating, running) and disappears when it ends
 *   flash - a short message for an instant action (placing, hitting, jumping)
 *
 * A flash in the MOVE line is merged with the running state when the dictionary allows it:
 * jumping while running becomes one sentence, 走りながらジャンプする, instead of two that flicker.
 *
 * Clients with the mod get {@link SentencePayload}s and draw both lines themselves.
 * Everyone else gets the single most important line as plain text (see {@link #updateFallback}).
 */
public final class Announcer {
    public static final int ACTION = SentencePayload.ACTION;
    public static final int MOVE = SentencePayload.MOVE;
    public static final int SITUATION = SentencePayload.SITUATION;
    public static final int ENVIRONMENT = SentencePayload.ENVIRONMENT;
    public static final int LOOK = SentencePayload.LOOK;
    public static final int HELD = SentencePayload.HELD;

    /** Plain-text players see the environment only for this long after it changes ("it is night now"). */
    private static final int FALLBACK_ENV_TICKS = 60;

    /** How long a flash counts as "on screen" for the server (the modded client has its own setting). */
    private static final int FLASH_TICKS = 40;
    /** The vanilla action bar fades after ~3 s, so a lasting state is re-sent this often. */
    private static final int FALLBACK_REFRESH_TICKS = 40;
    /** A state shorter than this (instant mining) is turned into a flash so it is still readable. */
    private static final int SHORT_STATE_TICKS = 6;

    /** A finished sentence plus what it was made of. */
    private record Built(String key, Verb verb, Word object, Word tool, List<Run> ja, List<Run> tr) {}

    private static final class Slot {
        String stateVerb;
        Built state;
        int stateSince;
        Built flash;
        int flashTick;
        int flashUntil;
    }

    private static final class PlayerData {
        final Slot[] slots = new Slot[SentencePayload.SLOTS];
        {
            for (int i = 0; i < slots.length; i++) slots[i] = new Slot();
        }
        int lastAny = Integer.MIN_VALUE;
        Component lastFallback;
        int lastFallbackTick;
    }

    private static final Map<UUID, PlayerData> DATA = new HashMap<>();

    private Announcer() {}

    // ---- queries --------------------------------------------------------------------------

    public static void forget(UUID player) {
        DATA.remove(player);
    }

    /** True if this player was shown any message at {@code tick} or later. */
    public static boolean announcedSince(UUID player, int tick) {
        PlayerData d = DATA.get(player);
        return d != null && d.lastAny >= tick;
    }

    /** Verb key of the lasting state in a slot ("mine", "eat", "sprint"...), or null. */
    public static String stateVerb(ServerPlayer player, int slot) {
        PlayerData d = DATA.get(player.getUUID());
        return d == null ? null : d.slots[slot].stateVerb;
    }

    // ---- flash: short message ----------------------------------------------------------------

    public static void flash(ServerPlayer player, int slot, String verbKey, Target target, String toolKind) {
        flash(player, slot, verbKey, target, toolKind, false);
    }

    /** @param force skip cooldown and priority rules (used by /nihon preview) */
    public static void flash(ServerPlayer player, int slot, String verbKey, Target target, String toolKind, boolean force) {
        Prefs prefs = prefs(player);
        if (!prefs.enabled()) return;
        Built built = build(prefs, verbKey, target, toolKind);
        if (built == null) return;

        PlayerData d = data(player);
        Slot s = d.slots[slot];
        int now = now(player);

        // "走りながらジャンプする": merge with the lasting state of the same line
        if (built.verb().canWhile() && s.state != null && !s.state.verb().stem().isEmpty()) {
            built = combineWhile(prefs, s.state, built);
        }

        boolean sameAsShown = s.flash != null && s.flash.key().equals(built.key()) && now < s.flashUntil;
        if (!force && !sameAsShown) {
            // background actions (pick up, get hurt, swing) never cover a lasting action like mining
            if (s.state != null && built.verb().priority() == 0) return;
            // within the cooldown only a more important message may replace the current one
            if (s.flash != null && now - s.flashTick < Config.COOLDOWN_TICKS.get()
                    && built.verb().priority() <= s.flash.verb().priority()) return;
        }

        s.flash = built;
        s.flashTick = now;
        s.flashUntil = now + FLASH_TICKS;
        if (slot != LOOK && slot != HELD) d.lastAny = now; // name labels are not actions
        deliver(player, prefs, slot, SentencePayload.FLASH, built);
    }

    // ---- state: lasts until cleared ----------------------------------------------------------

    public static void state(ServerPlayer player, int slot, String verbKey, Target target, String toolKind) {
        PlayerData d = data(player);
        Slot s = d.slots[slot];
        String key = key(verbKey, target, toolKind);
        if (s.state != null && s.state.key().equals(key)) return; // already showing this (called every tick)

        Prefs prefs = prefs(player);
        if (!prefs.enabled()) return;
        Built built = build(prefs, verbKey, target, toolKind);
        if (built == null) {
            clear(player, slot, false);
            return;
        }
        int now = now(player);
        s.state = built;
        s.stateVerb = verbKey;
        s.stateSince = now;
        s.flash = null; // a new lasting action replaces whatever short message was on that line
        if (slot != LOOK) d.lastAny = now; // looking around is not an action
        deliver(player, prefs, slot, SentencePayload.STATE, built);
    }

    /**
     * Ends the lasting state of a slot. Returns false if there was none.
     *
     * @param keepIfShort if the state lasted only a moment (instant mining), keep it on screen
     *                    briefly as a flash, otherwise it would blink by unreadably
     */
    public static boolean clear(ServerPlayer player, int slot, boolean keepIfShort) {
        PlayerData d = DATA.get(player.getUUID());
        if (d == null || d.slots[slot].state == null) return false;
        Slot s = d.slots[slot];
        Built ended = s.state;
        int now = now(player);
        s.state = null;
        s.stateVerb = null;
        Prefs prefs = prefs(player);
        if (keepIfShort && now - s.stateSince < SHORT_STATE_TICKS) {
            s.flash = ended;
            s.flashTick = now;
            s.flashUntil = now + FLASH_TICKS;
            // CLEAR first: otherwise the client keeps the state under the flash, and when the
            // flash runs out the old sentence ("草を壊す") comes back and stays.
            deliver(player, prefs, slot, SentencePayload.CLEAR, null);
            deliver(player, prefs, slot, SentencePayload.FLASH, ended);
        } else {
            deliver(player, prefs, slot, SentencePayload.CLEAR, null);
        }
        return true;
    }

    /** Removes everything from the screen (after the player changed settings or turned it off). */
    public static void reset(ServerPlayer player) {
        PlayerData d = DATA.remove(player.getUUID());
        if (d == null) return;
        if (player.connection.hasChannel(SentencePayload.TYPE)) {
            for (int slot = 0; slot < d.slots.length; slot++) {
                PacketDistributor.sendToPlayer(player, new SentencePayload((byte) slot, SentencePayload.CLEAR, List.of(), List.of()));
                PacketDistributor.sendToPlayer(player, new SentencePayload((byte) slot, SentencePayload.FLASH, List.of(), List.of()));
            }
        } else if (d.lastFallback != null) {
            player.connection.send(new ClientboundSetActionBarTextPacket(Component.empty()));
        }
    }

    /** Called every tick for every player: keeps the plain-text fallback up to date. */
    public static void tick(ServerPlayer player) {
        if (DATA.containsKey(player.getUUID()) && !player.connection.hasChannel(SentencePayload.TYPE)) {
            updateFallback(player, prefs(player));
        }
    }

    // ---- building sentences ------------------------------------------------------------------

    private static Built build(Prefs prefs, String verbKey, Target target, String toolKind) {
        Verb verb = Dictionary.verb(verbKey).orElse(null);
        if (verb == null) return null;
        Word object = null;
        String nameKey = null; // set when the object is only a fallback word: the client may know better
        if (target != null) {
            object = Dictionary.exact(target, prefs.names()).orElse(null);
            if (object == null) {
                object = Dictionary.find(target, prefs.names()).orElse(null);
                if (object == null) return null;
                nameKey = UnknownWords.descriptionId(target);
            }
        }
        Word tool = toolKind == null ? null : Dictionary.tool(toolKind).orElse(null);
        Language lang = prefs.lang();
        List<Run> ja = Markup.sentence(verb.ja(), object == null ? "" : object.ja(), tool == null ? "" : tool.ja(), nameKey);
        List<Run> tr = Markup.sentence(verb.meaning(lang),
                object == null ? "" : object.meaning(lang), tool == null ? "" : tool.meaning(lang), nameKey);
        return new Built(key(verbKey, target, toolKind), verb, object, tool, ja, tr);
    }

    /** 走り + ながら + ジャンプする  /  Melompat + sambil berlari */
    private static Built combineWhile(Prefs prefs, Built state, Built action) {
        Language lang = prefs.lang();
        Verb sv = state.verb();
        String objJa = state.object() == null ? "" : state.object().ja();
        String objTr = state.object() == null ? "" : state.object().meaning(lang);

        List<Run> ja = new ArrayList<>(Markup.sentence(sv.stem(), objJa, ""));
        ja.add(new Run("ながら", "", false));
        ja.addAll(action.ja());

        List<Run> tr = new ArrayList<>(action.tr());
        tr.add(new Run(" ", "", false));
        tr.addAll(Markup.sentence(sv.whileText(lang), objTr, ""));

        return new Built(action.key() + "|while|" + state.key(), action.verb(), action.object(), action.tool(), ja, tr);
    }

    private static String key(String verbKey, Target target, String toolKind) {
        return verbKey + "|" + (target == null ? "" : target.key()) + "|" + (toolKind == null ? "" : toolKind);
    }

    // ---- delivery ------------------------------------------------------------------------------

    private static void deliver(ServerPlayer player, Prefs prefs, int slot, byte mode, Built built) {
        if (player.connection.hasChannel(SentencePayload.TYPE)) {
            List<Run> ja = built == null ? List.of()
                    : built.ja().stream().map(r -> r.forReading(prefs.reading())).toList();
            List<Run> tr = built == null || !prefs.meaning() ? List.of() : built.tr();
            PacketDistributor.sendToPlayer(player, new SentencePayload((byte) slot, mode, ja, tr));
        } else {
            updateFallback(player, prefs);
        }
    }

    /** Which line wins on a single-line (plain text) client, most important first. */
    private static final int[] FALLBACK_ORDER = {ACTION, SITUATION, MOVE};

    /**
     * Plain-text players have a single line, so it shows the most important thing:
     * hands, then what is happening to you, then movement; the environment only right after it changes.
     */
    private static void updateFallback(ServerPlayer player, Prefs prefs) {
        PlayerData d = data(player);
        int now = now(player);
        Built show = null;
        for (int slot : FALLBACK_ORDER) {
            Slot s = d.slots[slot];
            if (s.flash != null && now < s.flashUntil) { show = s.flash; break; }
            if (s.state != null) { show = s.state; break; }
        }
        Slot env = d.slots[ENVIRONMENT];
        if (show == null && env.state != null && now - env.stateSince < FALLBACK_ENV_TICKS) {
            show = env.state;
        }
        Component text = show == null ? null : fallbackText(show, prefs);
        DisplayPosition position = prefs.position();

        if (!Objects.equals(text, d.lastFallback)) {
            if (text != null) {
                sendText(player, position, text);
            } else if (position == DisplayPosition.ACTIONBAR) {
                player.connection.send(new ClientboundSetActionBarTextPacket(Component.empty()));
            }
            d.lastFallback = text;
            d.lastFallbackTick = now;
        } else if (text != null && position == DisplayPosition.ACTIONBAR
                && now - d.lastFallbackTick >= FALLBACK_REFRESH_TICKS) {
            sendText(player, position, text); // keep a lasting state visible
            d.lastFallbackTick = now;
        }
    }

    private static Component fallbackText(Built built, Prefs prefs) {
        MutableComponent text = Furigana.render(Run.withoutMarkers(built.ja()), prefs.reading());
        if (prefs.meaning() && !built.tr().isEmpty()) {
            text.append(Component.literal("  ·  ").withStyle(ChatFormatting.DARK_GRAY));
            text.append(Furigana.renderTranslation(Run.withoutMarkers(built.tr())));
        }
        return text;
    }

    private static void sendText(ServerPlayer player, DisplayPosition position, Component text) {
        switch (position) {
            case ACTIONBAR -> player.connection.send(new ClientboundSetActionBarTextPacket(text));
            case TITLE -> {
                player.connection.send(new ClientboundSetTitlesAnimationPacket(3, Config.TITLE_STAY_TICKS.get(), 8));
                player.connection.send(new ClientboundSetTitleTextPacket(text));
            }
            case SUBTITLE -> {
                // A subtitle only shows together with a title, so send an empty one.
                player.connection.send(new ClientboundSetTitlesAnimationPacket(3, Config.TITLE_STAY_TICKS.get(), 8));
                player.connection.send(new ClientboundSetTitleTextPacket(Component.empty()));
                player.connection.send(new ClientboundSetSubtitleTextPacket(text));
            }
            case CHAT -> player.sendSystemMessage(text);
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    private static PlayerData data(ServerPlayer player) {
        return DATA.computeIfAbsent(player.getUUID(), id -> new PlayerData());
    }

    private static Prefs prefs(ServerPlayer player) {
        return PlayerPrefs.get(player.server).of(player.getUUID());
    }

    private static int now(ServerPlayer player) {
        return player.server.getTickCount();
    }
}
