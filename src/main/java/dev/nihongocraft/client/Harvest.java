package dev.nihongocraft.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import dev.nihongocraft.Dictionary;
import dev.nihongocraft.NihongoCraft;
import dev.nihongocraft.Options;
import dev.nihongocraft.Target;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.FMLPaths;

/**
 * /nihonc harvest : writes every item, mob and biome of THIS modpack with its names in Japanese,
 * Indonesian and English (from the game's language files) to config/nihongocraft/harvest.json.
 *
 * That file is the raw material for the dictionary: the names are there, only the furigana and a
 * check of the translation are missing. Things the dictionary already knows are left out
 * (in single player; on a server the client cannot see the server's dictionary, so all are listed).
 */
public final class Harvest {
    private Harvest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("nihonc").then(Commands.literal("harvest").executes(c -> {
            Path file = harvest();
            c.getSource().sendSuccess(() -> Component.literal(file == null
                    ? "Gagal menulis harvest.json (lihat log)"
                    : "Kosakata disimpan: " + file), false);
            return file == null ? 0 : 1;
        })));
    }

    private record Name(String kind, String key) {}

    static Path harvest() {
        Map<String, Name> things = new TreeMap<>();
        BuiltInRegistries.ITEM.forEach(item -> {
            if (item == Items.AIR) return;
            add(things, BuiltInRegistries.ITEM.getKey(item), "object", item.getDescriptionId());
        });
        BuiltInRegistries.ENTITY_TYPE.forEach(type ->
                add(things, BuiltInRegistries.ENTITY_TYPE.getKey(type), "entity", type.getDescriptionId()));
        var level = Minecraft.getInstance().level;
        if (level != null) {
            level.registryAccess().registry(Registries.BIOME).ifPresent(biomes -> biomes.keySet().forEach(id ->
                    things.putIfAbsent("biome " + id, new Name("biome", "biome." + id.getNamespace() + "." + id.getPath()))));
        }

        JsonArray list = new JsonArray();
        int withJapanese = 0;
        for (Map.Entry<String, Name> e : things.entrySet()) {
            String key = e.getValue().key();
            JsonObject o = new JsonObject();
            o.addProperty("id", e.getKey().replaceFirst("^(biome|entity) ", ""));
            o.addProperty("kind", e.getValue().kind());
            String ja = GameNames.japanese(key);
            if (ja != null) withJapanese++;
            o.addProperty("ja", ja == null ? "" : ja);
            o.addProperty("idn", nonNull(GameNames.indonesian(key)));
            o.addProperty("en", nonNull(GameNames.english(key)));
            list.add(o);
        }
        JsonObject root = new JsonObject();
        root.addProperty("_help", "Kosakata modpack ini dari file bahasa game. ja = Jepang (tanpa furigana), "
                + "idn = Indonesia, en = Inggris. Total " + list.size() + ", " + withJapanese + " punya nama Jepang.");
        root.add("words", list);

        Path file = FMLPaths.CONFIGDIR.get().resolve("nihongocraft").resolve("harvest.json");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            return file;
        } catch (Exception ex) {
            NihongoCraft.LOGGER.error("Could not write {}", file, ex);
            return null;
        }
    }

    private static void add(Map<String, Name> things, ResourceLocation id, String kind, String key) {
        boolean entity = kind.equals("entity");
        Target t = new Target(entity, id.getNamespace(), id.getPath(), null);
        if (Dictionary.exact(t, Options.NameStyle.COMMON).isPresent()) return; // already in the dictionary
        things.putIfAbsent((entity ? "entity " : "") + id, new Name(kind, key));
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
