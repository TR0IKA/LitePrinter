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
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.function.IntConsumer;

/** The menu, in two looks: translucent "liquid glass" and Material Design 3. */
public class GlassScreen extends Screen {
    private static final String[] TABS = {"Стройка", "Подмостки", "Жидк./сунд.", "Шалкеры", "Клавиши", "Вид", "Настройки"};
    private static final int W = 330, H = 226, RAIL = 84, ROW = 21;
    private static int tab;

    private record Zone(float x, float y, float w, float h, Runnable action) {}
    private record Slider(int x, int y, int w, int min, int max, IntConsumer set) {}

    private final Screen parent;
    private final List<Zone> zones = new ArrayList<>();
    private final List<Slider> sliders = new ArrayList<>();
    private final Map<String, Float> anim = new HashMap<>();
    private Slider dragging;
    private KeyMapping binding;
    /** Non-null while choosing blocks. */
    private List<String> picking;
    private int page;
    private String status = "";
    private float scale = 1;
    private int left, top, row, mouseX, mouseY;

    public GlassScreen(Screen parent) {
        super(Component.literal("LitePrinter"));
        this.parent = parent;
    }

    private static boolean md() {
        return Config.data.materialTheme;
    }

    private static int text() {
        return md() ? 0xFFE6E0E9 : 0xFFFFFFFF;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        // The background is drawn in render().
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        zones.clear();
        sliders.clear();
        if (md()) g.fill(0, 0, width, height, 0x66000000);
        else if (Config.data.glassBlur) g.blurBeforeThisStratum();

        // Shrink on small phone screens.
        scale = Math.min(1f, Math.min(width / (W + 8f), height / (H + 8f)));
        mouseX = (int) (mx / scale);
        mouseY = (int) (my / scale);
        left = (int) ((width / scale - W) / 2);
        top = (int) ((height / scale - H) / 2);
        g.pose().pushMatrix();
        g.pose().scale(scale, scale);

        panel(g);
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            pill(g, left + 6, top + 8 + i * 22, RAIL - 12, 19, TABS[i], tab == i && picking == null, false, () -> {
                tab = index;
                binding = null;
                picking = null;
            });
        }
        row = top + 10;
        if (picking != null) picker(g);
        else content(g);

        g.drawString(font, font.plainSubstrByWidth(status, W - RAIL - 12), left + RAIL + 4, top + H - 36, md() ? 0xFFD0BCFF : 0xFFB8E8FF);
        boolean running = Builder.INSTANCE.running();
        pill(g, left + RAIL + 4, top + H - 25, 112, 18, running ? "■ Стоп" : "▶ Старт", true, true, () -> {
            onClose();
            Builder.INSTANCE.toggle();
        });
        pill(g, left + W - 120, top + H - 25, 112, 18, picking != null ? "Назад" : "Закрыть", false, true, () -> {
            if (picking != null) picking = null;
            else onClose();
        });
        g.pose().popMatrix();
    }

    private void content(GuiGraphics g) {
        Config.Data c = Config.data;
        switch (tab) {
            case 0 -> {
                slider(g, "Радиус", String.format("%.1f", c.radius), (int) Math.round(c.radius * 10), 20, 45, v -> c.radius = v / 10.0);
                slider(g, "Пауза, тики", "" + c.delayTicks, c.delayTicks, 1, 40, v -> c.delayTicks = v);
                toggle(g, "Слоями снизу вверх", c.bottomUp, () -> c.bottomUp = !c.bottomUp);
                toggle(g, "Ходить самому", c.autoWalk, () -> c.autoWalk = !c.autoWalk);
                toggle(g, "Плавная камера", c.smoothCamera, () -> c.smoothCamera = !c.smoothCamera);
                slider(g, "Скорость камеры", "" + c.cameraSpeed, c.cameraSpeed, 3, 45, v -> c.cameraSpeed = v);
                toggle(g, "Поворот блоков", c.matchRotation, () -> c.matchRotation = !c.matchRotation);
                toggle(g, "Порядок из order.txt", c.useOrderFile, () -> c.useOrderFile = !c.useOrderFile);
            }
            case 1 -> {
                toggle(g, "Ставить подмостки", c.useScaffold, () -> c.useScaffold = !c.useScaffold);
                toggle(g, "Убирать после стройки", c.removeScaffold, () -> c.removeScaffold = !c.removeScaffold);
                wide(g, "Выбрать блоки (" + c.scaffoldBlocks.size() + ")", () -> pick(c.scaffoldBlocks));
                wide(g, "Убрать подмостки сейчас", () -> {
                    onClose();
                    Builder.INSTANCE.removeScaffold();
                });
            }
            case 2 -> {
                toggle(g, "Жидкости (вёдрами)", c.buildFluids, () -> c.buildFluids = !c.buildFluids);
                toggle(g, "Заполнять сундуки", c.fillContainers, () -> c.fillContainers = !c.fillContainers);
            }
            case 3 -> {
                toggle(g, "Из инвентаря", c.useInventoryShulkers, () -> c.useInventoryShulkers = !c.useInventoryShulkers);
                toggle(g, "Стоящие рядом", c.useNearbyShulkers, () -> c.useNearbyShulkers = !c.useNearbyShulkers);
                slider(g, "Радиус поиска", "" + c.shulkerSearchRadius, c.shulkerSearchRadius, 4, 32, v -> c.shulkerSearchRadius = v);
                slider(g, "Стаков за раз", "" + c.stacksPerTrip, c.stacksPerTrip, 1, 27, v -> c.stacksPerTrip = v);
            }
            case 4 -> {
                for (KeyMapping k : LitePrinter.keys) {
                    g.drawString(font, I18n.get(k.getName()), left + RAIL + 4, row, text());
                    String value = binding == k ? "нажми клавишу…" : k.getTranslatedKeyMessage().getString();
                    pill(g, left + RAIL + 4, row + 11, W - RAIL - 40, 17, value, binding == k, true, () -> binding = k);
                    pill(g, left + W - 30, row + 11, 22, 17, "✕", false, true, () -> bind(k, InputConstants.UNKNOWN));
                    row += 34;
                }
                toggle(g, "Кнопки в паузе/инвентаре", c.screenButtons, () -> c.screenButtons = !c.screenButtons);
            }
            case 5 -> {
                toggle(g, "Material Design 3", c.materialTheme, () -> c.materialTheme = !c.materialTheme);
                toggle(g, "Стекло: размытие фона", c.glassBlur, () -> c.glassBlur = !c.glassBlur);
                slider(g, "Стекло: плотность", c.glassOpacity + "%", c.glassOpacity, 5, 90, v -> c.glassOpacity = v);
            }
            default -> {
                wide(g, "Пропускаемые блоки (" + c.skipBlocks.size() + ")", () -> pick(c.skipBlocks));
                wide(g, "Экспорт настроек в файл", this::exportFile);
                wide(g, "Импорт настроек из файла", this::importFile);
                wide(g, "Экспорт в буфер обмена", () -> {
                    minecraft.keyboardHandler.setClipboard(Config.export());
                    status = "Скопировано";
                });
                wide(g, "Импорт из буфера обмена", () -> status = Config.importFrom(minecraft.keyboardHandler.getClipboard()) ? "Загружено" : "Неверные данные");
            }
        }
    }

    private void pick(List<String> list) {
        picking = list;
        page = 0;
        status = "Нажми на блок, чтобы отметить";
    }

    /** Grid of the already chosen blocks, the ones in the inventory and common scaffold blocks. */
    private void picker(GuiGraphics g) {
        Set<String> ids = new LinkedHashSet<>(picking);
        if (minecraft.player != null) {
            for (int i = 0; i < 36; i++) {
                if (minecraft.player.getInventory().getItem(i).getItem() instanceof BlockItem b) ids.add(Util.id(b.getBlock()));
            }
        }
        Collections.addAll(ids, "minecraft:dirt", "minecraft:cobblestone", "minecraft:netherrack", "minecraft:cobbled_deepslate",
                "minecraft:stone", "minecraft:oak_planks", "minecraft:slime_block", "minecraft:sandstone");
        List<String> all = new ArrayList<>(ids);
        int columns = 9, perPage = columns * 6;
        int pages = Math.max(1, (all.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        String hovered = null;
        for (int i = page * perPage; i < Math.min(all.size(), (page + 1) * perPage); i++) {
            String id = all.get(i);
            int n = i - page * perPage;
            int x = left + RAIL + 6 + n % columns * 26, y = top + 8 + n / columns * 26;
            boolean on = picking.contains(id);
            round(g, x, y, 24, 24, 7, on ? (md() ? 0xFF4F378B : 0xA044AAFF) : (md() ? 0xFF2B2930 : 0x28FFFFFF));
            var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
            g.renderItem(new ItemStack(block), x + 4, y + 4);
            if (mouseX >= x && mouseX < x + 24 && mouseY >= y && mouseY < y + 24) hovered = block.getName().getString();
            zone(x, y, 24, 24, () -> {
                if (!picking.remove(id)) picking.add(id);
                status = block.getName().getString() + (picking.contains(id) ? " ✔" : " ✖");
            });
        }
        if (hovered != null) status = hovered;
        if (pages > 1) {
            pill(g, left + RAIL + 6, top + 168, 40, 16, "<", false, true, () -> page = Math.max(0, page - 1));
            pill(g, left + W - 48, top + 168, 40, 16, ">", false, true, () -> page = Math.min(pages - 1, page + 1));
        }
    }

    private static void round(GuiGraphics g, int x, int y, int w, int h, int r, int color) {
        r = Math.min(r, Math.min(w, h) / 2);
        g.fill(x, y + r, x + w, y + h - r, color);
        int alpha = color >>> 24;
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            double inset = r - Math.sqrt(r * r - dy * dy);
            int whole = (int) Math.ceil(inset);
            g.fill(x + whole, y + i, x + w - whole, y + i + 1, color);
            g.fill(x + whole, y + h - i - 1, x + w - whole, y + h - i, color);
            // Partly transparent edge pixel smooths the corner.
            int edge = ((int) (alpha * (whole - inset)) << 24) | (color & 0xFFFFFF);
            if (whole > 0) {
                for (int yy : new int[] {y + i, y + h - i - 1}) {
                    g.fill(x + whole - 1, yy, x + whole, yy + 1, edge);
                    g.fill(x + w - whole, yy, x + w - whole + 1, yy + 1, edge);
                }
            }
        }
    }

    private void panel(GuiGraphics g) {
        if (md()) {
            round(g, left, top, W, H, 16, 0xFF141218);
            round(g, left + 2, top + 2, RAIL - 4, H - 4, 14, 0xFF211F26);
            return;
        }
        int alpha = Config.data.glassOpacity * 255 / 100;
        // Soft shadow, bright rim, tinted body.
        round(g, left - 3, top - 1, W + 6, H + 6, 19, 0x18000000);
        round(g, left - 1, top - 1, W + 2, H + 2, 17, 0x55FFFFFF);
        round(g, left, top, W, H, 16, (alpha << 24) | 0x1A2740);
        g.fillGradient(left + 6, top + 2, left + W - 6, top + H / 3, 0x38FFFFFF, 0x00FFFFFF);
        g.fillGradient(left + 6, top + H - 40, left + W - 6, top + H - 2, 0x00A0D8FF, 0x22A0D8FF);
        round(g, left + 3, top + 3, RAIL - 6, H - 6, 13, 0x20FFFFFF);
        // A highlight that slowly slides along the top edge.
        int sheen = (int) (System.currentTimeMillis() / 18 % (W - 80));
        g.fill(left + 20 + sheen, top, left + 60 + sheen, top + 1, 0xB0FFFFFF);
    }

    private void zone(int x, int y, int w, int h, Runnable action) {
        zones.add(new Zone(x, y, w, h, action));
    }

    private boolean over(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void pill(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, boolean filled, Runnable action) {
        boolean hover = over(x, y, w, h);
        int color = active ? (md() ? 0xFF4F378B : 0x9044AAFF)
                : filled ? (md() ? 0xFF4A4458 : 0x30FFFFFF) : 0;
        if (color != 0) round(g, x, y, w, h, h / 2, color);
        if (hover) round(g, x, y, w, h, h / 2, 0x18FFFFFF);
        if (!md() && color != 0) g.fill(x + h / 2, y, x + w - h / 2, y + 1, 0x60FFFFFF);
        int tc = md() ? (active ? 0xFFEADDFF : 0xFFCAC4D0) : 0xFFFFFFFF;
        g.drawCenteredString(font, font.plainSubstrByWidth(label, w - 4), x + w / 2, y + (h - 8) / 2, tc);
        zone(x, y, w, h, action);
    }

    private void toggle(GuiGraphics g, String name, boolean value, Runnable action) {
        g.drawString(font, name, left + RAIL + 4, row + 4, text());
        int x = left + W - 40, y = row;
        float t = anim.getOrDefault(name, value ? 1f : 0f);
        t += ((value ? 1f : 0f) - t) * 0.3f;
        anim.put(name, t);
        int track = value ? (md() ? 0xFFD0BCFF : 0xD044BBFF) : (md() ? 0xFF36343B : 0x40FFFFFF);
        if (md() && !value) round(g, x - 1, y - 1, 34, 18, 9, 0xFF938F99);
        round(g, x, y, 32, 16, 8, track);
        int knob = value ? 12 : (md() ? 8 : 12);
        int color = md() ? (value ? 0xFF381E72 : 0xFF938F99) : 0xFFFFFFFF;
        round(g, x + 8 + Math.round(16 * t) - knob / 2, y + 8 - knob / 2, knob, knob, knob / 2, color);
        zone(left + RAIL, row - 2, W - RAIL - 4, ROW - 1, action);
        row += ROW;
    }

    private void slider(GuiGraphics g, String name, String shown, int value, int min, int max, IntConsumer set) {
        g.drawString(font, name, left + RAIL + 4, row + 4, text());
        int x = left + W - 108, w = 70;
        g.drawString(font, shown, left + W - 6 - font.width(shown), row + 4, text());
        int fill = (value - min) * w / (max - min);
        round(g, x, row + 5, w, 6, 3, md() ? 0xFF4A4458 : 0x40FFFFFF);
        round(g, x, row + 5, Math.max(6, fill), 6, 3, md() ? 0xFFD0BCFF : 0xE044BBFF);
        if (md()) round(g, x + fill - 2, row, 4, 16, 2, 0xFFD0BCFF);
        else round(g, x + fill - 6, row + 2, 12, 12, 6, 0xFFFFFFFF);
        sliders.add(new Slider(x, row, w, min, max, set));
        row += ROW;
    }

    private void wide(GuiGraphics g, String name, Runnable action) {
        pill(g, left + RAIL + 4, row, W - RAIL - 12, 18, name, false, true, action);
        row += ROW;
    }

    private void slide(Slider s, double x) {
        double part = Math.clamp((x / scale - s.x) / s.w, 0, 1);
        s.set.accept(s.min + (int) Math.round(part * (s.max - s.min)));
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
        double x = event.x() / scale, y = event.y() / scale;
        for (Slider s : sliders) {
            if (x >= s.x - 6 && x <= s.x + s.w + 6 && y >= s.y && y < s.y + 18) {
                dragging = s;
                slide(s, event.x());
                return true;
            }
        }
        for (Zone z : List.copyOf(zones)) {
            if (x >= z.x && x < z.x + z.w && y >= z.y && y < z.y + z.h) {
                z.action.run();
                Config.save();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging == null) return super.mouseDragged(event, dx, dy);
        slide(dragging, event.x());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging != null) Config.save();
        dragging = null;
        return super.mouseReleased(event);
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
