package ru.troika.liteprinter;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public final class Builder {
    public static final Builder INSTANCE = new Builder();
    private static final int SCAN_PER_TICK = 20000;

    private record Target(BlockPos pos, BlockState state, int layer) {}

    private final Walker walker = new Walker();
    private final Restock restock = new Restock(walker);
    private boolean running;
    private Object level;

    private final List<Target> targets = new ArrayList<>();
    private final Set<BlockPos> schematicBlocks = new HashSet<>();
    private final Map<BlockPos, Integer> ignored = new HashMap<>();
    private List<BoundingBox> boxes;
    private List<Order.Step> steps = List.of();
    private Iterator<BlockPos> cursor;
    private int boxIndex;
    private int minY;
    private Target pending;
    private int pendingTicks;
    private int delay;
    private int clock;
    private int idle;

    public boolean running() {
        return running;
    }

    void toggle() {
        if (running) {
            stop("Стройка остановлена");
            return;
        }
        if (Util.mc().player == null) return;
        if (Schematic.world() == null || Schematic.boxes().isEmpty()) {
            Util.say("Нет включённой схемы в Litematica");
            return;
        }
        running = true;
        level = Util.mc().level;
        reset();
        Util.say("Стройка запущена");
    }

    void reset() {
        targets.clear();
        schematicBlocks.clear();
        ignored.clear();
        boxes = null;
        pending = null;
        idle = 0;
        restock.reset();
        walker.stop();
    }

    private void stop(String reason) {
        running = false;
        pending = null;
        walker.stop();
        restock.reset();
        Util.mc().options.keyShift.setDown(false);
        Util.say(reason);
    }

    void tick() {
        Minecraft mc = Util.mc();
        if (!running) return;
        if (mc.player == null || mc.level != level || !mc.player.isAlive()) {
            running = false;
            pending = null;
            walker.stop();
            return;
        }
        clock++;
        if (restock.active()) {
            if (mc.screen == null || mc.player.containerMenu != mc.player.inventoryMenu) restock.tick();
            if (restock.error != null) stop(restock.error);
            return;
        }
        // Any open screen pauses the work.
        if (mc.screen != null) {
            walker.stop();
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        if (pending != null) {
            place();
            return;
        }
        if (boxes == null || cursor != null) {
            scan();
            return;
        }
        if (walker.active()) {
            if (!walker.tick()) Util.say("Путь перекрыт, ищу другой");
            if (clock % 5 == 0) choose(false);
            return;
        }
        choose(true);
    }

    private void scan() {
        BlockGetter schematic = Schematic.world();
        if (boxes == null) {
            boxes = Schematic.boxes();
            targets.clear();
            schematicBlocks.clear();
            steps = Config.data.useOrderFile ? Order.load() : List.of();
            minY = boxes.stream().mapToInt(BoundingBox::minY).min().orElse(0);
            boxIndex = 0;
            cursor = Collections.emptyIterator();
        }
        if (schematic == null || boxes.isEmpty()) {
            stop("Схема выгружена");
            return;
        }
        for (int i = 0; i < SCAN_PER_TICK; i++) {
            while (!cursor.hasNext()) {
                if (boxIndex >= boxes.size()) {
                    cursor = null;
                    if (targets.isEmpty()) stop("Готово: в загруженной области всё построено");
                    return;
                }
                BoundingBox b = boxes.get(boxIndex++);
                cursor = BlockPos.betweenClosed(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()).iterator();
            }
            BlockPos pos = cursor.next();
            BlockState wanted = schematic.getBlockState(pos);
            if (wanted.isAir() || wanted.getBlock() instanceof LiquidBlock || Planner.isSecondHalf(wanted)) continue;
            if (Planner.itemFor(wanted) == Items.AIR) continue;
            if (Config.data.skipBlocks.contains(BuiltInRegistries.BLOCK.getKey(wanted.getBlock()).toString())) continue;
            BlockPos fixed = pos.immutable();
            schematicBlocks.add(fixed);
            if (!Util.mc().level.hasChunkAt(fixed) || Planner.done(Util.mc().level.getBlockState(fixed), wanted)) continue;
            targets.add(new Target(fixed, wanted, fixed.getY() - minY));
        }
    }

    /** The blocks to work on now: the current order step, then the lowest layer. */
    private List<Target> batch() {
        targets.removeIf(t -> Planner.done(Util.mc().level.getBlockState(t.pos), t.state));
        List<Target> free = targets.stream().filter(t -> ignored.getOrDefault(t.pos, 0) <= clock).toList();
        for (Order.Step step : steps) {
            List<Target> part = free.stream().filter(t -> step.matches(t.layer, t.state)).toList();
            if (!part.isEmpty()) {
                free = part;
                break;
            }
        }
        if (!Config.data.bottomUp || free.isEmpty()) return free;
        int lowest = free.stream().mapToInt(Target::layer).min().getAsInt();
        return free.stream().filter(t -> t.layer == lowest).toList();
    }

    private void choose(boolean mayMove) {
        List<Target> batch = new ArrayList<>(batch());
        if (batch.isEmpty()) {
            walker.stop();
            if (targets.isEmpty()) {
                boxes = null; // check once more
                delay = 20;
            } else if (Config.data.autoWalk && ++idle > 400) {
                stop("Осталось " + targets.size() + " блоков, которые я не могу поставить (нет опоры, пути или ресурсов)");
            }
            return;
        }
        idle = 0;
        Vec3 eye = Util.mc().player.getEyePosition();
        batch.sort(Comparator.comparingDouble(t -> Vec3.atCenterOf(t.pos).distanceToSqr(eye)));

        Map<Item, Integer> missing = new HashMap<>();
        List<Target> available = new ArrayList<>();
        for (Target t : batch) {
            Item item = Planner.itemFor(t.state);
            if (Util.findSlot(item) < 0) missing.merge(item, 1, Integer::sum);
            else available.add(t);
        }
        for (Target t : available) {
            if (Vec3.atCenterOf(t.pos).distanceTo(eye) > Config.data.radius + 1) break;
            if (Planner.plan(t.pos, t.state) != null) {
                walker.stop();
                pending = t;
                pendingTicks = 0;
                return;
            }
        }
        if (!mayMove) return;
        // With walking off, wait for the player to come closer.
        if (!available.isEmpty() && !Config.data.autoWalk) return;
        if (available.isEmpty()) {
            if (!restock.start(missing, schematicBlocks)) {
                Item first = missing.keySet().iterator().next();
                stop("Нет ресурса: " + first.getName().getString() + " (нужно " + missing.get(first) + ")");
            }
            return;
        }
        Target goal = available.getFirst();
        double reach = Config.data.radius - 0.7;
        boolean walking = walker.start(n -> {
            double d = Vec3.atBottomCenterOf(n).add(0, 1.62, 0).distanceTo(Vec3.atCenterOf(goal.pos));
            boolean inside = n.equals(goal.pos) || n.above().equals(goal.pos);
            return !inside && d <= reach;
        }, goal.pos);
        // Try another block next; this one is retried later.
        ignored.put(goal.pos, clock + (walking ? 40 : 200));
        if (walking) ignored.remove(goal.pos);
        else delay = 2;
    }

    private void place() {
        Target t = pending;
        Planner.Click click = Planner.plan(t.pos, t.state);
        if (click == null || ++pendingTicks > 60) {
            ignored.put(t.pos, clock + 200);
            finish();
            return;
        }
        int slot = Util.findSlot(Planner.itemFor(t.state));
        if (slot < 0) {
            finish();
            return;
        }
        if (!Util.hold(slot)) {
            delay = 2;
            return;
        }
        var options = Util.mc().options;
        if (click.sneak() && !Util.mc().player.isShiftKeyDown()) {
            options.keyShift.setDown(true);
            return;
        }
        if (!Util.turn(click.yaw(), click.pitch())) return;
        Util.mc().gameMode.useItemOn(Util.mc().player, InteractionHand.MAIN_HAND, click.hit());
        Util.mc().player.swing(InteractionHand.MAIN_HAND);
        // If the server refuses the block, do not hammer the same spot.
        ignored.put(t.pos, clock + Config.data.delayTicks + 10);
        delay = Config.data.delayTicks;
        finish();
    }

    private void finish() {
        pending = null;
        Util.mc().options.keyShift.setDown(false);
    }
}
