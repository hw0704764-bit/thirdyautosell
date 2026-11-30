package thirdy.autosell;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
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
import java.util.Properties;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ThirdyAutoSellClient implements ClientModInitializer {
    // ---- config ----
    static String command = "sell";
    static int minDelaySec = 2;           // pause between sell cycles
    static int maxDelaySec = 4;
    static int minPauseSec = 1;           // absolute minimum pause between cycles
    static int clicksPerTick = 6;         // items moved per batch
    static int tickDelay = 1;             // ticks between batches (1 tick = 50ms)
    static int confirmDelayMs = 120;      // wait before clicking confirm
    static int closeDelayMs = 120;        // wait before closing the GUI
    static String confirmKeyword = "confirm,sell,accept"; // names of the confirm button
    static int confirmSlot = -1;          // set a slot number to click it directly (-1 = search by name)
    static String moneyKeyword = "sold,sell,received,earned"; // chat message must contain one of these to count money
    static boolean includeHotbar = false;
    static boolean onlyWhenInvHasItems = true;
    static boolean pauseWhenScreenOpen = true;

    // ---- state ----
    enum State { IDLE, WAIT_GUI, FILLING, CONFIRM, CLOSING }
    static State state = State.IDLE;
    static boolean enabled = false;
    static long nextRun = 0, actionAt = 0, guiDeadline = 0;
    static int sellCount = 0, clicksThisCycle = 0;
    static int lastCount = -1, stuck = 0;
    static final Random RNG = new Random();

    // ---- stats ----
    static long startClock = 0;           // wall-clock time of first start
    static long runMs = 0;                // accumulated running time
    static long runStart = 0;             // when current run began
    static double totalMoney = 0;
    static int moneyHits = 0;
    static final Pattern MONEY = Pattern.compile("\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kKmMbB]?)");

    static KeyBinding openKey, toggleKey;
    static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    @Override
    public void onInitializeClient() {
        loadConfig();
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register(this::renderHud);

        // read server messages to track money earned
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) onServerMessage(message.getString());
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> {
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[thirdyAUTOSELL] loaded. Right Shift = settings, Right Ctrl = on/off"));
                    }
                }));
    }

    // ---------------- Money tracking ----------------
    static void onServerMessage(String raw) {
        if (!enabled) return;
        String lower = raw.toLowerCase();
        boolean match = false;
        for (String k : moneyKeyword.toLowerCase().split(",")) {
            k = k.trim();
            if (!k.isEmpty() && lower.contains(k)) { match = true; break; }
        }
        if (!match) return;

        Matcher m = MONEY.matcher(raw);
        if (!m.find()) return;                // only the first $ amount in the message is counted
        try {
            double v = Double.parseDouble(m.group(1).replace(",", ""));
            switch (m.group(2).toLowerCase()) {
                case "k" -> v *= 1_000;
                case "m" -> v *= 1_000_000;
                case "b" -> v *= 1_000_000_000;
                default -> { }
            }
            totalMoney += v;
            moneyHits++;
        } catch (NumberFormatException ignored) { }
    }

    static long currentRunMs() {
        return runMs + (enabled ? System.currentTimeMillis() - runStart : 0);
    }

    static String fmtMoney(double v) {
        if (v >= 1_000_000_000) return String.format("$%.2fB", v / 1_000_000_000);
        if (v >= 1_000_000) return String.format("$%.2fM", v / 1_000_000);
        if (v >= 1_000) return String.format("$%.2fK", v / 1_000);
        return String.format("$%.0f", v);
    }

    static String fmtTime(long ms) {
        long s = ms / 1000;
        return String.format("%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    static String avgPerHour() {
        long ms = currentRunMs();
        if (ms < 60_000) return "calculating...";
        return fmtMoney(totalMoney / (ms / 3_600_000.0)) + "/hr";
    }

    static void resetStats() {
        long now = System.currentTimeMillis();
        runMs = 0;
        runStart = now;
        startClock = enabled ? now : 0;
        totalMoney = 0;
        moneyHits = 0;
        sellCount = 0;
    }

    // ---------------- Main loop ----------------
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
                    lastCount = -1;
                    stuck = 0;
                    actionAt = now + 50;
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
                int end = Math.min(handler.slots.size(), containerSize + (includeHotbar ? 36 : 27));

                // count items left in the player's inventory (progress detection)
                int count = 0;
                for (int i = containerSize; i < end; i++) {
                    if (handler.slots.get(i).hasStack()) count++;
                }
                if (lastCount != -1 && count >= lastCount) stuck++; else stuck = 0;
                lastCount = count;

                if (count == 0 || stuck >= 3 || clicksThisCycle > containerSize * 3) {
                    state = State.CONFIRM;
                    actionAt = now + confirmDelayMs;
                    return;
                }

                int done = 0;
                int perTick = Math.max(1, clicksPerTick);
                for (int i = containerSize; i < end && done < perTick; i++) {
                    if (!handler.slots.get(i).hasStack()) continue;
                    mc.interactionManager.clickSlot(handler.syncId, i, 0, SlotActionType.QUICK_MOVE, mc.player);
                    done++;
                    clicksThisCycle++;
                }
                actionAt = now + 50L * Math.max(1, tickDelay);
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
                }
                state = State.CLOSING;
                actionAt = now + closeDelayMs;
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

    // ---------------- HUD ----------------
    private void renderHud(DrawContext ctx, net.minecraft.client.render.RenderTickCounter tc) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!enabled || mc.options.hudHidden) return;
        var tr = mc.textRenderer;

        String status = switch (state) {
            case IDLE -> "Next sell in " + Math.max(0, (nextRun - System.currentTimeMillis()) / 1000) + "s";
            case WAIT_GUI -> "Opening sell menu...";
            case FILLING -> "Placing items...";
            case CONFIRM -> "Confirming...";
            case CLOSING -> "Finishing...";
        };
        String since = startClock == 0 ? "--" :
                new java.text.SimpleDateFormat("hh:mm a").format(new java.util.Date(startClock));

        String[] lines = {
                status,
                "Cycles: " + sellCount,
                "Started: " + since,
                "Runtime: " + fmtTime(currentRunMs()),
                "Sold: " + fmtMoney(totalMoney),
                "Avg: " + avgPerHour()
        };
        int w = tr.getWidth("thirdyAUTOSELL");
        for (String s : lines) w = Math.max(w, tr.getWidth(s));
        w += 14;
        int h = 16 + lines.length * 12;

        ctx.fill(4, 4, 4 + w, 4 + h, 0xAA000000);
        ctx.fill(4, 4, 6, 4 + h, 0xFF55FF55);
        ctx.drawTextWithShadow(tr, "thirdyAUTOSELL", 11, 8, 0xFF55FF55);
        int y = 20;
        for (int i = 0; i < lines.length; i++) {
            int color = i == 0 ? 0xFFFFFFFF : (i >= 4 ? 0xFFFFD866 : 0xFFAAAAAA);
            ctx.drawTextWithShadow(tr, lines[i], 11, y, color);
            y += 12;
        }
    }

    static void setEnabled(MinecraftClient mc, boolean value) {
        long now = System.currentTimeMillis();
        if (value && !enabled) {
            runStart = now;
            if (startClock == 0) startClock = now;
        } else if (!value && enabled) {
            runMs += now - runStart;
        }
        enabled = value;
        state = State.IDLE;
        schedule();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal("[thirdyAUTOSELL] " + (enabled ? "ON" : "OFF")), true);
        }
    }

    private static boolean hasItems(MinecraftClient mc) {
        var inv = mc.player.getInventory();
        for (int i = includeHotbar ? 0 : 9; i < 36; i++) {
            if (!inv.getStack(i).isEmpty()) return true;
        }
        return false;
    }

    static void schedule() {
        int lo = Math.max(minPauseSec, Math.min(minDelaySec, maxDelaySec));
        int hi = Math.max(lo, maxDelaySec);
        nextRun = System.currentTimeMillis() + (lo + RNG.nextInt(hi - lo + 1)) * 1000L;
    }

    // ---------------- Settings screen ----------------
    public static class SettingsScreen extends Screen {
        private ButtonWidget toggleBtn, invBtn;
        private TextFieldWidget cmdField;

        public SettingsScreen() { super(Text.literal("thirdyAUTOSELL")); }

        @Override
        protected void init() {
            int w = 200, x = width / 2 - w / 2, y = height / 2 - 90;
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

            addDrawableChild(ButtonWidget.builder(Text.literal("Reset stats"), b -> resetStats())
                    .dimensions(x, y + 145, w, 20).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                    .dimensions(x, y + 170, w, 20).build());
            refresh();
        }

        private void refresh() {
            toggleBtn.setMessage(Text.literal("Auto-sell: " + (enabled ? "ON" : "OFF")));
            invBtn.setMessage(Text.literal("Only sell if inventory has items: " + (onlyWhenInvHasItems ? "YES" : "NO")));
        }

        @Override
        public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.render(ctx, mouseX, mouseY, delta);
            ctx.drawCenteredTextWithShadow(textRenderer, "thirdyAUTOSELL", width / 2, height / 2 - 115, 0xFFFFD866);
            ctx.drawTextWithShadow(textRenderer, "Command (no slash):", width / 2 - 100, height / 2 - 72, 0xFFAAAAAA);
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

        int val() { return Math.max(1, (int) Math.round(value * 120)); }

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
        p.setProperty("minPauseSec", String.valueOf(minPauseSec));
        p.setProperty("clicksPerTick", String.valueOf(clicksPerTick));
        p.setProperty("tickDelay", String.valueOf(tickDelay));
        p.setProperty("confirmDelayMs", String.valueOf(confirmDelayMs));
        p.setProperty("closeDelayMs", String.valueOf(closeDelayMs));
        p.setProperty("confirmKeyword", confirmKeyword);
        p.setProperty("confirmSlot", String.valueOf(confirmSlot));
        p.setProperty("moneyKeyword", moneyKeyword);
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
            minPauseSec = Integer.parseInt(p.getProperty("minPauseSec", "" + minPauseSec));
            clicksPerTick = Integer.parseInt(p.getProperty("clicksPerTick", "" + clicksPerTick));
            tickDelay = Integer.parseInt(p.getProperty("tickDelay", "" + tickDelay));
            confirmDelayMs = Integer.parseInt(p.getProperty("confirmDelayMs", "" + confirmDelayMs));
            closeDelayMs = Integer.parseInt(p.getProperty("closeDelayMs", "" + closeDelayMs));
            confirmKeyword = p.getProperty("confirmKeyword", confirmKeyword);
            confirmSlot = Integer.parseInt(p.getProperty("confirmSlot", "" + confirmSlot));
            moneyKeyword = p.getProperty("moneyKeyword", moneyKeyword);
            includeHotbar = Boolean.parseBoolean(p.getProperty("includeHotbar", "" + includeHotbar));
            onlyWhenInvHasItems = Boolean.parseBoolean(p.getProperty("onlyWhenInvHasItems", "" + onlyWhenInvHasItems));
            pauseWhenScreenOpen = Boolean.parseBoolean(p.getProperty("pauseWhenScreenOpen", "" + pauseWhenScreenOpen));
        } catch (IOException | NumberFormatException e) { e.printStackTrace(); }
    }
}
