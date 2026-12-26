package ru.troika.liteprinter;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.Set;

/** Finds a click that produces the wanted block with an ordinary placement. */
public final class Planner {
    public record Click(BlockHitResult hit, float yaw, float pitch, boolean sneak) {}

    private static final Set<String> CHECKED = Set.of("facing", "half", "axis", "type", "face", "hinge", "rotation");

    static Item itemFor(BlockState state) {
        return state.getBlock().asItem();
    }

    /** Parts that appear on their own when the other half is placed. */
    static boolean isSecondHalf(BlockState s) {
        String text = s.toString();
        if (s.getBlock() instanceof DoorBlock || s.getBlock() instanceof DoublePlantBlock) return text.contains("half=upper");
        return s.getBlock() instanceof BedBlock && text.contains("part=head");
    }

    static boolean done(BlockState current, BlockState wanted) {
        if (current.getBlock() != wanted.getBlock()) return false;
        // A lone slab still needs its second half.
        return !(wanted.getBlock() instanceof SlabBlock)
                || !wanted.toString().contains("type=double") || current.toString().contains("type=double");
    }

    static Click plan(BlockPos pos, BlockState wanted) {
        BlockState current = Util.mc().level.getBlockState(pos);
        if (wanted.getBlock() instanceof SlabBlock && current.getBlock() == wanted.getBlock()) {
            Direction face = current.toString().contains("type=bottom") ? Direction.UP : Direction.DOWN;
            return tryClick(pos, pos, face, 0, wanted, true);
        }
        if (!current.canBeReplaced()) return null;
        for (Direction d : Direction.values()) {
            BlockPos neighbor = pos.relative(d);
            if (Util.mc().level.getBlockState(neighbor).canBeReplaced()) continue;
            for (double offset : d.getAxis().isHorizontal() ? new double[] {0, 0.25, -0.25} : new double[] {0}) {
                Click click = tryClick(pos, neighbor, d.getOpposite(), offset, wanted, false);
                if (click != null) return click;
            }
        }
        return null;
    }

    private static Click tryClick(BlockPos pos, BlockPos clicked, Direction face, double offset, BlockState wanted, boolean merge) {
        BlockHitResult hit = Util.visibleFace(clicked, face, offset);
        if (hit == null) return null;
        LocalPlayer player = Util.mc().player;
        float[] angles = Util.angles(player.getEyePosition(), hit.getLocation());
        BlockState neighbor = Util.mc().level.getBlockState(clicked);
        Click click = new Click(hit, angles[0], angles[1], !merge && isInteractive(neighbor));
        if (merge) return click;

        Item item = itemFor(wanted);
        if (item instanceof StandingAndWallBlockItem) {
            boolean wall = wanted.getBlock().getDescriptionId().contains("wall_");
            if (wall != face.getAxis().isHorizontal()) return null;
        }
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        try {
            // Predict the result as if the camera already pointed at the hit point.
            player.setYRot(angles[0]);
            player.setXRot(angles[1]);
            BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(item), hit);
            if (!context.canPlace() || !context.getClickedPos().equals(pos)) return null;
            BlockState placed = wanted.getBlock().getStateForPlacement(context);
            if (placed == null || !placed.canSurvive(Util.mc().level, pos)) return null;
            if (!Util.mc().level.isUnobstructed(placed, pos, CollisionContext.empty())) return null;
            if (Config.data.matchRotation && !sameOrientation(placed, wanted)) return null;
            return click;
        } finally {
            player.setYRot(yaw);
            player.setXRot(pitch);
        }
    }

    private static boolean sameOrientation(BlockState placed, BlockState wanted) {
        for (Property<?> p : wanted.getProperties()) {
            if (!CHECKED.contains(p.getName()) || !placed.hasProperty(p)) continue;
            if (p.getName().equals("type") && wanted.toString().contains("type=double")) continue;
            if (!placed.getValue(p).equals(wanted.getValue(p))) return false;
        }
        return true;
    }

    private static boolean isInteractive(BlockState s) {
        Block b = s.getBlock();
        return s.hasBlockEntity() || b instanceof CraftingTableBlock || b instanceof DoorBlock || b instanceof TrapDoorBlock
                || b instanceof FenceGateBlock || b instanceof ButtonBlock || b instanceof LeverBlock || b instanceof DiodeBlock
                || b instanceof NoteBlock || b instanceof AnvilBlock || b instanceof BedBlock;
    }
}
