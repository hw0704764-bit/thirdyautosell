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
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ThirdyAutoSellClient implements ClientModInitializer {
    // ---- config ----
    static String command = "sell";
    static int minPauseMs = 2000;         // pause between sell cycles (1ms - 1,000,000ms = 1000s)
    static int maxPauseMs = 4000;
    static int itemsPerBatch = 3;         // items placed per batch (1 - 10, adjustable in settings)
    static int placeDelayMs = 750;        // delay between each batch placed in the sell GUI (1ms - 10s)
    static int confirmDelayMs = 120;      // wait before clicking confirm
    static int closeDelayMs = 120;        // wait before closing the GUI
    static int requiredSlots = 36;        // slots that must be full before selling (1 - 36)
    static int stuckLimit = 4;            // batches with no progress before giving up on this cycle
    static String confirmKeyword = "confirm,sell,accept"; // names of the confirm button
    static int confirmSlot = -1;          // set a slot number to click it directly (-1 = search by name)
    static String moneyKeyword = "sold,sell,received,earned"; // chat message must contain one of these to count money
    static boolean randomPick = true;     // pick random items to sell instead of in order
    static boolean includeHotbar = true;  // sell all 36 slots
    static boolean requireFullInv = true; // wait until enough slots are full before selling
    static boolean sellUntilEmpty = true; // keep selling cycles until the inventory is empty
    static boolean onlyWhenInvHasItems = true;
    static boolean pauseWhenScreenOpen = true;

    // auto reconnect
    static boolean autoReconnect = true;
    static int reconnectDelaySec = 10;    // wait before each reconnect attempt

    // auto home
    static boolean autoHome = true;
    static String homeCommand = "home 1";
    static int homeIntervalMin = 15;      // run home every X minutes
    static int homeWaitSec = 5;           // pause selling after /home (teleport warmup)

    // ---- state ----
    enum State { IDLE, WAIT_GUI, FILLING, CONFIRM, CLOSING }
    static State state = State.IDLE;
    static boolean enabled = false;
    static long nextRun = 0, actionAt = 0, guiDeadline = 0;
    static int sellCount = 0, clicksThisCycle = 0;
    static int lastCount = -1, stuck = 0;
    static final Random RNG = new Random();

    // sell-until-empty state
    static boolean draining = false;      // true while emptying the inventory over several cycles
    static boolean pendingCheck = false;  // check progress after a cycle finished
    static int startFilled = 0;           // filled slots when the cycle started

    // reconnect state
    static ServerInfo lastServer = null;
    static boolean reconnectPending = false;
    static long reconnectAt = 0;
    static int reconnectAttempts = 0;

    // home state
    static long nextHome = 0;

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
                    // remember the server so we can reconnect later
                    lastServer = client.getCurrentServerEntry();
                    reconnectPending = false;
                    state = State.IDLE;
                    draining = false;
                    pendingCheck = false;
                    schedule();
                    nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[thirdyAUTOSELL] loaded. Right Shift = settings, Right Ctrl = on/off"));
                    }
                }));

        // disconnected from server -> start auto reconnect
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            state = State.IDLE;
            if (autoReconnect && enabled && lastServer != null) {
                reconnectPending = true;
                reconnectAt = System.currentTimeMillis() + reconnectDelaySec * 1000L;
            }
        });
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
        long s = Math.max(0, ms) / 1000;
        return String.format("%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    // 1ms - 999ms shows as ms, 1000ms and above shows as seconds
    static String fmtPause(long ms) {
        if (ms < 1000) return ms + "ms";
        if (ms % 1000 == 0) return (ms / 1000) + "s";
        return String.format("%.1fs", ms / 1000.0);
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
        reconnectAttempts = 0;
    }

    // ---------------- Auto reconnect ----------------
    private void handleReconnect(MinecraftClient mc) {
        if (!reconnectPending || !autoReconnect || !enabled || lastServer == null) return;
        if (mc.world != null) return;
        if (mc.currentScreen instanceof ConnectScreen) return;   // already connecting
        long now = System.currentTimeMillis();
        if (now < reconnectAt) return;

        reconnectAt = now + reconnectDelaySec * 1000L;           // next retry if this one fails
        reconnectAttempts++;
        try {
            ConnectScreen.connect(new MultiplayerScreen(new TitleScreen()), mc,
                    ServerAddress.parse(lastServer.address), lastServer, false, null);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // ---------------- Main loop ----------------
    private void tick(MinecraftClient mc) {
        while (openKey.wasPressed()) {
            if (mc.currentScreen == null && mc.player != null) mc.setScreen(new SettingsScreen());
        }
        while (toggleKey.wasPressed()) setEnabled(mc, !enabled);

        if (mc.player == null || mc.getNetworkHandler() == null || mc.interactionManager == null) {
            state = State.IDLE;
            handleReconnect(mc);
            return;
        }
        if (!enabled) { state = State.IDLE; return; }

        long now = System.currentTimeMillis();
        switch (state) {
            case IDLE -> {
                if (pauseWhenScreenOpen && mc.currentScreen != null) return;

                // auto /home every X minutes
                if (autoHome && now >= nextHome) {
                    mc.getNetworkHandler().sendChatCommand(homeCommand);
                    nextHome = now + homeIntervalMin * 60_000L;
                    nextRun = Math.max(nextRun, now + homeWaitSec * 1000L);
                    return;
                }

                if (now < nextRun) return;

                // after a cycle: did the inventory actually get emptier?
                if (pendingCheck) {
                    pendingCheck = false;
                    int f = filledSlots(mc);
                    if (draining && (f == 0 || f >= startFilled)) draining = false;
                }

                // wait until enough slots are full (skipped while draining the rest)
                if (requireFullInv && !draining && filledSlots(mc) < needSlots()) {
                    nextRun = now + 500;        // re-check every 0.5s
                    return;
                }
                if (onlyWhenInvHasItems && !hasItems(mc)) { draining = false; schedule(); return; }

                startFilled = filledSlots(mc);
                draining = sellUntilEmpty && requireFullInv;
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
                    actionAt = now + 150;       // short wait so the GUI can sync
                } else if (now > guiDeadline) {
                    state = State.IDLE;
                    draining = false;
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

                // collect every inventory slot that still has an item
                List<Integer> candidates = new ArrayList<>();
                for (int i = containerSize; i < end; i++) {
                    if (handler.slots.get(i).hasStack()) candidates.add(i);
                }
                int count = candidates.size();

                // progress detection
                if (lastCount != -1 && count >= lastCount) stuck++; else stuck = 0;
                lastCount = count;

                if (count == 0 || stuck >= Math.max(1, stuckLimit) || clicksThisCycle > 200) {
                    state = State.CONFIRM;
                    actionAt = now + confirmDelayMs;
                    return;
                }

                int perBatch = Math.max(1, Math.min(10, itemsPerBatch));
                int done = 0;
                while (done < perBatch && !candidates.isEmpty()) {
                    int idx = randomPick ? RNG.nextInt(candidates.size()) : 0;
                    int slot = candidates.remove(idx);
                    mc.interactionManager.clickSlot(handler.syncId, slot, 0, SlotActionType.QUICK_MOVE, mc.player);
                    done++;
                    clicksThisCycle++;
                }
                actionAt = now + Math.max(1, placeDelayMs);   // place speed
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
                pendingCheck = true;
                schedule();
                nextRun = Math.max(nextRun, now + 400);   // let the server sync the inventory first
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
        if (!enabled || mc.options.hudHidden || mc.player == null) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        String status;
        if (state == State.IDLE) {
            int filled = filledSlots(mc);
            if (draining && filled > 0) {
                status = "Selling the rest: " + filled + " left";
            } else if (requireFullInv && filled < needSlots()) {
                status = "Waiting inventory: " + filled + "/" + needSlots();
            } else {
                status = "Next sell in " + fmtPause(Math.max(0, nextRun - now));
            }
        } else {
            status = switch (state) {
                case WAIT_GUI -> "Opening sell menu...";
                case FILLING -> "Placing " + Math.max(1, Math.min(10, itemsPerBatch)) + "/batch @ " + fmtPause(placeDelayMs);
                case CONFIRM -> "Confirming...";
                default -> "Finishing...";
            };
        }
        String since = startClock == 0 ? "--" :
                new java.text.SimpleDateFormat("hh:mm a").format(new java.util.Date(startClock));
        String home = autoHome ? "Home in: " + fmtTime(nextHome - now) : "Home: OFF";

        String[] lines = {
                status,
                "Cycles: " + sellCount,
                "Started: " + since,
                "Runtime: " + fmtTime(currentRunMs()),
                "Sold: " + fmtMoney(totalMoney),
                "Avg: " + avgPerHour(),
                home,
                "Reconnects: " + reconnectAttempts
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
            int color = i == 0 ? 0xFFFFFFFF : ((i == 4 || i == 5) ? 0xFFFFD866 : 0xFFAAAAAA);
            ctx.drawTextWithShadow(tr, lines[i], 11, y, color);
            y += 12;
        }
    }

    static void setEnabled(MinecraftClient mc, boolean value) {
        long now = System.currentTimeMillis();
        if (value && !enabled) {
            runStart = now;
            if (startClock == 0) startClock = now;
            nextHome = now + homeIntervalMin * 60_000L;
        } else if (!value && enabled) {
            runMs += now - runStart;
            reconnectPending = false;
        }
        enabled = value;
        state = State.IDLE;
        draining = false;
        pendingCheck = false;
        schedule();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal("[thirdyAUTOSELL] " + (enabled ? "ON" : "OFF")), true);
        }
    }

    // how many slots must be full before selling (1 - 36)
    private static int needSlots() {
        return Math.max(1, Math.min(requiredSlots, includeHotbar ? 36 : 27));
    }

    // number of filled slots in the inventory (main + hotbar if included)
    private static int filledSlots(MinecraftClient mc) {
        if (mc.player == null) return 0;
        var inv = mc.player.getInventory();
        int n = 0;
        for (int i = includeHotbar ? 0 : 9; i < 36; i++) {
            if (!inv.getStack(i).isEmpty()) n++;
        }
        return n;
    }

    private static boolean hasItems(MinecraftClient mc) {
        var inv = mc.player.getInventory();
        for (int i = includeHotbar ? 0 : 9; i < 36; i++) {
            if (!inv.getStack(i).isEmpty()) return true;
        }
        return false;
    }

    static void schedule() {
        long lo = Math.max(1, Math.min(minPauseMs, maxPauseMs));
        long hi = Math.max(lo, maxPauseMs);
        nextRun = System.currentTimeMillis() + lo + (long) (RNG.nextDouble() * (hi - lo + 1));
    }

    // ---------------- Settings screen ----------------
    public static class SettingsScreen extends Screen {
        private ButtonWidget toggleBtn, invBtn, fullBtn, drainBtn, randBtn, reconBtn, homeBtn;
        private TextFieldWidget cmdField;

        public SettingsScreen() { super(Text.literal("thirdyAUTOSELL")); }

        @Override
        protected void init() {
            int cw = 150, gap = 10;
            int fullW = cw * 2 + gap;
            int lx = width / 2 - fullW / 2;
            int rx = lx + cw + gap;
            int y = height / 2 - 112;

            toggleBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                setEnabled(MinecraftClient.getInstance(), !enabled);
                refresh();
            }).dimensions(lx, y, fullW, 20).build());

            cmdField = new TextFieldWidget(textRenderer, lx, y + 36, fullW, 20, Text.literal("Command"));
            cmdField.setMaxLength(64);
            cmdField.setText(command);
            cmdField.setChangedListener(s -> command = s.replaceFirst("^/", "").trim());
            addDrawableChild(cmdField);

            addDrawableChild(new PauseSlider(lx, y + 62, cw, 20, true));
            addDrawableChild(new PauseSlider(rx, y + 62, cw, 20, false));

            addDrawableChild(new SlotSlider(lx, y + 88, cw, 20));
            addDrawableChild(new BatchSlider(rx, y + 88, cw, 20));

            addDrawableChild(new PlaceSlider(lx, y + 114, fullW, 20));

            fullBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                requireFullInv = !requireFullInv;
                refresh();
            }).dimensions(lx, y + 140, cw, 20).build());

            drainBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                sellUntilEmpty = !sellUntilEmpty;
                refresh();
            }).dimensions(rx, y + 140, cw, 20).build());

            invBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                onlyWhenInvHasItems = !onlyWhenInvHasItems;
                refresh();
            }).dimensions(lx, y + 164, cw, 20).build());

            randBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                randomPick = !randomPick;
                refresh();
            }).dimensions(rx, y + 164, cw, 20).build());

            reconBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                autoReconnect = !autoReconnect;
                refresh();
            }).dimensions(lx, y + 188, cw, 20).build());

            homeBtn = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                autoHome = !autoHome;
                nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                refresh();
            }).dimensions(rx, y + 188, cw, 20).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("Reset stats"), b -> resetStats())
                    .dimensions(lx, y + 212, cw, 20).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                    .dimensions(rx, y + 212, cw, 20).build());
            refresh();
        }

        private void refresh() {
            toggleBtn.setMessage(Text.literal("Auto-sell: " + (enabled ? "ON" : "OFF")));
            fullBtn.setMessage(Text.literal("Wait for full slots: " + (requireFullInv ? "YES" : "NO")));
            drainBtn.setMessage(Text.literal("Sell until empty: " + (sellUntilEmpty ? "ON" : "OFF")));
            invBtn.setMessage(Text.literal("Only if has items: " + (onlyWhenInvHasItems ? "YES" : "NO")));
            randBtn.setMessage(Text.literal("Random pick: " + (randomPick ? "ON" : "OFF")));
            reconBtn.setMessage(Text.literal("Auto reconnect: " + (autoReconnect ? "ON" : "OFF")));
            homeBtn.setMessage(Text.literal("Auto /" + homeCommand + ": " + (autoHome ? "ON" : "OFF")));
        }

        @Override
        public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.render(ctx, mouseX, mouseY, delta);
            ctx.drawCenteredTextWithShadow(textRenderer, "thirdyAUTOSELL", width / 2, height / 2 - 130, 0xFFFFD866);
            ctx.drawTextWithShadow(textRenderer, "Sell command (no slash):", width / 2 - 155, height / 2 - 87, 0xFFAAAAAA);
        }

        @Override
        public void removed() { saveConfig(); }
    }

    // Log-scale slider: 1ms to 1,000,000ms (1000 seconds)
    static class PauseSlider extends SliderWidget {
        static final int MAX_MS = 1_000_000;
        final boolean isMin;

        PauseSlider(int x, int y, int w, int h, boolean isMin) {
            super(x, y, w, h, Text.empty(), toSlider(isMin ? minPauseMs : maxPauseMs));
            this.isMin = isMin;
            updateMessage();
        }

        static double toSlider(int ms) {
            ms = Math.max(1, Math.min(MAX_MS, ms));
            return Math.log10(ms) / 6.0;
        }

        int val() {
            long ms = Math.round(Math.pow(10, value * 6.0));
            return (int) Math.max(1, Math.min(MAX_MS, ms));
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal((isMin ? "Min pause: " : "Max pause: ") + fmtPause(val())));
        }

        @Override
        protected void applyValue() {
            if (isMin) {
                minPauseMs = val();
                if (maxPauseMs < minPauseMs) maxPauseMs = minPauseMs;
            } else {
                maxPauseMs = Math.max(val(), minPauseMs);
            }
        }
    }

    // Log-scale slider: 1ms to 10,000ms (10 seconds) - how fast items are placed in the sell GUI
    static class PlaceSlider extends SliderWidget {
        static final int MAX_MS = 10_000;

        PlaceSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Text.empty(), toSlider(placeDelayMs));
            updateMessage();
        }

        static double toSlider(int ms) {
            ms = Math.max(1, Math.min(MAX_MS, ms));
            return Math.log10(ms) / 4.0;
        }

        int val() {
            long ms = Math.round(Math.pow(10, value * 4.0));
            return (int) Math.max(1, Math.min(MAX_MS, ms));
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal("Place speed (delay per batch): " + fmtPause(val())));
        }

        @Override
        protected void applyValue() { placeDelayMs = val(); }
    }

    // Slider: 1 to 36 slots that must be full before selling
    static class SlotSlider extends SliderWidget {
        SlotSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Text.empty(), (Math.max(1, Math.min(36, requiredSlots)) - 1) / 35.0);
            updateMessage();
        }

        int val() { return 1 + (int) Math.round(value * 35); }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal("Sell at slots: " + val() + "/36"));
        }

        @Override
        protected void applyValue() { requiredSlots = val(); }
    }

    // Slider: 1 to 10 items placed per batch
    static class BatchSlider extends SliderWidget {
        BatchSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Text.empty(), (Math.max(1, Math.min(10, itemsPerBatch)) - 1) / 9.0);
            updateMessage();
        }

        int val() { return 1 + (int) Math.round(value * 9); }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal("Items per batch: " + val() + "/10"));
        }

        @Override
        protected void applyValue() { itemsPerBatch = val(); }
    }

    // ---------------- Config ----------------
    static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("thirdyautosell.properties");
    }

    static void saveConfig() {
        Properties p = new Properties();
        p.setProperty("command", command);
        p.setProperty("minPauseMs", String.valueOf(minPauseMs));
        p.setProperty("maxPauseMs", String.valueOf(maxPauseMs));
        p.setProperty("itemsPerBatch", String.valueOf(itemsPerBatch));
        p.setProperty("placeDelayMs", String.valueOf(placeDelayMs));
        p.setProperty("confirmDelayMs", String.valueOf(confirmDelayMs));
        p.setProperty("closeDelayMs", String.valueOf(closeDelayMs));
        p.setProperty("requiredSlots", String.valueOf(requiredSlots));
        p.setProperty("stuckLimit", String.valueOf(stuckLimit));
        p.setProperty("confirmKeyword", confirmKeyword);
        p.setProperty("confirmSlot", String.valueOf(confirmSlot));
        p.setProperty("moneyKeyword", moneyKeyword);
        p.setProperty("randomPick", String.valueOf(randomPick));
        p.setProperty("includeHotbar", String.valueOf(includeHotbar));
        p.setProperty("requireFullInv", String.valueOf(requireFullInv));
        p.setProperty("sellUntilEmpty", String.valueOf(sellUntilEmpty));
        p.setProperty("onlyWhenInvHasItems", String.valueOf(onlyWhenInvHasItems));
        p.setProperty("pauseWhenScreenOpen", String.valueOf(pauseWhenScreenOpen));
        p.setProperty("autoReconnect", String.valueOf(autoReconnect));
        p.setProperty("reconnectDelaySec", String.valueOf(reconnectDelaySec));
        p.setProperty("autoHome", String.valueOf(autoHome));
        p.setProperty("homeCommand", homeCommand);
        p.setProperty("homeIntervalMin", String.valueOf(homeIntervalMin));
        p.setProperty("homeWaitSec", String.valueOf(homeWaitSec));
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
            minPauseMs = Integer.parseInt(p.getProperty("minPauseMs", "" + minPauseMs));
            maxPauseMs = Integer.parseInt(p.getProperty("maxPauseMs", "" + maxPauseMs));
            itemsPerBatch = Integer.parseInt(p.getProperty("itemsPerBatch", "" + itemsPerBatch));
            placeDelayMs = Integer.parseInt(p.getProperty("placeDelayMs", "" + placeDelayMs));
            confirmDelayMs = Integer.parseInt(p.getProperty("confirmDelayMs", "" + confirmDelayMs));
            closeDelayMs = Integer.parseInt(p.getProperty("closeDelayMs", "" + closeDelayMs));
            requiredSlots = Integer.parseInt(p.getProperty("requiredSlots", "" + requiredSlots));
            stuckLimit = Integer.parseInt(p.getProperty("stuckLimit", "" + stuckLimit));
            confirmKeyword = p.getProperty("confirmKeyword", confirmKeyword);
            confirmSlot = Integer.parseInt(p.getProperty("confirmSlot", "" + confirmSlot));
            moneyKeyword = p.getProperty("moneyKeyword", moneyKeyword);
            randomPick = Boolean.parseBoolean(p.getProperty("randomPick", "" + randomPick));
            includeHotbar = Boolean.parseBoolean(p.getProperty("includeHotbar", "" + includeHotbar));
            requireFullInv = Boolean.parseBoolean(p.getProperty("requireFullInv", "" + requireFullInv));
            sellUntilEmpty = Boolean.parseBoolean(p.getProperty("sellUntilEmpty", "" + sellUntilEmpty));
            onlyWhenInvHasItems = Boolean.parseBoolean(p.getProperty("onlyWhenInvHasItems", "" + onlyWhenInvHasItems));
            pauseWhenScreenOpen = Boolean.parseBoolean(p.getProperty("pauseWhenScreenOpen", "" + pauseWhenScreenOpen));
            autoReconnect = Boolean.parseBoolean(p.getProperty("autoReconnect", "" + autoReconnect));
            reconnectDelaySec = Integer.parseInt(p.getProperty("reconnectDelaySec", "" + reconnectDelaySec));
            autoHome = Boolean.parseBoolean(p.getProperty("autoHome", "" + autoHome));
            homeCommand = p.getProperty("homeCommand", homeCommand).replaceFirst("^/", "");
            homeIntervalMin = Integer.parseInt(p.getProperty("homeIntervalMin", "" + homeIntervalMin));
            homeWaitSec = Integer.parseInt(p.getProperty("homeWaitSec", "" + homeWaitSec));
        } catch (IOException | NumberFormatException e) { e.printStackTrace(); }
    }
}
