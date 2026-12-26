package ru.troika.liteprinter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class Util {
    static Minecraft mc() {
        return Minecraft.getInstance();
    }

    static void say(String text) {
        if (mc().player != null) mc().player.displayClientMessage(Component.literal("§b[LitePrinter]§r " + text), false);
    }

    static float[] angles(Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        float yaw = (float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f;
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        return new float[] { Mth.wrapDegrees(yaw), pitch };
    }

    /** Turns the camera towards the angles; true once it points there. */
    static boolean turn(float yaw, float pitch) {
        LocalPlayer p = mc().player;
        float dy = Mth.wrapDegrees(yaw - p.getYRot());
        float dp = pitch - p.getXRot();
        if (Config.data.smoothCamera) {
            float max = Config.data.cameraSpeed;
            float sy = Mth.clamp(dy * 0.5f, -max, max);
            float sp = Mth.clamp(dp * 0.5f, -max, max);
            if (Math.abs(dy) < 1.5f) sy = dy;
            if (Math.abs(dp) < 1.5f) sp = dp;
            p.setYRot(p.getYRot() + sy);
            p.setXRot(p.getXRot() + sp);
            return Math.abs(dy - sy) < 0.5f && Math.abs(dp - sp) < 0.5f;
        }
        p.setYRot(p.getYRot() + dy);
        p.setXRot(pitch);
        return true;
    }

    /** The point on the given face, if the player can really see and reach it. */
    static BlockHitResult visibleFace(BlockPos block, Direction face, double yOffset) {
        LocalPlayer p = mc().player;
        Vec3 eye = p.getEyePosition();
        Vec3 point = Vec3.atCenterOf(block).add(face.getStepX() * 0.5, face.getStepY() * 0.5 + yOffset, face.getStepZ() * 0.5);
        if (eye.distanceTo(point) > Config.data.radius) return null;
        Vec3 past = point.add(point.subtract(eye).normalize().scale(0.05));
        BlockHitResult hit = mc().level.clip(new ClipContext(eye, past, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(block) || hit.getDirection() != face) return null;
        return hit;
    }

    /** Any visible face of a block. */
    static BlockHitResult anyFace(BlockPos block) {
        for (Direction d : Direction.values()) {
            BlockHitResult hit = visibleFace(block, d, 0);
            if (hit != null) return hit;
        }
        return null;
    }

    static String id(net.minecraft.world.level.block.Block block) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    static void releaseKeys() {
        var o = mc().options;
        o.keyUp.setDown(false);
        o.keyDown.setDown(false);
        o.keyJump.setDown(false);
        o.keyShift.setDown(false);
    }

    static int findSlot(Item item) {
        for (int i = 0; i < 36; i++) {
            if (mc().player.getInventory().getItem(i).is(item)) return i;
        }
        return -1;
    }

    static int freeSlots() {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            if (mc().player.getInventory().getItem(i).isEmpty()) n++;
        }
        return n;
    }

    static int count(Item item) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc().player.getInventory().getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    /** Puts the item from the given inventory slot into the hand; false if another tick is needed. */
    static boolean hold(int slot) {
        LocalPlayer p = mc().player;
        if (slot < 9) {
            p.getInventory().setSelectedSlot(slot);
            return true;
        }
        mc().gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, slot,
                p.getInventory().getSelectedSlot(), net.minecraft.world.inventory.ClickType.SWAP, p);
        return false;
    }
}
