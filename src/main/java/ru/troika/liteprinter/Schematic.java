package ru.troika.liteprinter;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Access to Litematica through reflection, so the mod does not depend on a particular Litematica build. */
public final class Schematic {
    public static BlockGetter world() {
        try {
            Object world = Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler")
                    .getMethod("getSchematicWorld").invoke(null);
            return world instanceof BlockGetter g ? g : null;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    public static List<BoundingBox> boxes() {
        List<BoundingBox> result = new ArrayList<>();
        try {
            Object manager = Class.forName("fi.dy.masa.litematica.data.DataManager")
                    .getMethod("getSchematicPlacementManager").invoke(null);
            Iterable<?> placements = (Iterable<?>) manager.getClass().getMethod("getAllSchematicsPlacements").invoke(manager);
            for (Object placement : placements) {
                if (!(boolean) placement.getClass().getMethod("isEnabled").invoke(placement)) continue;
                for (Method m : placement.getClass().getMethods()) {
                    if (!m.getName().equals("getSubRegionBoxes") || m.getParameterCount() != 1) continue;
                    Object enabled = null;
                    for (Object c : m.getParameterTypes()[0].getEnumConstants()) {
                        if (c.toString().equals("PLACEMENT_ENABLED")) enabled = c;
                    }
                    for (Object box : ((Map<?, ?>) m.invoke(placement, enabled)).values()) {
                        BlockPos a = (BlockPos) box.getClass().getMethod("getPos1").invoke(box);
                        BlockPos b = (BlockPos) box.getClass().getMethod("getPos2").invoke(box);
                        if (a != null && b != null) result.add(BoundingBox.fromCorners(a, b));
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            e.printStackTrace();
        }
        return result;
    }
}
