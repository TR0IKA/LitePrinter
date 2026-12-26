package ru.troika.liteprinter;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Build order file, one step per line: "layers blocks".
 * "0-3 stone, cobblestone", "4 *", "* glass". Layers count from the bottom of the schematic.
 */
public final class Order {
    public static final Path FILE = Config.DIR.resolve("order.txt");

    public record Step(int from, int to, List<String> blocks) {
        boolean matches(int layer, BlockState state) {
            if (layer < from || layer > to) return false;
            if (blocks.isEmpty()) return true;
            String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            return blocks.stream().anyMatch(path::contains);
        }
    }

    public static List<Step> load() {
        List<Step> steps = new ArrayList<>();
        try {
            if (!Files.exists(FILE)) {
                Files.createDirectories(Config.DIR);
                Files.writeString(FILE, "# layers blocks\n# 0-2 stone, cobblestone\n# 3 planks\n# * glass\n");
            }
            for (String line : Files.readAllLines(FILE)) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split("\\s+", 2);
                int from = 0, to = Integer.MAX_VALUE;
                if (!parts[0].equals("*")) {
                    String[] range = parts[0].split("-", 2);
                    from = Integer.parseInt(range[0]);
                    to = range.length > 1 ? Integer.parseInt(range[1]) : from;
                }
                List<String> blocks = new ArrayList<>();
                if (parts.length > 1 && !parts[1].equals("*")) {
                    for (String b : parts[1].split(",")) {
                        if (!b.isBlank()) blocks.add(b.strip().replace("minecraft:", ""));
                    }
                }
                steps.add(new Step(from, to, blocks));
            }
        } catch (IOException | NumberFormatException e) {
            steps.clear();
        }
        return steps;
    }
}
