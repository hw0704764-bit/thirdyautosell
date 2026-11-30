package thirdy.autosell;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Random;

public class ThirdyAutoSellClient implements ClientModInitializer {
    // ---- config ----
    static String command = "sell";
    static int minDelaySec = 10;          // pause between sell cycles
    static int maxDelaySec = 25;
    static int placeMinMs = 400;          // delay between each item placed
    static int placeMaxMs = 1300;
    static String confirmKeyword = "confirm,sell,accept"; // names of the confirm button
    static int confirmSlot = -1;          // set a slot number to click it directly (-1 = search by name)
    static boolean includeHotbar = false;
    static boolean onlyWhenInvHasItems = true;
    static boolean pauseWhenScreenOpen = true;

    // ---- state ----
    enum State { IDLE, WAIT_GUI, FILLING, CONFIRM, CLOSING }
    static State state = State.IDLE;
    static boolean enabled = false;
    static long nextRun = 0, actionAt = 0, guiDeadline = 0;
    static int sellCount = 0, clicksThisCycle = 0;
    static final Random RNG = new Random();

    static KeyBinding openKey, toggleKey;
    static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    @Override
    public void onInitializeClient() {
        loadConfig();
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.reload", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register(this::renderHud);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> {
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[thirdyAUTOSELL] loaded. Right Shift = settings, Right Ctrl = on/off"));
                    }
                }));
    }

    static int rand(int lo, int hi) {
        if (hi < lo) hi = lo;
        return lo + RNG.nextInt(hi - lo + 1);
    }

    private void tick(MinecraftClient mc) {
        while (openKey.wasPressed()) {
            if (mc.currentScreen == null && mc.player != null) mc.setScreen(new SettingsScreen());
        }
        while (toggleKey.wasPressed()) setEnabled(mc, !enabled);

        if (mc.player == null || mc.getNetworkHandler() == null || mc.interactionManager == null) {
            state = State.IDLE;
            return;
        }
        if (!enabled) { state = State.IDLE; return; }

        long now = System.currentTimeMillis();
        switch (state) {
            case IDLE -> {
                if (pauseWhenScreenOpen && mc.currentScreen != null) return;
                if (now < nextRun) return;
                if (onlyWhenInvHasItems && !hasItems(mc)) { schedule(); return; }
                mc.getNetworkHandler().sendChatCommand(command);
                sellCount++;
                clicksThisCycle = 0;
                state = State.WAIT_GUI;
                guiDeadline = now + 5000;
            }
            case WAIT_GUI -> {
                if (mc.currentScreen instanceof GenericContainerScreen) {
                    state = State.FILLING;
                    actionAt = now + rand(placeMinMs, placeMaxMs);
                } else if (now > guiDeadline) {
                    state = State.IDLE;
                    schedule();
                }
            }
            case FILLING -> {
                if (!(mc.currentScreen instanceof GenericContainerScreen gcs)) {
                    state = State.IDLE; schedule(); return;
                }
                if (now < actionAt) return;
                var handler = gcs.getScreenHandler();
                int containerSize = handler.getRows() * 9;

                boolean full = true;
                for (int i = 0; i < containerSize; i++) {
                    if (!handler.slots.get(i).hasStack()) { full = false; break; }
                }
                List<Integer> candidates = new ArrayList<>();
                int end = Math.min(handler.slots.size(), containerSize + (includeHotbar ? 36 : 27));
                for (int i = containerSize; i < end; i++) {
                    if (handler.slots.get(i).hasStack()) candidates.add(i);
                }

                if (full || candidates.isEmpty() || clicksThisCycle > containerSize * 2) {
                    state = State.CONFIRM;
                    actionAt = now + rand(700, 1600);
                } else {
                    int slot = candidates.get(RNG.nextInt(candidates.size()));
                    mc.interactionManager.clickSlot(handler.syncId, slot, 0, SlotActionType.QUICK_MOVE, mc.player);
                    clicksThisCycle++;
                    actionAt = now + rand(placeMinMs, placeMaxMs);
                }
            }
            case CONFIRM -> {
                if (!(mc.currentScreen instanceof GenericContainerScreen gcs)) {
                    state = State.IDLE; schedule(); return;
                }
                if (now < actionAt) return;
                var handler = gcs.getScreenHandler();
                int containerSize = handler.getRows() * 9;
                int target = findConfirmSlot(handler, containerSize);
                if (target >= 0) {
                    mc.interactionManager.clickSlot(handler.syncId, target, 0, SlotActionType.PICKUP, mc.player);
                    actionAt = now + rand(700, 1400);
                } else {
                    actionAt = now + rand(300, 800);
                }
                state = State.CLOSING;
            }
            case CLOSING -> {
                if (now < actionAt) return;
                if (mc.currentScreen instanceof GenericContainerScreen) mc.player.closeHandledScreen();
                state = State.IDLE;
                schedule();
            }
        }
    }

    private static int findConfirmSlot(net.minecraft.screen.GenericContainerScreenHandler handler, int containerSize) {
        if (confirmSlot >= 0 && confirmSlot < containerSize) return confirmSlot;
        String[] words = confirmKeyword.toLowerCase().split(",");
        for (int i = 0; i < containerSize; i++) {
            var slot = handler.slots.get(i);
            if (!slot.hasStack()) continue;
            String name = slot.getStack().getName().getString().toLowerCase();
            for (String w : words) {
                w = w.trim();
                if (!w.isEmpty() && name.contains(w)) return i;
            }
        }
        return -1;
    }

    private void renderHud(DrawContext ctx, net.minecraft.client.render.RenderTickCounter tc) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!enabled || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        String l2 = switch (state) {
            case IDLE -> "Next sell in " + Math.max(0, (nextRun - System.currentTimeMillis()) / 1000) + "s";
            case WAIT_GUI -> "Opening sell menu...";
            case FILLING -> "Placing items...";
            case CONFIRM -> "Confirming...";
            case CLOSING -> "Finishing...";
        };
        String l3 = "Cycles: " + sellCount;
        int w = Math.max(tr.getWidth(l2), Math.max(tr.getWidth(l3), tr.getWidth("thirdyAUTOSELL"))) + 14;
        ctx.fill(4, 4, 4 + w, 48, 0xAA000000);
        ctx.fill(4, 4, 6, 48, 0xFF55FF55);
        ctx.drawTextWithShadow(tr, "thirdyAUTOSELL", 11, 8, 0xFF55FF55);
        ctx.drawTextWithShadow(tr, l2, 11, 20, 0xFFFFFFFF);
        ctx.drawTextWithShadow(tr, l3, 11, 32, 0xFFAAAAAA);
    }

    static void setEnabled(MinecraftClient mc, boolean value) {
        enabled = value;
        state = State.IDLE;
        schedule();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal("[thirdyAUTOSELL] " + (enabled ? "ON" : "OFF")), true);
        }
    }

    private static boolean hasItems(MinecraftClient mc) {
        var inv = mc.player.getInventory();
        for (int i = 9; i < 36; i++) if (!inv.getStack(i).isEmpty()) return true;
        return false;
    }

    static void schedule() {
        int lo = Math.max(5, Math.min(minDelaySec, maxDelaySec));
        int hi = Math.max(lo, maxDelaySec);
        nextRun = System.currentTimeMillis() + (lo + RNG.nextInt(hi - lo + 1)) * 1000L + RNG.nextInt(1000);
    }

    // ---------------- Settings screen ----------------
    public static class SettingsScreen extends Screen {
        private ButtonWidget toggleBtn, invBtn;
        private TextFieldWidget cmdField;

        public SettingsScreen() { super(Text.literal("thirdyAUTOSELL")); }

        @Override
        protected void init() {
            int w = 200, x = width / 2 - w / 2, y = height / 2 - 80;
            toggleBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                setEnabled(MinecraftClient.getInstance(), !enabled);
                refresh();
            }).dimensions(x, y, w, 20).build());

            cmdField = new TextFieldWidget(textRenderer, x, y + 40, w, 20, Text.literal("Command"));
            cmdField.setMaxLength(64);
            cmdField.setText(command);
            cmdField.setChangedListener(s -> command = s.replaceFirst("^/", "").trim());
            addDrawableChild(cmdField);

            addDrawableChild(new DelaySlider(x, y + 70, w, 20, true));
            addDrawableChild(new DelaySlider(x, y + 95, w, 20, false));

            invBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                onlyWhenInvHasItems = !onlyWhenInvHasItems;
                refresh();
            }).dimensions(x, y + 120, w, 20).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                    .dimensions(x, y + 150, w, 20).build());
            refresh();
        }

        private void refresh() {
            toggleBtn.setMessage(Text.literal("Auto-sell: " + (enabled ? "ON" : "OFF")));
            invBtn.setMessage(Text.literal("Only sell if inventory has items: " + (onlyWhenInvHasItems ? "YES" : "NO")));
        }

        @Override
        public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.render(ctx, mouseX, mouseY, delta);
            ctx.drawCenteredTextWithShadow(textRenderer, "thirdyAUTOSELL", width / 2, height / 2 - 105, 0xFFFFD866);
            ctx.drawTextWithShadow(textRenderer, "Command (no slash):", width / 2 - 100, height / 2 - 62, 0xFFAAAAAA);
        }

        @Override
        public void removed() { saveConfig(); }
    }

    static class DelaySlider extends SliderWidget {
        final boolean isMin;

        DelaySlider(int x, int y, int w, int h, boolean isMin) {
            super(x, y, w, h, Text.empty(), Math.min(1.0, (isMin ? minDelaySec : maxDelaySec) / 120.0));
            this.isMin = isMin;
            updateMessage();
        }

        int val() { return Math.max(5, (int) Math.round(value * 120)); }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal((isMin ? "Min pause between sells: " : "Max pause between sells: ") + val() + "s"));
        }

        @Override
        protected void applyValue() {
            if (isMin) {
                minDelaySec = val();
                if (maxDelaySec < minDelaySec) maxDelaySec = minDelaySec;
            } else {
                maxDelaySec = Math.max(val(), minDelaySec);
            }
        }
    }

    // ---------------- Config ----------------
    static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("thirdyautosell.properties");
    }

    static void saveConfig() {
        Properties p = new Properties();
        p.setProperty("command", command);
        p.setProperty("minDelaySec", String.valueOf(minDelaySec));
        p.setProperty("maxDelaySec", String.valueOf(maxDelaySec));
        p.setProperty("placeMinMs", String.valueOf(placeMinMs));
        p.setProperty("placeMaxMs", String.valueOf(placeMaxMs));
        p.setProperty("confirmKeyword", confirmKeyword);
        p.setProperty("confirmSlot", String.valueOf(confirmSlot));
        p.setProperty("includeHotbar", String.valueOf(includeHotbar));
        p.setProperty("onlyWhenInvHasItems", String.valueOf(onlyWhenInvHasItems));
        p.setProperty("pauseWhenScreenOpen", String.valueOf(pauseWhenScreenOpen));
        try (OutputStream out = Files.newOutputStream(configFile())) {
            p.store(out, "thirdyAUTOSELL config");
        } catch (IOException e) { e.printStackTrace(); }
    }

    static void loadConfig() {
        Properties p = new Properties();
        try {
            if (!Files.exists(configFile())) { saveConfig(); return; }
            try (InputStream in = Files.newInputStream(configFile())) { p.load(in); }
            command = p.getProperty("command", command).replaceFirst("^/", "");
            minDelaySec = Integer.parseInt(p.getProperty("minDelaySec", "" + minDelaySec));
            maxDelaySec = Integer.parseInt(p.getProperty("maxDelaySec", "" + maxDelaySec));
            placeMinMs = Integer.parseInt(p.getProperty("placeMinMs", "" + placeMinMs));
            placeMaxMs = Integer.parseInt(p.getProperty("placeMaxMs", "" + placeMaxMs));
            confirmKeyword = p.getProperty("confirmKeyword", confirmKeyword);
            confirmSlot = Integer.parseInt(p.getProperty("confirmSlot", "" + confirmSlot));
            includeHotbar = Boolean.parseBoolean(p.getProperty("includeHotbar", "" + includeHotbar));
            onlyWhenInvHasItems = Boolean.parseBoolean(p.getProperty("onlyWhenInvHasItems", "" + onlyWhenInvHasItems));
            pauseWhenScreenOpen = Boolean.parseBoolean(p.getProperty("pauseWhenScreenOpen", "" + pauseWhenScreenOpen));
        } catch (IOException | NumberFormatException e) { e.printStackTrace(); }
    }
}
