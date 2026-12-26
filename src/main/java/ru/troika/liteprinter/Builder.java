package ru.troika.liteprinter;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public final class Builder {
    public static final Builder INSTANCE = new Builder();
    private static final int SCAN_PER_TICK = 20000;

    private record Target(BlockPos pos, BlockState state, int layer) {}

    private enum Mode { BUILD, FILL, CLEAN }

    private final Walker walker = new Walker();
    private final Restock restock = new Restock(walker);
    private final Scaffold scaffold = new Scaffold();
    private final Filler filler = new Filler(walker);
    private boolean running;
    private Mode mode = Mode.BUILD;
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
    private final Map<BlockPos, Integer> attempts = new HashMap<>();
    private boolean placedSinceRetry;
    private int pendingTicks;
    private BlockPos supportSpot;
    private boolean rechecked;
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
        begin(Mode.BUILD);
        Util.say("Стройка запущена");
    }

    /** Menu button: only take the scaffold down. */
    void removeScaffold() {
        if (Util.mc().player == null) return;
        if (running) stop("Стройка остановлена");
        begin(Mode.CLEAN);
        Util.say("Убираю подмостки: " + scaffold.size());
    }

    private void begin(Mode start) {
        running = true;
        level = Util.mc().level;
        reset();
        mode = start;
    }

    void reset() {
        targets.clear();
        schematicBlocks.clear();
        ignored.clear();
        attempts.clear();
        placedSinceRetry = false;
        boxes = null;
        cursor = null;
        pending = null;
        supportSpot = null;
        rechecked = false;
        idle = 0;
        mode = Mode.BUILD;
        restock.reset();
        filler.reset();
        walker.stop();
        walker.avoid(schematicBlocks);
        if (Util.mc().level != null) scaffold.load();
    }

    private void stop(String reason) {
        running = false;
        pending = null;
        supportSpot = null;
        walker.stop();
        restock.reset();
        Util.releaseKeys();
        var p = Util.mc().player;
        if (p != null && p.containerMenu != p.inventoryMenu) p.closeContainer();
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
        boolean container = mc.player.containerMenu != mc.player.inventoryMenu;
        if (restock.active()) {
            if (mc.screen == null || container) restock.tick();
            if (restock.error != null) stop(restock.error);
            return;
        }
        // Any screen the mod did not open pauses the work.
        if (mc.screen != null && !(filler.busy() && container)) {
            walker.stop();
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        if (mode == Mode.CLEAN) {
            if (!scaffold.clean(walker)) finish();
            return;
        }
        if (mode == Mode.FILL) {
            if (!filler.tick()) {
                if (!filler.missing.isEmpty() && restock.start(filler.missing, schematicBlocks)) return;
                wrapUp(Mode.CLEAN);
            }
            return;
        }
        if (pending != null) {
            place();
            return;
        }
        if (supportSpot != null) {
            placeSupport();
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

    private void wrapUp(Mode next) {
        walker.stop();
        if (next == Mode.FILL && (!Config.data.fillContainers || filler.left() == 0)) next = Mode.CLEAN;
        if (next == Mode.CLEAN && (!Config.data.removeScaffold || scaffold.size() == 0)) {
            finish();
            return;
        }
        mode = next;
    }

    private void finish() {
        String text = targets.isEmpty() ? "Готово" : "Закончил. Не поставлено блоков: " + targets.size();
        if (Config.data.fillContainers && filler.left() > 0) text += ". Не заполнено контейнеров: " + filler.left();
        if (scaffold.size() > 0) text += ". Осталось подмостков: " + scaffold.size();
        stop(text);
    }

    private static boolean isSource(BlockState s) {
        return s.getBlock() instanceof LiquidBlock && s.getFluidState().isSource();
    }

    private static boolean wantsWater(BlockState s) {
        return s.hasProperty(BlockStateProperties.WATERLOGGED) && s.getValue(BlockStateProperties.WATERLOGGED);
    }

    private static boolean done(BlockState current, BlockState wanted) {
        if (isSource(wanted)) {
            return current.getFluidState().isSource() && current.getFluidState().getType() == wanted.getFluidState().getType();
        }
        if (!Planner.done(current, wanted)) return false;
        return !Config.data.buildFluids || !wantsWater(wanted) || current.getFluidState().getType() == Fluids.WATER;
    }

    /** A fluid, or the water still missing inside an already placed block. */
    private static boolean isFluidWork(Target t) {
        return isSource(t.state) || (wantsWater(t.state) && Planner.done(Util.mc().level.getBlockState(t.pos), t.state));
    }

    private static Item itemFor(Target t) {
        if (!isFluidWork(t)) return Planner.itemFor(t.state);
        return t.state.getFluidState().getType() == Fluids.LAVA ? Items.LAVA_BUCKET : Items.WATER_BUCKET;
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
                    return;
                }
                BoundingBox b = boxes.get(boxIndex++);
                cursor = BlockPos.betweenClosed(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()).iterator();
            }
            BlockPos pos = cursor.next();
            BlockState wanted = schematic.getBlockState(pos);
            if (wanted.isAir()) continue;
            BlockPos fixed = pos.immutable();
            schematicBlocks.add(fixed);
            if (wanted.getBlock() instanceof LiquidBlock) {
                if (!Config.data.buildFluids || !isSource(wanted)) continue;
            } else if (Planner.isSecondHalf(wanted) || Planner.itemFor(wanted) == Items.AIR) {
                continue;
            }
            if (Config.data.skipBlocks.contains(Util.id(wanted.getBlock()))) continue;
            if (Config.data.fillContainers) filler.add(fixed, schematic);
            if (!Util.mc().level.hasChunkAt(fixed) || done(Util.mc().level.getBlockState(fixed), wanted)) continue;
            targets.add(new Target(fixed, wanted, fixed.getY() - minY));
        }
    }

    /** The blocks to work on now: solid before fluid, then the order step, then the lowest layer. */
    private List<Target> batch() {
        targets.removeIf(t -> done(Util.mc().level.getBlockState(t.pos), t.state));
        List<Target> free = targets.stream().filter(t -> ignored.getOrDefault(t.pos, 0) <= clock).toList();
        List<Target> solid = free.stream().filter(t -> !isFluidWork(t)).toList();
        if (!solid.isEmpty()) free = solid;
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
            if (targets.isEmpty() && !rechecked) {
                rechecked = true;
                boxes = null; // check once more
                delay = 20;
            } else if (placedSinceRetry && !targets.isEmpty() && targets.stream().allMatch(t -> ignored.getOrDefault(t.pos, 0) == Integer.MAX_VALUE)) {
                // Something was built since these failed, so they may work now.
                placedSinceRetry = false;
                ignored.clear();
                attempts.clear();
            } else if (targets.isEmpty() || (Config.data.autoWalk && ++idle > 400)
                    || targets.stream().allMatch(t -> ignored.getOrDefault(t.pos, 0) == Integer.MAX_VALUE)) {
                wrapUp(Mode.FILL);
            }
            return;
        }
        idle = 0;
        rechecked = false;
        Vec3 eye = Util.mc().player.getEyePosition();
        batch.sort(Comparator.comparingDouble(t -> Vec3.atCenterOf(t.pos).distanceToSqr(eye)));

        Map<Item, Integer> missing = new HashMap<>();
        List<Target> available = new ArrayList<>();
        for (Target t : batch) {
            Item item = itemFor(t);
            if (Util.findSlot(item) < 0) missing.merge(item, 1, Integer::sum);
            else available.add(t);
        }
        for (Target t : available) {
            if (Vec3.atCenterOf(t.pos).distanceTo(eye) > Config.data.radius + 1) break;
            boolean possible = isFluidWork(t) ? fluidHit(t) != null : Planner.plan(t.pos, t.state) != null;
            if (possible) {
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
        java.util.function.Predicate<BlockPos> near = n -> {
            double d = Vec3.atBottomCenterOf(n).add(0, 1.62, 0).distanceTo(Vec3.atCenterOf(goal.pos));
            boolean inside = n.equals(goal.pos) || n.above().equals(goal.pos);
            return !inside && d <= reach;
        };
        boolean useScaffold = Config.data.useScaffold;
        // A block with nothing to stand against gets a temporary support first.
        if (useScaffold && !isFluidWork(goal) && near.test(Util.mc().player.blockPosition())) {
            supportSpot = findSupport(goal.pos);
            if (supportSpot != null && Scaffold.available() > 0) {
                pendingTicks = 0;
                return;
            }
            supportSpot = null;
        }
        // Several walks without being able to place it: give up on this block for now.
        if (attempts.merge(goal.pos, 1, Integer::sum) > 4) {
            fail(goal.pos);
            return;
        }
        if (walker.start(near, goal.pos, null)) return;
        if (useScaffold) {
            if (Scaffold.available() == 0 && restock.start(Scaffold.wanted(), schematicBlocks)) return;
            if (walker.start(near, goal.pos, scaffold)) return;
        }
        fail(goal.pos);
        delay = 2;
    }

    /** Retried later; skipped for good after repeated failures. */
    private void fail(BlockPos pos) {
        int count = attempts.merge(pos, 10, Integer::sum);
        ignored.put(pos, count >= 30 ? Integer.MAX_VALUE : clock + 100);
    }

    /** Where to put a scaffold block so that the target gets a neighbour to be placed against. */
    private BlockPos findSupport(BlockPos pos) {
        var world = Util.mc().level;
        for (Direction d : Direction.values()) {
            if (!world.getBlockState(pos.relative(d)).canBeReplaced()) return null;
        }
        for (int down = 1; down <= 8; down++) {
            if (world.getBlockState(pos.below(down)).canBeReplaced()) continue;
            BlockPos spot = pos.below(down - 1);
            return down > 1 && !schematicBlocks.contains(spot) ? spot : null;
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos spot = pos.relative(d);
            if (!schematicBlocks.contains(spot) && Scaffold.support(spot) != null) return spot;
        }
        return null;
    }

    private void placeSupport() {
        BlockHitResult hit = Scaffold.support(supportSpot);
        if (hit == null || ++pendingTicks > 60 || !Util.mc().level.getBlockState(supportSpot).canBeReplaced()) {
            supportSpot = null;
            return;
        }
        if (scaffold.place(supportSpot, hit)) {
            supportSpot = null;
            delay = Config.data.delayTicks;
        }
    }

    /** What to look at with a bucket. */
    private static BlockHitResult fluidHit(Target t) {
        if (!isSource(t.state)) return Util.anyFace(t.pos);
        for (Direction d : Direction.values()) {
            BlockPos neighbor = t.pos.relative(d);
            BlockState s = Util.mc().level.getBlockState(neighbor);
            // A waterloggable neighbour would take the fluid itself.
            if (s.canBeReplaced() || s.hasProperty(BlockStateProperties.WATERLOGGED)) continue;
            BlockHitResult hit = Util.visibleFace(neighbor, d.getOpposite(), 0);
            if (hit != null) return hit;
        }
        return null;
    }

    private void place() {
        Target t = pending;
        boolean fluid = isFluidWork(t);
        Planner.Click click = fluid ? null : Planner.plan(t.pos, t.state);
        BlockHitResult hit = fluid ? fluidHit(t) : click == null ? null : click.hit();
        if (hit == null || ++pendingTicks > 60) {
            fail(t.pos);
            endPlacement();
            return;
        }
        int slot = Util.findSlot(itemFor(t));
        if (slot < 0) {
            endPlacement();
            return;
        }
        if (!Util.hold(slot)) {
            delay = 2;
            return;
        }
        var player = Util.mc().player;
        if (click != null && click.sneak() && !player.isShiftKeyDown()) {
            Util.mc().options.keyShift.setDown(true);
            return;
        }
        float[] a = fluid ? Util.angles(player.getEyePosition(), hit.getLocation()) : new float[] {click.yaw(), click.pitch()};
        if (!Util.turn(a[0], a[1])) return;
        if (fluid) Util.mc().gameMode.useItem(player, InteractionHand.MAIN_HAND);
        else Util.mc().gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        player.swing(InteractionHand.MAIN_HAND);
        // If the server refuses the block, do not hammer the same spot.
        ignored.put(t.pos, clock + Config.data.delayTicks + 10);
        delay = Config.data.delayTicks;
        attempts.remove(t.pos);
        placedSinceRetry = true;
        endPlacement();
    }

    private void endPlacement() {
        pending = null;
        Util.mc().options.keyShift.setDown(false);
    }
}
