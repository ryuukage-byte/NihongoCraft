package dev.nihongocraft;

import static dev.nihongocraft.Announcer.ACTION;
import static dev.nihongocraft.Announcer.SITUATION;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.animal.goat.Goat;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.brewing.PlayerBrewedPotionEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.AnimalTameEvent;
import net.neoforged.neoforge.event.entity.living.BabyEntitySpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.AnvilRepairEvent;
import net.neoforged.neoforge.event.entity.player.BonemealEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEnchantItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerWakeUpEvent;
import net.neoforged.neoforge.event.entity.player.PlayerXpEvent;
import net.neoforged.neoforge.event.entity.player.TradeWithVillagerEvent;

/**
 * Everything else the player does with the world: throwing and shooting, animals and villagers,
 * armour, buckets, enchanting... Kept apart from ActionListener (mining, placing, hitting) and
 * LifeListener (body, eating, situation) so each file stays readable.
 */
@EventBusSubscriber(modid = NihongoCraft.MODID)
public final class ActivityListener {
    private ActivityListener() {}

    // ---- throwing and shooting ------------------------------------------------------------------

    /** Anything the player sends flying: snowballs, pearls, tridents, crossbow bolts, rockets, the fishing line. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onProjectile(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof Projectile p) || !(p.getOwner() instanceof ServerPlayer player)) return;

        if (p instanceof FishingHook) {
            Announcer.state(player, ACTION, "cast", null, null); // lasts while the line is in the water
        } else if (p instanceof ThrownTrident) {
            Announcer.clear(player, ACTION, false);
            Announcer.flash(player, ACTION, "throw_trident", null, null);
        } else if (p instanceof AbstractArrow arrow) {
            // arrows from a bow are announced by ArrowLooseEvent; here only the crossbow
            ItemStack weapon = arrow.getWeaponItem();
            if (weapon != null && weapon.is(Items.CROSSBOW)) {
                Announcer.flash(player, ACTION, "shoot_crossbow", null, null);
            }
        } else if (p instanceof FireworkRocketEntity) {
            if (player.isFallFlying()) Announcer.flash(player, ACTION, "boost", null, null);
        } else if (p instanceof ThrowableItemProjectile thrown) {
            Announcer.flash(player, ACTION, "throw", Target.item(thrown.getItem()), null);
        }
    }

    /** The arrow or trident hit something alive: 命中する. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onImpact(ProjectileImpactEvent event) {
        Projectile p = event.getProjectile();
        if (p.level().isClientSide() || !(p.getOwner() instanceof ServerPlayer player)) return;
        if (!(p instanceof AbstractArrow)) return;
        if (event.getRayTraceResult() instanceof EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity target && target != player) {
            Announcer.flash(player, ACTION, "projectile_hit", Target.entity(target), null);
        }
    }

    // ---- fighting -----------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onKill(LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && event.getEntity() != player) {
            Announcer.flash(player, ACTION, "defeat", Target.entity(event.getEntity()), null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCrit(CriticalHitEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && event.isCriticalHit()) {
            Announcer.flash(player, ACTION, "crit", Target.entity(event.getTarget()), null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onShieldBlock(LivingShieldBlockEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getBlocked()) {
            Announcer.flash(player, ACTION, "parry", null, null);
        }
    }

    // ---- animals and villagers ------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onInteractEntity(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND) return;
        Entity target = event.getTarget();
        ItemStack stack = player.getMainHandItem();
        String verb = entityVerb(target, stack);
        if (verb != null) Announcer.flash(player, ACTION, verb, Target.entity(target), null);
    }

    /** What right-clicking this creature with this item means, or null to stay silent. */
    private static String entityVerb(Entity target, ItemStack stack) {
        boolean adult = !(target instanceof LivingEntity l) || !l.isBaby();
        if (stack.is(Items.SHEARS) && target instanceof Sheep sheep && sheep.readyForShearing()) return "shear";
        if (stack.is(Items.BUCKET) && adult && (target instanceof Cow || target instanceof Goat)) return "milk";
        if (stack.is(Items.NAME_TAG) && stack.has(DataComponents.CUSTOM_NAME)) return "name";
        if (stack.is(Items.LEAD) && target instanceof Animal) return "leash";
        if (target instanceof Animal animal && !stack.isEmpty() && animal.isFood(stack)) return "feed";
        if (target instanceof AbstractVillager && adult) return "talk";
        return null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTrade(TradeWithVillagerEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "trade", Target.entity(event.getAbstractVillager()), null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTame(AnimalTameEvent event) {
        if (event.getTamer() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "tame", Target.entity(event.getAnimal()), null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBaby(BabyEntitySpawnEvent event) {
        if (event.getCausedByPlayer() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "baby", Target.entity(event.getParentA()), null);
        }
    }

    // ---- farming --------------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBonemeal(BonemealEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player && event.isValidBonemealTarget()) {
            Announcer.flash(player, ACTION, "bonemeal", Target.block(event.getState()), null);
        }
    }

    // ---- armour -----------------------------------------------------------------------------------------

    /**
     * Japanese uses a different verb for each body part: 帽子をかぶる, 服を着る, ズボンをはく, 靴を履く.
     * Taking anything off is 脱ぐ.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEquip(LivingEquipmentChangeEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount < 40) return; // skip login
        EquipmentSlot slot = event.getSlot();
        if (slot.getType() != EquipmentSlot.Type.HUMANOID_ARMOR) return;
        ItemStack from = event.getFrom(), to = event.getTo();
        if (from.getItem() == to.getItem()) return; // only durability changed
        if (!to.isEmpty()) {
            String verb = switch (slot) {
                case HEAD -> "wear_head";
                case CHEST -> "wear_body";
                case LEGS -> "wear_legs";
                default -> "wear_feet";
            };
            Announcer.flash(player, ACTION, verb, Target.item(to), null);
        } else {
            Announcer.flash(player, ACTION, "take_off", Target.item(from), null);
        }
    }

    // ---- workstations -------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onEnchant(PlayerEnchantItemEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "enchant", Target.item(event.getEnchantedItem()), null);
        }
    }

    @SubscribeEvent
    public static void onRepair(AnvilRepairEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "repair", Target.item(event.getOutput()), null);
        }
    }

    @SubscribeEvent
    public static void onBrew(PlayerBrewedPotionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "brew", Target.item(event.getStack()), null);
        }
    }

    // ---- sleep, death, levels ---------------------------------------------------------------------

    @SubscribeEvent
    public static void onWake(PlayerWakeUpEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.clear(player, ACTION, false);
            Announcer.flash(player, ACTION, "wake", null, null);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.isEndConquered()) {
            Announcer.flash(player, SITUATION, "respawn", null, null, true);
        }
    }

    @SubscribeEvent
    public static void onLevelUp(PlayerXpEvent.LevelChange event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getLevels() > 0) {
            Announcer.flash(player, SITUATION, "level_up", null, null);
        }
    }

    // ---- buckets ------------------------------------------------------------------------------------

    /**
     * A bucket click does not tell us what happened (filled? poured? nothing?). So count the buckets
     * in the inventory at the click and compare one tick later.
     */
    private static final Item[] BUCKETS = {Items.BUCKET, Items.WATER_BUCKET, Items.LAVA_BUCKET};
    private static final Map<UUID, int[]> BUCKET_COUNT = new HashMap<>();

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isCreative()) return;
        ItemStack stack = event.getItemStack();
        for (Item bucket : BUCKETS) {
            if (stack.is(bucket)) {
                BUCKET_COUNT.put(player.getUUID(), countBuckets(player));
                return;
            }
        }
    }

    /** Called every tick from LifeListener. */
    static void tick(ServerPlayer player) {
        int[] before = BUCKET_COUNT.remove(player.getUUID());
        if (before == null) return;
        int[] after = countBuckets(player);
        int water = after[1] - before[1], lava = after[2] - before[2];
        if (water > 0) Announcer.flash(player, ACTION, "fill", Target.block(Blocks.WATER.defaultBlockState()), null);
        else if (lava > 0) Announcer.flash(player, ACTION, "fill_lava", null, null);
        else if (water < 0) Announcer.flash(player, ACTION, "pour", Target.block(Blocks.WATER.defaultBlockState()), null);
        else if (lava < 0) Announcer.flash(player, ACTION, "pour", Target.block(Blocks.LAVA.defaultBlockState()), null);
    }

    private static int[] countBuckets(ServerPlayer player) {
        int[] n = new int[BUCKETS.length];
        for (ItemStack s : player.getInventory().items) {
            for (int i = 0; i < BUCKETS.length; i++) if (s.is(BUCKETS[i])) n[i] += s.getCount();
        }
        for (ItemStack s : player.getInventory().offhand) {
            for (int i = 0; i < BUCKETS.length; i++) if (s.is(BUCKETS[i])) n[i] += s.getCount();
        }
        return n;
    }

    static void forget(UUID player) {
        BUCKET_COUNT.remove(player);
    }
}
