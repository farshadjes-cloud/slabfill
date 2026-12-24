package slabfill;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Fills a selected area with slabs. It never breaks blocks. */
public class SlabFill implements ClientModInitializer {
    private static final int MAX_BLOCKS = 4096;
    private static final int DELAY_TICKS = 4;

    private KeyMapping cornerKey, runKey, halfKey;
    private BlockPos first, second, goal;
    private boolean running, top;
    private Item slab;
    private int cooldown, ticks, idle;
    private boolean walking;

    @Override
    public void onInitializeClient() {
        cornerKey = key("key.slabfill.corner", "key.keyboard.g");
        runKey = key("key.slabfill.run", "key.keyboard.h");
        halfKey = key("key.slabfill.half", "key.keyboard.j");
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private static KeyMapping key(String name, String def) {
        InputConstants.Key k = InputConstants.getKey(def);
        return KeyMappingHelper.registerKeyMapping(
                new KeyMapping(name, k.getType(), k.getValue(), KeyMapping.Category.MISC));
    }

    private void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            release(mc);
            running = false;
            first = second = null;
            return;
        }
        while (cornerKey.consumeClick()) pickCorner(mc);
        while (halfKey.consumeClick()) {
            top = !top;
            say(mc, top ? "Top slabs" : "Bottom slabs");
        }
        while (runKey.consumeClick()) toggle(mc);

        if (first != null && ticks++ % 10 == 0) {
            mark(mc, first);
            if (second != null) {
                mark(mc, second);
                mark(mc, new BlockPos(first.getX(), first.getY(), second.getZ()));
                mark(mc, new BlockPos(second.getX(), first.getY(), first.getZ()));
            }
        }
        if (running && ++idle > 200) {
            running = false;
            say(mc, "Stuck, stopped. Move closer and press H");
        }
        if (!running) {
            release(mc);
            return;
        }
        walk(mc);
        if (cooldown-- > 0) return;
        if (!holdSlab(mc)) {
            running = false;
            say(mc, "Out of slabs, stopped");
            return;
        }
        boolean left = false;
        for (BlockPos pos : BlockPos.betweenClosed(first, second)) {
            if (!mc.level.getBlockState(pos).canBeReplaced()) continue;
            left = true;
            if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 4.5) continue;
            if (place(mc, pos.immutable())) {
                cooldown = DELAY_TICKS;
                idle = 0;
                return;
            }
        }
        if (!left) {
            running = false;
            say(mc, "Area filled");
        }
    }

    /** Walks to one gap at a time, and only turns when the gap is clearly to one side. */
    private void walk(Minecraft mc) {
        Vec3 me = mc.player.position();
        if (goal == null || !mc.level.getBlockState(goal).canBeReplaced()) {
            goal = null;
            double best = Double.MAX_VALUE;
            for (BlockPos pos : BlockPos.betweenClosed(first, second)) {
                if (!mc.level.getBlockState(pos).canBeReplaced()) continue;
                // Ignore gaps too far above or below to reach from this floor.
                if (pos.getY() - me.y > 3 || me.y - pos.getY() > 2) continue;
                double d = Vec3.atCenterOf(pos).distanceTo(me);
                if (d < best) {
                    best = d;
                    goal = pos.immutable();
                }
            }
        }
        release(mc);
        if (goal == null) return;
        double dx = goal.getX() + 0.5 - me.x;
        double dz = goal.getZ() + 0.5 - me.z;
        double flat = Math.hypot(dx, dz);
        walking = true;
        mc.options.keyShift.setDown(true);
        if (flat > 1.0) mc.player.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
        if (flat > 3.0) mc.options.keyUp.setDown(true);
        else if (flat < 1.3) mc.options.keyDown.setDown(true);
    }

    private void release(Minecraft mc) {
        if (!walking) return;
        walking = false;
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyShift.setDown(false);
    }

    private void pickCorner(Minecraft mc) {
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            say(mc, "Look at a block");
            return;
        }
        BlockPos pos = hit.getBlockPos().relative(hit.getDirection());
        running = false;
        if (first == null || second != null) {
            first = pos;
            second = null;
            say(mc, "Corner 1 set");
            return;
        }
        long size = (Math.abs(pos.getX() - first.getX()) + 1L)
                * (Math.abs(pos.getY() - first.getY()) + 1L)
                * (Math.abs(pos.getZ() - first.getZ()) + 1L);
        if (size > MAX_BLOCKS) {
            say(mc, "Area too big (max " + MAX_BLOCKS + ")");
            return;
        }
        second = pos;
        say(mc, "Corner 2 set. Hold a slab and press H");
    }

    private void toggle(Minecraft mc) {
        if (running) {
            running = false;
            say(mc, "Stopped");
            return;
        }
        ItemStack held = mc.player.getMainHandItem();
        if (second == null || !isSlab(held)) {
            say(mc, "Set 2 corners and hold a slab first");
            return;
        }
        slab = held.getItem();
        running = true;
        idle = 0;
        goal = null;
        say(mc, "Filling. Press H to stop");
    }

    private static boolean isSlab(ItemStack stack) {
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof SlabBlock;
    }

    /** Keeps the chosen slab in hand, switching to another hotbar stack when one runs out. */
    private boolean holdSlab(Minecraft mc) {
        if (mc.player.getMainHandItem().is(slab)) return true;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(slab)) {
                mc.player.getInventory().setSelectedSlot(i);
                return true;
            }
        }
        return false;
    }

    private boolean place(Minecraft mc, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            BlockPos support = pos.relative(dir);
            BlockState state = mc.level.getBlockState(support);
            Direction face = dir.getOpposite();
            boolean side = face.getAxis().isHorizontal();
            // Skip air, and chests and the like that would open on click.
            if (state.canBeReplaced() || state.hasBlockEntity()) continue;
            // A bottom slab wanted under a ceiling, or top slab on a floor, would land wrong.
            if (face == (top ? Direction.UP : Direction.DOWN)) continue;
            // Skip clicks that would turn a neighbouring slab into a double slab.
            if (state.getBlock() instanceof SlabBlock) {
                SlabType type = state.getValue(SlabBlock.TYPE);
                if (type == SlabType.BOTTOM && (face == Direction.UP || side && top)) continue;
                if (type == SlabType.TOP && (face == Direction.DOWN || side && !top)) continue;
            }
            double y = side ? pos.getY() + (top ? 0.75 : 0.25)
                            : pos.getY() + (face == Direction.UP ? 0.0 : 1.0);
            Vec3 point = new Vec3(pos.getX() + 0.5 + dir.getStepX() * 0.5, y,
                                  pos.getZ() + 0.5 + dir.getStepZ() * 0.5);
            BlockHitResult hit = new BlockHitResult(point, face, support, false);
            if (mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit).consumesAction()) {
                return true;
            }
        }
        return false;
    }

    private static void mark(Minecraft mc, BlockPos p) {
        mc.level.addParticle(ParticleTypes.END_ROD, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 0, 0, 0);
    }

    private static void say(Minecraft mc, String text) {
        mc.player.sendOverlayMessage(Component.literal("[SlabFill] " + text));
    }
}
