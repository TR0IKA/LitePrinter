package ru.troika.liteprinter;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public class LitePrinter implements ClientModInitializer {
    public static KeyMapping[] keys;

    @Override
    public void onInitializeClient() {
        Config.load();
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("liteprinter", "main"));
        keys = new KeyMapping[] {
                key("key.liteprinter.toggle", GLFW.GLFW_KEY_J, category),
                key("key.liteprinter.menu", GLFW.GLFW_KEY_K, category),
                key("key.liteprinter.rescan", InputConstants.UNKNOWN.getValue(), category)
        };
        Builder builder = Builder.INSTANCE;
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (keys[0].consumeClick()) builder.toggle();
            while (keys[1].consumeClick()) mc.setScreen(new GlassScreen(null));
            while (keys[2].consumeClick()) builder.reset();
            builder.tick();
        });
        // Buttons on screens that can be tapped on a phone.
        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (!Config.data.screenButtons) return;
            if (screen instanceof PauseScreen || screen instanceof InventoryScreen) {
                Screens.getButtons(screen).add(Button.builder(Component.literal("LitePrinter"), b -> mc.setScreen(new GlassScreen(null)))
                        .bounds(4, 4, 80, 20).build());
                Screens.getButtons(screen).add(Button.builder(Component.literal(builder.running() ? "■ Стоп" : "▶ Старт"), b -> {
                    mc.setScreen(null);
                    builder.toggle();
                }).bounds(4, 28, 80, 20).build());
            }
        });
    }

    private static KeyMapping key(String name, int code, KeyMapping.Category category) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping(name, InputConstants.Type.KEYSYM, code, category));
    }
}
