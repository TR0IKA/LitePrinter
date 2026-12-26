package ru.troika.liteprinter;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.Predicate;

/** A* over walkable blocks, optionally bridging and pillaring with scaffold; uses the ordinary movement keys. */
public final class Walker {
    private enum Move { WALK, BRIDGE, PILLAR }

    private record Node(BlockPos pos, Node parent, Move move, int used, int cost, double score) {}

    /** Set when the current path may place scaffold. */
    private Scaffold scaffold;
    private Set<BlockPos> forbidden = Set.of();
    private List<Node> path = List.of();
    private int index;
    private int stuck;
    private double best;

    boolean active() {
        return index < path.size();
    }

    void avoid(Set<BlockPos> positions) {
        forbidden = positions;
    }

    boolean start(Predicate<BlockPos> goal, BlockPos near, Scaffold use) {
        stop();
        scaffold = use;
        int blocks = use == null ? 0 : Scaffold.available();
        BlockPos from = Util.mc().player.blockPosition();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Set<BlockPos> closed = new HashSet<>();
        open.add(new Node(from, null, Move.WALK, 0, 0, 0));
        while (!open.isEmpty() && closed.size() < 6000) {
            Node node = open.poll();
            if (!closed.add(node.pos)) continue;
            if (node.parent != null && goal.test(node.pos)) {
                LinkedList<Node> result = new LinkedList<>();
                for (Node n = node; n.parent != null; n = n.parent) result.addFirst(n);
                path = result;
                index = 0;
                stuck = 0;
                best = Double.MAX_VALUE;
                return true;
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos next = step(node.pos, d);
                if (next != null) {
                    add(open, node, next, Move.WALK, 0, 1, near);
                } else if (node.used < blocks) {
                    BlockPos side = node.pos.relative(d);
                    if (passable(side) && passable(side.above()) && replaceable(side.below())
                            && !forbidden.contains(side.below())) {
                        add(open, node, side, Move.BRIDGE, 1, 6, near);
                    }
                }
            }
            if (node.used < blocks && !forbidden.contains(node.pos) && replaceable(node.pos)
                    && passable(node.pos.above(2))) {
                add(open, node, node.pos.above(), Move.PILLAR, 1, 8, near);
            }
        }
        return false;
    }

    private static void add(PriorityQueue<Node> open, Node from, BlockPos to, Move move, int uses, int price, BlockPos near) {
        int cost = from.cost + price;
        open.add(new Node(to, from, move, from.used + uses, cost, cost + Math.sqrt(to.distSqr(near))));
    }

    private static boolean replaceable(BlockPos p) {
        BlockState s = Util.mc().level.getBlockState(p);
        return s.canBeReplaced() && s.getFluidState().isEmpty();
    }

    private BlockPos step(BlockPos from, Direction d) {
        BlockPos side = from.relative(d);
        if (standable(side)) return side;
        if (standable(side.above()) && passable(from.above(2))) return side.above();
        if (!passable(side) || !passable(side.above())) return null;
        for (int down = 1; down <= 3; down++) {
            BlockPos p = side.below(down);
            if (standable(p)) return p;
            if (!passable(p)) return null;
        }
        return null;
    }

    static boolean standable(BlockPos p) {
        BlockState floor = Util.mc().level.getBlockState(p.below());
        if (floor.getCollisionShape(Util.mc().level, p.below()).isEmpty()) return false;
        if (floor.is(Blocks.MAGMA_BLOCK) || floor.is(BlockTags.FENCES) || floor.is(BlockTags.WALLS)) return false;
        return passable(p) && passable(p.above());
    }

    private static boolean passable(BlockPos p) {
        BlockState s = Util.mc().level.getBlockState(p);
        return s.getCollisionShape(Util.mc().level, p).isEmpty() && s.getFluidState().isEmpty()
                && !s.is(BlockTags.FIRE) && !s.is(Blocks.COBWEB) && !s.is(Blocks.SWEET_BERRY_BUSH);
    }

    /** Returns false if the player got stuck. */
    boolean tick() {
        if (!active()) return true;
        LocalPlayer p = Util.mc().player;
        var options = Util.mc().options;
        Node node = path.get(index);
        BlockPos pos = node.pos;
        Vec3 target = Vec3.atBottomCenterOf(pos);
        double dx = target.x - p.getX(), dz = target.z - p.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        Util.releaseKeys();

        BlockPos floor = pos.below();
        boolean needsBlock = node.move != Move.WALK && replaceable(floor);
        if (!needsBlock && distance < 0.3 && Math.abs(p.getY() - target.y) < 0.8 && p.onGround()) {
            index++;
            stuck = 0;
            best = Double.MAX_VALUE;
            if (!active()) stop();
            return true;
        }
        double progress = distance + Math.abs(target.y - p.getY());
        if (progress < best - 0.02) {
            best = progress;
            stuck = 0;
        } else if (++stuck > 80) {
            stop();
            return false;
        }

        if (needsBlock && node.move == Move.PILLAR && distance < 0.25) {
            // Look down, jump, and put a block where the feet were.
            Util.turn(p.getYRot(), 90f);
            options.keyJump.setDown(true);
            if (p.getY() > pos.getY() + 0.02) {
                BlockHitResult hit = Util.visibleFace(floor.below(), Direction.UP, 0);
                if (hit != null) scaffold.place(floor, hit);
            }
            return true;
        }
        if (needsBlock && node.move == Move.BRIDGE) {
            // Back towards the edge while sneaking until the side of the last block is visible.
            BlockPos previous = index > 0 ? path.get(index - 1).pos : node.parent.pos;
            Direction d = Direction.getApproximateNearest(pos.getX() - previous.getX(), 0, pos.getZ() - previous.getZ());
            options.keyShift.setDown(true);
            BlockHitResult hit = Util.visibleFace(previous.below(), d, 0);
            if (hit != null) {
                scaffold.place(floor, hit);
            } else {
                float yaw = d.getOpposite().toYRot();
                Util.turn(yaw, 78f);
                options.keyDown.setDown(Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) < 10);
            }
            return true;
        }
        float yaw = Util.angles(p.position(), target)[0];
        Util.turn(yaw, 15f);
        boolean facing = Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) < 25;
        options.keyUp.setDown(facing && distance > 0.1);
        options.keyJump.setDown(facing && pos.getY() > p.getY() + 0.5 && distance < 1.3);
        return true;
    }

    void stop() {
        path = List.of();
        index = 0;
        Util.releaseKeys();
    }
}
