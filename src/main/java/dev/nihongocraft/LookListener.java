package dev.nihongocraft;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The "looking at" box: the noun for whatever the crosshair is on, like Jade's tooltip but in
 * Japanese (タンポポ / dandelion). A lasting state in the LOOK line, so it changes only when the
 * thing changes and disappears when you look at the sky.
 *
 * Only for players with the mod: a plain-text client has a single line, and a noun flickering
 * there all the time would push the real sentences away.
 */
final class LookListener {
    private LookListener() {}

    /** Every few ticks is plenty: the eye does not need it faster, and the server saves the ray casts. */
    static final int EVERY_TICKS = 3;

    static void tick(ServerPlayer player) {
        if (!player.connection.hasChannel(SentencePayload.TYPE)) return;
        if (player.isSpectator() || player.isSleeping()) {
            Announcer.clear(player, Announcer.LOOK, false);
            return;
        }
        Target target = lookedAt(player, player.blockInteractionRange());
        if (target == null) {
            Announcer.clear(player, Announcer.LOOK, false);
        } else {
            Announcer.state(player, Announcer.LOOK, "look", target, null);
        }
    }

    /** Item in hand at the last check, to notice when the player scrolls to another slot. */
    private record Held(int slot, ItemStack stack) {}
    private static final Map<UUID, Held> HELD = new HashMap<>();

    /**
     * The held-item label: like vanilla's item name above the hotbar ("Spruce Sapling"), shown for
     * a moment whenever the selected item changes, but as トウヒの苗木 with furigana and translation.
     * Called every tick, since scrolling is fast.
     */
    static void tickHeld(ServerPlayer player) {
        if (!player.connection.hasChannel(SentencePayload.TYPE)) return;
        int slot = player.getInventory().selected;
        ItemStack stack = player.getMainHandItem();
        Held last = HELD.put(player.getUUID(), new Held(slot, stack.copy()));
        if (last == null) return; // just joined: vanilla does not show it either
        boolean changed = last.slot() != slot || !ItemStack.isSameItem(last.stack(), stack);
        if (!changed) return;
        if (stack.isEmpty()) {
            Announcer.flash(player, Announcer.HELD, "look", null, null, true); // unknown verb target: removes it
            return;
        }
        Announcer.flash(player, Announcer.HELD, "look", Target.item(stack), null, true);
    }

    static void forget(UUID player) {
        HELD.remove(player);
    }

    /** What the crosshair is on: the nearest of a block and an entity, within {@code range}. */
    private static Target lookedAt(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F);
        Vec3 end = eye.add(look.scale(range));
        BlockHitResult block = player.level().clip(
                new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (block.getType() != HitResult.Type.MISS) end = block.getLocation();

        AABB box = player.getBoundingBox().expandTowards(look.scale(range)).inflate(1.0);
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, eye, end, box,
                e -> e != player && e.isPickable() && !e.isSpectator() && !e.isInvisible(), eye.distanceToSqr(end));
        if (hit != null) {
            Entity e = hit.getEntity();
            return Target.entity(e);
        }
        if (block.getType() == HitResult.Type.BLOCK) {
            BlockState state = player.level().getBlockState(block.getBlockPos());
            if (!state.isAir()) return Target.block(state);
        }
        return null;
    }
}
