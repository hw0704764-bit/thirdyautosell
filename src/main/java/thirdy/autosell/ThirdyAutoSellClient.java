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
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ThirdyAutoSellClient implements ClientModInitializer {
    // ---- config ----
    static String command = "sell";
    static int minPauseMs = 2000;
    static int maxPauseMs = 4000;
    static int itemsPerBatch = 3;
    static int placeDelayMs = 750;
    static int confirmDelayMs = 120;
    static int closeDelayMs = 120;
    static int requiredSlots = 36;
    static int stuckLimit = 4;
    static String confirmKeyword = "confirm,sell,accept";
    static int confirmSlot = -1;
    static String moneyKeyword = "sold,sell,received,earned";
    static boolean randomPick = true;
    static boolean includeHotbar = true;
    static boolean requireFullInv = true;
    static boolean sellUntilEmpty = true;
    static boolean onlyWhenInvHasItems = true;
    static boolean pauseWhenScreenOpen = true;

    // money tracking options
    static boolean countActionBar = true;
    static boolean moneyNeedSymbol = true;
    static boolean showHud = true;

    // performance (client side only)
    static boolean hideDrops = true;                 // remove dropped items from the client
    public static boolean hideExplosions = true;     // read by the particle mixin

    // auto reconnect
    static boolean autoReconnect = true;
    static int reconnectDelaySec = 10;

    // auto home
    static boolean autoHome = true;
    static String homeCommand = "home 1";
    static int homeIntervalMin = 15;
    static int homeWaitSec = 5;

    // auto pay
    static boolean autoPay = false;
    static String payCommand = "pay PlayerName 1000";
    static int payIntervalMin = 60;      // 1 - 1000 min

    // profiles (module farm presets): index 0 = 128 module, index 1 = 64 module
    static final String[] PROFILE_NAMES = {"128 module", "64 module"};
    static int activeProfile = 0;
    static final int[] profBatch = {6, 5};
    static final int[] profDelay = {300, 700};

    // ---- state ----
    enum State { IDLE, WAIT_GUI, FILLING, CONFIRM, CLOSING }
    static State state = State.IDLE;
    static boolean enabled = false;
    static long nextRun = 0, actionAt = 0, guiDeadline = 0;
    static int sellCount = 0, clicksThisCycle = 0;
    static int lastCount = -1, stuck = 0;
    static final Random RNG = new Random();

    static boolean draining = false;
    static boolean pendingCheck = false;
    static int startFilled = 0;

    // reconnect state
    static ServerInfo lastServer = null;
    static boolean reconnectPending = false;
    static long reconnectAt = 0;
    static int reconnectAttempts = 0;

    // home state
    static long nextHome = 0;

    // pay state
    static long nextPay = 0;

    // ---- stats ----
    static long startClock = 0;
    static long activeMs = 0;      // time the macro was really running IN the server (no disconnect time)
    static long lastTickAt = 0;
    static double totalMoney = 0;
    static int moneyHits = 0;

    // $ / peso / euro / pound amounts, with optional k/m/b/t suffix
    static final Pattern MONEY = Pattern.compile(
            "[$\\u20B1\\u20AC\\u00A3]\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kKmMbBtT]?)(?![a-zA-Z])");
    static final Pattern NUMBER = Pattern.compile(
            "([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kKmMbBtT]?)(?![a-zA-Z])");

    // debug info shown in the Money tab
    static String lastMoneyMsg = "-";
    static String lastDollarMsg = "-";
    static String lastRaw = "";
    static long lastRawAt = 0;

    // ---- server info (ping / tps) ----
    static volatile long lastTimePacket = 0;
    static volatile double tps = 20.0;
    static volatile boolean tpsKnown = false;
    static final ArrayDeque<Long> timeSamples = new ArrayDeque<>();

    static KeyBinding openKey, toggleKey;
    static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    record HudLine(String text, int color) {}

    static final int GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55, RED = 0xFFFF5555,
            GOLD = 0xFFFFD866, GRAY = 0xFFAAAAAA, WHITE = 0xFFFFFFFF, AQUA = 0xFF7FD6FF;

    @Override
    public void onInitializeClient() {
        loadConfig();
        applyProfile(activeProfile);
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register(this::renderHud);

        ClientReceiveMessageEvents.GAME.register((message, overlay) ->
                onServerMessage(message.getString(), overlay));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> {
                    lastServer = client.getCurrentServerEntry();
                    reconnectPending = false;
                    state = State.IDLE;
                    draining = false;
                    pendingCheck = false;
                    lastTimePacket = 0;
                    timeSamples.clear();
                    tpsKnown = false;
                    tps = 20.0;
                    lastTickAt = 0;
                    schedule();
                    nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[thirdyAUTOSELL] loaded. " + keyName(openKey) + " = menu, "
                                        + keyName(toggleKey) + " = on/off"));
                    }
                }));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            state = State.IDLE;
            lastTickAt = 0;
            if (autoReconnect && enabled && lastServer != null) {
                reconnectPending = true;
                reconnectAt = System.currentTimeMillis() + reconnectDelaySec * 1000L;
            }
        });
    }

    static String keyName(KeyBinding kb) {
        return kb.getBoundKeyLocalizedText().getString();
    }

    // ---------------- Server info ----------------
    /**
     * Called by the mixin every time the server sends a time update (once per 20 server ticks).
     * FIX: the packet handler can run on the network thread AND the main thread, so the old code got
     * two calls per packet and the TPS was always wrong (stuck at 20). Now only the main thread counts,
     * and the TPS is averaged over the last ~12 packets instead of a single noisy sample.
     */
    public static void onTimeUpdate() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || !mc.isOnThread()) return;

        long now = System.currentTimeMillis();
        if (lastTimePacket != 0) {
            long gap = now - lastTimePacket;
            if (gap < 300) return;                    // duplicate call for the same packet
            if (gap > 10_000) timeSamples.clear();    // world change / long freeze -> start over
        }
        lastTimePacket = now;

        timeSamples.addLast(now);
        while (timeSamples.size() > 12) timeSamples.removeFirst();

        if (timeSamples.size() >= 3) {
            long span = timeSamples.getLast() - timeSamples.getFirst();
            int intervals = timeSamples.size() - 1;   // every interval = 20 server ticks = 1000 ms at 20 TPS
            if (span > 0) {
                tps = Math.min(20.0, 20_000.0 * intervals / span);
                tpsKnown = true;
            }
        }
    }

    static double currentTps() {
        if (!tpsKnown) return -1;
        long since = System.currentTimeMillis() - lastTimePacket;
        if (since > 3000) return Math.min(tps, 20_000.0 / since); // server stopped sending = lagging
        return tps;
    }

    static int getPing(MinecraftClient mc) {
        var nh = mc.getNetworkHandler();
        if (nh == null || mc.player == null) return -1;
        var entry = nh.getPlayerListEntry(mc.player.getUuid());
        return entry == null ? -1 : entry.getLatency();
    }

    static String serverIp(MinecraftClient mc) {
        ServerInfo si = mc.getCurrentServerEntry();
        if (si != null) return si.address;
        return mc.isInSingleplayer() ? "Singleplayer" : "-";
    }

    static int pingColor(int ping) {
        if (ping < 0) return GRAY;
        return ping < 100 ? GREEN : ping < 200 ? YELLOW : RED;
    }

    static int tpsColor(double t) {
        if (t < 0) return GRAY;
        return t >= 19 ? GREEN : t >= 15 ? YELLOW : RED;
    }

    // ---------------- Performance (client side) ----------------
    /** Removes dropped items from the CLIENT world only. The server is not touched (you can still pick them up). */
    private static void removeDroppedItems(MinecraftClient mc) {
        if (mc.world == null) return;
        List<Integer> ids = null;
        for (Entity e : mc.world.getEntities()) {
            if (e instanceof ItemEntity) {
                if (ids == null) ids = new ArrayList<>();
                ids.add(e.getId());
            }
        }
        if (ids == null) return;
        for (int id : ids) mc.world.removeEntity(id, Entity.RemovalReason.DISCARDED);
    }

    // ---------------- Money tracking ----------------
    static void onServerMessage(String rawIn, boolean overlay) {
        if (!enabled) return;
        String raw = rawIn.replaceAll("\u00A7.", "");
        long now = System.currentTimeMillis();

        if (overlay && !countActionBar) return;

        // FIX: servers re-send the same chat / action bar line, which counted the same sale 2-3x
        // and made the avg/hour too high. Same text inside the window = counted once.
        long window = overlay ? 3000 : 1000;
        if (raw.equals(lastRaw) && now - lastRawAt < window) { lastRawAt = now; return; }
        lastRaw = raw;
        lastRawAt = now;

        boolean hasSymbol = MONEY.matcher(raw).find();

        String lower = raw.toLowerCase();
        int kwAt = -1;
        for (String k : moneyKeyword.toLowerCase().split(",")) {
            k = k.trim();
            if (k.isEmpty()) continue;
            int i = lower.indexOf(k);
            if (i >= 0 && (kwAt < 0 || i < kwAt)) kwAt = i;
        }
        if (kwAt < 0) {
            if (hasSymbol) lastDollarMsg = raw;
            return;
        }

        Matcher m = MONEY.matcher(raw);
        boolean found = m.find(kwAt) || m.find(0);
        if (!found && !moneyNeedSymbol) {
            m = NUMBER.matcher(raw);
            found = m.find(kwAt) || m.find(0);
        }
        if (!found) {
            if (hasSymbol) lastDollarMsg = raw;
            return;
        }

        try {
            double v = Double.parseDouble(m.group(1).replace(",", ""));
            switch (m.group(2).toLowerCase()) {
                case "k" -> v *= 1_000;
                case "m" -> v *= 1_000_000;
                case "b" -> v *= 1_000_000_000;
                case "t" -> v *= 1_000_000_000_000.0;
                default -> { }
            }
            totalMoney += v;
            moneyHits++;
            lastMoneyMsg = raw;
        } catch (NumberFormatException ignored) { }
    }

    /** Runtime = only the time the macro was ON while connected (disconnect / reconnect time is not counted). */
    static long currentRunMs() {
        return activeMs;
    }

    static String fmtMoney(double v) {
        if (v >= 1_000_000_000_000.0) return String.format("$%.2fT", v / 1_000_000_000_000.0);
        if (v >= 1_000_000_000) return String.format("$%.2fB", v / 1_000_000_000);
        if (v >= 1_000_000) return String.format("$%.2fM", v / 1_000_000);
        if (v >= 1_000) return String.format("$%.2fK", v / 1_000);
        return String.format("$%.0f", v);
    }

    static String fmtTime(long ms) {
        long s = Math.max(0, ms) / 1000;
        return String.format("%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    static String fmtPause(long ms) {
        if (ms < 1000) return ms + "ms";
        if (ms % 1000 == 0) return (ms / 1000) + "s";
        return String.format("%.1fs", ms / 1000.0);
    }

    static String avgPerHour() {
        long ms = currentRunMs();
        if (ms < 10_000) return "calculating...";
        return fmtMoney(totalMoney * 3_600_000.0 / ms) + "/hr";
    }

    static void resetStats() {
        long now = System.currentTimeMillis();
        activeMs = 0;
        lastTickAt = 0;
        startClock = enabled ? now : 0;
        totalMoney = 0;
        moneyHits = 0;
        sellCount = 0;
        reconnectAttempts = 0;
        lastMoneyMsg = "-";
        lastDollarMsg = "-";
        lastRaw = "";
    }

    // ---------------- Auto reconnect ----------------
    private void handleReconnect(MinecraftClient mc) {
        if (!reconnectPending || !autoReconnect || !enabled || lastServer == null) return;
        if (mc.world != null) return;
        if (mc.currentScreen instanceof ConnectScreen) return;

        if (mc.currentScreen instanceof TitleScreen || mc.currentScreen instanceof MultiplayerScreen) {
            reconnectPending = false;
            return;
        }

        long now = System.currentTimeMillis();
        if (now < reconnectAt) return;

        reconnectAt = now + reconnectDelaySec * 1000L;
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
            if (mc.currentScreen == null && mc.player != null) mc.setScreen(new HubScreen());
        }
        while (toggleKey.wasPressed()) setEnabled(mc, !enabled);

        if (mc.player == null || mc.getNetworkHandler() == null || mc.interactionManager == null) {
            state = State.IDLE;
            lastTickAt = 0;
            handleReconnect(mc);
            return;
        }

        // no-lag: drop the item entities on the client (works even when the macro is OFF)
        if (hideDrops && mc.world != null && mc.player.age % 2 == 0) removeDroppedItems(mc);

        if (!enabled) { state = State.IDLE; lastTickAt = 0; return; }

        long now = System.currentTimeMillis();

        // runtime counter (only counts while in the server)
        if (lastTickAt != 0) {
            long d = now - lastTickAt;
            if (d > 0 && d < 2000) activeMs += d;
        }
        lastTickAt = now;

        switch (state) {
            case IDLE -> {
                if (pauseWhenScreenOpen && mc.currentScreen != null) return;

                if (autoHome && now >= nextHome) {
                    mc.getNetworkHandler().sendChatCommand(homeCommand);
                    nextHome = now + homeIntervalMin * 60_000L;
                    nextRun = Math.max(nextRun, now + homeWaitSec * 1000L);
                    return;
                }

                if (autoPay && now >= nextPay) {
                    mc.getNetworkHandler().sendChatCommand(payCommand);
                    nextPay = now + payIntervalMin * 60_000L;
                    nextRun = Math.max(nextRun, now + 1500);
                    return;
                }

                if (now < nextRun) return;

                if (pendingCheck) {
                    pendingCheck = false;
                    int f = filledSlots(mc);
                    if (draining && (f == 0 || f >= startFilled)) draining = false;
                }

                if (requireFullInv && !draining && filledSlots(mc) < needSlots()) {
                    nextRun = now + 500;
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
                    actionAt = now + 150;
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

                List<Integer> candidates = new ArrayList<>();
                for (int i = containerSize; i < end; i++) {
                    if (handler.slots.get(i).hasStack()) candidates.add(i);
                }
                int count = candidates.size();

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
                actionAt = now + Math.max(1, placeDelayMs);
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
                nextRun = Math.max(nextRun, now + 400);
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
    static String statusText(MinecraftClient mc) {
        if (!enabled) return "Disabled";
        if (state == State.IDLE) {
            long now = System.currentTimeMillis();
            int filled = filledSlots(mc);
            if (draining && filled > 0) return "Selling the rest: " + filled + " left";
            if (requireFullInv && filled < needSlots()) return "Waiting inventory: " + filled + "/" + needSlots();
            return "Next sell in " + fmtPause(Math.max(0, nextRun - now));
        }
        return switch (state) {
            case WAIT_GUI -> "Opening sell menu...";
            case FILLING -> "Placing " + Math.max(1, Math.min(10, itemsPerBatch)) + "/batch @ " + fmtPause(placeDelayMs);
            case CONFIRM -> "Confirming...";
            default -> "Finishing...";
        };
    }

    private void renderHud(DrawContext ctx, net.minecraft.client.render.RenderTickCounter tc) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!showHud || !enabled || mc.options.hudHidden || mc.player == null) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        String since = startClock == 0 ? "--" :
                new java.text.SimpleDateFormat("hh:mm a").format(new java.util.Date(startClock));
        double t = currentTps();
        int ping = getPing(mc);
        String ipLine = "IP: " + serverIp(mc);

        List<HudLine> lines = new ArrayList<>();
        lines.add(new HudLine(statusText(mc), WHITE));
        lines.add(new HudLine("Profile: " + PROFILE_NAMES[activeProfile], AQUA));
        lines.add(new HudLine("Cycles: " + sellCount, GRAY));
        lines.add(new HudLine("Started: " + since, GRAY));
        lines.add(new HudLine("Runtime: " + fmtTime(currentRunMs()), GRAY));
        lines.add(new HudLine("Sold: " + fmtMoney(totalMoney), GOLD));
        lines.add(new HudLine("Avg: " + avgPerHour(), GOLD));
        lines.add(new HudLine("Ping: " + (ping < 0 ? "--" : ping + "ms"), pingColor(ping)));
        lines.add(new HudLine("TPS: " + (t < 0 ? "--" : String.format("%.1f", t)), tpsColor(t)));
        lines.add(new HudLine(autoHome ? "Home in: " + fmtTime(nextHome - now) : "Home: OFF", GRAY));
        lines.add(new HudLine(autoPay ? "Pay in: " + fmtTime(nextPay - now) : "Pay: OFF", GRAY));
        lines.add(new HudLine("Reconnects: " + reconnectAttempts, GRAY));

        // no background box and no side bar anymore - text only
        ctx.drawTextWithShadow(tr, "thirdyAUTOSELL", 6, 6, GREEN);
        ctx.drawTextWithShadow(tr, ipLine, 6, 18, AQUA);
        int y = 32;
        for (HudLine l : lines) {
            ctx.drawTextWithShadow(tr, l.text(), 6, y, l.color());
            y += 12;
        }
    }

    static void setEnabled(MinecraftClient mc, boolean value) {
        long now = System.currentTimeMillis();
        if (value && !enabled) {
            if (startClock == 0) startClock = now;
            nextHome = now + homeIntervalMin * 60_000L;
            nextPay = now + payIntervalMin * 60_000L;
            lastTickAt = 0;
        } else if (!value && enabled) {
            reconnectPending = false;
            lastTickAt = 0;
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

    private static int needSlots() {
        return Math.max(1, Math.min(requiredSlots, includeHotbar ? 36 : 27));
    }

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

    /** Switch to a module preset: sets items/batch and place delay from that profile. */
    static void applyProfile(int i) {
        activeProfile = clamp(i, 0, PROFILE_NAMES.length - 1);
        itemsPerBatch = profBatch[activeProfile];
        placeDelayMs = profDelay[activeProfile];
    }

    static void rebind(KeyBinding kb, int keyCode) {
        kb.setBoundKey(InputUtil.Type.KEYSYM.createFromCode(keyCode));
        KeyBinding.updateKeysByCode();
        MinecraftClient.getInstance().options.write();
    }

    // =====================================================================
    //                              HUB MENU
    // =====================================================================
    public static class HubScreen extends Screen {
        static int tab = 0;
        static final String[] TABS = {"Dashboard", "Selling", "Timing", "Automation", "Performance", "Keybinds", "Money"};

        // palette
        static final int BORDER = 0xFF263029, SIDE_TOP = 0xF0131B16, SIDE_BOT = 0xF0090B0D,
                PANEL = 0xF00E1216, CARD_BG = 0xFF12171B, MUTED = 0xFF5E6B63;

        private record Label(String text, int x, int y) {}

        private final List<Label> labels = new ArrayList<>();
        private int px, py, pw, ph, cx, cy, cw;
        private KeyBinding listening = null;
        private ButtonWidget openKeyBtn, toggleKeyBtn;

        public HubScreen() { super(Text.literal("thirdyAUTOSELL")); }

        @Override
        protected void init() {
            labels.clear();
            pw = Math.min(430, width - 20);
            ph = Math.min(276, height - 20);
            px = (width - pw) / 2;
            py = (height - ph) / 2;
            cx = px + 118;
            cy = py + 48;
            cw = pw - 118 - 12;

            // sidebar tabs
            for (int i = 0; i < TABS.length; i++) {
                final int idx = i;
                Text label = i == tab
                        ? Text.literal(TABS[i]).formatted(Formatting.GREEN, Formatting.BOLD)
                        : Text.literal(TABS[i]);
                addDrawableChild(ButtonWidget.builder(label, b -> {
                    tab = idx;
                    listening = null;
                    clearAndInit();
                }).dimensions(px + 8, py + 44 + i * 24, 94, 20).build());
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Close"), b -> close())
                    .dimensions(px + 8, py + ph - 28, 94, 20).build());

            switch (tab) {
                case 0 -> buildDashboard();
                case 1 -> buildSelling();
                case 2 -> buildTiming();
                case 3 -> buildAutomation();
                case 4 -> buildPerformance();
                case 5 -> buildKeybinds();
                default -> buildMoney();
            }
        }

        // ---------- tab builders ----------
        private void buildDashboard() {
            int y = cy + 112;
            int half = (cw - 8) / 2;
            addDrawableChild(ButtonWidget.builder(startText(), b -> {
                setEnabled(MinecraftClient.getInstance(), !enabled);
                b.setMessage(startText());
            }).dimensions(cx, y, cw, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Reset stats"), b -> resetStats())
                    .dimensions(cx, y + 26, half, 20).build());
            toggle(cx + half + 8, y + 26, half, "Show HUD", () -> showHud, v -> showHud = v);

            // module profile switch (128 / 64)
            y += 52;
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                int bx = cx + i * (half + 8);
                addDrawableChild(ButtonWidget.builder(profileText(i), b -> {
                    applyProfile(idx);
                    saveConfig();
                    clearAndInit();
                }).dimensions(bx, y, half, 20).build());
            }
        }

        private static Text profileText(int i) {
            String s = PROFILE_NAMES[i] + ": " + profBatch[i] + " / " + profDelay[i] + "ms";
            return i == activeProfile
                    ? Text.literal("> " + s).formatted(Formatting.GREEN, Formatting.BOLD)
                    : Text.literal(s);
        }

        private Text startText() {
            return enabled
                    ? Text.literal("Stop auto-sell").formatted(Formatting.RED)
                    : Text.literal("Start auto-sell").formatted(Formatting.GREEN);
        }

        private void buildSelling() {
            int half = (cw - 8) / 2, colR = cx + half + 8;
            labels.add(new Label("Sell command (no slash)", cx, cy));
            field(cx, cy + 11, cw, 64, command, s -> command = s.replaceFirst("^/", "").trim());

            int y = cy + 36;
            addDrawableChild(new IntSlider(cx, y, half, 20, "Sell at slots", 1, 36, false, requiredSlots,
                    v -> requiredSlots = v, v -> v + "/36"));
            addDrawableChild(new IntSlider(colR, y, half, 20, "Items/batch", 1, 10, false, itemsPerBatch,
                    v -> { itemsPerBatch = v; profBatch[activeProfile] = v; }, v -> v + "/10"));
            y += 24;
            toggle(cx, y, half, "Wait for full", () -> requireFullInv, v -> requireFullInv = v);
            toggle(colR, y, half, "Sell until empty", () -> sellUntilEmpty, v -> sellUntilEmpty = v);
            y += 24;
            toggle(cx, y, half, "Only if has items", () -> onlyWhenInvHasItems, v -> onlyWhenInvHasItems = v);
            toggle(colR, y, half, "Random pick", () -> randomPick, v -> randomPick = v);
            y += 24;
            toggle(cx, y, half, "Include hotbar", () -> includeHotbar, v -> includeHotbar = v);
            toggle(colR, y, half, "Pause if screen open", () -> pauseWhenScreenOpen, v -> pauseWhenScreenOpen = v);

            y += 30;
            labels.add(new Label("Confirm button names (comma separated)", cx, y));
            field(cx, y + 11, cw, 128, confirmKeyword, s -> confirmKeyword = s);
        }

        private void buildTiming() {
            int half = (cw - 8) / 2, colR = cx + half + 8;
            int y = cy;
            addDrawableChild(new IntSlider(cx, y, half, 20, "Min pause", 1, 1_000_000, true, minPauseMs,
                    v -> minPauseMs = v, v -> fmtPause(v)));
            addDrawableChild(new IntSlider(colR, y, half, 20, "Max pause", 1, 1_000_000, true, maxPauseMs,
                    v -> maxPauseMs = v, v -> fmtPause(v)));
            y += 24;
            addDrawableChild(new IntSlider(cx, y, cw, 20, "Place speed (delay/batch)", 1, 10_000, true, placeDelayMs,
                    v -> { placeDelayMs = v; profDelay[activeProfile] = v; }, v -> fmtPause(v)));
            y += 24;
            addDrawableChild(new IntSlider(cx, y, half, 20, "Confirm delay", 1, 5_000, true, confirmDelayMs,
                    v -> confirmDelayMs = v, v -> fmtPause(v)));
            addDrawableChild(new IntSlider(colR, y, half, 20, "Close delay", 1, 5_000, true, closeDelayMs,
                    v -> closeDelayMs = v, v -> fmtPause(v)));
            y += 24;
            addDrawableChild(new IntSlider(cx, y, half, 20, "Stuck limit", 1, 20, false, stuckLimit,
                    v -> stuckLimit = v, v -> v + " batches"));
        }

        private void buildAutomation() {
            int half = (cw - 8) / 2, colR = cx + half + 8;
            int y = cy;
            toggle(cx, y, half, "Auto reconnect", () -> autoReconnect, v -> autoReconnect = v);
            addDrawableChild(new IntSlider(colR, y, half, 20, "Retry every", 1, 120, false, reconnectDelaySec,
                    v -> reconnectDelaySec = v, v -> v + "s"));
            y += 24;
            toggle(cx, y, half, "Auto /home", () -> autoHome, v -> {
                autoHome = v;
                nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
            });
            addDrawableChild(new IntSlider(colR, y, half, 20, "Every", 1, 120, false, homeIntervalMin,
                    v -> homeIntervalMin = v, v -> v + " min"));
            y += 30;
            labels.add(new Label("Home command (no slash)", cx, y));
            field(cx, y + 11, cw, 64, homeCommand, s -> homeCommand = s.replaceFirst("^/", "").trim());
            y += 36;
            addDrawableChild(new IntSlider(cx, y, cw, 20, "Pause selling after /home", 0, 30, false, homeWaitSec,
                    v -> homeWaitSec = v, v -> v + "s"));

            // ---- auto pay ----
            y += 26;
            toggle(cx, y, half, "Auto pay", () -> autoPay, v -> {
                autoPay = v;
                nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
            });
            addDrawableChild(new IntSlider(colR, y, half, 20, "Pay every", 1, 1000, true, payIntervalMin,
                    v -> {
                        payIntervalMin = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    },
                    v -> v >= 60 ? (v / 60) + "h " + (v % 60) + "m" : v + " min"));
            y += 28;
            labels.add(new Label("Pay command (no slash)", cx, y));
            field(cx, y + 11, cw, 100, payCommand, s -> payCommand = s.replaceFirst("^/", "").trim());
        }

        private void buildPerformance() {
            int half = (cw - 8) / 2, colR = cx + half + 8;
            labels.add(new Label("Client side only - the server is not changed.", cx, cy));
            toggle(cx, cy + 16, half, "Hide dropped items", () -> hideDrops, v -> hideDrops = v);
            toggle(colR, cy + 16, half, "Hide explosions", () -> hideExplosions, v -> hideExplosions = v);
            labels.add(new Label("Dropped items: removed from your client (no lag).", cx, cy + 50));
            labels.add(new Label("You can still pick them up normally.", cx, cy + 62));
            labels.add(new Label("Explosions: big explosion particles are not drawn.", cx, cy + 80));
        }

        private void buildKeybinds() {
            labels.add(new Label("Click a button, then press the key you want.  ESC = cancel", cx, cy));
            openKeyBtn = addDrawableChild(ButtonWidget.builder(keyBtnText(openKey, "Open menu"), b -> {
                listening = openKey;
                refreshKeyButtons();
            }).dimensions(cx, cy + 16, cw, 20).build());
            toggleKeyBtn = addDrawableChild(ButtonWidget.builder(keyBtnText(toggleKey, "Toggle auto-sell"), b -> {
                listening = toggleKey;
                refreshKeyButtons();
            }).dimensions(cx, cy + 42, cw, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Reset to default"), b -> {
                rebind(openKey, GLFW.GLFW_KEY_RIGHT_SHIFT);
                rebind(toggleKey, GLFW.GLFW_KEY_RIGHT_CONTROL);
                listening = null;
                refreshKeyButtons();
            }).dimensions(cx, cy + 74, cw, 20).build());
        }

        private Text keyBtnText(KeyBinding kb, String name) {
            if (listening == kb) return Text.literal("> Press a key... <").formatted(Formatting.YELLOW);
            return Text.literal(name + ": ").append(
                    Text.literal(keyName(kb)).formatted(Formatting.GREEN));
        }

        private void refreshKeyButtons() {
            if (openKeyBtn != null) openKeyBtn.setMessage(keyBtnText(openKey, "Open menu"));
            if (toggleKeyBtn != null) toggleKeyBtn.setMessage(keyBtnText(toggleKey, "Toggle auto-sell"));
        }

        private void buildMoney() {
            int half = (cw - 8) / 2, colR = cx + half + 8;
            labels.add(new Label("Money keywords (comma separated, a chat message must have one)", cx, cy));
            field(cx, cy + 11, cw, 128, moneyKeyword, s -> moneyKeyword = s);
            toggle(cx, cy + 36, half, "Count action bar", () -> countActionBar, v -> countActionBar = v);
            toggle(colR, cy + 36, half, "Need $ symbol", () -> moneyNeedSymbol, v -> moneyNeedSymbol = v);
        }

        // ---------- widget helpers ----------
        private TextFieldWidget field(int x, int y, int w, int max, String text, Consumer<String> onChange) {
            TextFieldWidget f = new TextFieldWidget(textRenderer, x, y, w, 18, Text.empty());
            f.setMaxLength(max);
            f.setText(text);
            f.setChangedListener(onChange);
            return addDrawableChild(f);
        }

        private ButtonWidget toggle(int x, int y, int w, String label, BooleanSupplier get, Consumer<Boolean> set) {
            return addDrawableChild(ButtonWidget.builder(toggleText(label, get.getAsBoolean()), b -> {
                set.accept(!get.getAsBoolean());
                b.setMessage(toggleText(label, get.getAsBoolean()));
            }).dimensions(x, y, w, 20).build());
        }

        private static Text toggleText(String label, boolean on) {
            return Text.literal(label + ": ").append(
                    Text.literal(on ? "ON" : "OFF").formatted(on ? Formatting.GREEN : Formatting.RED));
        }

        // ---------- keybind capture ----------
        // NOTE: for Minecraft BEFORE 1.21.9 use:  keyPressed(int keyCode, int scanCode, int modifiers)
        @Override
        public boolean keyPressed(KeyInput input) {
            if (listening != null) {
                int code = input.key();
                if (code != GLFW.GLFW_KEY_ESCAPE) rebind(listening, code);
                listening = null;
                refreshKeyButtons();
                return true;
            }
            return super.keyPressed(input);
        }

        // ---------- drawing ----------
        @Override
        public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
            super.renderBackground(ctx, mx, my, delta);

            // frame + soft glow
            ctx.fill(px - 2, py - 2, px + pw + 2, py + ph + 2, 0x4430D070);
            ctx.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, BORDER);
            ctx.fill(px, py, px + pw, py + ph, PANEL);

            // sidebar
            ctx.fillGradient(px, py, px + 110, py + ph, SIDE_TOP, SIDE_BOT);
            ctx.fill(px + 110, py, px + 111, py + ph, BORDER);

            // header
            ctx.fillGradient(px + 111, py, px + pw, py + 38, 0xF01C2B22, PANEL);
            ctx.fill(px + 111, py + 37, px + pw, py + 38, BORDER);
            ctx.fill(px, py, px + pw, py + 3, GREEN);

            // logo
            ctx.drawTextWithShadow(textRenderer, "thirdyAUTOSELL", px + 10, py + 11, GREEN);
            ctx.drawTextWithShadow(textRenderer, "auto-sell hub", px + 10, py + 23, MUTED);

            // active tab marker
            ctx.fill(px, py + 44 + tab * 24, px + 3, py + 64 + tab * 24, GREEN);

            // header title + status pill
            ctx.drawTextWithShadow(textRenderer, TABS[tab], cx, py + 15, WHITE);
            String st = enabled ? "RUNNING" : "STOPPED";
            int stw = textRenderer.getWidth(st);
            int pillX = px + pw - 12 - stw - 14;
            ctx.fill(pillX, py + 10, pillX + stw + 14, py + 24, enabled ? 0x4430D070 : 0x44FF5555);
            ctx.fill(pillX + 4, py + 15, pillX + 8, py + 19, enabled ? GREEN : RED);
            ctx.drawTextWithShadow(textRenderer, st, pillX + 11, py + 14, enabled ? GREEN : RED);

            // content card
            int cardX = px + 115, cardY = py + 43, cardR = px + pw - 5, cardB = py + ph - 24;
            ctx.fill(cardX - 1, cardY - 1, cardR + 1, cardB + 1, BORDER);
            ctx.fill(cardX, cardY, cardR, cardB, CARD_BG);

            // footer hint
            ctx.drawTextWithShadow(textRenderer,
                    textRenderer.trimToWidth(keyName(openKey) + " = menu   |   " + keyName(toggleKey) + " = on/off",
                            pw - 130), cx, py + ph - 15, MUTED);

            for (Label l : labels) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(l.text(), cw), l.x(), l.y(), GRAY);
            }
        }

        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            super.render(ctx, mx, my, delta);
            MinecraftClient mc = MinecraftClient.getInstance();

            if (tab == 0) {
                int cwid = (cw - 12) / 3;
                double t = currentTps();
                int ping = getPing(mc);
                card(ctx, cx, cy, cwid, "SOLD", fmtMoney(totalMoney), GOLD);
                card(ctx, cx + cwid + 6, cy, cwid, "AVG / HOUR", avgPerHour(), GOLD);
                card(ctx, cx + 2 * (cwid + 6), cy, cwid, "CYCLES", "" + sellCount, WHITE);
                card(ctx, cx, cy + 38, cwid, "RUNTIME", fmtTime(currentRunMs()), WHITE);
                card(ctx, cx + cwid + 6, cy + 38, cwid, "PING", ping < 0 ? "--" : ping + " ms", pingColor(ping));
                card(ctx, cx + 2 * (cwid + 6), cy + 38, cwid, "TPS",
                        t < 0 ? "--" : String.format("%.1f", t), tpsColor(t));
                ctx.drawTextWithShadow(textRenderer,
                        textRenderer.trimToWidth("Server: " + serverIp(mc), cw), cx, cy + 82, AQUA);
                ctx.drawTextWithShadow(textRenderer,
                        textRenderer.trimToWidth("Status: " + statusText(mc), cw), cx, cy + 94, GRAY);
            }

            if (tab == 6) {
                int y = cy + 68;
                ctx.drawTextWithShadow(textRenderer, "Counted: " + fmtMoney(totalMoney)
                        + " from " + moneyHits + " message(s)", cx, y, GOLD);
                ctx.drawTextWithShadow(textRenderer, "Last COUNTED message:", cx, y + 16, GRAY);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(lastMoneyMsg, cw), cx, y + 28, GREEN);
                ctx.drawTextWithShadow(textRenderer, "Last message with $ that was NOT counted:", cx, y + 46, GRAY);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(lastDollarMsg, cw), cx, y + 58, RED);
                ctx.drawTextWithShadow(textRenderer, "Sold stays $0? Copy a word from the red message", cx, y + 78, 0xFF777777);
                ctx.drawTextWithShadow(textRenderer, "into the keywords above. (Auto-sell must be ON.)", cx, y + 90, 0xFF777777);
            }
        }

        private void card(DrawContext ctx, int x, int y, int w, String title, String value, int color) {
            ctx.fill(x, y, x + w, y + 32, BORDER);
            ctx.fillGradient(x + 1, y + 1, x + w - 1, y + 31, 0xFF1B2228, 0xFF12171B);
            ctx.fill(x, y, x + 2, y + 32, color == WHITE ? GREEN : color);
            ctx.drawTextWithShadow(textRenderer, title, x + 7, y + 5, 0xFF7A8A80);
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(value, w - 10), x + 7, y + 18, color);
        }

        @Override
        public void removed() { saveConfig(); }
    }

    // Generic slider (linear or log scale)
    static class IntSlider extends SliderWidget {
        final String label;
        final int min, max;
        final boolean log;
        final IntConsumer setter;
        final IntFunction<String> fmt;

        IntSlider(int x, int y, int w, int h, String label, int min, int max, boolean log,
                  int current, IntConsumer setter, IntFunction<String> fmt) {
            super(x, y, w, h, Text.empty(), toSlider(current, min, max, log));
            this.label = label;
            this.min = min;
            this.max = max;
            this.log = log;
            this.setter = setter;
            this.fmt = fmt;
            updateMessage();
        }

        static double toSlider(int v, int min, int max, boolean log) {
            v = Math.max(min, Math.min(max, v));
            if (log) {
                double lo = Math.log10(min), hi = Math.log10(max);
                return (Math.log10(v) - lo) / (hi - lo);
            }
            return (v - min) / (double) (max - min);
        }

        int val() {
            if (log) {
                double lo = Math.log10(min), hi = Math.log10(max);
                long v = Math.round(Math.pow(10, lo + value * (hi - lo)));
                return (int) Math.max(min, Math.min(max, v));
            }
            return min + (int) Math.round(value * (max - min));
        }

        @Override
        protected void updateMessage() {
            if (fmt == null) return;
            setMessage(Text.literal(label + ": " + fmt.apply(val())));
        }

        @Override
        protected void applyValue() { setter.accept(val()); }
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
        p.setProperty("countActionBar", String.valueOf(countActionBar));
        p.setProperty("moneyNeedSymbol", String.valueOf(moneyNeedSymbol));
        p.setProperty("showHud", String.valueOf(showHud));
        p.setProperty("hideDrops", String.valueOf(hideDrops));
        p.setProperty("hideExplosions", String.valueOf(hideExplosions));
        p.setProperty("autoReconnect", String.valueOf(autoReconnect));
        p.setProperty("reconnectDelaySec", String.valueOf(reconnectDelaySec));
        p.setProperty("autoHome", String.valueOf(autoHome));
        p.setProperty("homeCommand", homeCommand);
        p.setProperty("homeIntervalMin", String.valueOf(homeIntervalMin));
        p.setProperty("homeWaitSec", String.valueOf(homeWaitSec));
        p.setProperty("autoPay", String.valueOf(autoPay));
        p.setProperty("payCommand", payCommand);
        p.setProperty("payIntervalMin", String.valueOf(payIntervalMin));
        p.setProperty("activeProfile", String.valueOf(activeProfile));
        for (int i = 0; i < PROFILE_NAMES.length; i++) {
            p.setProperty("profBatch" + i, String.valueOf(profBatch[i]));
            p.setProperty("profDelay" + i, String.valueOf(profDelay[i]));
        }
        try (OutputStream out = Files.newOutputStream(configFile())) {
            p.store(out, "thirdyAUTOSELL config");
        } catch (IOException e) { e.printStackTrace(); }
    }

    static int getInt(Properties p, String key, int def) {
        try { return Integer.parseInt(p.getProperty(key, "" + def).trim()); }
        catch (NumberFormatException e) { return def; }
    }

    static boolean getBool(Properties p, String key, boolean def) {
        return Boolean.parseBoolean(p.getProperty(key, "" + def).trim());
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    static void loadConfig() {
        Properties p = new Properties();
        try {
            if (!Files.exists(configFile())) { saveConfig(); return; }
            try (InputStream in = Files.newInputStream(configFile())) { p.load(in); }
        } catch (IOException e) { e.printStackTrace(); return; }

        command = p.getProperty("command", command).replaceFirst("^/", "");
        minPauseMs = clamp(getInt(p, "minPauseMs", minPauseMs), 1, 1_000_000);
        maxPauseMs = clamp(getInt(p, "maxPauseMs", maxPauseMs), 1, 1_000_000);
        itemsPerBatch = clamp(getInt(p, "itemsPerBatch", itemsPerBatch), 1, 10);
        placeDelayMs = clamp(getInt(p, "placeDelayMs", placeDelayMs), 1, 10_000);
        confirmDelayMs = clamp(getInt(p, "confirmDelayMs", confirmDelayMs), 1, 5_000);
        closeDelayMs = clamp(getInt(p, "closeDelayMs", closeDelayMs), 1, 5_000);
        requiredSlots = clamp(getInt(p, "requiredSlots", requiredSlots), 1, 36);
        stuckLimit = clamp(getInt(p, "stuckLimit", stuckLimit), 1, 20);
        confirmKeyword = p.getProperty("confirmKeyword", confirmKeyword);
        confirmSlot = getInt(p, "confirmSlot", confirmSlot);
        moneyKeyword = p.getProperty("moneyKeyword", moneyKeyword);
        randomPick = getBool(p, "randomPick", randomPick);
        includeHotbar = getBool(p, "includeHotbar", includeHotbar);
        requireFullInv = getBool(p, "requireFullInv", requireFullInv);
        sellUntilEmpty = getBool(p, "sellUntilEmpty", sellUntilEmpty);
        onlyWhenInvHasItems = getBool(p, "onlyWhenInvHasItems", onlyWhenInvHasItems);
        pauseWhenScreenOpen = getBool(p, "pauseWhenScreenOpen", pauseWhenScreenOpen);
        countActionBar = getBool(p, "countActionBar", countActionBar);
        moneyNeedSymbol = getBool(p, "moneyNeedSymbol", moneyNeedSymbol);
        showHud = getBool(p, "showHud", showHud);
        hideDrops = getBool(p, "hideDrops", hideDrops);
        hideExplosions = getBool(p, "hideExplosions", hideExplosions);
        autoReconnect = getBool(p, "autoReconnect", autoReconnect);
        reconnectDelaySec = clamp(getInt(p, "reconnectDelaySec", reconnectDelaySec), 1, 120);
        autoHome = getBool(p, "autoHome", autoHome);
        homeCommand = p.getProperty("homeCommand", homeCommand).replaceFirst("^/", "");
        homeIntervalMin = clamp(getInt(p, "homeIntervalMin", homeIntervalMin), 1, 120);
        homeWaitSec = clamp(getInt(p, "homeWaitSec", homeWaitSec), 0, 30);
        autoPay = getBool(p, "autoPay", autoPay);
        payCommand = p.getProperty("payCommand", payCommand).replaceFirst("^/", "");
        payIntervalMin = clamp(getInt(p, "payIntervalMin", payIntervalMin), 1, 1000);
        activeProfile = clamp(getInt(p, "activeProfile", activeProfile), 0, PROFILE_NAMES.length - 1);
        for (int i = 0; i < PROFILE_NAMES.length; i++) {
            profBatch[i] = clamp(getInt(p, "profBatch" + i, profBatch[i]), 1, 10);
            profDelay[i] = clamp(getInt(p, "profDelay" + i, profDelay[i]), 1, 10_000);
        }
    }
}
