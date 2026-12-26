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
    /** What each container still lacks. */
    private final Map<BlockPos, List<ItemStack>> lacking = new HashMap<>();
    private int failed;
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
        lacking.clear();
        failed = 0;
        current = null;
    }

    void add(BlockPos pos, BlockGetter schematic) {
        if (finished.contains(pos) || !(schematic.getBlockEntity(pos) instanceof Container c) || c.isEmpty()) return;
        if (!pending.add(pos)) return;
        List<ItemStack> stacks = new ArrayList<>();
        for (int i = 0; i < c.getContainerSize(); i++) if (!c.getItem(i).isEmpty()) stacks.add(c.getItem(i).copy());
        lacking.put(pos, stacks);
    }

    int left() {
        return pending.size() + failed;
    }

    boolean busy() {
        return current != null;
    }

    private void done() {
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
                boolean have = false;
                for (ItemStack s : lacking.get(pos)) {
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
                if (++timer > 5) giveUp();
                else if (!Config.data.autoWalk || !walker.start(n -> n.distSqr(goal) <= 6, goal, null)) giveUp();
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
        List<ItemStack> left = new ArrayList<>();
        boolean blocked = false;
        for (int i = 0; i < want.getContainerSize(); i++) {
            ItemStack needed = want.getItem(i);
            if (needed.isEmpty()) continue;
            if (i + offset >= own) {
                blocked = true;
                continue;
            }
            ItemStack there = menu.getSlot(i + offset).getItem();
            if (!there.isEmpty() && !ItemStack.isSameItemSameComponents(there, needed)) {
                blocked = true;
                continue;
            }
            if (there.getCount() >= needed.getCount()) continue;
            for (int s = own; s < menu.slots.size(); s++) {
                if (!ItemStack.isSameItemSameComponents(menu.getSlot(s).getItem(), needed)) continue;
                move(menu, s, i + offset, needed.getCount() - there.getCount());
                wait = 3;
                return true;
            }
            // Not in the inventory in exactly this form.
            if (Util.findSlot(needed.getItem()) >= 0) blocked = true;
            else left.add(needed.copyWithCount(needed.getCount() - there.getCount()));
        }
        p.closeContainer();
        if (left.isEmpty()) {
            pending.remove(current);
            finished.add(current);
            if (blocked) failed++;
        } else {
            lacking.put(current, left);
        }
        done();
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
        failed++;
        done();
    }
}
