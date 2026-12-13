package dev.nihongocraft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.nihongocraft.Options.DisplayPosition;
import dev.nihongocraft.Options.Language;
import dev.nihongocraft.Options.NameStyle;
import dev.nihongocraft.Options.Reading;
import dev.nihongocraft.PlayerPrefs.Prefs;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * /nihon ... : every player changes their own display settings.
 * Only standard argument types are used, so it also works for Bedrock players through Geyser.
 */
public final class NihongoCommand {
    private NihongoCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("nihon")
                .executes(NihongoCommand::status)
                .then(Commands.literal("status").executes(NihongoCommand::status))
                .then(Commands.literal("preview").executes(c -> {
                    // Shows "木を切り倒す" right now, so you can tune the look without chopping a tree.
                    ServerPlayer player = c.getSource().getPlayerOrException();
                    Announcer.flash(player, Announcer.ACTION, "chop",
                            new Target(false, "oak_log", "_block"), "axe", true);
                    return 1;
                }))
                .then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(c -> {
                    // re-reads config/nihongocraft/dictionary.json after the owner added words
                    UnknownWords.save();
                    Dictionary.load();
                    c.getSource().sendSuccess(() -> Component.literal("Kamus dimuat ulang: " + Dictionary.userWords()
                            + " kata tambahan, " + UnknownWords.size() + " benda belum dikenal."), true);
                    return 1;
                }))
                .then(Commands.literal("unknown").requires(s -> s.hasPermission(2)).executes(c -> {
                    UnknownWords.save();
                    c.getSource().sendSuccess(() -> Component.literal(UnknownWords.size()
                            + " benda belum dikenal, lihat " + UnknownWords.file()), false);
                    return 1;
                }))
                .then(Commands.literal("toggle")
                        .executes(c -> update(c, p -> p.withEnabled(!p.enabled()))))
                .then(Commands.literal("meaning")
                        .then(Commands.argument("show", BoolArgumentType.bool())
                                .executes(c -> update(c, p -> p.withMeaning(BoolArgumentType.getBool(c, "show"))))))
                .then(enumNode("reading", Reading.class, Prefs::withReading))
                .then(enumNode("names", NameStyle.class, Prefs::withNames))
                .then(enumNode("lang", Language.class, Prefs::withLang))
                .then(enumNode("position", DisplayPosition.class, Prefs::withPosition)));
    }

    /** /nihon <name> <one of the enum values, lower-case> */
    private static <E extends Enum<E>> LiteralArgumentBuilder<CommandSourceStack> enumNode(
            String name, Class<E> type, BiFunction<Prefs, E, Prefs> setter) {
        return Commands.literal(name).then(Commands.argument("value", StringArgumentType.word())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(
                        Arrays.stream(type.getEnumConstants()).map(Options::key), b))
                .executes(c -> {
                    String raw = StringArgumentType.getString(c, "value").toLowerCase(Locale.ROOT);
                    E value = Arrays.stream(type.getEnumConstants())
                            .filter(e -> Options.key(e).equals(raw))
                            .findFirst().orElse(null);
                    if (value == null) {
                        c.getSource().sendFailure(Component.literal("Pilihan tidak dikenal: " + raw));
                        return 0;
                    }
                    return update(c, p -> setter.apply(p, value));
                }));
    }

    private static int update(CommandContext<CommandSourceStack> c, UnaryOperator<Prefs> change)
            throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        PlayerPrefs store = PlayerPrefs.get(c.getSource().getServer());
        Prefs next = change.apply(store.of(player.getUUID()));
        store.set(player.getUUID(), next);
        Announcer.reset(player);   // redraw with the new settings
        ServerNet.sync(player);    // keep the settings screen of a modded client in sync
        c.getSource().sendSuccess(() -> describe(next), false);
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        Prefs prefs = PlayerPrefs.get(c.getSource().getServer()).of(player.getUUID());
        c.getSource().sendSuccess(() -> describe(prefs), false);
        return 1;
    }

    private static Component describe(Prefs p) {
        return Component.literal("Nihongo: " + (p.enabled() ? "aktif" : "mati")
                + " | reading=" + Options.key(p.reading())
                + " | meaning=" + (p.meaning() ? "on" : "off")
                + " | names=" + Options.key(p.names())
                + " | lang=" + Options.key(p.lang())
                + " | position=" + Options.key(p.position()));
    }
}
