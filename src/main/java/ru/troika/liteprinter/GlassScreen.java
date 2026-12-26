package ru.troika.liteprinter;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Translucent "liquid glass" menu drawn with plain rectangles, which is cheap on phones. */
public class GlassScreen extends Screen {
    private static final String[] TABS = {"Стройка", "Шалкеры", "Клавиши", "Прочее"};
    private static final int W = 260, H = 214, ROW = 19;
    private static int tab;

    private record Zone(int x, int y, int w, int h, Runnable action) {}

    private final Screen parent;
    private final List<Zone> zones = new ArrayList<>();
    private KeyMapping binding;
    private String status = "";
    private int left, top, row, mouseX, mouseY;

    public GlassScreen(Screen parent) {
        super(Component.literal("LitePrinter"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        // No blur and no darkening: the world stays visible behind the glass.
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        zones.clear();
        mouseX = mx;
        mouseY = my;
        left = (width - W) / 2;
        top = (height - H) / 2;
        glass(g, left, top, W, H, Config.data.glassOpacity);

        int tw = (W - 16) / TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            button(g, left + 8 + i * tw, top + 6, tw - 3, 16, TABS[i], tab == i, () -> {
                tab = index;
                binding = null;
            });
        }
        row = top + 28;
        Config.Data c = Config.data;
        switch (tab) {
            case 0 -> {
                number(g, "Радиус", () -> String.format("%.1f", c.radius), () -> c.radius = Math.max(2, c.radius - 0.5), () -> c.radius = Math.min(4.5, c.radius + 0.5));
                number(g, "Пауза между блоками (тики)", () -> "" + c.delayTicks, () -> c.delayTicks = Math.max(1, c.delayTicks - 1), () -> c.delayTicks = Math.min(40, c.delayTicks + 1));
                toggle(g, "По слоям снизу вверх", c.bottomUp, () -> c.bottomUp = !c.bottomUp);
                toggle(g, "Ходить самому", c.autoWalk, () -> c.autoWalk = !c.autoWalk);
                toggle(g, "Плавная камера", c.smoothCamera, () -> c.smoothCamera = !c.smoothCamera);
                number(g, "Скорость камеры", () -> "" + c.cameraSpeed, () -> c.cameraSpeed = Math.max(3, c.cameraSpeed - 3), () -> c.cameraSpeed = Math.min(45, c.cameraSpeed + 3));
                toggle(g, "Поворот блоков как в схеме", c.matchRotation, () -> c.matchRotation = !c.matchRotation);
                toggle(g, "Порядок из order.txt", c.useOrderFile, () -> c.useOrderFile = !c.useOrderFile);
            }
            case 1 -> {
                toggle(g, "Шалкеры из инвентаря", c.useInventoryShulkers, () -> c.useInventoryShulkers = !c.useInventoryShulkers);
                toggle(g, "Шалкеры рядом", c.useNearbyShulkers, () -> c.useNearbyShulkers = !c.useNearbyShulkers);
                number(g, "Радиус поиска", () -> "" + c.shulkerSearchRadius, () -> c.shulkerSearchRadius = Math.max(4, c.shulkerSearchRadius - 4), () -> c.shulkerSearchRadius = Math.min(32, c.shulkerSearchRadius + 4));
                number(g, "Стаков за раз", () -> "" + c.stacksPerTrip, () -> c.stacksPerTrip = Math.max(1, c.stacksPerTrip - 1), () -> c.stacksPerTrip = Math.min(27, c.stacksPerTrip + 1));
            }
            case 2 -> {
                for (KeyMapping k : LitePrinter.keys) {
                    String value = binding == k ? "нажми клавишу…" : k.getTranslatedKeyMessage().getString();
                    label(g, I18n.get(k.getName()));
                    button(g, left + W - 100, row, 68, 16, value, binding == k, () -> binding = k);
                    button(g, left + W - 28, row, 20, 16, "✕", false, () -> bind(k, InputConstants.UNKNOWN));
                    row += ROW;
                }
                toggle(g, "Кнопки в паузе и инвентаре", c.screenButtons, () -> c.screenButtons = !c.screenButtons);
            }
            default -> {
                number(g, "Прозрачность стекла", () -> c.glassOpacity + "%", () -> c.glassOpacity = Math.max(5, c.glassOpacity - 5), () -> c.glassOpacity = Math.min(90, c.glassOpacity + 5));
                wide(g, "Пропускать блок из руки", this::skipHeld);
                wide(g, "Очистить список пропуска (" + c.skipBlocks.size() + ")", () -> c.skipBlocks.clear());
                wide(g, "Экспорт настроек в файл", this::exportFile);
                wide(g, "Импорт настроек из файла", this::importFile);
                wide(g, "Экспорт в буфер обмена", () -> {
                    minecraft.keyboardHandler.setClipboard(Config.export());
                    status = "Скопировано";
                });
                wide(g, "Импорт из буфера обмена", () -> status = Config.importFrom(minecraft.keyboardHandler.getClipboard()) ? "Загружено" : "Неверные данные");
            }
        }
        g.drawString(font, status, left + 10, top + H - 34, 0xFFB8E8FF);
        boolean running = Builder.INSTANCE.running();
        button(g, left + 8, top + H - 22, 120, 16, running ? "■ Стоп" : "▶ Старт", running, () -> {
            onClose();
            Builder.INSTANCE.toggle();
        });
        button(g, left + W - 128, top + H - 22, 120, 16, "Закрыть", false, this::onClose);
    }

    private static void rounded(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x + 3, y, x + w - 3, y + 1, color);
        g.fill(x + 1, y + 1, x + w - 1, y + 3, color);
        g.fill(x, y + 3, x + w, y + h - 3, color);
        g.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, color);
        g.fill(x + 3, y + h - 1, x + w - 3, y + h, color);
    }

    private static void glass(GuiGraphics g, int x, int y, int w, int h, int opacity) {
        int alpha = opacity * 255 / 100;
        rounded(g, x, y, w, h, (alpha << 24) | 0x1A2433);
        g.fillGradient(x + 2, y + 2, x + w - 2, y + h / 3, 0x30FFFFFF, 0x00FFFFFF);
        g.fill(x + 3, y, x + w - 3, y + 1, 0x90FFFFFF);
        g.fill(x, y + 3, x + 1, y + h - 3, 0x50FFFFFF);
        g.fill(x + w - 1, y + 3, x + w, y + h - 3, 0x30FFFFFF);
        g.fill(x + 3, y + h - 1, x + w - 3, y + h, 0x25FFFFFF);
    }

    private void button(GuiGraphics g, int x, int y, int w, int h, String text, boolean active, Runnable action) {
        boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        rounded(g, x, y, w, h, active ? 0x8044AAFF : hover ? 0x50FFFFFF : 0x28FFFFFF);
        g.fill(x + 3, y, x + w - 3, y + 1, 0x60FFFFFF);
        g.drawCenteredString(font, font.plainSubstrByWidth(text, w - 4), x + w / 2, y + (h - 8) / 2, 0xFFFFFFFF);
        zones.add(new Zone(x, y, w, h, action));
    }

    private void label(GuiGraphics g, String text) {
        g.drawString(font, text, left + 10, row + 4, 0xFFFFFFFF);
    }

    private void toggle(GuiGraphics g, String name, boolean value, Runnable action) {
        label(g, name);
        button(g, left + W - 58, row, 50, 16, value ? "Вкл" : "Выкл", value, action);
        row += ROW;
    }

    private void number(GuiGraphics g, String name, Supplier<String> value, Runnable less, Runnable more) {
        label(g, name);
        button(g, left + W - 78, row, 20, 16, "−", false, less);
        g.drawCenteredString(font, value.get(), left + W - 43, row + 4, 0xFFFFFFFF);
        button(g, left + W - 28, row, 20, 16, "+", false, more);
        row += ROW;
    }

    private void wide(GuiGraphics g, String name, Runnable action) {
        button(g, left + 8, row, W - 16, 16, name, false, action);
        row += ROW;
    }

    private void skipHeld() {
        if (minecraft.player != null && minecraft.player.getMainHandItem().getItem() instanceof BlockItem item) {
            String id = BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString();
            if (!Config.data.skipBlocks.contains(id)) Config.data.skipBlocks.add(id);
            status = "Пропускаю " + id;
        } else {
            status = "Возьми блок в руку";
        }
    }

    private void exportFile() {
        try {
            Files.createDirectories(Config.DIR);
            Files.writeString(Config.EXPORT, Config.export());
            status = "config/liteprinter/export.json";
        } catch (IOException e) {
            status = "Не удалось записать файл";
        }
    }

    private void importFile() {
        try {
            status = Config.importFrom(Files.readString(Config.EXPORT)) ? "Загружено" : "Неверный файл";
        } catch (IOException e) {
            status = "Нет файла export.json";
        }
    }

    private void bind(KeyMapping key, InputConstants.Key value) {
        key.setKey(value);
        KeyMapping.resetMapping();
        minecraft.options.save();
        binding = null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (binding != null && event.button() != 0) {
            bind(binding, InputConstants.Type.MOUSE.getOrCreate(event.button()));
            return true;
        }
        for (Zone z : List.copyOf(zones)) {
            if (event.x() >= z.x && event.x() < z.x + z.w && event.y() >= z.y && event.y() < z.y + z.h) {
                z.action.run();
                Config.save();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (binding != null) {
            bind(binding, event.key() == 256 ? InputConstants.UNKNOWN : InputConstants.getKey(event));
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        Config.save();
        minecraft.setScreen(parent);
    }
}
