package dev.nihongocraft;

import static dev.nihongocraft.Announcer.ACTION;
import static dev.nihongocraft.Announcer.ENVIRONMENT;
import static dev.nihongocraft.Announcer.MOVE;
import static dev.nihongocraft.Announcer.SITUATION;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.CanPlayerSleepEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.ItemFishedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Body and everyday actions: moving, jumping, eating, crafting, swinging, opening things...
 *
 * Everything runs on the server, so client animation mods (Touch'n Motion, Punchy, Better Combat)
 * do not change what is detected.
 */
@EventBusSubscriber(modid = NihongoCraft.MODID)
public final class LifeListener {
    private LifeListener() {}

    /** Tick of an arm swing that still has to be announced (see onTick). */
    private static final Map<UUID, Integer> PENDING_SWING = new HashMap<>();

    // ---- movement: a lasting state in the MOVE line, recomputed every tick ------------------------

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        updateMovement(player);
        endFinishedActions(player);
        ActionListener.checkDigging(player);
        ActivityListener.tick(player);
        announcePendingSwing(player);
        // spread the slower checks over different ticks for different players
        int tick = player.server.getTickCount() + (player.getId() & 31);
        if (tick % 5 == 0) updateSituation(player);
        if (tick % 20 == 0) updateEnvironment(player);
        if (tick % LookListener.EVERY_TICKS == 0) LookListener.tick(player);
        LookListener.tickHeld(player);
        Announcer.tick(player);
    }

    // ---- situation: what is happening TO the player (top left) ------------------------------------

    /** Most urgent first. Lasts as long as the condition does. */
    private static void updateSituation(ServerPlayer player) {
        LivingEntity attacker = player.getLastHurtByMob();
        boolean attacked = attacker != null && attacker.isAlive()
                && player.tickCount - player.getLastHurtByMobTimestamp() < 60;
        if (player.isOnFire() && !player.fireImmune()) {
            Announcer.state(player, SITUATION, "sit_burning", null, null);
        } else if (player.isUnderWater() && player.getAirSupply() < player.getMaxAirSupply() / 3) {
            Announcer.state(player, SITUATION, "sit_drowning", null, null);
        } else if (attacked) {
            Announcer.state(player, SITUATION, "sit_attacked", Target.entity(attacker), null); // ゾンビに攻撃されている
        } else if (player.hasEffect(MobEffects.POISON) || player.hasEffect(MobEffects.WITHER)) {
            Announcer.state(player, SITUATION, "sit_poison", null, null);
        } else if (player.getTicksFrozen() > 0) {
            Announcer.state(player, SITUATION, "sit_freezing", null, null);
        } else if (player.getHealth() <= 6 && !player.isCreative()) {
            Announcer.state(player, SITUATION, "sit_low_hp", null, null);
        } else if (player.getFoodData().getFoodLevel() <= 6 && !player.isCreative()) {
            Announcer.state(player, SITUATION, "sit_hungry", null, null);
        } else {
            Announcer.clear(player, SITUATION, false);
        }
    }

    // ---- environment: time, weather, place (top right) -------------------------------------------

    private static void updateEnvironment(ServerPlayer player) {
        Level level = player.level();
        BlockPos pos = player.blockPosition();
        if (level.dimension() == Level.NETHER) {
            Announcer.state(player, ENVIRONMENT, "env_nether", null, null);
            return;
        }
        if (level.dimension() == Level.END) {
            Announcer.state(player, ENVIRONMENT, "env_end", null, null);
            return;
        }
        // deep underground with no daylight at all: a cave
        if (pos.getY() < level.getSeaLevel() - 8 && level.getBrightness(LightLayer.SKY, pos) == 0) {
            Announcer.state(player, ENVIRONMENT, "env_cave", null, null);
            return;
        }
        Target time = new Target(false, timeOfDay(level.getDayTime()), null);
        BlockPos above = pos.above();
        String verb;
        if (level.isThundering() && level.isRainingAt(above)) {
            verb = "env_thunder";
        } else if (level.isRaining() && level.canSeeSky(above)
                && level.getBiome(pos).value().getPrecipitationAt(pos) == Biome.Precipitation.SNOW) {
            verb = "env_snow";
        } else if (level.isRainingAt(above)) {
            verb = "env_rain";
        } else {
            verb = "env_time";
        }
        Announcer.state(player, ENVIRONMENT, verb, time, null);
    }

    /** Minecraft day: 0 = sunrise, 6000 = noon, 12000 = sunset, 18000 = midnight. */
    private static String timeOfDay(long dayTime) {
        long t = Math.floorMod(dayTime, 24000L);
        if (t < 1000) return "_time_morning";
        if (t < 11000) return "_time_day";
        if (t < 13000) return "_time_evening";
        if (t < 23000) return "_time_night";
        return "_time_dawn";
    }

    /** Smoothed horizontal speed (blocks per tick) and the last position it was measured from. */
    private record Motion(double x, double z, double speed) {}
    private static final Map<UUID, Motion> MOTION = new HashMap<>();
    /** Walking is about 0.21 blocks/tick, sneaking 0.065. */
    private static final double WALK_SPEED = 0.08;

    private static double speed(ServerPlayer player) {
        Motion last = MOTION.get(player.getUUID());
        double x = player.getX(), z = player.getZ();
        double speed = 0;
        if (last != null) {
            double moved = Math.min(1.0, Math.hypot(x - last.x(), z - last.z())); // teleports would spike it
            speed = last.speed() * 0.6 + moved * 0.4; // smooth out lag and stops between steps
        }
        MOTION.put(player.getUUID(), new Motion(x, z, speed));
        return speed;
    }

    private static void updateMovement(ServerPlayer player) {
        boolean moving = speed(player) > WALK_SPEED;
        if (player.isFallFlying()) {
            Announcer.state(player, MOVE, "glide", null, null);
        } else if (player.getVehicle() != null) {
            Announcer.state(player, MOVE, "ride", Target.entity(player.getVehicle()), null);
        } else if (player.getAbilities().flying) {
            Announcer.state(player, MOVE, "fly", null, null);
        } else if (player.isUnderWater() && !player.onGround()) {
            Announcer.state(player, MOVE, "dive", null, null);
        } else if (player.isInWater() && !player.onGround()) {
            // Floating or swimming. Pressing space here rises to the surface; that is not a jump.
            Announcer.state(player, MOVE, "swim", null, null);
        } else if (player.onClimbable() && !player.onGround()) {
            Announcer.state(player, MOVE, "climb", null, null);
        } else if (player.isVisuallyCrawling()) {
            Announcer.state(player, MOVE, "crawl", null, null);
        } else if (player.isSprinting()) {
            Announcer.state(player, MOVE, "sprint", null, null);
        } else if (player.isShiftKeyDown()) {
            Announcer.state(player, MOVE, "sneak", null, null);
        } else if (moving && player.isInWater()) {
            Announcer.state(player, MOVE, "wade", null, null);
        } else if (moving && (player.onGround() || player.fallDistance < 1.5F)) {
            // also while in the air from a jump, so it reads 歩きながらジャンプする
            Announcer.state(player, MOVE, "walk", null, null);
        } else {
            Announcer.clear(player, MOVE, false);
        }
    }

    /** Safety net: lasting hand actions that end without an event we can rely on. */
    private static void endFinishedActions(ServerPlayer player) {
        String verb = Announcer.stateVerb(player, ACTION);
        if (verb == null) return;
        boolean over = switch (verb) {
            case "eat", "drink", "draw", "aim", "aim_at", "block", "load_crossbow", "ready_trident",
                 "spyglass", "horn", "brush" -> !player.isUsingItem();
            case "sleep" -> !player.isSleeping();
            case "cast" -> player.fishing == null;
            default -> false;
        };
        if (over) {
            Announcer.clear(player, ACTION, false);
        } else if (verb.equals("draw") || verb.startsWith("aim")) {
            updateAim(player);
        }
    }

    /** Ticks of drawing until the bow is fully pulled back (vanilla: 20). */
    private static final int FULL_DRAW = 20;

    /**
     * 弓を引く while pulling; once fully drawn, 狙いを定める, or ゾンビを狙う when a creature is
     * in the sights.
     */
    private static void updateAim(ServerPlayer player) {
        if (player.getTicksUsingItem() < FULL_DRAW || player.tickCount % 4 != 0) return;
        LivingEntity target = lookedAtCreature(player, 48);
        if (target != null) {
            Announcer.state(player, ACTION, "aim_at", Target.entity(target), null);
        } else {
            Announcer.state(player, ACTION, "aim", null, null);
        }
    }

    /** The living thing in the player's crosshair, up to {@code range} blocks, not behind walls. */
    private static LivingEntity lookedAtCreature(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F);
        Vec3 end = eye.add(look.scale(range));
        BlockHitResult wall = player.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (wall.getType() != HitResult.Type.MISS) end = wall.getLocation();
        AABB box = player.getBoundingBox().expandTowards(look.scale(range)).inflate(1.0);
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, eye, end, box,
                e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator() && e != player,
                eye.distanceToSqr(end));
        return hit != null && hit.getEntity() instanceof LivingEntity l ? l : null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onJump(LivingEvent.LivingJumpEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        // Rising in water, climbing a ladder or hopping on a horse is not "jumping".
        if (player.isInWater() || player.isInLava() || player.onClimbable()
                || player.isPassenger() || player.getAbilities().flying) return;
        Announcer.flash(player, MOVE, "jump", null, null); // becomes 走りながらジャンプする while running
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onFall(LivingFallEvent event) {
        // 3 blocks is where fall damage starts; shorter hops are just walking down.
        if (event.getEntity() instanceof ServerPlayer player && event.getDistance() >= 3.0F) {
            Announcer.flash(player, MOVE, "fall", null, null);
        }
    }

    // ---- swinging --------------------------------------------------------------------------------

    /** Vanilla clients: NeoForge fires this on the server for every arm-swing packet. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onSwing(PlayerInteractEvent.LeftClickEmpty event) {
        if (event.getEntity() instanceof ServerPlayer player) markSwing(player);
    }

    /** Also called when a modded client reports an attack click into the air ({@link SwingPayload}). */
    public static void markSwing(ServerPlayer player) {
        PENDING_SWING.putIfAbsent(player.getUUID(), player.server.getTickCount());
    }

    /**
     * A swing also happens when hitting, mining, placing or opening a door, and those have their own
     * sentence. So a swing waits two ticks and is only shown if nothing else was announced meanwhile:
     * what is left is "just swinging the weapon".
     */
    private static void announcePendingSwing(ServerPlayer player) {
        UUID id = player.getUUID();
        Integer swing = PENDING_SWING.get(id);
        if (swing == null || player.server.getTickCount() - swing < 2) return;
        PENDING_SWING.remove(id);
        String tool = ActionListener.toolKind(player.getMainHandItem());
        // "手を振る" means waving, so an empty hand is not announced.
        if (!tool.equals("hand") && !Announcer.announcedSince(id, swing)) {
            Announcer.flash(player, ACTION, "swing", null, tool);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        PENDING_SWING.remove(id);
        Announcer.forget(id);
        ActionListener.forget(id);
        ActivityListener.forget(id);
        LookListener.forget(id);
        MOTION.remove(id);
    }

    // ---- life --------------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onHurt(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player
                && event.getNewDamage() > 0
                && !event.getSource().is(DamageTypeTags.IS_FALL)) { // falling has its own sentence
            // something happened TO the player: situation box
            DamageSource source = event.getSource();
            if (source.is(DamageTypeTags.IS_EXPLOSION)) {
                Announcer.flash(player, SITUATION, "explosion", null, null);
            } else if (source.is(DamageTypeTags.IS_PROJECTILE) && source.getEntity() instanceof LivingEntity shooter
                    && shooter != player) {
                Announcer.flash(player, SITUATION, "shot_by", Target.entity(shooter), null); // スケルトンに撃たれる
            } else if (source.is(DamageTypes.CACTUS) || source.is(DamageTypes.SWEET_BERRY_BUSH)) {
                Announcer.flash(player, SITUATION, "thorn", null, null);
            } else {
                // hidden while "攻撃されている" is shown (background priority)
                Announcer.flash(player, SITUATION, "hurt", null, null);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.clear(player, ACTION, false);
            Announcer.clear(player, SITUATION, false);
            Announcer.flash(player, SITUATION, "die", null, null, true);
        }
    }

    /** Eating, drinking, drawing a bow and holding up a shield last as long as the button is held. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onUseStart(LivingEntityUseItemEvent.Start event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack stack = event.getItem();
        switch (stack.getUseAnimation()) {
            case EAT -> Announcer.state(player, ACTION, "eat", Target.item(stack), null);
            case DRINK -> Announcer.state(player, ACTION, "drink", Target.item(stack), null);
            case BOW -> Announcer.state(player, ACTION, "draw", null, null);
            case BLOCK -> Announcer.state(player, ACTION, "block", null, null);
            case CROSSBOW -> Announcer.state(player, ACTION, "load_crossbow", null, null);
            case SPEAR -> Announcer.state(player, ACTION, "ready_trident", null, null);
            case SPYGLASS -> Announcer.state(player, ACTION, "spyglass", null, null);
            case TOOT_HORN -> Announcer.state(player, ACTION, "horn", null, null);
            case BRUSH -> Announcer.state(player, ACTION, "brush", null, null);
            default -> { }
        }
    }

    @SubscribeEvent
    public static void onUseStop(LivingEntityUseItemEvent.Stop event) {
        if (event.getEntity() instanceof ServerPlayer player) Announcer.clear(player, ACTION, false);
    }

    @SubscribeEvent
    public static void onUseFinish(LivingEntityUseItemEvent.Finish event) {
        // Finished eating: the sentence goes away, as the action is over.
        if (event.getEntity() instanceof ServerPlayer player) Announcer.clear(player, ACTION, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBow(ArrowLooseEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.clear(player, ACTION, false);
            Announcer.flash(player, ACTION, "shoot", null, null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onSleep(CanPlayerSleepEvent event) {
        // getProblem() is null when nothing prevents the player from sleeping.
        if (event.getEntity() instanceof ServerPlayer player && event.getProblem() == null) {
            Announcer.state(player, ACTION, "sleep", null, null);
        }
    }

    // ---- items -------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCraft(PlayerEvent.ItemCraftedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "craft", Target.item(event.getCrafting()), null);
        }
    }

    @SubscribeEvent
    public static void onSmelt(PlayerEvent.ItemSmeltedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "smelt", Target.item(event.getSmelting()), null);
        }
    }

    @SubscribeEvent
    public static void onPickup(ItemEntityPickupEvent.Post event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "pickup", Target.item(event.getOriginalStack()), null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onToss(ItemTossEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            Announcer.flash(player, ACTION, "drop", Target.item(event.getEntity().getItem()), null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onFished(ItemFishedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.getDrops().isEmpty()) {
            Announcer.clear(player, ACTION, false); // the line is out of the water: 釣り糸を垂らす ends
            Announcer.flash(player, ACTION, "fish", Target.item(event.getDrops().get(0)), null);
        }
    }

    // ---- world interaction ---------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND) return;
        // Sneaking with an item in hand places a block instead of using the block.
        if (player.isShiftKeyDown() && !player.getMainHandItem().isEmpty()) return;
        BlockState state = event.getLevel().getBlockState(event.getPos());
        String verb = interactionVerb(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(), state);
        if (verb != null) {
            Announcer.flash(player, ACTION, verb, Target.block(state), null);
        }
    }

    /** Which sentence a right-click on a block gets, or null if it should stay silent. */
    private static String interactionVerb(String block, BlockState state) {
        if (block.equals("lever") || block.endsWith("_button")) return "press";
        if (block.endsWith("_door") || block.endsWith("_trapdoor") || block.endsWith("_fence_gate")) {
            // the click flips it: an open door gets closed (iron doors do not react to hands)
            if (block.startsWith("iron_")) return null;
            return state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN) ? "close" : "open";
        }
        if (block.endsWith("chest") || block.equals("barrel") || block.endsWith("shulker_box")) return "open";
        if (block.equals("sweet_berry_bush") && state.getValue(BlockStateProperties.AGE_3) >= 2) return "pick_berries";
        return switch (block) {
            case "crafting_table", "furnace", "blast_furnace", "smoker", "anvil", "chipped_anvil", "damaged_anvil",
                 "enchanting_table", "brewing_stand", "grindstone", "smithing_table", "stonecutter", "loom",
                 "cartography_table" -> "use";
            case "bell" -> "ring";
            case "note_block" -> "play_note";
            case "lectern" -> state.getValue(BlockStateProperties.HAS_BOOK) ? "read" : null;
            case "cake" -> "eat_cake";
            default -> null;
        };
    }
}
