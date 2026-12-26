package ru.troika.liteprinter;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** Puts the contents recorded in the schematic into chests, barrels, hoppers and the like. */
public final class Filler {
    private final Walker walker;
    private final Set<BlockPos> pending = new LinkedHashSet<>();
    private final Set<BlockPos> finished = new HashSet<>();
    final Map<Item, Integer> missing = new HashMap<>();
    private BlockPos current;
    private int timer;
    private int wait;

    Filler(Walker walker) {
        this.walker = walker;
    }

    void reset() {
        pending.clear();
        finished.clear();
        missing.clear();
        current = null;
    }

    void add(BlockPos pos, BlockGetter schematic) {
        if (!finished.contains(pos) && schematic.getBlockEntity(pos) instanceof Container c && !c.isEmpty()) pending.add(pos);
    }

    int left() {
        return pending.size();
    }

    boolean busy() {
        return current != null;
    }

    private void done(boolean success) {
        if (success) {
            pending.remove(current);
            finished.add(current);
        }
        walker.stop();
        current = null;
    }

    /** Returns false when no container can be worked on. */
    boolean tick() {
        LocalPlayer p = Util.mc().player;
        var level = Util.mc().level;
        BlockGetter schematic = Schematic.world();
        if (schematic == null) return false;
        if (current == null) {
            missing.clear();
            Vec3 eye = p.getEyePosition();
            for (BlockPos pos : pending.stream().sorted(Comparator.comparingDouble(b -> Vec3.atCenterOf(b).distanceToSqr(eye))).toList()) {
                if (!(level.getBlockEntity(pos) instanceof Container)) continue;
                if (!(schematic.getBlockEntity(pos) instanceof Container want)) continue;
                boolean have = false;
                for (int i = 0; i < want.getContainerSize(); i++) {
                    ItemStack s = want.getItem(i);
                    if (s.isEmpty()) continue;
                    if (Util.findSlot(s.getItem()) >= 0) have = true;
                    else missing.merge(s.getItem(), s.getCount(), Integer::sum);
                }
                if (have) {
                    current = pos;
                    timer = 0;
                    wait = 0;
                    return true;
                }
            }
            return false;
        }
        if (wait > 0) {
            wait--;
            return true;
        }
        AbstractContainerMenu menu = p.containerMenu;
        if (menu == p.inventoryMenu) {
            if (walker.active()) {
                if (!walker.tick()) giveUp();
                return true;
            }
            BlockHitResult hit = Util.anyFace(current);
            if (hit == null) {
                BlockPos goal = current;
                if (!Config.data.autoWalk || !walker.start(n -> n.distSqr(goal) <= 6, goal, null)) giveUp();
                return true;
            }
            if (++timer > 100) {
                giveUp();
                return true;
            }
            float[] a = Util.angles(p.getEyePosition(), hit.getLocation());
            if (Util.turn(a[0], a[1])) {
                Util.mc().gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
                wait = 12;
                timer += 12;
            }
            return true;
        }
        if (!(schematic.getBlockEntity(current) instanceof Container want) || ++timer > 1200) {
            p.closeContainer();
            giveUp();
            return true;
        }
        // In a double chest the "right" half comes first.
        int offset = level.getBlockState(current).toString().contains("type=left") ? 27 : 0;
        int own = menu.slots.size() - 36;
        for (int i = 0; i < want.getContainerSize() && i + offset < own; i++) {
            ItemStack needed = want.getItem(i);
            if (needed.isEmpty()) continue;
            ItemStack there = menu.getSlot(i + offset).getItem();
            if (!there.isEmpty() && (!ItemStack.isSameItemSameComponents(there, needed) || there.getCount() >= needed.getCount())) continue;
            for (int s = own; s < menu.slots.size(); s++) {
                if (!ItemStack.isSameItemSameComponents(menu.getSlot(s).getItem(), needed)) continue;
                move(menu, s, i + offset, needed.getCount() - there.getCount());
                wait = 3;
                return true;
            }
        }
        p.closeContainer();
        done(true);
        return true;
    }

    private void move(AbstractContainerMenu menu, int from, int to, int amount) {
        var mode = Util.mc().gameMode;
        var p = Util.mc().player;
        int have = menu.getSlot(from).getItem().getCount();
        mode.handleInventoryMouseClick(menu.containerId, from, 0, ClickType.PICKUP, p);
        if (amount >= have) {
            mode.handleInventoryMouseClick(menu.containerId, to, 0, ClickType.PICKUP, p);
        } else {
            for (int n = 0; n < amount; n++) mode.handleInventoryMouseClick(menu.containerId, to, 1, ClickType.PICKUP, p);
        }
        if (!menu.getCarried().isEmpty()) mode.handleInventoryMouseClick(menu.containerId, from, 0, ClickType.PICKUP, p);
    }

    private void giveUp() {
        pending.remove(current);
        done(false);
    }
}
