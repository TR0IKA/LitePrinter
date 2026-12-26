package ru.troika.liteprinter;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Temporary blocks: which ones may be used, where they were put, and taking them down again. */
public final class Scaffold {
    private static final Path FILE = Config.DIR.resolve("scaffold.txt");

    private final Set<BlockPos> placed = new LinkedHashSet<>();
    private String world = "";
    private final Set<BlockPos> walked = new HashSet<>();
    private BlockPos breaking;
    private int timer;

    private static String worldKey() {
        var mc = Util.mc();
        String name = mc.getCurrentServer() != null ? mc.getCurrentServer().ip
                : mc.getSingleplayerServer() != null ? mc.getSingleplayerServer().getWorldData().getLevelName() : "?";
        return name + "|" + mc.level.dimension().identifier();
    }

    void load() {
        placed.clear();
        breaking = null;
        walked.clear();
        world = worldKey();
        try {
            if (!Files.exists(FILE)) return;
            for (String line : Files.readAllLines(FILE)) {
                String[] p = line.split("\t");
                if (p.length == 2 && p[0].equals(world)) placed.add(BlockPos.of(Long.parseLong(p[1])));
            }
        } catch (IOException | NumberFormatException e) {
            e.printStackTrace();
        }
    }

    private void save() {
        try {
            Files.createDirectories(Config.DIR);
            List<String> lines = new ArrayList<>();
            if (Files.exists(FILE)) {
                for (String line : Files.readAllLines(FILE)) if (!line.startsWith(world + "\t")) lines.add(line);
            }
            for (BlockPos p : placed) lines.add(world + "\t" + p.asLong());
            Files.write(FILE, lines);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    int size() {
        return placed.size();
    }

    static boolean allowed(ItemStack s) {
        return s.getItem() instanceof BlockItem b && Config.data.scaffoldBlocks.contains(Util.id(b.getBlock()));
    }

    static int slot() {
        for (int i = 0; i < 36; i++) if (allowed(Util.mc().player.getInventory().getItem(i))) return i;
        return -1;
    }

    static int available() {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = Util.mc().player.getInventory().getItem(i);
            if (allowed(s)) n += s.getCount();
        }
        return n;
    }

    /** Scaffold items to ask a shulker for. */
    static Map<Item, Integer> wanted() {
        Map<Item, Integer> result = new HashMap<>();
        for (String id : Config.data.scaffoldBlocks) {
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getValue(net.minecraft.resources.Identifier.parse(id));
            if (block.asItem() != net.minecraft.world.item.Items.AIR) result.put(block.asItem(), 64);
        }
        return result;
    }

    /** A face to click so that a block appears at pos. */
    static BlockHitResult support(BlockPos pos) {
        var level = Util.mc().level;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            BlockState s = level.getBlockState(n);
            // Clicking containers and switches would use them instead of placing.
            if (s.canBeReplaced() || s.hasBlockEntity() || !s.getFluidState().isEmpty()) continue;
            BlockHitResult hit = Util.visibleFace(n, d.getOpposite(), 0);
            if (hit != null) return hit;
        }
        return null;
    }

    /** Aims and places; true once the click was sent. */
    boolean place(BlockPos pos, BlockHitResult hit) {
        int slot = slot();
        if (slot < 0 || hit == null || !Util.hold(slot)) return false;
        float[] a = Util.angles(Util.mc().player.getEyePosition(), hit.getLocation());
        if (!Util.turn(a[0], a[1])) return false;
        Util.mc().gameMode.useItemOn(Util.mc().player, InteractionHand.MAIN_HAND, hit);
        Util.mc().player.swing(InteractionHand.MAIN_HAND);
        placed.add(pos.immutable());
        save();
        return true;
    }

    private boolean safeToBreak(BlockPos pos) {
        LocalPlayer p = Util.mc().player;
        if (!pos.equals(p.blockPosition().below())) return true;
        for (int i = 1; i <= 3; i++) {
            BlockPos under = pos.below(i);
            if (!Util.mc().level.getBlockState(under).getCollisionShape(Util.mc().level, under).isEmpty()) return true;
        }
        return false;
    }

    private void forgetGone() {
        var level = Util.mc().level;
        boolean changed = placed.removeIf(p -> level.hasChunkAt(p) && !p.equals(breaking)
                && !Config.data.scaffoldBlocks.contains(Util.id(level.getBlockState(p).getBlock())));
        if (changed) save();
    }

    /** Takes the scaffold down, newest first. Returns false when nothing more can be done. */
    boolean clean(Walker walker) {
        LocalPlayer p = Util.mc().player;
        var level = Util.mc().level;
        if (breaking != null) {
            if (level.getBlockState(breaking).isAir()) {
                placed.remove(breaking);
                breaking = null;
                walked.clear();
                save();
                return true;
            }
            BlockHitResult hit = Util.anyFace(breaking);
            if (hit == null || ++timer > 600) {
                walked.add(breaking);
                breaking = null;
                return true;
            }
            float[] a = Util.angles(p.getEyePosition(), hit.getLocation());
            if (Util.turn(a[0], a[1])) {
                Util.mc().gameMode.continueDestroyBlock(breaking, hit.getDirection());
                p.swing(InteractionHand.MAIN_HAND);
            }
            return true;
        }
        if (walker.active()) {
            walker.tick();
            return true;
        }
        forgetGone();
        List<BlockPos> list = new ArrayList<>(placed);
        Collections.reverse(list);
        for (BlockPos pos : list) {
            if (!(timer > 600 && walked.contains(pos)) && safeToBreak(pos) && Util.anyFace(pos) != null) {
                breaking = pos;
                timer = 0;
                return true;
            }
        }
        if (Config.data.autoWalk) {
            for (BlockPos pos : list.stream().filter(b -> !walked.contains(b)).limit(20).toList()) {
                if (walker.start(n -> !n.below().equals(pos)
                        && net.minecraft.world.phys.Vec3.atBottomCenterOf(n).add(0, 1.62, 0)
                        .distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(pos)) < Config.data.radius - 0.7, pos, null)) {
                    walked.add(pos);
                    return true;
                }
            }
        }
        return false;
    }
}
