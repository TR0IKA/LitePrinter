package ru.troika.liteprinter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class Config {
    public static final class Data {
        public int configVersion = 1;
        public double radius = 4.0;
        public int delayTicks = 4;
        public boolean bottomUp = true;
        public boolean autoWalk = true;
        public boolean smoothCamera = true;
        public int cameraSpeed = 18;
        public boolean matchRotation = true;
        public boolean useInventoryShulkers = true;
        public boolean useNearbyShulkers = true;
        public int shulkerSearchRadius = 16;
        public int stacksPerTrip = 6;
        public boolean useOrderFile = false;
        public boolean screenButtons = true;
        public int glassOpacity = 35;
        public boolean useScaffold = true;
        public boolean removeScaffold = true;
        public List<String> scaffoldBlocks = new ArrayList<>(List.of("minecraft:dirt", "minecraft:cobblestone", "minecraft:netherrack"));
        public boolean buildFluids = false;
        public boolean fillContainers = false;
        public boolean materialTheme = false;
        public boolean glassBlur = true;
        public List<String> skipBlocks = new ArrayList<>();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("liteprinter");
    private static final Path FILE = DIR.resolve("settings.json");
    public static final Path EXPORT = DIR.resolve("export.json");
    public static Data data = new Data();

    public static void load() {
        try {
            if (Files.exists(FILE)) data = sanitize(GSON.fromJson(Files.readString(FILE), Data.class));
        } catch (IOException | RuntimeException e) {
            data = new Data();
        }
    }

    public static void save() {
        try {
            Files.createDirectories(DIR);
            Files.writeString(FILE, GSON.toJson(data));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static Data sanitize(Data d) {
        if (d == null) return new Data();
        if (d.skipBlocks == null) d.skipBlocks = new ArrayList<>();
        if (d.scaffoldBlocks == null) d.scaffoldBlocks = new ArrayList<>();
        d.scaffoldBlocks.removeIf(s -> s == null || net.minecraft.resources.Identifier.tryParse(s) == null);
        d.skipBlocks.removeIf(s -> s == null || net.minecraft.resources.Identifier.tryParse(s) == null);
        d.radius = Math.clamp(d.radius, 2.0, 4.5);
        d.delayTicks = Math.clamp(d.delayTicks, 1, 40);
        d.cameraSpeed = Math.clamp(d.cameraSpeed, 3, 45);
        d.shulkerSearchRadius = Math.clamp(d.shulkerSearchRadius, 4, 32);
        d.stacksPerTrip = Math.clamp(d.stacksPerTrip, 1, 27);
        d.glassOpacity = Math.clamp(d.glassOpacity, 5, 90);
        return d;
    }

    /** Settings and key bindings as one JSON document. */
    public static String export() {
        JsonObject root = new JsonObject();
        root.add("settings", GSON.toJsonTree(data));
        JsonObject keys = new JsonObject();
        for (KeyMapping k : LitePrinter.keys) keys.addProperty(k.getName(), k.saveString());
        root.add("keys", keys);
        return GSON.toJson(root);
    }

    public static boolean importFrom(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("settings")) return false;
            data = sanitize(GSON.fromJson(root.get("settings"), Data.class));
            if (root.has("keys")) {
                JsonObject keys = root.getAsJsonObject("keys");
                for (KeyMapping k : LitePrinter.keys) {
                    if (keys.has(k.getName())) k.setKey(InputConstants.getKey(keys.get(k.getName()).getAsString()));
                }
                KeyMapping.resetMapping();
                Minecraft.getInstance().options.save();
            }
            save();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
