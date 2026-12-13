package dev.nihongocraft;

import static dev.nihongocraft.Announcer.ACTION;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.ItemAbility;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Hands: placing, mining and fighting. LOWEST priority + the default receiveCanceled=false means we
 * stay silent when another mod cancels the action (protection plugins, etc).
 */
@EventBusSubscriber(modid = NihongoCraft.MODID)
public final class ActionListener {
    private ActionListener() {}

    /**
     * NeoForge reports EVERY block an item changes as "placed": a hoe turning dirt into farmland,
     * an axe stripping a log, a bucket of water... So only count it as placing when the player is
     * actually holding that block. Tools are handled in onToolUse.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        BlockState placed = event.getPlacedBlock();
        if (placed.getBlock() instanceof BaseFireBlock
                && (player.getMainHandItem().is(Items.FLINT_AND_STEEL) || player.getMainHandItem().is(Items.FIRE_CHARGE))) {
            Announcer.flash(player, ACTION, "ignite", null, null); // 火をつける
            return;
        }
        if (!holdsBlock(player.getMainHandItem(), placed) && !holdsBlock(player.getOffhandItem(), placed)) return;
        // seeds and saplings are planted, not placed
        boolean plant = placed.is(BlockTags.CROPS) || placed.is(BlockTags.SAPLINGS);
        Announcer.flash(player, ACTION, plant ? "plant" : "place", Target.block(placed), null);
    }

    /** Hoe on dirt, axe on a log, shovel on grass: the tool changes the block. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onToolUse(BlockEvent.BlockToolModificationEvent event) {
        if (event.isSimulated() || !(event.getPlayer() instanceof ServerPlayer player)) return;
        ItemAbility ability = event.getItemAbility();
        if (ability == ItemAbilities.HOE_TILL) {
            Announcer.flash(player, ACTION, "till", null, null);
        } else if (ability == ItemAbilities.AXE_STRIP) {
            Announcer.flash(player, ACTION, "strip", Target.block(event.getState()), null);
        } else if (ability == ItemAbilities.SHOVEL_FLATTEN) {
            Announcer.flash(player, ACTION, "flatten", null, null);
        }
    }

    private static boolean holdsBlock(ItemStack stack, BlockState placed) {
        return stack.getItem() instanceof BlockItem item && item.getBlock() == placed.getBlock();
    }

    /**
     * Mining is a process: the sentence appears when the player STARTS digging and disappears when
     * the block breaks or they stop. (The server learns both from the player's dig packets.)
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDig(PlayerInteractEvent.LeftClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        switch (event.getAction()) {
            case START -> {
                BlockState state = event.getLevel().getBlockState(event.getPos());
                if (state.isAir()) return;
                String tool = toolKind(player.getMainHandItem());
                Announcer.state(player, ACTION, miningVerb(tool, state), Target.block(state), tool);
                DIGGING.put(player.getUUID(), new Dig(event.getPos().immutable(), state, player.tickCount));
            }
            case ABORT -> {
                DIGGING.remove(player.getUUID());
                Announcer.clear(player, ACTION, true);
            }
            default -> { } // STOP: the block is about to break, onBreak clears it
        }
    }

    /** The block a player started digging, to notice when they stop without telling us. */
    private record Dig(BlockPos pos, BlockState state, int since) {}
    private static final Map<UUID, Dig> DIGGING = new HashMap<>();
    private static final Set<String> MINING_VERBS = Set.of("mine", "chop", "dig", "break");
    /** The client swings every tick while digging; this long without a swing means the button is up. */
    private static final int NO_SWING_TICKS = 8;

    /**
     * Called every tick. The client does not always send "stopped digging": combat mods, instant
     * blocks, or looking away while holding the button. So check it ourselves: same block still
     * there, still looked at, arm still swinging.
     */
    static void checkDigging(ServerPlayer player) {
        String verb = Announcer.stateVerb(player, ACTION);
        if (verb == null || !MINING_VERBS.contains(verb)) {
            DIGGING.remove(player.getUUID());
            return;
        }
        Dig dig = DIGGING.get(player.getUUID());
        boolean over;
        if (dig == null) {
            over = true;
        } else {
            boolean changed = player.level().getBlockState(dig.pos()) != dig.state();
            HitResult hit = player.pick(player.blockInteractionRange() + 1.0, 1.0F, false);
            boolean lookedAway = !(hit instanceof BlockHitResult b) || !b.getBlockPos().equals(dig.pos())
                    || mobInFront(player, hit.getLocation()); // the crosshair is on a bear, not on the gravel behind it
            if (player.swinging) LAST_SWING.put(player.getUUID(), player.tickCount);
            int lastSwing = LAST_SWING.getOrDefault(player.getUUID(), dig.since());
            boolean idle = player.tickCount - Math.max(lastSwing, dig.since()) > NO_SWING_TICKS;
            // A block cannot take longer to break than its mining time. If it is still there well
            // after that, the player is not mining it: Better Combat turns a swing at grass into an
            // attack, and the arm keeps swinging at a mob behind it.
            boolean tooLong = player.tickCount - dig.since() > maxDigTicks(player, dig);
            over = changed || lookedAway || idle || tooLong;
        }
        if (over) {
            DIGGING.remove(player.getUUID());
            Announcer.clear(player, ACTION, true);
        }
    }
    private static final Map<UUID, Integer> LAST_SWING = new HashMap<>();

    /** True if some entity stands between the eye and {@code blockHit}. */
    private static boolean mobInFront(ServerPlayer player, Vec3 blockHit) {
        Vec3 eye = player.getEyePosition();
        Vec3 path = blockHit.subtract(eye);
        AABB box = player.getBoundingBox().expandTowards(path).inflate(1.0);
        return ProjectileUtil.getEntityHitResult(player, eye, blockHit, box,
                e -> e != player && e.isPickable() && !e.isSpectator(), eye.distanceToSqr(blockHit)) != null;
    }

    /** Ticks the block needs with the current tool, plus generous slack for lag; unbreakable = forever. */
    private static int maxDigTicks(ServerPlayer player, Dig dig) {
        float perTick = dig.state().getDestroyProgress(player, player.level(), dig.pos());
        if (perTick <= 0f) return Integer.MAX_VALUE;
        double needed = Math.ceil(1.0 / perTick);
        return (int) Math.min(Integer.MAX_VALUE / 2, needed * 1.5 + 10);
    }

    static void forget(UUID player) {
        DIGGING.remove(player);
        LAST_SWING.remove(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) return;
        DIGGING.remove(player.getUUID());
        // Usually the mining state is on screen and simply ends here. If there was none
        // (some mods break blocks directly), show a short message instead.
        if (!Announcer.clear(player, ACTION, true)) {
            String tool = toolKind(player.getMainHandItem());
            Announcer.flash(player, ACTION, miningVerb(tool, event.getState()), Target.block(event.getState()), tool);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            announceHit(player, event.getTarget());
        }
    }

    /**
     * Second way to notice a hit: the damage itself. Combat mods (Better Combat, ...) may hit through
     * their own code, but the target still takes melee damage from the player.
     * Same sentence as onAttack, so when both fire it is simply shown once.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamageDealt(LivingDamageEvent.Post event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player
                && event.getSource().getDirectEntity() == player  // melee, not an arrow
                && event.getEntity() != player) {
            announceHit(player, event.getEntity());
        }
    }

    private static void announceHit(ServerPlayer player, Entity target) {
        String tool = toolKind(player.getMainHandItem());
        if (target == null || !target.isAlive()) return; // the kill sentence (倒す) takes over
        String verb = tool.equals("sword") || tool.equals("axe") ? "slash" : "hit";
        Announcer.flash(player, ACTION, verb, Target.entity(target), tool);
    }

    /** pickaxe on stone = mine, axe on wood = chop, shovel on dirt = dig, anything else = break. */
    static String miningVerb(String tool, BlockState state) {
        // a ripe crop is harvested, whatever is in the hand
        if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) return "harvest";
        return switch (tool) {
            case "pickaxe" -> state.is(BlockTags.MINEABLE_WITH_PICKAXE) ? "mine" : "break";
            case "axe" -> state.is(BlockTags.MINEABLE_WITH_AXE) ? "chop" : "break";
            case "shovel" -> state.is(BlockTags.MINEABLE_WITH_SHOVEL) ? "dig" : "break";
            default -> "break";
        };
    }

    /** Matches the keys of "tools" in dictionary.json. Non-tool items count as bare hands. */
    static String toolKind(ItemStack stack) {
        if (stack.is(ItemTags.PICKAXES)) return "pickaxe";
        if (stack.is(ItemTags.AXES)) return "axe";
        if (stack.is(ItemTags.SHOVELS)) return "shovel";
        if (stack.is(ItemTags.SWORDS)) return "sword";
        if (stack.is(ItemTags.HOES)) return "hoe";
        return "hand";
    }
}
