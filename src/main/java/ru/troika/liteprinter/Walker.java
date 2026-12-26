package ru.troika.liteprinter;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.Predicate;

/** A* over walkable blocks; moves the player with the ordinary movement keys. */
public final class Walker {
    private record Node(BlockPos pos, Node parent, int cost, double score) {}

    private List<BlockPos> path = List.of();
    private int index;
    private int stuck;
    private double best;

    boolean active() {
        return index < path.size();
    }

    boolean start(Predicate<BlockPos> goal, BlockPos near) {
        stop();
        BlockPos from = Util.mc().player.blockPosition();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Set<BlockPos> seen = new HashSet<>();
        open.add(new Node(from, null, 0, 0));
        seen.add(from);
        while (!open.isEmpty() && seen.size() < 6000) {
            Node node = open.poll();
            if (node.parent != null && goal.test(node.pos)) {
                LinkedList<BlockPos> result = new LinkedList<>();
                for (Node n = node; n.parent != null; n = n.parent) result.addFirst(n.pos);
                path = result;
                index = 0;
                stuck = 0;
                best = Double.MAX_VALUE;
                return true;
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos next = step(node.pos, d);
                if (next != null && seen.add(next)) {
                    int cost = node.cost + 1;
                    open.add(new Node(next, node, cost, cost + Math.sqrt(next.distSqr(near))));
                }
            }
        }
        return false;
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
        BlockPos node = path.get(index);
        Vec3 target = Vec3.atBottomCenterOf(node);
        double dx = target.x - p.getX(), dz = target.z - p.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance < 0.3 && Math.abs(p.getY() - target.y) < 0.8) {
            index++;
            stuck = 0;
            best = Double.MAX_VALUE;
            if (!active()) stop();
            return true;
        }
        if (distance < best - 0.02) {
            best = distance;
            stuck = 0;
        } else if (++stuck > 60) {
            stop();
            return false;
        }
        float yaw = Util.angles(p.position(), target)[0];
        Util.turn(yaw, 15f);
        boolean facing = Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw - p.getYRot())) < 25;
        Util.mc().options.keyUp.setDown(facing);
        Util.mc().options.keyJump.setDown(facing && node.getY() > p.getY() + 0.5 && distance < 1.3);
        return true;
    }

    void stop() {
        path = List.of();
        index = 0;
        Util.mc().options.keyUp.setDown(false);
        Util.mc().options.keyJump.setDown(false);
    }
}
