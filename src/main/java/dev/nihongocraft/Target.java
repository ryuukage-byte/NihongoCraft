package dev.nihongocraft;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.AbstractFish;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.Tags;

/**
 * The thing an action is done to.
 *
 * @param entity    look it up in "entities" (true) or in "objects" (false)
 * @param namespace mod id of the thing ("minecraft", "farmersdelight", ...)
 * @param path      registry path, e.g. "acacia_log" or "zombie"
 * @param fallback  dictionary key used when {@code path} is unknown (modded blocks and mobs), so the
 *                  player still sees "敵を斬る" (slash an enemy) instead of nothing at all.
 *                  It is guessed from the TAGS of the thing: a modded log is in #minecraft:logs, a
 *                  modded ore in #c:ores, so it still gets "木" or "鉱石".
 */
public record Target(boolean entity, String namespace, String path, String fallback) {

    /** Shortcut for vanilla things (used by /nihon preview). */
    public Target(boolean entity, String path, String fallback) {
        this(entity, "minecraft", path, fallback);
    }

    public static Target block(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return new Target(false, id.getNamespace(), id.getPath(), blockCategory(state));
    }

    public static Target item(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return new Target(false, id.getNamespace(), id.getPath(), itemCategory(stack));
    }

    public static Target entity(Entity entity) {
        String fallback;
        if (entity instanceof AbstractVillager) fallback = "villager";      // MCA and other villager mods
        else if (entity.getType().is(Tags.EntityTypes.BOSSES)) fallback = "_boss";
        else if (entity instanceof Enemy) fallback = "_monster";
        else if (entity instanceof AbstractFish) fallback = "_fish";
        else if (entity instanceof Animal || entity instanceof WaterAnimal) fallback = "_animal";
        else fallback = "_creature";
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return new Target(true, id.getNamespace(), id.getPath(), fallback);
    }

    /** Full id, "farmersdelight:tomato". */
    public String id() {
        return namespace + ":" + path;
    }

    /** Short identity used to tell whether two sentences are about the same thing. */
    public String key() {
        return (entity ? "e:" : "o:") + id();
    }

    // ---- layer 3: what kind of thing is it? -------------------------------------------------------
    // Each key starts with "_" and is chosen so it hits an existing pattern in dictionary.json:
    // "_log" matches "*_log" (木), "_sword" matches "*_sword" (剣). Most specific tags first.

    static String blockCategory(BlockState s) {
        if (s.is(BlockTags.LOGS)) return "_log";
        if (s.is(BlockTags.PLANKS)) return "_planks";
        if (s.is(BlockTags.LEAVES)) return "_leaves";
        if (s.is(BlockTags.SAPLINGS)) return "_sapling";
        if (s.is(Tags.Blocks.ORES)) return "_ore";
        if (s.is(BlockTags.CROPS)) return "_crop";
        if (s.is(BlockTags.FLOWERS)) return "_flower";
        if (s.is(BlockTags.DOORS)) return "_door";
        if (s.is(BlockTags.TRAPDOORS)) return "_trapdoor";
        if (s.is(BlockTags.FENCE_GATES)) return "_fence_gate";
        if (s.is(BlockTags.FENCES)) return "_fence";
        if (s.is(BlockTags.STAIRS)) return "_stairs";
        if (s.is(BlockTags.SLABS)) return "_slab";
        if (s.is(BlockTags.WOOL)) return "_wool";
        if (s.is(BlockTags.BEDS)) return "_bed";
        if (s.is(BlockTags.BUTTONS)) return "_button";
        if (s.is(BlockTags.ALL_SIGNS)) return "_sign";
        if (s.is(Tags.Blocks.CHESTS) || s.is(Tags.Blocks.BARRELS)) return "_chest";
        if (s.is(Tags.Blocks.GLASS_BLOCKS) || s.is(Tags.Blocks.GLASS_PANES)) return "_glass";
        if (s.is(BlockTags.SAND)) return "_sand";
        if (s.is(BlockTags.DIRT)) return "_dirt";
        if (s.is(Tags.Blocks.STONES) || s.is(BlockTags.BASE_STONE_OVERWORLD)) return "_stone";
        if (s.is(BlockTags.REPLACEABLE) || s.is(BlockTags.REPLACEABLE_BY_TREES)) return "_plant";
        return "_block";
    }

    static String itemCategory(ItemStack stack) {
        if (stack.getItem() instanceof BlockItem b) {
            String c = blockCategory(b.getBlock().defaultBlockState());
            if (!c.equals("_block")) return c;
        }
        if (stack.is(ItemTags.PICKAXES)) return "_pickaxe";
        if (stack.is(ItemTags.AXES)) return "_axe";
        if (stack.is(ItemTags.SHOVELS)) return "_shovel";
        if (stack.is(ItemTags.SWORDS)) return "_sword";
        if (stack.is(ItemTags.HOES)) return "_hoe";
        if (stack.getItem() instanceof ArmorItem armor) {
            return switch (armor.getType()) {
                case HELMET -> "_helmet";
                case CHESTPLATE -> "_chestplate";
                case LEGGINGS -> "_leggings";
                default -> "_boots";
            };
        }
        if (stack.has(DataComponents.FOOD)) return "_food";
        if (stack.is(Tags.Items.SEEDS)) return "_seeds";
        if (stack.is(Tags.Items.INGOTS)) return "_ingot";
        if (stack.is(Tags.Items.GEMS)) return "_gem";
        if (stack.is(Tags.Items.RAW_MATERIALS)) return "_raw";
        if (stack.is(Tags.Items.DYES)) return "_dye";
        if (stack.getItem() instanceof BlockItem) return "_block";
        return "_item";
    }
}
