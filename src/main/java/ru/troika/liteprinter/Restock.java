package ru.troika.liteprinter;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** Takes resources from placed shulker boxes or from ones carried in the inventory. */
public final class Restock {
    private enum Stage { IDLE, GO, PLACE, OPEN, TAKE, BREAK, PICKUP }

    private final Walker walker;
    private final Map<BlockPos, Set<Item>> known = new HashMap<>();
    private Stage stage = Stage.IDLE;
    private Map<Item, Integer> needed = Map.of();
    private BlockPos box;
    private Set<BlockPos> schematic = Set.of();
    private boolean own;
    private int shulkersBefore;
    private int timer;
    private int wait;
    private int taken;
    private int slot;
    private int walks;
    /** Set when the player has to step in. */
    String error;

    Restock(Walker walker) {
        this.walker = walker;
    }

    boolean active() {
        return stage != Stage.IDLE;
    }

    void reset() {
        stage = Stage.IDLE;
        known.clear();
        error = null;
    }

    private void to(Stage next) {
        stage = next;
        timer = 0;
        wait = 3;
    }

    /** Starts a trip; false if no source of the needed items exists. */
    boolean start(Map<Item, Integer> items, Set<BlockPos> schematic) {
        needed = items;
        walks = 0;
        this.schematic = schematic;
        taken = 0;
        error = null;
        if (Util.freeSlots() < 2) return false;
        if (Config.data.useInventoryShulkers && carriedShulker() >= 0) {
            box = freeSpot(schematic);
            if (box != null) {
                own = true;
                shulkersBefore = shulkers();
                to(Stage.PLACE);
                return true;
            }
        }
        if (Config.data.useNearbyShulkers) {
            BlockPos found = nearby();
            if (found != null) {
                own = false;
                box = found;
                to(Stage.GO);
                return true;
            }
        }
        return false;
    }

    private static boolean isShulker(ItemStack s) {
        return s.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock;
    }

    private int shulkers() {
        int n = 0;
        for (int i = 0; i < 36; i++) if (isShulker(Util.mc().player.getInventory().getItem(i))) n++;
        return n;
    }

    private int carriedShulker() {
        for (int i = 0; i < 36; i++) {
            ItemStack s = Util.mc().player.getInventory().getItem(i);
            if (!isShulker(s)) continue;
            ItemContainerContents contents = s.get(DataComponents.CONTAINER);
            if (contents == null) continue;
            for (ItemStack inside : contents.nonEmptyItems()) {
                if (needed.containsKey(inside.getItem())) return i;
            }
        }
        return -1;
    }

    private BlockPos freeSpot(Set<BlockPos> schematic) {
        BlockPos me = Util.mc().player.blockPosition();
        for (BlockPos p : BlockPos.betweenClosed(me.offset(-3, -1, -3), me.offset(3, 1, 3))) {
            if (schematic.contains(p) || p.distSqr(me) < 2) continue;
            var level = Util.mc().level;
            if (!level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) continue;
            if (!level.getBlockState(p.below()).isSolidRender()) continue;
            if (Util.visibleFace(p.below(), Direction.UP, 0) != null) return p.immutable();
        }
        return null;
    }

    private BlockPos nearby() {
        BlockPos me = Util.mc().player.blockPosition();
        int r = Config.data.shulkerSearchRadius;
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(me.offset(-r, -4, -r), me.offset(r, 4, r))) {
            if (!(Util.mc().level.getBlockState(p).getBlock() instanceof ShulkerBoxBlock)) continue;
            if (schematic.contains(p)) continue; // part of the build, not a supply box
            Set<Item> inside = known.get(p);
            if (inside != null && Collections.disjoint(inside, needed.keySet())) continue;
            double score = p.distSqr(me) + (inside == null ? 10000 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = p.immutable();
            }
        }
        return best;
    }

    private BlockHitResult sight(BlockPos p) {
        for (Direction d : Direction.values()) {
            BlockHitResult hit = Util.visibleFace(p, d, 0);
            if (hit != null) return hit;
        }
        return null;
    }

    private boolean aimAndUse(BlockHitResult hit) {
        float[] a = Util.angles(Util.mc().player.getEyePosition(), hit.getLocation());
        if (!Util.turn(a[0], a[1])) return false;
        Util.mc().gameMode.useItemOn(Util.mc().player, InteractionHand.MAIN_HAND, hit);
        Util.mc().player.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    private void fail(String message) {
        error = message;
        walker.stop();
        stage = Stage.IDLE;
    }

    void tick() {
        LocalPlayer p = Util.mc().player;
        if (wait > 0) {
            wait--;
            return;
        }
        if (++timer > 300) {
            fail("Шалкер: действие не удалось, координаты " + box.toShortString());
            return;
        }
        switch (stage) {
            case GO -> {
                if (walker.active()) {
                    timer = 0; // the walker detects being stuck itself
                    if (!walker.tick()) giveUp();
                } else if (sight(box) != null) {
                    walker.stop();
                    to(Stage.OPEN);
                } else if (!Config.data.autoWalk || ++walks > 5 || !walker.start(n -> n.distSqr(box) <= 6, box, null)) {
                    giveUp();
                }
            }
            case PLACE -> {
                int s = carriedShulker();
                if (!Util.mc().level.getBlockState(box).isAir()) {
                    to(Stage.OPEN);
                } else if (s < 0) {
                    stage = Stage.IDLE;
                } else if (!Util.hold(s)) {
                    wait = 3;
                } else {
                    BlockHitResult hit = Util.visibleFace(box.below(), Direction.UP, 0);
                    if (hit == null) fail("Некуда поставить шалкер");
                    else if (aimAndUse(hit)) wait = 6;
                }
            }
            case OPEN -> {
                if (p.containerMenu instanceof ShulkerBoxMenu) {
                    slot = 0;
                    to(Stage.TAKE);
                    wait = 6;
                    return;
                }
                BlockHitResult hit = sight(box);
                if (hit == null || timer > 100) giveUp();
                else if (aimAndUse(hit)) wait = 15;
            }
            case TAKE -> {
                if (!(p.containerMenu instanceof ShulkerBoxMenu menu)) {
                    to(own ? Stage.BREAK : Stage.IDLE);
                    return;
                }
                Set<Item> left = new HashSet<>();
                for (int i = 0; i < 27; i++) {
                    ItemStack s = menu.getSlot(i).getItem();
                    if (!s.isEmpty()) left.add(s.getItem());
                }
                known.put(box, left);
                while (slot < 27) {
                    ItemStack s = menu.getSlot(slot).getItem();
                    Item item = s.getItem();
                    if (!s.isEmpty() && needed.containsKey(item) && Util.count(item) < needed.get(item)
                            && taken < Config.data.stacksPerTrip && Util.freeSlots() > 1) {
                        Util.mc().gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.QUICK_MOVE, p);
                        taken++;
                        slot++;
                        wait = 3;
                        timer = 0;
                        return;
                    }
                    slot++;
                }
                p.closeContainer();
                to(own ? Stage.BREAK : Stage.IDLE);
                wait = 6;
            }
            case BREAK -> {
                if (Util.mc().level.getBlockState(box).isAir()) {
                    to(Stage.PICKUP);
                    wait = 15;
                    return;
                }
                BlockHitResult hit = sight(box);
                if (hit == null) {
                    fail("Шалкер остался на " + box.toShortString());
                    return;
                }
                for (int i = 0; i < 9; i++) {
                    if (p.getInventory().getItem(i).is(ItemTags.PICKAXES)) {
                        p.getInventory().setSelectedSlot(i);
                        break;
                    }
                }
                float[] a = Util.angles(p.getEyePosition(), hit.getLocation());
                if (Util.turn(a[0], a[1])) {
                    Util.mc().gameMode.continueDestroyBlock(box, hit.getDirection());
                    p.swing(InteractionHand.MAIN_HAND);
                }
            }
            case PICKUP -> {
                if (shulkers() >= shulkersBefore) {
                    walker.stop();
                    stage = Stage.IDLE;
                } else if (walker.active()) {
                    walker.tick();
                } else if (p.position().distanceTo(Vec3.atBottomCenterOf(box)) > 1.2) {
                    walker.start(n -> n.equals(box), box, null);
                }
            }
            case IDLE -> {}
        }
    }

    private void giveUp() {
        walker.stop();
        known.put(box, Set.of());
        stage = own ? Stage.BREAK : Stage.IDLE;
        timer = 0;
    }
}
