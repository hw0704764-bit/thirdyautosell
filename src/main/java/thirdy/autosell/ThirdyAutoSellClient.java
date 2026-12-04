package thirdy.autosell;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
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
    static String moneyIgnore = "balance,purse,wallet";   // text after these words is cut off (it shows your total, not a sale)
    static boolean readSellMenu = true;                   // also read the total from the sell menu's confirm button

    // money tracker runtime
    static long sellWindowUntil = 0;       // chat lines inside this window can be a sale message
    static long lastCountedAt = 0;
    static double lastSale = 0;
    static double pendingGuiAmount = 0;    // amount read from the sell menu, counted if chat does not report it
    static long guiAmountAt = 0;
    static String lastGuiMsg = "-";
    static final ArrayDeque<String> seenLines = new ArrayDeque<>();   // last chat lines seen while selling (debug)
    static boolean showHud = true;

    // performance (client side only)
    static boolean hideDrops = true;                 // remove dropped items from the client
    public static boolean hideExplosions = true;     // read by the particle mixin

    // auto reconnect
    static boolean autoReconnect = true;
    static int reconnectDelaySec = 10;
    static boolean logReconnect = true;              // write reconnect events to the log
    static long disconnectedAt = 0;                  // when the last disconnect happened (0 = connected)
    static int attemptsThisDrop = 0;                 // reconnect tries since that disconnect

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

    // ---- render / visuals ----
    static boolean blockEsp = false;
    static int blockEspRange = 48;
    static boolean blockEspFill = true;
    static boolean playerEsp = false;
    static int playerEspColor = 0xFFFF5555;
    static boolean playerEspFill = true;
    static boolean nameTags = false;
    static int tagScale = 150;               // percent
    static int tagColor = 0xFFFFD866;        // border / accent of the tag
    static boolean tagHealth = true;
    static boolean tagDist = true;
    static int tagMaxDist = 256;
    static boolean nightVision = false;
    static int nvPercent = 300;              // 1 - 1000 %
    static int freecamSpeed = 25;            // blocks / second

    // anti afk
    static boolean antiAfk = false;
    static int afkIntervalSec = 30;
    static boolean afkLook = true, afkSwing = true, afkJump = false;
    static long afkNext = 0, afkJumpRelease = 0;

    // player detector
    static boolean playerDetect = false;
    static int detectRange = 64;
    static boolean detectChat = true;        // red warning in chat
    static boolean detectSound = true;       // sound when a player shows up
    static boolean detectLogLeave = true;    // also log when the player leaves the range
    static String detectIgnore = "";         // friends' names, comma separated
    static final Map<UUID, String> detectNear = new LinkedHashMap<>();   // players inside the range right now

    // event log (reconnect + player detector)
    static boolean logToFile = true;         // also write to config/thirdyautosell.log
    static final ArrayDeque<String> eventLog = new ArrayDeque<>();
    static final java.text.SimpleDateFormat LOG_CLOCK = new java.text.SimpleDateFormat("HH:mm:ss");

    // block esp selection: block id -> ARGB colour
    static final Map<String, Integer> espBlocks = new LinkedHashMap<>();
    static final Map<Block, Integer> espBlockMap = new HashMap<>();
    static boolean espMapDirty = true;
    static boolean espDefaultsPending = true;
    static int pickerColor = 0xFFFFD866;

    record BlockHit(int x, int y, int z, int color) {}
    static volatile List<BlockHit> blockHits = List.of();
    static List<BlockHit> scanBuf = new ArrayList<>();
    static final List<int[]> scanChunks = new ArrayList<>();
    static boolean scanning = false;
    static int scanIdx = 0, scanCooldown = 0;

    // fov (to make the 2D ESP line up while sprinting etc.)
    static float fovMul = 1f, lastFovMul = 1f;

    // night vision
    static Field gammaField = null;
    static double origGamma = 0.5;
    static boolean nvApplied = false;

    // freecam (no mixin: a client-side fake player is used as the camera entity)
    static volatile boolean freecamOn = false;
    static double fcX, fcY, fcZ;
    static float fcYaw, fcPitch;
    static OtherClientPlayerEntity fakeCam = null;
    static float frozenYaw, frozenPitch;
    static long fcLastNs = 0;
    static Input savedInput = null;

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

    // home / pay state
    static long nextHome = 0;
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

    // debug info shown in the Money tracker
    static String lastMoneyMsg = "-";
    static String lastDollarMsg = "-";
    static String lastRaw = "";
    static long lastRawAt = 0;

    // ---- server info (ping / tps) ----
    static volatile long lastTimePacket = 0;
    static volatile double tps = 20.0;
    static volatile boolean tpsKnown = false;
    static final ArrayDeque<Long> timeSamples = new ArrayDeque<>();

    static KeyBinding openKey, toggleKey, freecamKey, blockEspKey, playerEspKey, nightKey;
    static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    record HudLine(String text, int color) {}

    // HUD text is rebuilt 5x per second instead of every frame (less garbage, higher FPS)
    static List<HudLine> hudLines = null;
    static long hudBuiltAt = 0;
    static String hudIp = "";
    static final java.text.SimpleDateFormat CLOCK = new java.text.SimpleDateFormat("hh:mm a");

    static String startText() { return CLOCK.format(new java.util.Date(startClock)); }

    /** A visual module threw an error: log it, tell the player, and let the caller switch that module off. */
    static void moduleFailed(MinecraftClient mc, String module, Throwable ex) {
        ex.printStackTrace();
        msg(mc, module + " crashed and was turned OFF (" + ex.getClass().getSimpleName() + ")");
    }

    static final int GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55, RED = 0xFFFF5555,
            GOLD = 0xFFFFD866, GRAY = 0xFFAAAAAA, WHITE = 0xFFFFFFFF, AQUA = 0xFF7FD6FF;

    static MinecraftClient mc() { return MinecraftClient.getInstance(); }

    @Override
    public void onInitializeClient() {
        loadConfig();
        applyProfile(activeProfile);
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY));
        freecamKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.freecam", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY));
        blockEspKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.blockesp", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY));
        playerEspKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.playeresp", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_C, CATEGORY));
        nightKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.nightvision", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register(this::renderHud);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> restoreGamma(client));

        // while flying in freecam, clicks must not hit / place anything
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);
        UseBlockCallback.EVENT.register((player, world, hand, hit) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);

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
                    freecamOn = false;
                    savedInput = null;
                    fakeCam = null;
                    afkNext = 0;
                    scanning = false;
                    blockHits = List.of();
                    detectNear.clear();

                    // reconnect log: we are back in the server
                    if (disconnectedAt != 0) {
                        if (logReconnect) {
                            long secs = (System.currentTimeMillis() - disconnectedAt) / 1000;
                            String ip = lastServer != null ? lastServer.address : "-";
                            if (attemptsThisDrop > 0) {
                                logEvent("RECONNECTED after " + secs + "s", " tries=" + attemptsThisDrop + " server=" + ip);
                            } else {
                                logEvent("JOINED after " + secs + "s", " server=" + ip);
                            }
                        }
                        disconnectedAt = 0;
                        attemptsThisDrop = 0;
                    }

                    schedule();
                    nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[WATATAPS] loaded. " + keyName(openKey) + " = menu, "
                                        + keyName(toggleKey) + " = on/off, "
                                        + keyName(freecamKey) + " = freecam"));
                    }
                }));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            state = State.IDLE;
            lastTickAt = 0;
            freecamOn = false;
            savedInput = null;
            fakeCam = null;
            detectNear.clear();
            disconnectedAt = System.currentTimeMillis();
            attemptsThisDrop = 0;
            if (autoReconnect && enabled && lastServer != null) {
                reconnectPending = true;
                reconnectAt = System.currentTimeMillis() + reconnectDelaySec * 1000L;
                if (logReconnect) logEvent("DISCONNECTED", " retry in " + reconnectDelaySec + "s");
            } else if (logReconnect) {
                logEvent("DISCONNECTED", enabled ? " (auto reconnect OFF)" : "");
            }
        });
    }

    static String keyName(KeyBinding kb) {
        return kb.getBoundKeyLocalizedText().getString();
    }

    static void msg(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("[WATATAPS] " + s), true);
    }

    // ---------------- Event log (reconnect + player detector) ----------------
    /** shortLine is shown in the menu, extra is only written to the log file. */
    static synchronized void logEvent(String shortLine, String extra) {
        java.util.Date d = new java.util.Date();
        eventLog.addLast(LOG_CLOCK.format(d) + " " + shortLine);
        while (eventLog.size() > 100) eventLog.removeFirst();
        if (logToFile) {
            try {
                Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("thirdyautosell.log"),
                        "[" + d + "] " + shortLine + extra + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ignored) { }
        }
    }

    /** i = 0 is the newest line. */
    static synchronized String logLine(int i) {
        Object[] a = eventLog.toArray();
        return i < a.length ? (String) a[a.length - 1 - i] : "-";
    }

    static synchronized void clearLog() { eventLog.clear(); }

    // ---------------- Server info ----------------
    /**
     * Called by the mixin every time the server sends a time update (once per 20 server ticks).
     * Only the main thread counts, and the TPS is averaged over the last ~12 packets.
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
    static final ArrayList<Integer> dropIds = new ArrayList<>();

    private static void removeDroppedItems(MinecraftClient mc) {
        if (mc.world == null) return;
        dropIds.clear();
        for (Entity e : mc.world.getEntities()) {
            if (e instanceof ItemEntity) dropIds.add(e.getId());
        }
        for (int i = 0; i < dropIds.size(); i++) {
            mc.world.removeEntity(dropIds.get(i), Entity.RemovalReason.DISCARDED);
        }
    }

    // ---------------- Player detector ----------------
    static boolean isIgnored(String name) {
        for (String s : detectIgnore.split(",")) {
            s = s.trim();
            if (!s.isEmpty() && s.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    static void tickPlayerDetect(MinecraftClient mc) {
        if (!playerDetect || mc.world == null || mc.player == null) {
            if (!detectNear.isEmpty()) detectNear.clear();
            return;
        }
        if (mc.player.age % 10 != 0) return;          // 2x per second is enough
        double maxSq = (double) detectRange * detectRange;
        HashSet<UUID> now = new HashSet<>();

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player || p == fakeCam || p.isRemoved()) continue;
            String name = p.getName().getString();
            if (isIgnored(name)) continue;
            double d2 = mc.player.squaredDistanceTo(p);
            if (d2 > maxSq) continue;

            UUID id = p.getUuid();
            now.add(id);
            if (!detectNear.containsKey(id)) {                 // newly detected
                detectNear.put(id, name);
                int dist = (int) Math.sqrt(d2);
                logEvent("IN " + name + " " + dist + "m",
                        " @ " + (int) p.getX() + " " + (int) p.getY() + " " + (int) p.getZ());
                if (detectChat) {
                    mc.player.sendMessage(Text.literal("[WATATAPS] PLAYER DETECTED: " + name + " (" + dist + "m)")
                            .formatted(Formatting.RED), false);
                }
                if (detectSound) {
                    try {
                        // if this does not compile use: SoundEvents.BLOCK_NOTE_BLOCK_PLING.value()
                        mc.getSoundManager().play(PositionedSoundInstance.master(
                                SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f));
                    } catch (Throwable ignored) { }
                }
            }
        }

        // left the range
        var it = detectNear.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (!now.contains(e.getKey())) {
                if (detectLogLeave) logEvent("OUT " + e.getValue(), "");
                it.remove();
            }
        }
    }

    // ---------------- Money tracking ----------------
    static double parseAmount(String num, String suf) {
        double v = Double.parseDouble(num.replace(",", ""));
        switch (suf.toLowerCase()) {
            case "k" -> v *= 1_000;
            case "m" -> v *= 1_000_000;
            case "b" -> v *= 1_000_000_000;
            case "t" -> v *= 1_000_000_000_000.0;
            default -> { }
        }
        return v;
    }

    /** "Sold for $1,250. New balance: $50,000" -> "Sold for $1,250. New "  (the balance is never counted). */
    static String cutIgnored(String s) {
        String lower = s.toLowerCase();
        int cut = s.length();
        for (String w : moneyIgnore.toLowerCase().split(",")) {
            w = w.trim();
            if (w.isEmpty()) continue;
            int i = lower.indexOf(w);
            if (i >= 0 && i < cut) cut = i;
        }
        return s.substring(0, cut);
    }

    static String seenLine(int i) {
        Object[] a = seenLines.toArray();
        return i < a.length ? (String) a[a.length - 1 - i] : "-";
    }

    static void addSale(double v, String source, long now) {
        totalMoney += v;
        moneyHits++;
        lastSale = v;
        lastMoneyMsg = source;
        lastCountedAt = now;
    }

    static void onServerMessage(String rawIn, boolean overlay) {
        if (!enabled) return;
        String raw0 = rawIn.replaceAll("\u00A7.", "");
        long now = System.currentTimeMillis();

        if (overlay && !countActionBar) return;

        // servers re-send the same chat / action bar line, which counted the same sale 2-3x.
        long window = overlay ? 3000 : 1000;
        if (raw0.equals(lastRaw) && now - lastRawAt < window) { lastRawAt = now; return; }
        lastRaw = raw0;
        lastRawAt = now;

        // while a sell is running, every line is a possible sale message (also remembered for the debug view)
        boolean inWindow = now < sellWindowUntil;
        if (inWindow) {
            seenLines.addLast(raw0);
            while (seenLines.size() > 4) seenLines.removeFirst();
        }

        String raw = cutIgnored(raw0);
        String lower = raw.toLowerCase();
        boolean hasSymbol = MONEY.matcher(raw).find();

        int kwAt = -1;
        for (String k : moneyKeyword.toLowerCase().split(",")) {
            k = k.trim();
            if (k.isEmpty()) continue;
            int i = lower.indexOf(k);
            if (i >= 0 && (kwAt < 0 || i < kwAt)) kwAt = i;
        }

        // no keyword: only accept it when it is inside the sell window AND has a money symbol
        if (kwAt < 0 && !(inWindow && hasSymbol)) {
            if (hasSymbol) lastDollarMsg = raw0;
            return;
        }

        try {
            double v = -1;
            Matcher m = MONEY.matcher(raw);
            boolean found = kwAt >= 0 ? (m.find(kwAt) || m.find(0)) : m.find(0);
            if (found) {
                v = parseAmount(m.group(1), m.group(2));
            } else if (!moneyNeedSymbol && kwAt >= 0) {
                // server without a money symbol: the biggest number in the line is the money
                Matcher n = NUMBER.matcher(raw);
                while (n.find()) {
                    double x = parseAmount(n.group(1), n.group(2));
                    if (x > v) v = x;
                }
            }
            if (v <= 0) {
                if (hasSymbol) lastDollarMsg = raw0;
                return;
            }
            addSale(v, raw0, now);
        } catch (NumberFormatException ignored) { }
    }

    /**
     * Reads the sale total from the sell menu (name + lore of the confirm button and of any slot called
     * "total / sell / confirm / worth ..."). Used as a backup when the server does not print the amount in chat.
     */
    static double readSellMenuAmount(net.minecraft.screen.GenericContainerScreenHandler handler,
                                     int containerSize, int confirmTarget) {
        List<Integer> idxs = new ArrayList<>();
        if (confirmTarget >= 0) idxs.add(confirmTarget);
        String[] hints = {"total", "sell", "confirm", "accept", "worth", "value", "receive", "earn"};
        for (int i = 0; i < containerSize; i++) {
            if (i == confirmTarget) continue;
            var slot = handler.slots.get(i);
            if (!slot.hasStack()) continue;
            String n = slot.getStack().getName().getString().toLowerCase();
            for (String h : hints) {
                if (n.contains(h)) { idxs.add(i); break; }
            }
        }
        for (int i : idxs) {
            ItemStack st = handler.slots.get(i).getStack();
            List<String> lines = new ArrayList<>();
            lines.add(st.getName().getString());
            LoreComponent lore = st.get(DataComponentTypes.LORE);
            if (lore != null) {
                for (Text t : lore.lines()) lines.add(t.getString());
            }
            for (String line : lines) {
                String clean = cutIgnored(line.replaceAll("\u00A7.", ""));
                Matcher m = MONEY.matcher(clean);
                if (m.find()) {
                    try {
                        double v = parseAmount(m.group(1), m.group(2));
                        if (v > 0) { lastGuiMsg = clean.trim(); return v; }
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        return 0;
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
        hudLines = null;
        lastGuiMsg = "-";
        lastSale = 0;
        pendingGuiAmount = 0;
        seenLines.clear();
    }

    // ---------------- Auto reconnect ----------------
    private void handleReconnect(MinecraftClient mc) {
        if (!reconnectPending || !autoReconnect || !enabled || lastServer == null) return;
        if (mc.world != null) return;
        if (mc.currentScreen instanceof ConnectScreen) return;

        // you quit by yourself (title / server list) -> do NOT reconnect
        if (mc.currentScreen instanceof TitleScreen || mc.currentScreen instanceof MultiplayerScreen) {
            reconnectPending = false;
            if (logReconnect) logEvent("RECONNECT CANCELLED", " (you left the server)");
            return;
        }

        long now = System.currentTimeMillis();
        if (now < reconnectAt) return;

        reconnectAt = now + reconnectDelaySec * 1000L;
        reconnectAttempts++;
        attemptsThisDrop++;
        if (logReconnect) logEvent("RECONNECT try #" + attemptsThisDrop, " -> " + lastServer.address);
        try {
            ConnectScreen.connect(new MultiplayerScreen(new TitleScreen()), mc,
                    ServerAddress.parse(lastServer.address), lastServer, false, null);
        } catch (Exception e) {
            e.printStackTrace();
            if (logReconnect) logEvent("RECONNECT ERROR", " " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    // =====================================================================
    //                         MODULE TOGGLES
    // =====================================================================
    static void setBlockEsp(MinecraftClient mc, boolean v) {
        blockEsp = v;
        scanning = false;
        scanCooldown = 0;
        msg(mc, "Block ESP " + (v ? "ON" : "OFF"));
    }

    static void setPlayerEsp(MinecraftClient mc, boolean v) {
        playerEsp = v;
        msg(mc, "Player ESP " + (v ? "ON" : "OFF"));
    }

    static void setNightVision(MinecraftClient mc, boolean v) {
        nightVision = v;
        if (!v) restoreGamma(mc);
        msg(mc, "Night Vision " + (v ? "ON (" + nvPercent + "%)" : "OFF"));
    }

    static void espChanged() {
        espMapDirty = true;
        scanning = false;
        scanCooldown = 0;
        blockHits = List.of();
    }

    static void rebuildEspMap() {
        espBlockMap.clear();
        for (Map.Entry<String, Integer> e : espBlocks.entrySet()) {
            Identifier id = Identifier.tryParse(e.getKey());
            if (id != null && Registries.BLOCK.containsId(id)) {
                espBlockMap.put(Registries.BLOCK.get(id), e.getValue());
            }
        }
        espMapDirty = false;
    }

    static boolean matchesPreset(String preset, String fullId) {
        String p = fullId.startsWith("minecraft:") ? fullId.substring(10) : fullId;
        return switch (preset) {
            case "storage" -> p.equals("chest") || p.equals("trapped_chest") || p.equals("ender_chest")
                    || p.equals("barrel") || p.equals("hopper") || p.equals("dispenser") || p.equals("dropper")
                    || p.endsWith("shulker_box") || p.equals("furnace") || p.equals("blast_furnace")
                    || p.equals("smoker");
            case "ores" -> p.endsWith("_ore") || p.equals("ancient_debris");
            case "spawners" -> p.equals("spawner") || p.equals("trial_spawner") || p.equals("vault");
            default -> false;
        };
    }

    static int presetColor(String preset) {
        return switch (preset) {
            case "storage" -> 0xFFFFAA00;
            case "ores" -> 0xFF55FFFF;
            case "spawners" -> 0xFFFF5555;
            default -> 0xFFFFFFFF;
        };
    }

    static void applyPreset(String preset) {
        for (Block b : Registries.BLOCK) {
            String id = Registries.BLOCK.getId(b).toString();
            if (matchesPreset(preset, id)) espBlocks.put(id, presetColor(preset));
        }
        espChanged();
    }

    // ---------------- Night vision (brightness 1% - 1000%) ----------------
    /** 100% = the vanilla "Bright" maximum. Above that we write the option value directly. */
    static void setGamma(MinecraftClient mc, double v) {
        try {
            if (gammaField == null) {
                String n = FabricLoader.getInstance().getMappingResolver().mapFieldName(
                        "named", "net.minecraft.client.option.SimpleOption", "value", "Ljava/lang/Object;");
                gammaField = SimpleOption.class.getDeclaredField(n);
                gammaField.setAccessible(true);
            }
            gammaField.set(mc.options.getGamma(), v);
        } catch (Throwable t) {
            // fallback: vanilla clamps the value to 100%
            mc.options.getGamma().setValue(Math.min(1.0, v));
        }
    }

    static void restoreGamma(MinecraftClient mc) {
        if (nvApplied && mc != null && mc.options != null) {
            setGamma(mc, origGamma);
        }
        nvApplied = false;
    }

    static void tickNightVision(MinecraftClient mc) {
        if (mc.options == null) return;
        if (nightVision) {
            if (!nvApplied) {
                origGamma = Math.min(1.0, mc.options.getGamma().getValue());
                nvApplied = true;
            }
            double target = nvPercent / 100.0;
            double cur = mc.options.getGamma().getValue();
            if (Math.abs(cur - target) > 1e-6) setGamma(mc, target);
        } else if (nvApplied) {
            restoreGamma(mc);
        }
    }

    // ---------------- Anti AFK ----------------
    static long afkInterval() {
        return (long) (afkIntervalSec * 1000L * (0.8 + RNG.nextDouble() * 0.4));
    }

    static void tickAntiAfk(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        if (afkJumpRelease != 0 && now >= afkJumpRelease) {
            mc.options.jumpKey.setPressed(false);
            afkJumpRelease = 0;
        }
        if (!antiAfk || mc.player == null) { afkNext = 0; return; }
        if (afkNext == 0) { afkNext = now + afkInterval(); return; }
        if (now < afkNext) return;
        afkNext = now + afkInterval();
        if (mc.currentScreen != null) return;

        if (afkLook && !freecamOn) {
            float d = (8 + RNG.nextInt(20)) * (RNG.nextBoolean() ? 1 : -1);
            mc.player.setYaw(mc.player.getYaw() + d);
            mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + (RNG.nextFloat() - 0.5f) * 6f, -60f, 60f));
        }
        if (afkSwing) mc.player.swingHand(Hand.MAIN_HAND);
        if (afkJump && !freecamOn) {
            mc.options.jumpKey.setPressed(true);
            afkJumpRelease = now + 150;
        }
    }

    // ---------------- Freecam ----------------
    static void setFreecam(MinecraftClient mc, boolean on) {
        if (on == freecamOn) return;
        if (on) {
            if (mc.player == null) return;
            Vec3d lp = mc.player.getLerpedPos(1f);
            fcX = lp.x;
            fcY = lp.y + mc.player.getEyeHeight(mc.player.getPose());
            fcZ = lp.z;
            fcYaw = mc.player.getYaw();
            fcPitch = mc.player.getPitch();
            frozenYaw = fcYaw;
            frozenPitch = fcPitch;
            savedInput = mc.player.input;
            mc.player.input = new Input();          // the real player stands still while you fly around
            fcLastNs = System.nanoTime();
            fakeCam = new OtherClientPlayerEntity(mc.world, mc.player.getGameProfile());
            freecamOn = true;
            applyFreecamCamera(mc);
            mc.setCameraEntity(fakeCam);
        } else {
            freecamOn = false;
            if (mc.player != null) {
                if (savedInput != null) mc.player.input = savedInput;
                mc.setCameraEntity(mc.player);
            }
            savedInput = null;
            fakeCam = null;
        }
        msg(mc, "Freecam " + (freecamOn ? "ON" : "OFF"));
    }

    /** Moves the fake camera entity to the freecam position (called every frame from the HUD callback). */
    static void applyFreecamCamera(MinecraftClient mc) {
        if (fakeCam == null) return;
        // camera sits ~1.62 above the entity, so lower the entity by that much
        fakeCam.refreshPositionAndAngles(fcX, fcY - 1.62, fcZ, fcYaw, fcPitch);
    }

    /** Moves the freecam (WASD + mouse). Called every frame and every tick. */
    static void freecamFrame() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - fcLastNs) / 1e9);
        fcLastNs = now;

        // mouse movement turned the real player -> move that rotation over to the freecam
        float dyaw = mc.player.getYaw() - frozenYaw;
        float dpitch = mc.player.getPitch() - frozenPitch;
        if (dyaw != 0f || dpitch != 0f) {
            fcYaw += dyaw;
            fcPitch = MathHelper.clamp(fcPitch + dpitch, -90f, 90f);
            mc.player.setYaw(frozenYaw);
            mc.player.setPitch(frozenPitch);
        }

        if (mc.currentScreen != null) return;
        double yr = Math.toRadians(fcYaw), pr = Math.toRadians(fcPitch);
        double sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
        double mx = 0, my = 0, mz = 0;
        if (mc.options.forwardKey.isPressed()) { mx += -sy * cp; my += -sp; mz += cy * cp; }
        if (mc.options.backKey.isPressed())    { mx -= -sy * cp; my -= -sp; mz -= cy * cp; }
        if (mc.options.rightKey.isPressed())   { mx += -cy; mz += -sy; }
        if (mc.options.leftKey.isPressed())    { mx -= -cy; mz -= -sy; }
        if (mc.options.jumpKey.isPressed())    my += 1;
        if (mc.options.sneakKey.isPressed())   my -= 1;
        double len = Math.sqrt(mx * mx + my * my + mz * mz);
        if (len > 0) {
            double speed = freecamSpeed * (mc.options.sprintKey.isPressed() ? 3.0 : 1.0);
            fcX += mx / len * speed * dt;
            fcY += my / len * speed * dt;
            fcZ += mz / len * speed * dt;
        }
    }

    // ---------------- Block ESP scan (time sliced) ----------------
    private static void tickBlockEsp(MinecraftClient mc) {
        if (!blockEsp || mc.world == null || mc.player == null || espBlockMap.isEmpty()) {
            if (!blockHits.isEmpty()) blockHits = List.of();
            scanning = false;
            return;
        }
        if (!scanning) {
            if (scanCooldown > 0) { scanCooldown--; return; }
            scanChunks.clear();
            final int pcx = MathHelper.floor(mc.player.getX()) >> 4;
            final int pcz = MathHelper.floor(mc.player.getZ()) >> 4;
            int cr = (blockEspRange >> 4) + 1;
            for (int dx = -cr; dx <= cr; dx++) {
                for (int dz = -cr; dz <= cr; dz++) scanChunks.add(new int[]{pcx + dx, pcz + dz});
            }
            scanChunks.sort(Comparator.comparingInt(a -> (a[0] - pcx) * (a[0] - pcx) + (a[1] - pcz) * (a[1] - pcz)));
            scanBuf = new ArrayList<>();
            scanIdx = 0;
            scanning = true;
        }
        // Small time budget per tick keeps scanning from causing noticeable client-side stutter.
        long t0 = System.nanoTime();
        while (scanIdx < scanChunks.size() && System.nanoTime() - t0 < 1_000_000L) {
            int[] c = scanChunks.get(scanIdx++);
            scanChunk(mc, c[0], c[1]);
        }
        if (scanIdx >= scanChunks.size()) {
            blockHits = scanBuf;
            scanning = false;
            scanCooldown = 40;      // rescan about every 2 seconds to reduce repeated chunk work
        }
    }

    private static void scanChunk(MinecraftClient mc, int cx, int cz) {
        WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(cx, cz);
        if (chunk == null) return;
        ChunkSection[] secs = chunk.getSectionArray();
        int bottom = chunk.getBottomSectionCoord();
        int px = MathHelper.floor(mc.player.getX());
        int py = MathHelper.floor(mc.player.getY());
        int pz = MathHelper.floor(mc.player.getZ());
        int r = blockEspRange;
        for (int i = 0; i < secs.length; i++) {
            ChunkSection sec = secs[i];
            if (sec == null || sec.isEmpty()) continue;
            int baseY = (bottom + i) << 4;
            if (baseY > py + r || baseY + 15 < py - r) continue;
            if (!sec.hasAny(st -> espBlockMap.containsKey(st.getBlock()))) continue;
            // only walk the part of the section that is inside the range box
            int yLo = Math.max(0, py - r - baseY), yHi = Math.min(15, py + r - baseY);
            int xLo = Math.max(0, px - r - (cx << 4)), xHi = Math.min(15, px + r - (cx << 4));
            int zLo = Math.max(0, pz - r - (cz << 4)), zHi = Math.min(15, pz + r - (cz << 4));
            if (yLo > yHi || xLo > xHi || zLo > zHi) continue;
            for (int ly = yLo; ly <= yHi; ly++) {
                for (int lz = zLo; lz <= zHi; lz++) {
                    for (int lx = xLo; lx <= xHi; lx++) {
                        BlockState st = sec.getBlockState(lx, ly, lz);
                        Integer col = espBlockMap.get(st.getBlock());
                        if (col == null) continue;
                        int wx = (cx << 4) + lx, wy = baseY + ly, wz = (cz << 4) + lz;
                        if (Math.abs(wx - px) > r || Math.abs(wy - py) > r || Math.abs(wz - pz) > r) continue;
                        if (scanBuf.size() >= 1200) return;
                        scanBuf.add(new BlockHit(wx, wy, wz, col));
                    }
                }
            }
        }
    }

    static void tickFov(MinecraftClient mc) {
        float target = 1f;
        if (mc.player != null) {
            target = mc.player.getFovMultiplier(mc.options.getPerspective().isFirstPerson(),
                    mc.options.getFovEffectScale().getValue().floatValue());
        }
        lastFovMul = fovMul;
        fovMul += (target - fovMul) * 0.5f;
        fovMul = MathHelper.clamp(fovMul, 0.1f, 1.5f);
    }

    // ---------------- Main loop ----------------
    private void tick(MinecraftClient mc) {
        while (openKey.wasPressed()) {
            if (mc.currentScreen == null && mc.player != null) mc.setScreen(new ClickGui());
        }
        while (toggleKey.wasPressed()) setEnabled(mc, !enabled);
        while (freecamKey.wasPressed()) setFreecam(mc, !freecamOn);
        while (blockEspKey.wasPressed()) setBlockEsp(mc, !blockEsp);
        while (playerEspKey.wasPressed()) setPlayerEsp(mc, !playerEsp);
        while (nightKey.wasPressed()) setNightVision(mc, !nightVision);

        if (mc.player == null || mc.getNetworkHandler() == null || mc.interactionManager == null) {
            state = State.IDLE;
            lastTickAt = 0;
            if (mc.player == null) { freecamOn = false; savedInput = null; fakeCam = null; }
            handleReconnect(mc);
            return;
        }

        // ---- visual modules (work even when the sell macro is OFF) ----
        if (mc.world != null) {
            if (espDefaultsPending) { espDefaultsPending = false; applyPreset("storage"); }
            if (espMapDirty) rebuildEspMap();
        }
        // every module runs on its own: if one breaks it is switched off and the sell macro keeps running
        try { tickFov(mc); } catch (Throwable ex) { fovMul = 1f; lastFovMul = 1f; }
        try {
            if (freecamOn) { freecamFrame(); applyFreecamCamera(mc); }
        } catch (Throwable ex) {
            moduleFailed(mc, "Freecam", ex);
            try { setFreecam(mc, false); } catch (Throwable ignored) { freecamOn = false; }
        }
        try { tickNightVision(mc); } catch (Throwable ex) { nightVision = false; moduleFailed(mc, "Night Vision", ex); }
        try { tickAntiAfk(mc); } catch (Throwable ex) { antiAfk = false; moduleFailed(mc, "Anti AFK", ex); }
        try { tickPlayerDetect(mc); } catch (Throwable ex) { playerDetect = false; moduleFailed(mc, "Player Detector", ex); }
        try {
            tickBlockEsp(mc);
        } catch (Throwable ex) {
            blockEsp = false; scanning = false; blockHits = List.of();
            moduleFailed(mc, "Block ESP", ex);
        }

        // no-lag: drop the item entities on the client (works even when the macro is OFF)
        if (hideDrops && mc.world != null && mc.player.age % 5 == 0) {
            try { removeDroppedItems(mc); } catch (Throwable ex) { hideDrops = false; moduleFailed(mc, "Hide Drops", ex); }
        }

        // money from the sell menu: if chat did not report this sale within 3s, count the menu amount
        if (pendingGuiAmount > 0) {
            long ns = System.currentTimeMillis();
            if (ns - guiAmountAt >= 3000) {
                if (lastCountedAt < guiAmountAt) addSale(pendingGuiAmount, "menu: " + lastGuiMsg, ns);
                pendingGuiAmount = 0;
            }
        }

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
                sellWindowUntil = now + 12_000;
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
                    if (readSellMenu) {
                        double amt = readSellMenuAmount(handler, containerSize, target);
                        if (amt > 0) { pendingGuiAmount = amt; guiAmountAt = now; }
                    }
                    mc.interactionManager.clickSlot(handler.syncId, target, 0, SlotActionType.PICKUP, mc.player);
                }
                sellWindowUntil = now + 8_000;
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

    // =====================================================================
    //                        2D PROJECTION + ESP
    // =====================================================================
    // All ESP is drawn in screen space on the HUD layer. That makes it see through walls and keeps it
    // independent of Minecraft's world render pipeline (which changes almost every version).
    static final class View {
        double cx, cy, cz, fx, fy, fz, rx, rz, ux, uy, uz, tan, aspect;
        float yaw, pitch;
        int w, h;
    }

    static final View V = new View();
    static final double[] PO = new double[3];
    static int bx1, by1, bx2, by2;

    static boolean updateView(MinecraftClient mc, float tp) {
        if (mc.player == null || mc.world == null) return false;
        if (!freecamOn && !mc.options.getPerspective().isFirstPerson()) return false;
        if (freecamOn) {
            V.cx = fcX; V.cy = fcY; V.cz = fcZ;
            V.yaw = fcYaw; V.pitch = fcPitch;
        } else {
            Vec3d lp = mc.player.getLerpedPos(tp);
            V.cx = lp.x;
            V.cy = lp.y + mc.player.getEyeHeight(mc.player.getPose());
            V.cz = lp.z;
            V.yaw = mc.player.getYaw(tp);
            V.pitch = mc.player.getPitch(tp);
        }
        double yr = Math.toRadians(V.yaw), pr = Math.toRadians(V.pitch);
        double sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
        V.fx = -sy * cp; V.fy = -sp; V.fz = cy * cp;
        V.rx = -cy; V.rz = -sy;
        V.ux = -sy * sp; V.uy = cp; V.uz = cy * sp;
        double fov = mc.options.getFov().getValue() * (double) MathHelper.lerp(tp, lastFovMul, fovMul);
        V.tan = Math.tan(Math.toRadians(fov) / 2.0);
        V.w = mc.getWindow().getScaledWidth();
        V.h = mc.getWindow().getScaledHeight();
        V.aspect = (double) V.w / (double) V.h;
        return true;
    }

    /** World point -> GUI-scaled screen point. Returns false when the point is behind the camera. */
    static boolean project(double x, double y, double z) {
        double dx = x - V.cx, dy = y - V.cy, dz = z - V.cz;
        double zc = dx * V.fx + dy * V.fy + dz * V.fz;
        if (zc < 0.05) return false;
        double xc = dx * V.rx + dz * V.rz;
        double yc = dx * V.ux + dy * V.uy + dz * V.uz;
        PO[0] = (xc / (zc * V.tan * V.aspect) * 0.5 + 0.5) * V.w;
        PO[1] = (0.5 - yc / (zc * V.tan) * 0.5) * V.h;
        PO[2] = zc;
        return true;
    }

    /** Projects the 8 corners of a box and stores the 2D bounding rectangle in bx1..by2. */
    static boolean projectBox(double x1, double y1, double z1, double x2, double y2, double z2) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            double x = (i & 1) == 0 ? x1 : x2;
            double y = (i & 2) == 0 ? y1 : y2;
            double z = (i & 4) == 0 ? z1 : z2;
            if (!project(x, y, z)) return false;
            if (PO[0] < minX) minX = PO[0];
            if (PO[0] > maxX) maxX = PO[0];
            if (PO[1] < minY) minY = PO[1];
            if (PO[1] > maxY) maxY = PO[1];
        }
        bx1 = (int) Math.floor(minX);
        by1 = (int) Math.floor(minY);
        bx2 = (int) Math.ceil(maxX);
        by2 = (int) Math.ceil(maxY);
        return true;
    }

    static void drawBox2D(DrawContext c, int x1, int y1, int x2, int y2, int color, boolean fill, int th) {
        if (x2 < 0 || y2 < 0 || x1 > V.w || y1 > V.h) return;
        if (x2 - x1 > 4000 || y2 - y1 > 4000) return;
        if (x2 - x1 < 2) x2 = x1 + 2;
        if (y2 - y1 < 2) y2 = y1 + 2;
        if (fill) c.fill(x1, y1, x2, y2, (color & 0x00FFFFFF) | 0x2A000000);
        c.fill(x1, y1, x2, y1 + th, color);
        c.fill(x1, y2 - th, x2, y2, color);
        c.fill(x1, y1, x1 + th, y2, color);
        c.fill(x2 - th, y1, x2, y2, color);
    }

    private void drawBlocks(DrawContext ctx) {
        double maxSq = (double) blockEspRange * blockEspRange * 1.3;
        int drawn = 0;
        for (BlockHit h : blockHits) {
            if (drawn >= 500) break;                          // hard cap per frame to protect FPS
            double dx = h.x() + 0.5 - V.cx, dy = h.y() + 0.5 - V.cy, dz = h.z() + 0.5 - V.cz;
            if (dx * dx + dy * dy + dz * dz > maxSq) continue;
            // cheap test first: project only the centre and skip anything that is off screen
            if (!project(h.x() + 0.5, h.y() + 0.5, h.z() + 0.5)) continue;
            int margin = Math.max(60, (int) (V.h / (PO[2] * V.tan) * 0.9));
            if (PO[0] < -margin || PO[0] > V.w + margin || PO[1] < -margin || PO[1] > V.h + margin) continue;
            if (!projectBox(h.x(), h.y(), h.z(), h.x() + 1, h.y() + 1, h.z() + 1)) continue;
            drawBox2D(ctx, bx1, by1, bx2, by2, h.color() | 0xFF000000, blockEspFill, 1);
            drawn++;
        }
    }

    private void drawPlayers(DrawContext ctx, MinecraftClient mc, float tp) {
        var tr = mc.textRenderer;
        for (var p : mc.world.getPlayers()) {
            boolean self = p == mc.player;
            if (self && !freecamOn) continue;
            if (p.isRemoved()) continue;
            Vec3d lp = p.getLerpedPos(tp);
            double w = p.getWidth() / 2.0, h = p.getHeight();
            double dx = lp.x - V.cx, dy = lp.y + h / 2.0 - V.cy, dz = lp.z - V.cz;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (playerEsp && projectBox(lp.x - w, lp.y, lp.z - w, lp.x + w, lp.y + h, lp.z + w)) {
                drawBox2D(ctx, bx1, by1, bx2, by2, playerEspColor | 0xFF000000, playerEspFill, 2);
            }
            if (nameTags && !self && dist <= tagMaxDist) drawTag(ctx, tr, p, lp, h, dist);
        }
    }

    /** Big, solid name tag: always the same size on screen, dark background, coloured border, health bar. */
    private void drawTag(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, PlayerEntity p,
                         Vec3d lp, double h, double dist) {
        if (!project(lp.x, lp.y + h + 0.25, lp.z)) return;
        float sx = (float) PO[0], sy = (float) PO[1];
        if (sx < -200 || sx > V.w + 200 || sy < -50 || sy > V.h + 50) return;

        float hp = p.getHealth() + p.getAbsorptionAmount();
        float max = Math.max(1f, p.getMaxHealth());
        float frac = MathHelper.clamp(hp / max, 0f, 1f);
        final int hcol = frac > 0.6f ? 0x55FF55 : frac > 0.3f ? 0xFFFF55 : 0xFF5555;

        MutableText t = Text.literal(p.getName().getString()).formatted(Formatting.BOLD);
        if (tagHealth) {
            t.append(Text.literal("  " + (Math.round(hp * 10f) / 10f) + " HP")
                    .styled(s -> s.withColor(hcol)));
        }
        if (tagDist) {
            t.append(Text.literal("  " + (int) dist + "m").styled(s -> s.withColor(0x7FD6FF)));
        }

        float scale = tagScale / 100f;
        int tw = tr.getWidth(t);
        int padX = 4, padY = 3;
        int boxW = tw + padX * 2, boxH = 9 + padY * 2 + 3;
        int x1 = -boxW / 2, y1 = -boxH - 3;

        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(sx, sy);
        ctx.getMatrices().scale(scale, scale);
        ctx.fill(x1 - 1, y1 - 1, x1 + boxW + 1, y1 + boxH + 1, tagColor | 0xFF000000);   // border
        ctx.fill(x1, y1, x1 + boxW, y1 + boxH, 0xF0000000);                              // solid background
        ctx.drawTextWithShadow(tr, t, x1 + padX, y1 + padY, 0xFFFFFFFF);
        ctx.fill(x1, y1 + boxH - 3, x1 + boxW, y1 + boxH, 0xFF2A2A2A);                   // health bar track
        ctx.fill(x1, y1 + boxH - 3, x1 + (int) (boxW * frac), y1 + boxH, 0xFF000000 | hcol);
        ctx.getMatrices().popMatrix();
    }

    private void renderEsp(DrawContext ctx, MinecraftClient mc, float tp) {
        if (!blockEsp && !playerEsp && !nameTags) return;
        if (!updateView(mc, tp)) return;
        if (blockEsp) drawBlocks(ctx);
        if (playerEsp || nameTags) drawPlayers(ctx, mc, tp);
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
        try {
            if (freecamOn && mc.player != null) { freecamFrame(); applyFreecamCamera(mc); }   // smooth per-frame update
        } catch (Throwable ex) {
            moduleFailed(mc, "Freecam", ex);
            try { setFreecam(mc, false); } catch (Throwable ignored) { freecamOn = false; }
        }
        if (mc.options.hudHidden || mc.player == null) return;

        // ESP / name tags (independent of the sell macro)
        try {
            renderEsp(ctx, mc, tc.getTickProgress(false));
        } catch (Throwable ex) {
            blockEsp = false; playerEsp = false; nameTags = false;
            moduleFailed(mc, "ESP", ex);
        }

        // player detector alert (top center, also works when the sell macro is OFF)
        if (playerDetect && !detectNear.isEmpty()) {
            var dtr = mc.textRenderer;
            String alert = "! PLAYER NEARBY: " + String.join(", ", detectNear.values());
            ctx.drawTextWithShadow(dtr, alert, (mc.getWindow().getScaledWidth() - dtr.getWidth(alert)) / 2, 6, RED);
        }

        if (!showHud || !enabled) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        if (hudLines == null || now - hudBuiltAt >= 200) {
            String since = startClock == 0 ? "--" : startText();
            double t = currentTps();
            int ping = getPing(mc);
            hudIp = "IP: " + serverIp(mc);

            List<HudLine> built = new ArrayList<>();
            built.add(new HudLine(statusText(mc), WHITE));
            built.add(new HudLine("Profile: " + PROFILE_NAMES[activeProfile], AQUA));
            built.add(new HudLine("Cycles: " + sellCount, GRAY));
            built.add(new HudLine("Started: " + since, GRAY));
            built.add(new HudLine("Runtime: " + fmtTime(currentRunMs()), GRAY));
            built.add(new HudLine("Sold: " + fmtMoney(totalMoney), GOLD));
            built.add(new HudLine("Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--"), GOLD));
            built.add(new HudLine("Avg: " + avgPerHour(), GOLD));
            built.add(new HudLine("Ping: " + (ping < 0 ? "--" : ping + "ms"), pingColor(ping)));
            built.add(new HudLine("TPS: " + (t < 0 ? "--" : String.format("%.1f", t)), tpsColor(t)));
            built.add(new HudLine(autoHome ? "Home in: " + fmtTime(nextHome - now) : "Home: OFF", GRAY));
            built.add(new HudLine(autoPay ? "Pay in: " + fmtTime(nextPay - now) : "Pay: OFF", GRAY));
            built.add(new HudLine("Reconnects: " + reconnectAttempts, GRAY));

            hudLines = built;
            hudBuiltAt = now;
        }
        List<HudLine> lines = hudLines;

        // no background box and no side bar - text only
        ctx.drawTextWithShadow(tr, "WATATAPS", 6, 6, GREEN);
        ctx.drawTextWithShadow(tr, hudIp, 6, 18, AQUA);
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
            if (reconnectPending && logReconnect) logEvent("RECONNECT CANCELLED", " (auto-sell turned off)");
            reconnectPending = false;
            lastTickAt = 0;
        }
        enabled = value;
        state = State.IDLE;
        draining = false;
        pendingCheck = false;
        schedule();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal("[WATATAPS] " + (enabled ? "ON" : "OFF")), true);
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
    //                      CLICK GUI  (panel style)
    // =====================================================================
    // Left click  = toggle a module
    // Right click = open / close its settings
    // Mouse wheel = scroll a panel
    public static class ClickGui extends Screen {
        static final int ACCENT = 0xFF58C4FF, ACCENT_DIM = 0xFF245A78, BORDER = 0xFF23272F,
                PANEL_BG = 0xEE0B0D11, HEADER_BG = 0xF010141A, ROW_HOVER = 0x28FFFFFF, SET_BG = 0x66000000,
                TXT = 0xFFE8EAED, TXT_DIM = 0xFF8B919B, OFF_BG = 0xFF30343C;
        static final int ROW_H = 14, HDR_H = 18;

        // ---------- model ----------
        static abstract class Setting {
            final String name;
            Setting(String n) { name = n; }
        }

        static final class BoolS extends Setting {
            final BooleanSupplier get;
            final Consumer<Boolean> set;
            BoolS(String n, BooleanSupplier g, Consumer<Boolean> s) { super(n); get = g; set = s; }
        }

        static final class IntS extends Setting {
            final int min, max;
            final boolean log;
            final IntSupplier get;
            final IntConsumer set;
            final IntFunction<String> fmt;
            IntS(String n, int min, int max, boolean log, IntSupplier g, IntConsumer s, IntFunction<String> f) {
                super(n);
                this.min = min; this.max = max; this.log = log; get = g; set = s; fmt = f;
            }
        }

        static final class TextS extends Setting {
            final Supplier<String> get;
            final Consumer<String> set;
            final int max;
            TextS(String n, Supplier<String> g, Consumer<String> s, int max) { super(n); get = g; set = s; this.max = max; }
        }

        static final class BtnS extends Setting {
            final Supplier<String> label;
            final Runnable run;
            BtnS(String n, Supplier<String> l, Runnable r) { super(n); label = l; run = r; }
        }

        static final class LabelS extends Setting {
            final Supplier<String> text;
            final IntSupplier color;     // optional swatch
            LabelS(Supplier<String> t, IntSupplier c) { super(""); text = t; color = c; }
        }

        /** Small section title inside a module's settings (only for organising the menu). */
        static final class HeaderS extends Setting {
            HeaderS(String n) { super(n); }
        }

        static final class Mod {
            final String name;
            final BooleanSupplier on;
            final Consumer<Boolean> toggle;
            final Runnable action;
            final List<Setting> settings = new ArrayList<>();
            boolean open = false;
            Mod(String n, BooleanSupplier on, Consumer<Boolean> toggle, Runnable action) {
                name = n; this.on = on; this.toggle = toggle; this.action = action;
            }
        }

        static final class Panel {
            final String title;
            final List<Mod> mods = new ArrayList<>();
            int scroll = 0, x, w, y1, y2;
            Panel(String t) { title = t; }
        }

        record Hit(int x1, int y1, int x2, int y2, IntConsumer click, IntS slider) {}
        record BlockInfo(String id, String name, String lower) {}

        // ---------- builders ----------
        static void addItems(Mod m, Object[] items) {
            for (Object o : items) {
                if (o instanceof Setting s) m.settings.add(s);
                else if (o instanceof List<?> l) { for (Object e : l) m.settings.add((Setting) e); }
            }
        }

        static Mod mod(String name, BooleanSupplier on, Consumer<Boolean> toggle, Object... items) {
            Mod m = new Mod(name, on, toggle, null);
            addItems(m, items);
            return m;
        }

        static Mod actionMod(String name, Runnable action, Object... items) {
            Mod m = new Mod(name, null, null, action);
            addItems(m, items);
            return m;
        }

        static Mod settingsMod(String name, Object... items) {
            Mod m = new Mod(name, null, null, null);
            addItems(m, items);
            return m;
        }

        static IntS num(String name, int min, int max, boolean log, IntSupplier g, IntConsumer s, IntFunction<String> f) {
            return new IntS(name, min, max, log, g, s, f);
        }

        static BoolS bool(String name, BooleanSupplier g, Consumer<Boolean> s) { return new BoolS(name, g, s); }

        static TextS text(String name, Supplier<String> g, Consumer<String> s, int max) { return new TextS(name, g, s, max); }

        static LabelS label(Supplier<String> t) { return new LabelS(t, null); }

        static HeaderS header(String name) { return new HeaderS(name); }

        static List<Setting> color(String name, IntSupplier g, IntConsumer s) {
            List<Setting> l = new ArrayList<>();
            l.add(new LabelS(() -> name + ": " + String.format("#%06X", g.getAsInt() & 0xFFFFFF), g));
            l.add(num("R", 0, 255, false, () -> (g.getAsInt() >> 16) & 255,
                    v -> s.accept(0xFF000000 | (v << 16) | (g.getAsInt() & 0xFFFF)), v -> "" + v));
            l.add(num("G", 0, 255, false, () -> (g.getAsInt() >> 8) & 255,
                    v -> s.accept(0xFF000000 | (g.getAsInt() & 0xFF0000) | (v << 8) | (g.getAsInt() & 0xFF)), v -> "" + v));
            l.add(num("B", 0, 255, false, () -> g.getAsInt() & 255,
                    v -> s.accept(0xFF000000 | (g.getAsInt() & 0xFFFF00) | v), v -> "" + v));
            return l;
        }

        static BtnS keyBtn(String name, Supplier<KeyBinding> kb) {
            return new BtnS(name,
                    () -> listeningKey == kb.get() ? "> press a key <" : name + ": " + keyName(kb.get()),
                    () -> listeningKey = kb.get());
        }

        // ---------- shared state ----------
        static List<Panel> panels = null;
        static KeyBinding listeningKey = null;
        static boolean pendingOpenPicker = false;

        static List<BlockInfo> ALL_BLOCKS = null;
        static boolean selOnly = false;

        static final IntS PICK_R = new IntS("R", 0, 255, false, () -> (pickerColor >> 16) & 255,
                v -> pickerColor = 0xFF000000 | (v << 16) | (pickerColor & 0xFFFF), v -> "" + v);
        static final IntS PICK_G = new IntS("G", 0, 255, false, () -> (pickerColor >> 8) & 255,
                v -> pickerColor = 0xFF000000 | (pickerColor & 0xFF0000) | (v << 8) | (pickerColor & 0xFF), v -> "" + v);
        static final IntS PICK_B = new IntS("B", 0, 255, false, () -> pickerColor & 255,
                v -> pickerColor = 0xFF000000 | (pickerColor & 0xFFFF00) | v, v -> "" + v);

        static List<Panel> build() {
            List<Panel> ps = new ArrayList<>();

            // ===== AUTO SELL =====
            // 1) Auto Sell (on/off + the 4 main controls)  2) Sell Options  3) Timing  4) Presets
            Panel sell = new Panel("AUTO SELL");
            Mod autoSell = mod("Auto Sell", () -> enabled, v -> setEnabled(mc(), v),
                    header("Basics"),
                    label(() -> statusText(mc())),
                    text("Sell command", () -> command, s -> command = s.replaceFirst("^/", "").trim(), 64),
                    num("Sell at slots", 1, 36, false, () -> requiredSlots, v -> requiredSlots = v, v -> v + "/36"),
                    num("Items per batch", 1, 10, false, () -> itemsPerBatch,
                            v -> { itemsPerBatch = v; profBatch[activeProfile] = v; }, v -> "" + v),
                    num("Place delay", 1, 10_000, true, () -> placeDelayMs,
                            v -> { placeDelayMs = v; profDelay[activeProfile] = v; }, v -> fmtPause(v)));
            autoSell.open = true;
            sell.mods.add(autoSell);

            sell.mods.add(settingsMod("Sell Options",
                    header("Inventory"),
                    bool("Wait for full inv", () -> requireFullInv, v -> requireFullInv = v),
                    bool("Sell until empty", () -> sellUntilEmpty, v -> sellUntilEmpty = v),
                    bool("Only if has items", () -> onlyWhenInvHasItems, v -> onlyWhenInvHasItems = v),
                    bool("Include hotbar", () -> includeHotbar, v -> includeHotbar = v),
                    header("Picking"),
                    bool("Random pick", () -> randomPick, v -> randomPick = v),
                    header("Safety"),
                    bool("Pause if screen open", () -> pauseWhenScreenOpen, v -> pauseWhenScreenOpen = v),
                    num("Stuck limit", 1, 20, false, () -> stuckLimit, v -> stuckLimit = v, v -> v + " batches"),
                    header("Confirm button"),
                    text("Confirm names", () -> confirmKeyword, s -> confirmKeyword = s, 128)));

            sell.mods.add(settingsMod("Timing",
                    header("Between sells"),
                    num("Min pause", 1, 1_000_000, true, () -> minPauseMs, v -> minPauseMs = v, v -> fmtPause(v)),
                    num("Max pause", 1, 1_000_000, true, () -> maxPauseMs, v -> maxPauseMs = v, v -> fmtPause(v)),
                    header("Inside sell menu"),
                    num("Confirm delay", 1, 5_000, true, () -> confirmDelayMs, v -> confirmDelayMs = v, v -> fmtPause(v)),
                    num("Close delay", 1, 5_000, true, () -> closeDelayMs, v -> closeDelayMs = v, v -> fmtPause(v))));

            List<Setting> presetItems = new ArrayList<>();
            presetItems.add(header("Active preset"));
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                presetItems.add(bool(PROFILE_NAMES[i], () -> activeProfile == idx, v -> { if (v) applyProfile(idx); }));
            }
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                presetItems.add(header(PROFILE_NAMES[i] + " speed"));
                presetItems.add(num("Items per batch", 1, 10, false, () -> profBatch[idx],
                        v -> { profBatch[idx] = v; if (activeProfile == idx) itemsPerBatch = v; }, v -> "" + v));
                presetItems.add(num("Place delay", 1, 10_000, true, () -> profDelay[idx],
                        v -> { profDelay[idx] = v; if (activeProfile == idx) placeDelayMs = v; }, v -> fmtPause(v)));
            }
            sell.mods.add(settingsMod("Presets", presetItems));
            ps.add(sell);

            // ===== AUTOMATION =====
            Panel auto = new Panel("AUTOMATION");
            auto.mods.add(mod("Auto Reconnect", () -> autoReconnect, v -> autoReconnect = v,
                    num("Retry every", 1, 120, false, () -> reconnectDelaySec, v -> reconnectDelaySec = v, v -> v + "s"),
                    bool("Log reconnects", () -> logReconnect, v -> logReconnect = v)));
            auto.mods.add(mod("Auto Home", () -> autoHome, v -> {
                        autoHome = v;
                        nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    },
                    num("Every", 1, 120, false, () -> homeIntervalMin, v -> homeIntervalMin = v, v -> v + " min"),
                    text("Home command", () -> homeCommand, s -> homeCommand = s.replaceFirst("^/", "").trim(), 64),
                    num("Pause after", 0, 30, false, () -> homeWaitSec, v -> homeWaitSec = v, v -> v + "s")));
            auto.mods.add(mod("Auto Pay", () -> autoPay, v -> {
                        autoPay = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    },
                    num("Pay every", 1, 1000, true, () -> payIntervalMin, v -> {
                        payIntervalMin = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    }, v -> v >= 60 ? (v / 60) + "h " + (v % 60) + "m" : v + " min"),
                    text("Pay command", () -> payCommand, s -> payCommand = s.replaceFirst("^/", "").trim(), 100)));
            auto.mods.add(mod("Anti AFK", () -> antiAfk, v -> { antiAfk = v; afkNext = 0; },
                    num("Interval", 5, 300, false, () -> afkIntervalSec, v -> afkIntervalSec = v, v -> v + "s"),
                    bool("Look around", () -> afkLook, v -> afkLook = v),
                    bool("Swing arm", () -> afkSwing, v -> afkSwing = v),
                    bool("Jump", () -> afkJump, v -> afkJump = v)));
            ps.add(auto);

            // ===== RENDER =====
            Panel render = new Panel("VISUALS");
            render.mods.add(mod("Block ESP", () -> blockEsp, v -> setBlockEsp(mc(), v),
                    new BtnS("Select blocks", () -> "Select blocks (" + espBlocks.size() + ")", () -> pendingOpenPicker = true),
                    num("Range", 8, 128, false, () -> blockEspRange, v -> { blockEspRange = v; scanCooldown = 0; scanning = false; },
                            v -> v + " blocks"),
                    bool("Fill boxes", () -> blockEspFill, v -> blockEspFill = v)));
            render.mods.add(mod("Player ESP", () -> playerEsp, v -> setPlayerEsp(mc(), v),
                    bool("Fill boxes", () -> playerEspFill, v -> playerEspFill = v),
                    color("Colour", () -> playerEspColor, v -> playerEspColor = v)));
            render.mods.add(mod("Name Tags", () -> nameTags, v -> nameTags = v,
                    num("Size", 50, 400, false, () -> tagScale, v -> tagScale = v, v -> v + "%"),
                    num("Max distance", 16, 512, false, () -> tagMaxDist, v -> tagMaxDist = v, v -> v + "m"),
                    bool("Show health", () -> tagHealth, v -> tagHealth = v),
                    bool("Show distance", () -> tagDist, v -> tagDist = v),
                    color("Border", () -> tagColor, v -> tagColor = v)));
            render.mods.add(mod("Night Vision", () -> nightVision, v -> setNightVision(mc(), v),
                    num("Strength", 1, 1000, true, () -> nvPercent, v -> nvPercent = v, v -> v + "%")));
            render.mods.add(mod("Freecam", () -> freecamOn, v -> setFreecam(mc(), v),
                    num("Speed", 1, 300, false, () -> freecamSpeed, v -> freecamSpeed = v, v -> v + " b/s"),
                    label(() -> "WASD move, Space up"),
                    label(() -> "Shift down, Ctrl fast")));
            ps.add(render);

            // ===== CLIENT =====
            Panel client = new Panel("SETTINGS");
            client.mods.add(mod("HUD", () -> showHud, v -> showHud = v));
            client.mods.add(mod("Hide Drops", () -> hideDrops, v -> hideDrops = v));
            client.mods.add(mod("Hide Explosions", () -> hideExplosions, v -> hideExplosions = v));
            client.mods.add(actionMod("Reset Stats", ThirdyAutoSellClient::resetStats));
            client.mods.add(settingsMod("Keybinds",
                    keyBtn("Menu", () -> openKey),
                    keyBtn("Auto sell", () -> toggleKey),
                    keyBtn("Freecam", () -> freecamKey),
                    keyBtn("Block ESP", () -> blockEspKey),
                    keyBtn("Player ESP", () -> playerEspKey),
                    keyBtn("Night vision", () -> nightKey),
                    new BtnS("Reset keys", () -> "Reset to default", () -> {
                        rebind(openKey, GLFW.GLFW_KEY_RIGHT_SHIFT);
                        rebind(toggleKey, GLFW.GLFW_KEY_RIGHT_CONTROL);
                        rebind(freecamKey, GLFW.GLFW_KEY_Z);
                        rebind(blockEspKey, GLFW.GLFW_KEY_X);
                        rebind(playerEspKey, GLFW.GLFW_KEY_C);
                        rebind(nightKey, GLFW.GLFW_KEY_N);
                        listeningKey = null;
                    })));
            client.mods.add(actionMod("Save Config", ThirdyAutoSellClient::saveConfig));
            ps.add(client);

            // ===== INFO =====
            Panel info = new Panel("INFO");
            Mod stats = settingsMod("Live Stats",
                    new LabelS(() -> "Sold: " + fmtMoney(totalMoney), () -> GOLD),
                    label(() -> "Avg: " + avgPerHour()),
                    label(() -> "Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--")),
                    label(() -> "Cycles: " + sellCount),
                    label(() -> "Runtime: " + fmtTime(currentRunMs())),
                    label(() -> "Ping: " + (getPing(mc()) < 0 ? "--" : getPing(mc()) + " ms")),
                    label(() -> "TPS: " + (currentTps() < 0 ? "--" : String.format("%.1f", currentTps()))),
                    label(() -> "Profile: " + PROFILE_NAMES[activeProfile]),
                    label(() -> "Status: " + statusText(mc())),
                    label(() -> "Server: " + serverIp(mc())));
            stats.open = true;
            info.mods.add(stats);

            // Logs: reconnect events + player detector (IN / OUT)
            Mod logs = settingsMod("Logs",
                    header("Recent events"),
                    label(() -> logLine(0)), label(() -> logLine(1)), label(() -> logLine(2)),
                    label(() -> logLine(3)), label(() -> logLine(4)), label(() -> logLine(5)),
                    label(() -> logLine(6)), label(() -> logLine(7)), label(() -> logLine(8)),
                    label(() -> logLine(9)),
                    header("Options"),
                    bool("Write log file", () -> logToFile, v -> logToFile = v),
                    new BtnS("Clear log", () -> "Clear log", ThirdyAutoSellClient::clearLog));
            logs.open = true;
            info.mods.add(logs);

            info.mods.add(mod("Player Detector", () -> playerDetect, v -> { playerDetect = v; detectNear.clear(); },
                    header("Detection"),
                    num("Range", 8, 256, false, () -> detectRange, v -> detectRange = v, v -> v + " blocks"),
                    text("Ignore names", () -> detectIgnore, s -> detectIgnore = s, 128),
                    header("Alerts"),
                    bool("Chat warning", () -> detectChat, v -> detectChat = v),
                    bool("Sound", () -> detectSound, v -> detectSound = v),
                    bool("Log when leave", () -> detectLogLeave, v -> detectLogLeave = v)));

            info.mods.add(settingsMod("Money Tracker",
                    header("Counting"),
                    text("Money keywords", () -> moneyKeyword, s -> moneyKeyword = s, 128),
                    text("Ignore words", () -> moneyIgnore, s -> moneyIgnore = s, 128),
                    bool("Count action bar", () -> countActionBar, v -> countActionBar = v),
                    bool("Need $ symbol", () -> moneyNeedSymbol, v -> moneyNeedSymbol = v),
                    bool("Read sell menu total", () -> readSellMenu, v -> readSellMenu = v),
                    header("Result"),
                    label(() -> "Counted: " + fmtMoney(totalMoney) + " (" + moneyHits + ")"),
                    label(() -> "Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--")),
                    header("Debug"),
                    label(() -> "Counted msg: " + lastMoneyMsg),
                    label(() -> "Menu: " + lastGuiMsg),
                    label(() -> "Missed: " + lastDollarMsg),
                    label(() -> "Seen 1: " + seenLine(0)),
                    label(() -> "Seen 2: " + seenLine(1)),
                    label(() -> "Seen 3: " + seenLine(2))));
            ps.add(info);

            return ps;
        }

        // ---------- instance state ----------
        private final Map<TextS, TextFieldWidget> fields = new HashMap<>();
        private final List<Hit> hits = new ArrayList<>();
        private IntS dragSlider = null;
        private int dragX1, dragX2;
        private int clipY1, clipY2;

        private boolean pickerOpen = false;
        private TextFieldWidget menuSearch;
        private TextFieldWidget pickerSearch;
        private final List<BlockInfo> filtered = new ArrayList<>();
        private String lastQ = null;
        private boolean lastSelOnly = false;
        private int pickerScroll = 0;
        private int ox, oy, ow, oh;

        public ClickGui() { super(Text.literal("WATATAPS")); }

        @Override
        protected void init() {
            if (panels == null) panels = build();
            fields.clear();

            menuSearch = new TextFieldWidget(textRenderer, 0, 0, 220, 16, Text.empty());
            menuSearch.setMaxLength(48);
            menuSearch.setPlaceholder(Text.literal("Search modules/settings..."));
            menuSearch.visible = true;
            addSelectableChild(menuSearch);

            pickerSearch = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.empty());
            pickerSearch.setMaxLength(40);
            pickerSearch.setPlaceholder(Text.literal("Search blocks..."));
            pickerSearch.visible = false;
            addSelectableChild(pickerSearch);
        }

        @Override
        public boolean shouldPause() { return false; }

        // ---------- helpers ----------
        private TextFieldWidget fieldFor(TextS s) {
            TextFieldWidget f = fields.get(s);
            if (f == null) {
                f = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.empty());
                f.setMaxLength(s.max);
                f.setText(s.get.get());
                f.setChangedListener(s.set::accept);
                addSelectableChild(f);
                fields.put(s, f);
            }
            return f;
        }

        private void addHit(int x1, int y1, int x2, int y2, IntConsumer click, IntS slider) {
            y1 = Math.max(y1, clipY1);
            y2 = Math.min(y2, clipY2);
            if (y2 <= y1) return;
            hits.add(new Hit(x1, y1, x2, y2, click, slider));
        }

        private static double toT(IntS s, int v) {
            v = MathHelper.clamp(v, s.min, s.max);
            if (s.log) {
                double lo = Math.log10(s.min), hi = Math.log10(s.max);
                return (Math.log10(v) - lo) / (hi - lo);
            }
            return (v - s.min) / (double) (s.max - s.min);
        }

        private void applySlider(double mouseX) {
            if (dragSlider == null) return;
            IntS s = dragSlider;
            double t = MathHelper.clamp((mouseX - dragX1) / (double) Math.max(1, dragX2 - dragX1), 0.0, 1.0);
            int v;
            if (s.log) {
                double lo = Math.log10(s.min), hi = Math.log10(s.max);
                v = (int) Math.round(Math.pow(10, lo + t * (hi - lo)));
            } else {
                v = s.min + (int) Math.round(t * (s.max - s.min));
            }
            s.set.accept(MathHelper.clamp(v, s.min, s.max));
        }

        private static int rowH(Setting s) {
            if (s instanceof TextS) return 25;
            if (s instanceof LabelS) return 13;
            if (s instanceof HeaderS) return 14;
            return ROW_H;
        }

        private boolean panelMatches(Panel p, String q) {
            return q.isEmpty() || p.title.toLowerCase(Locale.ROOT).contains(q);
        }

        private boolean settingMatches(Setting s, String q) {
            if (q.isEmpty()) return true;
            if (s.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            if (s instanceof LabelS l) {
                try { return l.text.get().toLowerCase(Locale.ROOT).contains(q); }
                catch (Throwable ignored) { return false; }
            }
            return false;
        }

        private boolean moduleMatches(Mod m, String q) {
            if (q.isEmpty() || m.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            for (Setting s : m.settings) if (settingMatches(s, q)) return true;
            return false;
        }

        private boolean showSetting(Mod m, Setting s, String q) {
            if (q.isEmpty()) return m.open;
            if (m.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            return settingMatches(s, q);
        }

        private int measure(Panel p, String q) {
            int h = 0;
            for (Mod m : p.mods) {
                if (!panelMatches(p, q) && !moduleMatches(m, q)) continue;
                h += ROW_H;
                if (q.isEmpty() ? m.open : true) {
                    for (Setting s : m.settings) {
                        if (showSetting(m, s, q)) h += rowH(s);
                    }
                }
            }
            return h;
        }

        private void drawSwitch(DrawContext ctx, int x, int y, boolean on) {
            ctx.fill(x, y, x + 16, y + 8, on ? ACCENT_DIM : OFF_BG);
            ctx.fill(on ? x + 9 : x + 1, y + 1, on ? x + 15 : x + 7, y + 7, on ? ACCENT : 0xFF7A808A);
        }

        private void drawSlider(DrawContext ctx, IntS s, int x1, int y1, int x2, int y2) {
            int v = s.get.getAsInt();
            double t = toT(s, v);
            ctx.fill(x1, y1, x2, y2, OFF_BG);
            ctx.fill(x1, y1, x1 + (int) Math.round((x2 - x1) * t), y2, ACCENT_DIM);
            String txt = textRenderer.trimToWidth(s.name + ": " + s.fmt.apply(v), x2 - x1 - 4);
            ctx.drawTextWithShadow(textRenderer, txt, x1 + 3, y1 + (y2 - y1 - 8) / 2 + 1, TXT);
            addHit(x1, y1, x2, y2, null, s);
        }

        // ---------- rendering ----------
        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            ctx.fill(0, 0, width, height, 0x88000000);
            hits.clear();
            for (TextFieldWidget f : fields.values()) f.visible = false;
            pickerSearch.visible = false;

            if (pendingOpenPicker) { pendingOpenPicker = false; openPicker(); }

            // Header + quick search. Search accepts module names and setting names.
            ctx.drawTextWithShadow(textRenderer, Text.literal("WATATAPS").formatted(Formatting.BOLD), 10, 5, ACCENT);
            ctx.drawTextWithShadow(textRenderer, enabled ? "RUNNING" : "STOPPED", 10, 17, enabled ? GREEN : RED);

            menuSearch.visible = !pickerOpen;
            if (!pickerOpen) {
                int searchWidth = Math.min(300, Math.max(150, width - 210));
                menuSearch.setX(150);
                menuSearch.setY(5);
                menuSearch.setWidth(searchWidth);
                ctx.fill(147, 3, 151 + searchWidth, 23, BORDER);
                menuSearch.render(ctx, mx, my, delta);
            }

            drawPanels(ctx, mx, my);

            if (pickerOpen) {
                hits.clear();
                for (TextFieldWidget f : fields.values()) f.visible = false;
                drawPicker(ctx, mx, my);
            }

            String hint = pickerOpen
                    ? "Click = select / unselect   |   Right click a selected block = set colour   |   ESC = back"
                    : "Left click = toggle   |   Right click = settings   |   Wheel = scroll   |   ESC = close";
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(hint, width - 20), 10, height - 12, TXT_DIM);
        }

        private void drawPanels(DrawContext ctx, int mx, int my) {
            String q = menuSearch.getText().trim().toLowerCase(Locale.ROOT);
            List<Panel> visiblePanels = new ArrayList<>();
            for (Panel p : panels) {
                boolean hasMatch = panelMatches(p, q);
                if (!hasMatch) {
                    for (Mod m : p.mods) {
                        if (moduleMatches(m, q)) { hasMatch = true; break; }
                    }
                }
                if (hasMatch) visiblePanels.add(p);
            }

            int n = visiblePanels.size();
            if (n == 0) {
                ctx.drawTextWithShadow(textRenderer, "No matching modules/settings found", 12, 42, TXT_DIM);
                return;
            }

            int gap = 6;
            int pw = MathHelper.clamp((width - 12 - gap * (n - 1)) / n, 84, 180);
            int total = n * pw + (n - 1) * gap;
            int sx = (width - total) / 2;
            int top = 30;
            int maxView = Math.max(40, height - top - HDR_H - 24);

            for (int i = 0; i < n; i++) {
                Panel p = visiblePanels.get(i);
                int x = sx + i * (pw + gap);
                int content = measure(p, q);
                int view = Math.min(content, maxView);
                int maxScroll = Math.max(0, content - view);
                p.scroll = MathHelper.clamp(p.scroll, 0, maxScroll);
                int vy1 = top + HDR_H, vy2 = vy1 + view;
                p.x = x; p.w = pw; p.y1 = top; p.y2 = vy2;

                ctx.fill(x - 1, top - 1, x + pw + 1, vy2 + 1, BORDER);
                ctx.fill(x, top, x + pw, vy2, PANEL_BG);
                ctx.fill(x, top, x + pw, top + HDR_H, HEADER_BG);
                ctx.fill(x, top + HDR_H - 1, x + pw, top + HDR_H, BORDER);
                ctx.drawTextWithShadow(textRenderer, Text.literal(p.title).formatted(Formatting.BOLD), x + 6, top + 5, ACCENT);

                ctx.enableScissor(x, vy1, x + pw, vy2);
                clipY1 = vy1;
                clipY2 = vy2;
                int y = vy1 - p.scroll;
                for (Mod m : p.mods) {
                    if (!panelMatches(p, q) && !moduleMatches(m, q)) continue;

                    boolean expanded = q.isEmpty() ? m.open : true;
                    drawMod(ctx, m, x, y, pw, mx, my, !q.isEmpty());
                    y += ROW_H;
                    if (expanded) {
                        for (Setting s : m.settings) {
                            if (!showSetting(m, s, q)) continue;
                            int h = rowH(s);
                            if (y + h > vy1 && y < vy2) drawSetting(ctx, s, x, y, pw, h, mx, my);
                            y += h;
                        }
                    }
                }
                ctx.disableScissor();

                if (maxScroll > 0) {
                    int thumbH = Math.max(10, view * view / content);
                    int thumbY = vy1 + (int) ((view - thumbH) * (p.scroll / (double) maxScroll));
                    ctx.fill(x + pw - 2, thumbY, x + pw, thumbY + thumbH, ACCENT_DIM);
                }
            }
        }

        private void drawMod(DrawContext ctx, Mod m, int x, int y, int pw, int mx, int my, boolean searching) {
            if (y + ROW_H <= clipY1 || y >= clipY2) return;
            boolean on = m.on != null && m.on.getAsBoolean();
            boolean hover = mx >= x && mx < x + pw && my >= Math.max(y, clipY1) && my < Math.min(y + ROW_H, clipY2);
            if (hover) ctx.fill(x, y, x + pw, y + ROW_H, ROW_HOVER);
            if (on) ctx.fill(x, y, x + 2, y + ROW_H, ACCENT);

            boolean hasSettings = !m.settings.isEmpty();
            boolean hasSwitch = m.toggle != null;
            int nameW = pw - (hasSwitch ? 40 : 18);
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(m.name, nameW), x + 6, y + 3, on ? ACCENT : TXT);
            if (hasSwitch) drawSwitch(ctx, x + pw - 22, y + 3, on);
            if (hasSettings) {
                String sym = (m.open || searching) ? "-" : "+";
                int sxp = hasSwitch ? x + pw - 32 : x + pw - 12;
                ctx.drawTextWithShadow(textRenderer, sym, sxp, y + 3, TXT_DIM);
            }

            addHit(x, y, x + pw, y + ROW_H, btn -> {
                if (btn == 0) {
                    if (m.toggle != null) m.toggle.accept(!(m.on != null && m.on.getAsBoolean()));
                    else if (m.action != null) m.action.run();
                    else if (!m.settings.isEmpty()) m.open = !m.open;
                } else if (btn == 1 && !m.settings.isEmpty()) {
                    m.open = !m.open;
                }
            }, null);
            if (hasSwitch && hasSettings) {
                addHit(x + pw - 36, y, x + pw - 24, y + ROW_H, btn -> { if (btn == 0) m.open = !m.open; }, null);
            }
        }

        private void drawSetting(DrawContext ctx, Setting s, int x, int y, int pw, int h, int mx, int my) {
            ctx.fill(x, y, x + pw, y + h, SET_BG);
            int ix1 = x + 6, ix2 = x + pw - 6;

            if (s instanceof HeaderS hd) {
                String ht = textRenderer.trimToWidth(hd.name.toUpperCase(Locale.ROOT), pw - 14);
                ctx.drawTextWithShadow(textRenderer, ht, x + 6, y + 3, ACCENT);
                ctx.fill(x + 6, y + h - 2, x + pw - 6, y + h - 1, ACCENT_DIM);
            } else if (s instanceof BoolS b) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(b.name, pw - 34), x + 8, y + 3, TXT);
                drawSwitch(ctx, x + pw - 22, y + 3, b.get.getAsBoolean());
                addHit(x, y, x + pw, y + h, btn -> { if (btn == 0) b.set.accept(!b.get.getAsBoolean()); }, null);
            } else if (s instanceof IntS i) {
                drawSlider(ctx, i, ix1, y + 1, ix2, y + h - 1);
            } else if (s instanceof TextS t) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(t.name, pw - 12), x + 8, y + 2, TXT_DIM);
                TextFieldWidget f = fieldFor(t);
                f.setX(ix1);
                f.setY(y + 10);
                f.setWidth(ix2 - ix1);
                f.visible = true;
                f.render(ctx, mx, my, 0f);
            } else if (s instanceof BtnS b) {
                boolean hover = mx >= ix1 && mx < ix2 && my >= Math.max(y, clipY1) && my < Math.min(y + h, clipY2);
                ctx.fill(ix1, y + 1, ix2, y + h - 1, hover ? 0xFF3C424C : OFF_BG);
                String txt = textRenderer.trimToWidth(b.label.get(), ix2 - ix1 - 4);
                ctx.drawTextWithShadow(textRenderer, txt, (ix1 + ix2) / 2 - textRenderer.getWidth(txt) / 2, y + 3, TXT);
                addHit(ix1, y + 1, ix2, y + h - 1, btn -> { if (btn == 0) b.run.run(); }, null);
            } else if (s instanceof LabelS l) {
                int tw = pw - 14 - (l.color != null ? 14 : 0);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(l.text.get(), tw), x + 8, y + 2, TXT_DIM);
                if (l.color != null) ctx.fill(x + pw - 18, y + 2, x + pw - 6, y + h - 2, l.color.getAsInt() | 0xFF000000);
            }
        }

        // ---------- block picker ----------
        private void openPicker() {
            if (ALL_BLOCKS == null) {
                ALL_BLOCKS = new ArrayList<>();
                for (Block b : Registries.BLOCK) {
                    String id = Registries.BLOCK.getId(b).toString();
                    if (id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air")) continue;
                    String name = b.getName().getString();
                    ALL_BLOCKS.add(new BlockInfo(id, name, (name + " " + id).toLowerCase()));
                }
                ALL_BLOCKS.sort(Comparator.comparing(BlockInfo::name));
            }
            pickerOpen = true;
            pickerScroll = 0;
            lastQ = null;
            pickerSearch.setText("");
            setFocused(pickerSearch);
        }

        private void closePicker() {
            pickerOpen = false;
            pickerSearch.visible = false;
            setFocused(null);
            saveConfig();
        }

        private void refilter() {
            String q = pickerSearch.getText().toLowerCase().trim();
            filtered.clear();
            for (BlockInfo b : ALL_BLOCKS) {
                if (selOnly && !espBlocks.containsKey(b.id())) continue;
                if (!q.isEmpty() && !b.lower().contains(q)) continue;
                filtered.add(b);
            }
            lastQ = q;
            lastSelOnly = selOnly;
        }

        private void pickerButton(DrawContext ctx, int x1, int y1, int x2, int y2, String label, boolean active,
                                  int mx, int my, Runnable run) {
            boolean hover = mx >= x1 && mx < x2 && my >= y1 && my < y2;
            ctx.fill(x1, y1, x2, y2, active ? ACCENT_DIM : hover ? 0xFF3C424C : OFF_BG);
            String t = textRenderer.trimToWidth(label, x2 - x1 - 2);
            ctx.drawTextWithShadow(textRenderer, t, (x1 + x2) / 2 - textRenderer.getWidth(t) / 2, y1 + (y2 - y1 - 8) / 2 + 1, TXT);
            hits.add(new Hit(x1, y1, x2, y2, btn -> { if (btn == 0) run.run(); }, null));
        }

        private void drawPicker(DrawContext ctx, int mx, int my) {
            clipY1 = -10000;
            clipY2 = 10000;
            ow = Math.min(380, width - 20);
            oh = Math.min(270, height - 20);
            ox = (width - ow) / 2;
            oy = (height - oh) / 2;

            ctx.fill(ox - 1, oy - 1, ox + ow + 1, oy + oh + 1, ACCENT_DIM);
            ctx.fill(ox, oy, ox + ow, oy + oh, 0xFA0B0D11);
            ctx.fill(ox, oy, ox + ow, oy + HDR_H, HEADER_BG);
            ctx.drawTextWithShadow(textRenderer, Text.literal("BLOCK ESP - SELECT BLOCKS").formatted(Formatting.BOLD), ox + 8, oy + 5, ACCENT);
            String cnt = espBlocks.size() + " selected";
            ctx.drawTextWithShadow(textRenderer, cnt, ox + ow - 8 - textRenderer.getWidth(cnt), oy + 5, TXT_DIM);

            // search
            pickerSearch.setX(ox + 8);
            pickerSearch.setY(oy + 22);
            pickerSearch.setWidth(ow - 16);
            pickerSearch.visible = true;
            pickerSearch.render(ctx, mx, my, 0f);

            // presets
            int by = oy + 40, bh = 13, bw = (ow - 16 - 4 * 4) / 5;
            int bx = ox + 8;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Storage", false, mx, my, () -> applyPreset("storage"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Ores", false, mx, my, () -> applyPreset("ores"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Spawners", false, mx, my, () -> applyPreset("spawners"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Selected", selOnly, mx, my, () -> selOnly = !selOnly);
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Clear", false, mx, my, () -> { espBlocks.clear(); espChanged(); });

            if (lastQ == null || !pickerSearch.getText().toLowerCase().trim().equals(lastQ) || lastSelOnly != selOnly
                    || (selOnly && filtered.size() != espBlocks.size())) {
                refilter();
            }

            // list
            int ly1 = oy + 58, ly2 = oy + oh - 56;
            int rowH = 12;
            int visibleRows = Math.max(1, (ly2 - ly1) / rowH);
            int maxScroll = Math.max(0, filtered.size() - visibleRows);
            pickerScroll = MathHelper.clamp(pickerScroll, 0, maxScroll);
            ctx.fill(ox + 8, ly1, ox + ow - 8, ly2, 0x66000000);
            ctx.enableScissor(ox + 8, ly1, ox + ow - 8, ly2);
            for (int r = 0; r < visibleRows; r++) {
                int idx = pickerScroll + r;
                if (idx >= filtered.size()) break;
                BlockInfo b = filtered.get(idx);
                Integer col = espBlocks.get(b.id());
                boolean sel = col != null;
                int ry = ly1 + r * rowH;
                int rx1 = ox + 8, rx2 = ox + ow - 14;
                boolean hover = mx >= rx1 && mx < rx2 && my >= ry && my < ry + rowH && my >= ly1 && my < ly2;
                if (hover) ctx.fill(rx1, ry, rx2, ry + rowH, ROW_HOVER);
                ctx.fill(rx1 + 2, ry + 2, rx1 + 10, ry + 10, OFF_BG);
                if (sel) ctx.fill(rx1 + 3, ry + 3, rx1 + 9, ry + 9, ACCENT);
                ctx.fill(rx1 + 13, ry + 2, rx1 + 21, ry + 10, sel ? (col | 0xFF000000) : 0xFF22252B);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(b.name(), rx2 - rx1 - 28), rx1 + 25, ry + 2,
                        sel ? ACCENT : TXT);
                final String id = b.id();
                hits.add(new Hit(rx1, Math.max(ry, ly1), rx2, Math.min(ry + rowH, ly2), btn -> {
                    if (btn == 0) {
                        if (espBlocks.containsKey(id)) espBlocks.remove(id);
                        else espBlocks.put(id, pickerColor | 0xFF000000);
                        espChanged();
                        if (selOnly) lastQ = null;
                    } else if (btn == 1 && espBlocks.containsKey(id)) {
                        espBlocks.put(id, pickerColor | 0xFF000000);
                        espChanged();
                    }
                }, null));
            }
            ctx.disableScissor();
            if (maxScroll > 0) {
                int track = ly2 - ly1;
                int thumbH = Math.max(10, track * visibleRows / filtered.size());
                int thumbY = ly1 + (int) ((track - thumbH) * (pickerScroll / (double) maxScroll));
                ctx.fill(ox + ow - 12, thumbY, ox + ow - 8, thumbY + thumbH, ACCENT_DIM);
            }
            if (filtered.isEmpty()) {
                ctx.drawTextWithShadow(textRenderer, "No blocks found", ox + 14, ly1 + 4, TXT_DIM);
            }

            // colour editor
            int cy = oy + oh - 52;
            ctx.drawTextWithShadow(textRenderer, "Colour for new picks / right click", ox + 8, cy, TXT_DIM);
            ctx.fill(ox + ow - 8 - 22, cy - 1, ox + ow - 8, cy + 9, pickerColor | 0xFF000000);
            int sy1 = cy + 11, sy2 = sy1 + 13;
            int sw = (ow - 16 - 8) / 3;
            drawSlider(ctx, PICK_R, ox + 8, sy1, ox + 8 + sw, sy2);
            drawSlider(ctx, PICK_G, ox + 8 + sw + 4, sy1, ox + 8 + 2 * sw + 4, sy2);
            drawSlider(ctx, PICK_B, ox + 8 + 2 * (sw + 4), sy1, ox + 8 + 3 * sw + 8, sy2);

            int by2 = sy2 + 4, bw2 = (ow - 16 - 4) / 2;
            pickerButton(ctx, ox + 8, by2, ox + 8 + bw2, by2 + 13, "Apply colour to all selected", false, mx, my, () -> {
                for (Map.Entry<String, Integer> e : espBlocks.entrySet()) e.setValue(pickerColor | 0xFF000000);
                espChanged();
            });
            pickerButton(ctx, ox + 8 + bw2 + 4, by2, ox + ow - 8, by2 + 13, "Done", false, mx, my, this::closePicker);
        }

        // ---------- input ----------
        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            int btn = click.button();
            double mx = click.x(), my = click.y();

            if (listeningKey != null) { listeningKey = null; return true; }

            if (pickerOpen && (mx < ox || mx >= ox + ow || my < oy || my >= oy + oh)) {
                closePicker();
                return true;
            }

            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (mx >= h.x1() && mx < h.x2() && my >= h.y1() && my < h.y2()) {
                    setFocused(null);
                    if (h.slider() != null) {
                        if (btn == 0) {
                            dragSlider = h.slider();
                            dragX1 = h.x1();
                            dragX2 = h.x2();
                            applySlider(mx);
                        }
                    } else if (h.click() != null) {
                        h.click().accept(btn);
                    }
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean mouseDragged(Click click, double offsetX, double offsetY) {
            if (dragSlider != null) {
                applySlider(click.x());
                return true;
            }
            return super.mouseDragged(click, offsetX, offsetY);
        }

        @Override
        public boolean mouseReleased(Click click) {
            dragSlider = null;
            return super.mouseReleased(click);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            if (pickerOpen) {
                pickerScroll -= (int) Math.signum(verticalAmount) * 3;
                return true;
            }
            if (panels != null) {
                for (Panel p : panels) {
                    if (mouseX >= p.x && mouseX < p.x + p.w && mouseY >= p.y1 && mouseY < p.y2) {
                        p.scroll -= (int) Math.signum(verticalAmount) * 14;
                        return true;
                    }
                }
            }
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        // NOTE: for Minecraft BEFORE 1.21.9 use:  keyPressed(int keyCode, int scanCode, int modifiers)
        @Override
        public boolean keyPressed(KeyInput input) {
            if (listeningKey != null) {
                int code = input.key();
                if (code != GLFW.GLFW_KEY_ESCAPE) rebind(listeningKey, code);
                listeningKey = null;
                return true;
            }
            if (pickerOpen && input.key() == GLFW.GLFW_KEY_ESCAPE) {
                closePicker();
                return true;
            }
            return super.keyPressed(input);
        }

        @Override
        public void removed() { saveConfig(); }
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
        p.setProperty("moneyIgnore", moneyIgnore);
        p.setProperty("readSellMenu", String.valueOf(readSellMenu));
        p.setProperty("showHud", String.valueOf(showHud));
        p.setProperty("hideDrops", String.valueOf(hideDrops));
        p.setProperty("hideExplosions", String.valueOf(hideExplosions));
        p.setProperty("autoReconnect", String.valueOf(autoReconnect));
        p.setProperty("reconnectDelaySec", String.valueOf(reconnectDelaySec));
        p.setProperty("logReconnect", String.valueOf(logReconnect));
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

        // render
        p.setProperty("blockEsp", String.valueOf(blockEsp));
        p.setProperty("blockEspRange", String.valueOf(blockEspRange));
        p.setProperty("blockEspFill", String.valueOf(blockEspFill));
        p.setProperty("playerEsp", String.valueOf(playerEsp));
        p.setProperty("playerEspColor", String.valueOf(playerEspColor));
        p.setProperty("playerEspFill", String.valueOf(playerEspFill));
        p.setProperty("nameTags", String.valueOf(nameTags));
        p.setProperty("tagScale", String.valueOf(tagScale));
        p.setProperty("tagColor", String.valueOf(tagColor));
        p.setProperty("tagHealth", String.valueOf(tagHealth));
        p.setProperty("tagDist", String.valueOf(tagDist));
        p.setProperty("tagMaxDist", String.valueOf(tagMaxDist));
        p.setProperty("nightVision", String.valueOf(nightVision));
        p.setProperty("nvPercent", String.valueOf(nvPercent));
        p.setProperty("freecamSpeed", String.valueOf(freecamSpeed));
        p.setProperty("pickerColor", String.valueOf(pickerColor));

        // anti afk
        p.setProperty("antiAfk", String.valueOf(antiAfk));
        p.setProperty("afkIntervalSec", String.valueOf(afkIntervalSec));
        p.setProperty("afkLook", String.valueOf(afkLook));
        p.setProperty("afkSwing", String.valueOf(afkSwing));
        p.setProperty("afkJump", String.valueOf(afkJump));

        // player detector + log
        p.setProperty("playerDetect", String.valueOf(playerDetect));
        p.setProperty("detectRange", String.valueOf(detectRange));
        p.setProperty("detectChat", String.valueOf(detectChat));
        p.setProperty("detectSound", String.valueOf(detectSound));
        p.setProperty("detectLogLeave", String.valueOf(detectLogLeave));
        p.setProperty("detectIgnore", detectIgnore);
        p.setProperty("logToFile", String.valueOf(logToFile));

        // selected esp blocks: id=AARRGGBB;id=AARRGGBB
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : espBlocks.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(String.format("%08X", e.getValue()));
        }
        p.setProperty("espBlocks", sb.toString());

        try (OutputStream out = Files.newOutputStream(configFile())) {
            p.store(out, "WATATAPS config");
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
        moneyIgnore = p.getProperty("moneyIgnore", moneyIgnore);
        readSellMenu = getBool(p, "readSellMenu", readSellMenu);
        showHud = getBool(p, "showHud", showHud);
        hideDrops = getBool(p, "hideDrops", hideDrops);
        hideExplosions = getBool(p, "hideExplosions", hideExplosions);
        autoReconnect = getBool(p, "autoReconnect", autoReconnect);
        reconnectDelaySec = clamp(getInt(p, "reconnectDelaySec", reconnectDelaySec), 1, 120);
        logReconnect = getBool(p, "logReconnect", logReconnect);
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

        // render
        blockEsp = getBool(p, "blockEsp", blockEsp);
        blockEspRange = clamp(getInt(p, "blockEspRange", blockEspRange), 8, 128);
        blockEspFill = getBool(p, "blockEspFill", blockEspFill);
        playerEsp = getBool(p, "playerEsp", playerEsp);
        playerEspColor = getInt(p, "playerEspColor", playerEspColor) | 0xFF000000;
        playerEspFill = getBool(p, "playerEspFill", playerEspFill);
        nameTags = getBool(p, "nameTags", nameTags);
        tagScale = clamp(getInt(p, "tagScale", tagScale), 50, 400);
        tagColor = getInt(p, "tagColor", tagColor) | 0xFF000000;
        tagHealth = getBool(p, "tagHealth", tagHealth);
        tagDist = getBool(p, "tagDist", tagDist);
        tagMaxDist = clamp(getInt(p, "tagMaxDist", tagMaxDist), 16, 512);
        nightVision = getBool(p, "nightVision", nightVision);
        nvPercent = clamp(getInt(p, "nvPercent", nvPercent), 1, 1000);
        freecamSpeed = clamp(getInt(p, "freecamSpeed", freecamSpeed), 1, 300);
        pickerColor = getInt(p, "pickerColor", pickerColor) | 0xFF000000;

        // anti afk
        antiAfk = getBool(p, "antiAfk", antiAfk);
        afkIntervalSec = clamp(getInt(p, "afkIntervalSec", afkIntervalSec), 5, 300);
        afkLook = getBool(p, "afkLook", afkLook);
        afkSwing = getBool(p, "afkSwing", afkSwing);
        afkJump = getBool(p, "afkJump", afkJump);

        // player detector + log
        playerDetect = getBool(p, "playerDetect", playerDetect);
        detectRange = clamp(getInt(p, "detectRange", detectRange), 8, 256);
        detectChat = getBool(p, "detectChat", detectChat);
        detectSound = getBool(p, "detectSound", detectSound);
        detectLogLeave = getBool(p, "detectLogLeave", detectLogLeave);
        detectIgnore = p.getProperty("detectIgnore", detectIgnore);
        logToFile = getBool(p, "logToFile", logToFile);

        if (p.containsKey("espBlocks")) {
            espBlocks.clear();
            for (String part : p.getProperty("espBlocks", "").split(";")) {
                part = part.trim();
                int eq = part.lastIndexOf('=');
                if (eq <= 0) continue;
                try {
                    espBlocks.put(part.substring(0, eq), (int) Long.parseLong(part.substring(eq + 1), 16));
                } catch (NumberFormatException ignored) { }
            }
            espDefaultsPending = false;
        } else {
            espDefaultsPending = true;
        }
        espMapDirty = true;
    }
}package thirdy.autosell;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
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
    static String moneyIgnore = "balance,purse,wallet";   // text after these words is cut off (it shows your total, not a sale)
    static boolean readSellMenu = true;                   // also read the total from the sell menu's confirm button

    // money tracker runtime
    static long sellWindowUntil = 0;       // chat lines inside this window can be a sale message
    static long lastCountedAt = 0;
    static double lastSale = 0;
    static double pendingGuiAmount = 0;    // amount read from the sell menu, counted if chat does not report it
    static long guiAmountAt = 0;
    static String lastGuiMsg = "-";
    static final ArrayDeque<String> seenLines = new ArrayDeque<>();   // last chat lines seen while selling (debug)
    static boolean showHud = true;

    // performance (client side only)
    static boolean hideDrops = true;                 // remove dropped items from the client
    public static boolean hideExplosions = true;     // read by the particle mixin

    // auto reconnect
    static boolean autoReconnect = true;
    static int reconnectDelaySec = 10;
    static boolean logReconnect = true;              // write reconnect events to the log
    static long disconnectedAt = 0;                  // when the last disconnect happened (0 = connected)
    static int attemptsThisDrop = 0;                 // reconnect tries since that disconnect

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

    // ---- render / visuals ----
    static boolean blockEsp = false;
    static int blockEspRange = 48;
    static boolean blockEspFill = true;
    static boolean playerEsp = false;
    static int playerEspColor = 0xFFFF5555;
    static boolean playerEspFill = true;
    static boolean nameTags = false;
    static int tagScale = 150;               // percent
    static int tagColor = 0xFFFFD866;        // border / accent of the tag
    static boolean tagHealth = true;
    static boolean tagDist = true;
    static int tagMaxDist = 256;
    static boolean nightVision = false;
    static int nvPercent = 300;              // 1 - 1000 %
    static int freecamSpeed = 25;            // blocks / second

    // anti afk
    static boolean antiAfk = false;
    static int afkIntervalSec = 30;
    static boolean afkLook = true, afkSwing = true, afkJump = false;
    static long afkNext = 0, afkJumpRelease = 0;

    // player detector
    static boolean playerDetect = false;
    static int detectRange = 64;
    static boolean detectChat = true;        // red warning in chat
    static boolean detectSound = true;       // sound when a player shows up
    static boolean detectLogLeave = true;    // also log when the player leaves the range
    static String detectIgnore = "";         // friends' names, comma separated
    static final Map<UUID, String> detectNear = new LinkedHashMap<>();   // players inside the range right now

    // event log (reconnect + player detector)
    static boolean logToFile = true;         // also write to config/thirdyautosell.log
    static final ArrayDeque<String> eventLog = new ArrayDeque<>();
    static final java.text.SimpleDateFormat LOG_CLOCK = new java.text.SimpleDateFormat("HH:mm:ss");

    // block esp selection: block id -> ARGB colour
    static final Map<String, Integer> espBlocks = new LinkedHashMap<>();
    static final Map<Block, Integer> espBlockMap = new HashMap<>();
    static boolean espMapDirty = true;
    static boolean espDefaultsPending = true;
    static int pickerColor = 0xFFFFD866;

    record BlockHit(int x, int y, int z, int color) {}
    static volatile List<BlockHit> blockHits = List.of();
    static List<BlockHit> scanBuf = new ArrayList<>();
    static final List<int[]> scanChunks = new ArrayList<>();
    static boolean scanning = false;
    static int scanIdx = 0, scanCooldown = 0;

    // fov (to make the 2D ESP line up while sprinting etc.)
    static float fovMul = 1f, lastFovMul = 1f;

    // night vision
    static Field gammaField = null;
    static double origGamma = 0.5;
    static boolean nvApplied = false;

    // freecam (no mixin: a client-side fake player is used as the camera entity)
    static volatile boolean freecamOn = false;
    static double fcX, fcY, fcZ;
    static float fcYaw, fcPitch;
    static OtherClientPlayerEntity fakeCam = null;
    static float frozenYaw, frozenPitch;
    static long fcLastNs = 0;
    static Input savedInput = null;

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

    // home / pay state
    static long nextHome = 0;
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

    // debug info shown in the Money tracker
    static String lastMoneyMsg = "-";
    static String lastDollarMsg = "-";
    static String lastRaw = "";
    static long lastRawAt = 0;

    // ---- server info (ping / tps) ----
    static volatile long lastTimePacket = 0;
    static volatile double tps = 20.0;
    static volatile boolean tpsKnown = false;
    static final ArrayDeque<Long> timeSamples = new ArrayDeque<>();

    static KeyBinding openKey, toggleKey, freecamKey, blockEspKey, playerEspKey, nightKey;
    static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    record HudLine(String text, int color) {}

    // HUD text is rebuilt 5x per second instead of every frame (less garbage, higher FPS)
    static List<HudLine> hudLines = null;
    static long hudBuiltAt = 0;
    static String hudIp = "";
    static final java.text.SimpleDateFormat CLOCK = new java.text.SimpleDateFormat("hh:mm a");

    static String startText() { return CLOCK.format(new java.util.Date(startClock)); }

    /** A visual module threw an error: log it, tell the player, and let the caller switch that module off. */
    static void moduleFailed(MinecraftClient mc, String module, Throwable ex) {
        ex.printStackTrace();
        msg(mc, module + " crashed and was turned OFF (" + ex.getClass().getSimpleName() + ")");
    }

    static final int GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55, RED = 0xFFFF5555,
            GOLD = 0xFFFFD866, GRAY = 0xFFAAAAAA, WHITE = 0xFFFFFFFF, AQUA = 0xFF7FD6FF;

    static MinecraftClient mc() { return MinecraftClient.getInstance(); }

    @Override
    public void onInitializeClient() {
        loadConfig();
        applyProfile(activeProfile);
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY));
        freecamKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.freecam", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY));
        blockEspKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.blockesp", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY));
        playerEspKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.playeresp", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_C, CATEGORY));
        nightKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.nightvision", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register(this::renderHud);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> restoreGamma(client));

        // while flying in freecam, clicks must not hit / place anything
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);
        UseBlockCallback.EVENT.register((player, world, hand, hit) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);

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
                    freecamOn = false;
                    savedInput = null;
                    fakeCam = null;
                    afkNext = 0;
                    scanning = false;
                    blockHits = List.of();
                    detectNear.clear();

                    // reconnect log: we are back in the server
                    if (disconnectedAt != 0) {
                        if (logReconnect) {
                            long secs = (System.currentTimeMillis() - disconnectedAt) / 1000;
                            String ip = lastServer != null ? lastServer.address : "-";
                            if (attemptsThisDrop > 0) {
                                logEvent("RECONNECTED after " + secs + "s", " tries=" + attemptsThisDrop + " server=" + ip);
                            } else {
                                logEvent("JOINED after " + secs + "s", " server=" + ip);
                            }
                        }
                        disconnectedAt = 0;
                        attemptsThisDrop = 0;
                    }

                    schedule();
                    nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[WATATAPS] loaded. " + keyName(openKey) + " = menu, "
                                        + keyName(toggleKey) + " = on/off, "
                                        + keyName(freecamKey) + " = freecam"));
                    }
                }));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            state = State.IDLE;
            lastTickAt = 0;
            freecamOn = false;
            savedInput = null;
            fakeCam = null;
            detectNear.clear();
            disconnectedAt = System.currentTimeMillis();
            attemptsThisDrop = 0;
            if (autoReconnect && enabled && lastServer != null) {
                reconnectPending = true;
                reconnectAt = System.currentTimeMillis() + reconnectDelaySec * 1000L;
                if (logReconnect) logEvent("DISCONNECTED", " retry in " + reconnectDelaySec + "s");
            } else if (logReconnect) {
                logEvent("DISCONNECTED", enabled ? " (auto reconnect OFF)" : "");
            }
        });
    }

    static String keyName(KeyBinding kb) {
        return kb.getBoundKeyLocalizedText().getString();
    }

    static void msg(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("[WATATAPS] " + s), true);
    }

    // ---------------- Event log (reconnect + player detector) ----------------
    /** shortLine is shown in the menu, extra is only written to the log file. */
    static synchronized void logEvent(String shortLine, String extra) {
        java.util.Date d = new java.util.Date();
        eventLog.addLast(LOG_CLOCK.format(d) + " " + shortLine);
        while (eventLog.size() > 100) eventLog.removeFirst();
        if (logToFile) {
            try {
                Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("thirdyautosell.log"),
                        "[" + d + "] " + shortLine + extra + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ignored) { }
        }
    }

    /** i = 0 is the newest line. */
    static synchronized String logLine(int i) {
        Object[] a = eventLog.toArray();
        return i < a.length ? (String) a[a.length - 1 - i] : "-";
    }

    static synchronized void clearLog() { eventLog.clear(); }

    // ---------------- Server info ----------------
    /**
     * Called by the mixin every time the server sends a time update (once per 20 server ticks).
     * Only the main thread counts, and the TPS is averaged over the last ~12 packets.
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
    static final ArrayList<Integer> dropIds = new ArrayList<>();

    private static void removeDroppedItems(MinecraftClient mc) {
        if (mc.world == null) return;
        dropIds.clear();
        for (Entity e : mc.world.getEntities()) {
            if (e instanceof ItemEntity) dropIds.add(e.getId());
        }
        for (int i = 0; i < dropIds.size(); i++) {
            mc.world.removeEntity(dropIds.get(i), Entity.RemovalReason.DISCARDED);
        }
    }

    // ---------------- Player detector ----------------
    static boolean isIgnored(String name) {
        for (String s : detectIgnore.split(",")) {
            s = s.trim();
            if (!s.isEmpty() && s.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    static void tickPlayerDetect(MinecraftClient mc) {
        if (!playerDetect || mc.world == null || mc.player == null) {
            if (!detectNear.isEmpty()) detectNear.clear();
            return;
        }
        if (mc.player.age % 10 != 0) return;          // 2x per second is enough
        double maxSq = (double) detectRange * detectRange;
        HashSet<UUID> now = new HashSet<>();

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player || p == fakeCam || p.isRemoved()) continue;
            String name = p.getName().getString();
            if (isIgnored(name)) continue;
            double d2 = mc.player.squaredDistanceTo(p);
            if (d2 > maxSq) continue;

            UUID id = p.getUuid();
            now.add(id);
            if (!detectNear.containsKey(id)) {                 // newly detected
                detectNear.put(id, name);
                int dist = (int) Math.sqrt(d2);
                logEvent("IN " + name + " " + dist + "m",
                        " @ " + (int) p.getX() + " " + (int) p.getY() + " " + (int) p.getZ());
                if (detectChat) {
                    mc.player.sendMessage(Text.literal("[WATATAPS] PLAYER DETECTED: " + name + " (" + dist + "m)")
                            .formatted(Formatting.RED), false);
                }
                if (detectSound) {
                    try {
                        // if this does not compile use: SoundEvents.BLOCK_NOTE_BLOCK_PLING.value()
                        mc.getSoundManager().play(PositionedSoundInstance.master(
                                SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f));
                    } catch (Throwable ignored) { }
                }
            }
        }

        // left the range
        var it = detectNear.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (!now.contains(e.getKey())) {
                if (detectLogLeave) logEvent("OUT " + e.getValue(), "");
                it.remove();
            }
        }
    }

    // ---------------- Money tracking ----------------
    static double parseAmount(String num, String suf) {
        double v = Double.parseDouble(num.replace(",", ""));
        switch (suf.toLowerCase()) {
            case "k" -> v *= 1_000;
            case "m" -> v *= 1_000_000;
            case "b" -> v *= 1_000_000_000;
            case "t" -> v *= 1_000_000_000_000.0;
            default -> { }
        }
        return v;
    }

    /** "Sold for $1,250. New balance: $50,000" -> "Sold for $1,250. New "  (the balance is never counted). */
    static String cutIgnored(String s) {
        String lower = s.toLowerCase();
        int cut = s.length();
        for (String w : moneyIgnore.toLowerCase().split(",")) {
            w = w.trim();
            if (w.isEmpty()) continue;
            int i = lower.indexOf(w);
            if (i >= 0 && i < cut) cut = i;
        }
        return s.substring(0, cut);
    }

    static String seenLine(int i) {
        Object[] a = seenLines.toArray();
        return i < a.length ? (String) a[a.length - 1 - i] : "-";
    }

    static void addSale(double v, String source, long now) {
        totalMoney += v;
        moneyHits++;
        lastSale = v;
        lastMoneyMsg = source;
        lastCountedAt = now;
    }

    static void onServerMessage(String rawIn, boolean overlay) {
        if (!enabled) return;
        String raw0 = rawIn.replaceAll("\u00A7.", "");
        long now = System.currentTimeMillis();

        if (overlay && !countActionBar) return;

        // servers re-send the same chat / action bar line, which counted the same sale 2-3x.
        long window = overlay ? 3000 : 1000;
        if (raw0.equals(lastRaw) && now - lastRawAt < window) { lastRawAt = now; return; }
        lastRaw = raw0;
        lastRawAt = now;

        // while a sell is running, every line is a possible sale message (also remembered for the debug view)
        boolean inWindow = now < sellWindowUntil;
        if (inWindow) {
            seenLines.addLast(raw0);
            while (seenLines.size() > 4) seenLines.removeFirst();
        }

        String raw = cutIgnored(raw0);
        String lower = raw.toLowerCase();
        boolean hasSymbol = MONEY.matcher(raw).find();

        int kwAt = -1;
        for (String k : moneyKeyword.toLowerCase().split(",")) {
            k = k.trim();
            if (k.isEmpty()) continue;
            int i = lower.indexOf(k);
            if (i >= 0 && (kwAt < 0 || i < kwAt)) kwAt = i;
        }

        // no keyword: only accept it when it is inside the sell window AND has a money symbol
        if (kwAt < 0 && !(inWindow && hasSymbol)) {
            if (hasSymbol) lastDollarMsg = raw0;
            return;
        }

        try {
            double v = -1;
            Matcher m = MONEY.matcher(raw);
            boolean found = kwAt >= 0 ? (m.find(kwAt) || m.find(0)) : m.find(0);
            if (found) {
                v = parseAmount(m.group(1), m.group(2));
            } else if (!moneyNeedSymbol && kwAt >= 0) {
                // server without a money symbol: the biggest number in the line is the money
                Matcher n = NUMBER.matcher(raw);
                while (n.find()) {
                    double x = parseAmount(n.group(1), n.group(2));
                    if (x > v) v = x;
                }
            }
            if (v <= 0) {
                if (hasSymbol) lastDollarMsg = raw0;
                return;
            }
            addSale(v, raw0, now);
        } catch (NumberFormatException ignored) { }
    }

    /**
     * Reads the sale total from the sell menu (name + lore of the confirm button and of any slot called
     * "total / sell / confirm / worth ..."). Used as a backup when the server does not print the amount in chat.
     */
    static double readSellMenuAmount(net.minecraft.screen.GenericContainerScreenHandler handler,
                                     int containerSize, int confirmTarget) {
        List<Integer> idxs = new ArrayList<>();
        if (confirmTarget >= 0) idxs.add(confirmTarget);
        String[] hints = {"total", "sell", "confirm", "accept", "worth", "value", "receive", "earn"};
        for (int i = 0; i < containerSize; i++) {
            if (i == confirmTarget) continue;
            var slot = handler.slots.get(i);
            if (!slot.hasStack()) continue;
            String n = slot.getStack().getName().getString().toLowerCase();
            for (String h : hints) {
                if (n.contains(h)) { idxs.add(i); break; }
            }
        }
        for (int i : idxs) {
            ItemStack st = handler.slots.get(i).getStack();
            List<String> lines = new ArrayList<>();
            lines.add(st.getName().getString());
            LoreComponent lore = st.get(DataComponentTypes.LORE);
            if (lore != null) {
                for (Text t : lore.lines()) lines.add(t.getString());
            }
            for (String line : lines) {
                String clean = cutIgnored(line.replaceAll("\u00A7.", ""));
                Matcher m = MONEY.matcher(clean);
                if (m.find()) {
                    try {
                        double v = parseAmount(m.group(1), m.group(2));
                        if (v > 0) { lastGuiMsg = clean.trim(); return v; }
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        return 0;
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
        hudLines = null;
        lastGuiMsg = "-";
        lastSale = 0;
        pendingGuiAmount = 0;
        seenLines.clear();
    }

    // ---------------- Auto reconnect ----------------
    private void handleReconnect(MinecraftClient mc) {
        if (!reconnectPending || !autoReconnect || !enabled || lastServer == null) return;
        if (mc.world != null) return;
        if (mc.currentScreen instanceof ConnectScreen) return;

        // you quit by yourself (title / server list) -> do NOT reconnect
        if (mc.currentScreen instanceof TitleScreen || mc.currentScreen instanceof MultiplayerScreen) {
            reconnectPending = false;
            if (logReconnect) logEvent("RECONNECT CANCELLED", " (you left the server)");
            return;
        }

        long now = System.currentTimeMillis();
        if (now < reconnectAt) return;

        reconnectAt = now + reconnectDelaySec * 1000L;
        reconnectAttempts++;
        attemptsThisDrop++;
        if (logReconnect) logEvent("RECONNECT try #" + attemptsThisDrop, " -> " + lastServer.address);
        try {
            ConnectScreen.connect(new MultiplayerScreen(new TitleScreen()), mc,
                    ServerAddress.parse(lastServer.address), lastServer, false, null);
        } catch (Exception e) {
            e.printStackTrace();
            if (logReconnect) logEvent("RECONNECT ERROR", " " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    // =====================================================================
    //                         MODULE TOGGLES
    // =====================================================================
    static void setBlockEsp(MinecraftClient mc, boolean v) {
        blockEsp = v;
        scanning = false;
        scanCooldown = 0;
        msg(mc, "Block ESP " + (v ? "ON" : "OFF"));
    }

    static void setPlayerEsp(MinecraftClient mc, boolean v) {
        playerEsp = v;
        msg(mc, "Player ESP " + (v ? "ON" : "OFF"));
    }

    static void setNightVision(MinecraftClient mc, boolean v) {
        nightVision = v;
        if (!v) restoreGamma(mc);
        msg(mc, "Night Vision " + (v ? "ON (" + nvPercent + "%)" : "OFF"));
    }

    static void espChanged() {
        espMapDirty = true;
        scanning = false;
        scanCooldown = 0;
        blockHits = List.of();
    }

    static void rebuildEspMap() {
        espBlockMap.clear();
        for (Map.Entry<String, Integer> e : espBlocks.entrySet()) {
            Identifier id = Identifier.tryParse(e.getKey());
            if (id != null && Registries.BLOCK.containsId(id)) {
                espBlockMap.put(Registries.BLOCK.get(id), e.getValue());
            }
        }
        espMapDirty = false;
    }

    static boolean matchesPreset(String preset, String fullId) {
        String p = fullId.startsWith("minecraft:") ? fullId.substring(10) : fullId;
        return switch (preset) {
            case "storage" -> p.equals("chest") || p.equals("trapped_chest") || p.equals("ender_chest")
                    || p.equals("barrel") || p.equals("hopper") || p.equals("dispenser") || p.equals("dropper")
                    || p.endsWith("shulker_box") || p.equals("furnace") || p.equals("blast_furnace")
                    || p.equals("smoker");
            case "ores" -> p.endsWith("_ore") || p.equals("ancient_debris");
            case "spawners" -> p.equals("spawner") || p.equals("trial_spawner") || p.equals("vault");
            default -> false;
        };
    }

    static int presetColor(String preset) {
        return switch (preset) {
            case "storage" -> 0xFFFFAA00;
            case "ores" -> 0xFF55FFFF;
            case "spawners" -> 0xFFFF5555;
            default -> 0xFFFFFFFF;
        };
    }

    static void applyPreset(String preset) {
        for (Block b : Registries.BLOCK) {
            String id = Registries.BLOCK.getId(b).toString();
            if (matchesPreset(preset, id)) espBlocks.put(id, presetColor(preset));
        }
        espChanged();
    }

    // ---------------- Night vision (brightness 1% - 1000%) ----------------
    /** 100% = the vanilla "Bright" maximum. Above that we write the option value directly. */
    static void setGamma(MinecraftClient mc, double v) {
        try {
            if (gammaField == null) {
                String n = FabricLoader.getInstance().getMappingResolver().mapFieldName(
                        "named", "net.minecraft.client.option.SimpleOption", "value", "Ljava/lang/Object;");
                gammaField = SimpleOption.class.getDeclaredField(n);
                gammaField.setAccessible(true);
            }
            gammaField.set(mc.options.getGamma(), v);
        } catch (Throwable t) {
            // fallback: vanilla clamps the value to 100%
            mc.options.getGamma().setValue(Math.min(1.0, v));
        }
    }

    static void restoreGamma(MinecraftClient mc) {
        if (nvApplied && mc != null && mc.options != null) {
            setGamma(mc, origGamma);
        }
        nvApplied = false;
    }

    static void tickNightVision(MinecraftClient mc) {
        if (mc.options == null) return;
        if (nightVision) {
            if (!nvApplied) {
                origGamma = Math.min(1.0, mc.options.getGamma().getValue());
                nvApplied = true;
            }
            double target = nvPercent / 100.0;
            double cur = mc.options.getGamma().getValue();
            if (Math.abs(cur - target) > 1e-6) setGamma(mc, target);
        } else if (nvApplied) {
            restoreGamma(mc);
        }
    }

    // ---------------- Anti AFK ----------------
    static long afkInterval() {
        return (long) (afkIntervalSec * 1000L * (0.8 + RNG.nextDouble() * 0.4));
    }

    static void tickAntiAfk(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        if (afkJumpRelease != 0 && now >= afkJumpRelease) {
            mc.options.jumpKey.setPressed(false);
            afkJumpRelease = 0;
        }
        if (!antiAfk || mc.player == null) { afkNext = 0; return; }
        if (afkNext == 0) { afkNext = now + afkInterval(); return; }
        if (now < afkNext) return;
        afkNext = now + afkInterval();
        if (mc.currentScreen != null) return;

        if (afkLook && !freecamOn) {
            float d = (8 + RNG.nextInt(20)) * (RNG.nextBoolean() ? 1 : -1);
            mc.player.setYaw(mc.player.getYaw() + d);
            mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + (RNG.nextFloat() - 0.5f) * 6f, -60f, 60f));
        }
        if (afkSwing) mc.player.swingHand(Hand.MAIN_HAND);
        if (afkJump && !freecamOn) {
            mc.options.jumpKey.setPressed(true);
            afkJumpRelease = now + 150;
        }
    }

    // ---------------- Freecam ----------------
    static void setFreecam(MinecraftClient mc, boolean on) {
        if (on == freecamOn) return;
        if (on) {
            if (mc.player == null) return;
            Vec3d lp = mc.player.getLerpedPos(1f);
            fcX = lp.x;
            fcY = lp.y + mc.player.getEyeHeight(mc.player.getPose());
            fcZ = lp.z;
            fcYaw = mc.player.getYaw();
            fcPitch = mc.player.getPitch();
            frozenYaw = fcYaw;
            frozenPitch = fcPitch;
            savedInput = mc.player.input;
            mc.player.input = new Input();          // the real player stands still while you fly around
            fcLastNs = System.nanoTime();
            fakeCam = new OtherClientPlayerEntity(mc.world, mc.player.getGameProfile());
            freecamOn = true;
            applyFreecamCamera(mc);
            mc.setCameraEntity(fakeCam);
        } else {
            freecamOn = false;
            if (mc.player != null) {
                if (savedInput != null) mc.player.input = savedInput;
                mc.setCameraEntity(mc.player);
            }
            savedInput = null;
            fakeCam = null;
        }
        msg(mc, "Freecam " + (freecamOn ? "ON" : "OFF"));
    }

    /** Moves the fake camera entity to the freecam position (called every frame from the HUD callback). */
    static void applyFreecamCamera(MinecraftClient mc) {
        if (fakeCam == null) return;
        // camera sits ~1.62 above the entity, so lower the entity by that much
        fakeCam.refreshPositionAndAngles(fcX, fcY - 1.62, fcZ, fcYaw, fcPitch);
    }

    /** Moves the freecam (WASD + mouse). Called every frame and every tick. */
    static void freecamFrame() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - fcLastNs) / 1e9);
        fcLastNs = now;

        // mouse movement turned the real player -> move that rotation over to the freecam
        float dyaw = mc.player.getYaw() - frozenYaw;
        float dpitch = mc.player.getPitch() - frozenPitch;
        if (dyaw != 0f || dpitch != 0f) {
            fcYaw += dyaw;
            fcPitch = MathHelper.clamp(fcPitch + dpitch, -90f, 90f);
            mc.player.setYaw(frozenYaw);
            mc.player.setPitch(frozenPitch);
        }

        if (mc.currentScreen != null) return;
        double yr = Math.toRadians(fcYaw), pr = Math.toRadians(fcPitch);
        double sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
        double mx = 0, my = 0, mz = 0;
        if (mc.options.forwardKey.isPressed()) { mx += -sy * cp; my += -sp; mz += cy * cp; }
        if (mc.options.backKey.isPressed())    { mx -= -sy * cp; my -= -sp; mz -= cy * cp; }
        if (mc.options.rightKey.isPressed())   { mx += -cy; mz += -sy; }
        if (mc.options.leftKey.isPressed())    { mx -= -cy; mz -= -sy; }
        if (mc.options.jumpKey.isPressed())    my += 1;
        if (mc.options.sneakKey.isPressed())   my -= 1;
        double len = Math.sqrt(mx * mx + my * my + mz * mz);
        if (len > 0) {
            double speed = freecamSpeed * (mc.options.sprintKey.isPressed() ? 3.0 : 1.0);
            fcX += mx / len * speed * dt;
            fcY += my / len * speed * dt;
            fcZ += mz / len * speed * dt;
        }
    }

    // ---------------- Block ESP scan (time sliced) ----------------
    private static void tickBlockEsp(MinecraftClient mc) {
        if (!blockEsp || mc.world == null || mc.player == null || espBlockMap.isEmpty()) {
            if (!blockHits.isEmpty()) blockHits = List.of();
            scanning = false;
            return;
        }
        if (!scanning) {
            if (scanCooldown > 0) { scanCooldown--; return; }
            scanChunks.clear();
            final int pcx = MathHelper.floor(mc.player.getX()) >> 4;
            final int pcz = MathHelper.floor(mc.player.getZ()) >> 4;
            int cr = (blockEspRange >> 4) + 1;
            for (int dx = -cr; dx <= cr; dx++) {
                for (int dz = -cr; dz <= cr; dz++) scanChunks.add(new int[]{pcx + dx, pcz + dz});
            }
            scanChunks.sort(Comparator.comparingInt(a -> (a[0] - pcx) * (a[0] - pcx) + (a[1] - pcz) * (a[1] - pcz)));
            scanBuf = new ArrayList<>();
            scanIdx = 0;
            scanning = true;
        }
        // Small time budget per tick keeps scanning from causing noticeable client-side stutter.
        long t0 = System.nanoTime();
        while (scanIdx < scanChunks.size() && System.nanoTime() - t0 < 1_000_000L) {
            int[] c = scanChunks.get(scanIdx++);
            scanChunk(mc, c[0], c[1]);
        }
        if (scanIdx >= scanChunks.size()) {
            blockHits = scanBuf;
            scanning = false;
            scanCooldown = 40;      // rescan about every 2 seconds to reduce repeated chunk work
        }
    }

    private static void scanChunk(MinecraftClient mc, int cx, int cz) {
        WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(cx, cz);
        if (chunk == null) return;
        ChunkSection[] secs = chunk.getSectionArray();
        int bottom = chunk.getBottomSectionCoord();
        int px = MathHelper.floor(mc.player.getX());
        int py = MathHelper.floor(mc.player.getY());
        int pz = MathHelper.floor(mc.player.getZ());
        int r = blockEspRange;
        for (int i = 0; i < secs.length; i++) {
            ChunkSection sec = secs[i];
            if (sec == null || sec.isEmpty()) continue;
            int baseY = (bottom + i) << 4;
            if (baseY > py + r || baseY + 15 < py - r) continue;
            if (!sec.hasAny(st -> espBlockMap.containsKey(st.getBlock()))) continue;
            // only walk the part of the section that is inside the range box
            int yLo = Math.max(0, py - r - baseY), yHi = Math.min(15, py + r - baseY);
            int xLo = Math.max(0, px - r - (cx << 4)), xHi = Math.min(15, px + r - (cx << 4));
            int zLo = Math.max(0, pz - r - (cz << 4)), zHi = Math.min(15, pz + r - (cz << 4));
            if (yLo > yHi || xLo > xHi || zLo > zHi) continue;
            for (int ly = yLo; ly <= yHi; ly++) {
                for (int lz = zLo; lz <= zHi; lz++) {
                    for (int lx = xLo; lx <= xHi; lx++) {
                        BlockState st = sec.getBlockState(lx, ly, lz);
                        Integer col = espBlockMap.get(st.getBlock());
                        if (col == null) continue;
                        int wx = (cx << 4) + lx, wy = baseY + ly, wz = (cz << 4) + lz;
                        if (Math.abs(wx - px) > r || Math.abs(wy - py) > r || Math.abs(wz - pz) > r) continue;
                        if (scanBuf.size() >= 1200) return;
                        scanBuf.add(new BlockHit(wx, wy, wz, col));
                    }
                }
            }
        }
    }

    static void tickFov(MinecraftClient mc) {
        float target = 1f;
        if (mc.player != null) {
            target = mc.player.getFovMultiplier(mc.options.getPerspective().isFirstPerson(),
                    mc.options.getFovEffectScale().getValue().floatValue());
        }
        lastFovMul = fovMul;
        fovMul += (target - fovMul) * 0.5f;
        fovMul = MathHelper.clamp(fovMul, 0.1f, 1.5f);
    }

    // ---------------- Main loop ----------------
    private void tick(MinecraftClient mc) {
        while (openKey.wasPressed()) {
            if (mc.currentScreen == null && mc.player != null) mc.setScreen(new ClickGui());
        }
        while (toggleKey.wasPressed()) setEnabled(mc, !enabled);
        while (freecamKey.wasPressed()) setFreecam(mc, !freecamOn);
        while (blockEspKey.wasPressed()) setBlockEsp(mc, !blockEsp);
        while (playerEspKey.wasPressed()) setPlayerEsp(mc, !playerEsp);
        while (nightKey.wasPressed()) setNightVision(mc, !nightVision);

        if (mc.player == null || mc.getNetworkHandler() == null || mc.interactionManager == null) {
            state = State.IDLE;
            lastTickAt = 0;
            if (mc.player == null) { freecamOn = false; savedInput = null; fakeCam = null; }
            handleReconnect(mc);
            return;
        }

        // ---- visual modules (work even when the sell macro is OFF) ----
        if (mc.world != null) {
            if (espDefaultsPending) { espDefaultsPending = false; applyPreset("storage"); }
            if (espMapDirty) rebuildEspMap();
        }
        // every module runs on its own: if one breaks it is switched off and the sell macro keeps running
        try { tickFov(mc); } catch (Throwable ex) { fovMul = 1f; lastFovMul = 1f; }
        try {
            if (freecamOn) { freecamFrame(); applyFreecamCamera(mc); }
        } catch (Throwable ex) {
            moduleFailed(mc, "Freecam", ex);
            try { setFreecam(mc, false); } catch (Throwable ignored) { freecamOn = false; }
        }
        try { tickNightVision(mc); } catch (Throwable ex) { nightVision = false; moduleFailed(mc, "Night Vision", ex); }
        try { tickAntiAfk(mc); } catch (Throwable ex) { antiAfk = false; moduleFailed(mc, "Anti AFK", ex); }
        try { tickPlayerDetect(mc); } catch (Throwable ex) { playerDetect = false; moduleFailed(mc, "Player Detector", ex); }
        try {
            tickBlockEsp(mc);
        } catch (Throwable ex) {
            blockEsp = false; scanning = false; blockHits = List.of();
            moduleFailed(mc, "Block ESP", ex);
        }

        // no-lag: drop the item entities on the client (works even when the macro is OFF)
        if (hideDrops && mc.world != null && mc.player.age % 5 == 0) {
            try { removeDroppedItems(mc); } catch (Throwable ex) { hideDrops = false; moduleFailed(mc, "Hide Drops", ex); }
        }

        // money from the sell menu: if chat did not report this sale within 3s, count the menu amount
        if (pendingGuiAmount > 0) {
            long ns = System.currentTimeMillis();
            if (ns - guiAmountAt >= 3000) {
                if (lastCountedAt < guiAmountAt) addSale(pendingGuiAmount, "menu: " + lastGuiMsg, ns);
                pendingGuiAmount = 0;
            }
        }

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
                sellWindowUntil = now + 12_000;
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
                    if (readSellMenu) {
                        double amt = readSellMenuAmount(handler, containerSize, target);
                        if (amt > 0) { pendingGuiAmount = amt; guiAmountAt = now; }
                    }
                    mc.interactionManager.clickSlot(handler.syncId, target, 0, SlotActionType.PICKUP, mc.player);
                }
                sellWindowUntil = now + 8_000;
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

    // =====================================================================
    //                        2D PROJECTION + ESP
    // =====================================================================
    // All ESP is drawn in screen space on the HUD layer. That makes it see through walls and keeps it
    // independent of Minecraft's world render pipeline (which changes almost every version).
    static final class View {
        double cx, cy, cz, fx, fy, fz, rx, rz, ux, uy, uz, tan, aspect;
        float yaw, pitch;
        int w, h;
    }

    static final View V = new View();
    static final double[] PO = new double[3];
    static int bx1, by1, bx2, by2;

    static boolean updateView(MinecraftClient mc, float tp) {
        if (mc.player == null || mc.world == null) return false;
        if (!freecamOn && !mc.options.getPerspective().isFirstPerson()) return false;
        if (freecamOn) {
            V.cx = fcX; V.cy = fcY; V.cz = fcZ;
            V.yaw = fcYaw; V.pitch = fcPitch;
        } else {
            Vec3d lp = mc.player.getLerpedPos(tp);
            V.cx = lp.x;
            V.cy = lp.y + mc.player.getEyeHeight(mc.player.getPose());
            V.cz = lp.z;
            V.yaw = mc.player.getYaw(tp);
            V.pitch = mc.player.getPitch(tp);
        }
        double yr = Math.toRadians(V.yaw), pr = Math.toRadians(V.pitch);
        double sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
        V.fx = -sy * cp; V.fy = -sp; V.fz = cy * cp;
        V.rx = -cy; V.rz = -sy;
        V.ux = -sy * sp; V.uy = cp; V.uz = cy * sp;
        double fov = mc.options.getFov().getValue() * (double) MathHelper.lerp(tp, lastFovMul, fovMul);
        V.tan = Math.tan(Math.toRadians(fov) / 2.0);
        V.w = mc.getWindow().getScaledWidth();
        V.h = mc.getWindow().getScaledHeight();
        V.aspect = (double) V.w / (double) V.h;
        return true;
    }

    /** World point -> GUI-scaled screen point. Returns false when the point is behind the camera. */
    static boolean project(double x, double y, double z) {
        double dx = x - V.cx, dy = y - V.cy, dz = z - V.cz;
        double zc = dx * V.fx + dy * V.fy + dz * V.fz;
        if (zc < 0.05) return false;
        double xc = dx * V.rx + dz * V.rz;
        double yc = dx * V.ux + dy * V.uy + dz * V.uz;
        PO[0] = (xc / (zc * V.tan * V.aspect) * 0.5 + 0.5) * V.w;
        PO[1] = (0.5 - yc / (zc * V.tan) * 0.5) * V.h;
        PO[2] = zc;
        return true;
    }

    /** Projects the 8 corners of a box and stores the 2D bounding rectangle in bx1..by2. */
    static boolean projectBox(double x1, double y1, double z1, double x2, double y2, double z2) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            double x = (i & 1) == 0 ? x1 : x2;
            double y = (i & 2) == 0 ? y1 : y2;
            double z = (i & 4) == 0 ? z1 : z2;
            if (!project(x, y, z)) return false;
            if (PO[0] < minX) minX = PO[0];
            if (PO[0] > maxX) maxX = PO[0];
            if (PO[1] < minY) minY = PO[1];
            if (PO[1] > maxY) maxY = PO[1];
        }
        bx1 = (int) Math.floor(minX);
        by1 = (int) Math.floor(minY);
        bx2 = (int) Math.ceil(maxX);
        by2 = (int) Math.ceil(maxY);
        return true;
    }

    static void drawBox2D(DrawContext c, int x1, int y1, int x2, int y2, int color, boolean fill, int th) {
        if (x2 < 0 || y2 < 0 || x1 > V.w || y1 > V.h) return;
        if (x2 - x1 > 4000 || y2 - y1 > 4000) return;
        if (x2 - x1 < 2) x2 = x1 + 2;
        if (y2 - y1 < 2) y2 = y1 + 2;
        if (fill) c.fill(x1, y1, x2, y2, (color & 0x00FFFFFF) | 0x2A000000);
        c.fill(x1, y1, x2, y1 + th, color);
        c.fill(x1, y2 - th, x2, y2, color);
        c.fill(x1, y1, x1 + th, y2, color);
        c.fill(x2 - th, y1, x2, y2, color);
    }

    private void drawBlocks(DrawContext ctx) {
        double maxSq = (double) blockEspRange * blockEspRange * 1.3;
        int drawn = 0;
        for (BlockHit h : blockHits) {
            if (drawn >= 500) break;                          // hard cap per frame to protect FPS
            double dx = h.x() + 0.5 - V.cx, dy = h.y() + 0.5 - V.cy, dz = h.z() + 0.5 - V.cz;
            if (dx * dx + dy * dy + dz * dz > maxSq) continue;
            // cheap test first: project only the centre and skip anything that is off screen
            if (!project(h.x() + 0.5, h.y() + 0.5, h.z() + 0.5)) continue;
            int margin = Math.max(60, (int) (V.h / (PO[2] * V.tan) * 0.9));
            if (PO[0] < -margin || PO[0] > V.w + margin || PO[1] < -margin || PO[1] > V.h + margin) continue;
            if (!projectBox(h.x(), h.y(), h.z(), h.x() + 1, h.y() + 1, h.z() + 1)) continue;
            drawBox2D(ctx, bx1, by1, bx2, by2, h.color() | 0xFF000000, blockEspFill, 1);
            drawn++;
        }
    }

    private void drawPlayers(DrawContext ctx, MinecraftClient mc, float tp) {
        var tr = mc.textRenderer;
        for (var p : mc.world.getPlayers()) {
            boolean self = p == mc.player;
            if (self && !freecamOn) continue;
            if (p.isRemoved()) continue;
            Vec3d lp = p.getLerpedPos(tp);
            double w = p.getWidth() / 2.0, h = p.getHeight();
            double dx = lp.x - V.cx, dy = lp.y + h / 2.0 - V.cy, dz = lp.z - V.cz;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (playerEsp && projectBox(lp.x - w, lp.y, lp.z - w, lp.x + w, lp.y + h, lp.z + w)) {
                drawBox2D(ctx, bx1, by1, bx2, by2, playerEspColor | 0xFF000000, playerEspFill, 2);
            }
            if (nameTags && !self && dist <= tagMaxDist) drawTag(ctx, tr, p, lp, h, dist);
        }
    }

    /** Big, solid name tag: always the same size on screen, dark background, coloured border, health bar. */
    private void drawTag(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, PlayerEntity p,
                         Vec3d lp, double h, double dist) {
        if (!project(lp.x, lp.y + h + 0.25, lp.z)) return;
        float sx = (float) PO[0], sy = (float) PO[1];
        if (sx < -200 || sx > V.w + 200 || sy < -50 || sy > V.h + 50) return;

        float hp = p.getHealth() + p.getAbsorptionAmount();
        float max = Math.max(1f, p.getMaxHealth());
        float frac = MathHelper.clamp(hp / max, 0f, 1f);
        final int hcol = frac > 0.6f ? 0x55FF55 : frac > 0.3f ? 0xFFFF55 : 0xFF5555;

        MutableText t = Text.literal(p.getName().getString()).formatted(Formatting.BOLD);
        if (tagHealth) {
            t.append(Text.literal("  " + (Math.round(hp * 10f) / 10f) + " HP")
                    .styled(s -> s.withColor(hcol)));
        }
        if (tagDist) {
            t.append(Text.literal("  " + (int) dist + "m").styled(s -> s.withColor(0x7FD6FF)));
        }

        float scale = tagScale / 100f;
        int tw = tr.getWidth(t);
        int padX = 4, padY = 3;
        int boxW = tw + padX * 2, boxH = 9 + padY * 2 + 3;
        int x1 = -boxW / 2, y1 = -boxH - 3;

        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(sx, sy);
        ctx.getMatrices().scale(scale, scale);
        ctx.fill(x1 - 1, y1 - 1, x1 + boxW + 1, y1 + boxH + 1, tagColor | 0xFF000000);   // border
        ctx.fill(x1, y1, x1 + boxW, y1 + boxH, 0xF0000000);                              // solid background
        ctx.drawTextWithShadow(tr, t, x1 + padX, y1 + padY, 0xFFFFFFFF);
        ctx.fill(x1, y1 + boxH - 3, x1 + boxW, y1 + boxH, 0xFF2A2A2A);                   // health bar track
        ctx.fill(x1, y1 + boxH - 3, x1 + (int) (boxW * frac), y1 + boxH, 0xFF000000 | hcol);
        ctx.getMatrices().popMatrix();
    }

    private void renderEsp(DrawContext ctx, MinecraftClient mc, float tp) {
        if (!blockEsp && !playerEsp && !nameTags) return;
        if (!updateView(mc, tp)) return;
        if (blockEsp) drawBlocks(ctx);
        if (playerEsp || nameTags) drawPlayers(ctx, mc, tp);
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
        try {
            if (freecamOn && mc.player != null) { freecamFrame(); applyFreecamCamera(mc); }   // smooth per-frame update
        } catch (Throwable ex) {
            moduleFailed(mc, "Freecam", ex);
            try { setFreecam(mc, false); } catch (Throwable ignored) { freecamOn = false; }
        }
        if (mc.options.hudHidden || mc.player == null) return;

        // ESP / name tags (independent of the sell macro)
        try {
            renderEsp(ctx, mc, tc.getTickProgress(false));
        } catch (Throwable ex) {
            blockEsp = false; playerEsp = false; nameTags = false;
            moduleFailed(mc, "ESP", ex);
        }

        // player detector alert (top center, also works when the sell macro is OFF)
        if (playerDetect && !detectNear.isEmpty()) {
            var dtr = mc.textRenderer;
            String alert = "! PLAYER NEARBY: " + String.join(", ", detectNear.values());
            ctx.drawTextWithShadow(dtr, alert, (mc.getWindow().getScaledWidth() - dtr.getWidth(alert)) / 2, 6, RED);
        }

        if (!showHud || !enabled) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        if (hudLines == null || now - hudBuiltAt >= 200) {
            String since = startClock == 0 ? "--" : startText();
            double t = currentTps();
            int ping = getPing(mc);
            hudIp = "IP: " + serverIp(mc);

            List<HudLine> built = new ArrayList<>();
            built.add(new HudLine(statusText(mc), WHITE));
            built.add(new HudLine("Profile: " + PROFILE_NAMES[activeProfile], AQUA));
            built.add(new HudLine("Cycles: " + sellCount, GRAY));
            built.add(new HudLine("Started: " + since, GRAY));
            built.add(new HudLine("Runtime: " + fmtTime(currentRunMs()), GRAY));
            built.add(new HudLine("Sold: " + fmtMoney(totalMoney), GOLD));
            built.add(new HudLine("Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--"), GOLD));
            built.add(new HudLine("Avg: " + avgPerHour(), GOLD));
            built.add(new HudLine("Ping: " + (ping < 0 ? "--" : ping + "ms"), pingColor(ping)));
            built.add(new HudLine("TPS: " + (t < 0 ? "--" : String.format("%.1f", t)), tpsColor(t)));
            built.add(new HudLine(autoHome ? "Home in: " + fmtTime(nextHome - now) : "Home: OFF", GRAY));
            built.add(new HudLine(autoPay ? "Pay in: " + fmtTime(nextPay - now) : "Pay: OFF", GRAY));
            built.add(new HudLine("Reconnects: " + reconnectAttempts, GRAY));

            hudLines = built;
            hudBuiltAt = now;
        }
        List<HudLine> lines = hudLines;

        // no background box and no side bar - text only
        ctx.drawTextWithShadow(tr, "WATATAPS", 6, 6, GREEN);
        ctx.drawTextWithShadow(tr, hudIp, 6, 18, AQUA);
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
            if (reconnectPending && logReconnect) logEvent("RECONNECT CANCELLED", " (auto-sell turned off)");
            reconnectPending = false;
            lastTickAt = 0;
        }
        enabled = value;
        state = State.IDLE;
        draining = false;
        pendingCheck = false;
        schedule();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal("[WATATAPS] " + (enabled ? "ON" : "OFF")), true);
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
    //                      CLICK GUI  (panel style)
    // =====================================================================
    // Left click  = toggle a module
    // Right click = open / close its settings
    // Mouse wheel = scroll a panel
    public static class ClickGui extends Screen {
        static final int ACCENT = 0xFF58C4FF, ACCENT_DIM = 0xFF245A78, BORDER = 0xFF23272F,
                PANEL_BG = 0xEE0B0D11, HEADER_BG = 0xF010141A, ROW_HOVER = 0x28FFFFFF, SET_BG = 0x66000000,
                TXT = 0xFFE8EAED, TXT_DIM = 0xFF8B919B, OFF_BG = 0xFF30343C;
        static final int ROW_H = 14, HDR_H = 18;

        // ---------- model ----------
        static abstract class Setting {
            final String name;
            Setting(String n) { name = n; }
        }

        static final class BoolS extends Setting {
            final BooleanSupplier get;
            final Consumer<Boolean> set;
            BoolS(String n, BooleanSupplier g, Consumer<Boolean> s) { super(n); get = g; set = s; }
        }

        static final class IntS extends Setting {
            final int min, max;
            final boolean log;
            final IntSupplier get;
            final IntConsumer set;
            final IntFunction<String> fmt;
            IntS(String n, int min, int max, boolean log, IntSupplier g, IntConsumer s, IntFunction<String> f) {
                super(n);
                this.min = min; this.max = max; this.log = log; get = g; set = s; fmt = f;
            }
        }

        static final class TextS extends Setting {
            final Supplier<String> get;
            final Consumer<String> set;
            final int max;
            TextS(String n, Supplier<String> g, Consumer<String> s, int max) { super(n); get = g; set = s; this.max = max; }
        }

        static final class BtnS extends Setting {
            final Supplier<String> label;
            final Runnable run;
            BtnS(String n, Supplier<String> l, Runnable r) { super(n); label = l; run = r; }
        }

        static final class LabelS extends Setting {
            final Supplier<String> text;
            final IntSupplier color;     // optional swatch
            LabelS(Supplier<String> t, IntSupplier c) { super(""); text = t; color = c; }
        }

        /** Small section title inside a module's settings (only for organising the menu). */
        static final class HeaderS extends Setting {
            HeaderS(String n) { super(n); }
        }

        static final class Mod {
            final String name;
            final BooleanSupplier on;
            final Consumer<Boolean> toggle;
            final Runnable action;
            final List<Setting> settings = new ArrayList<>();
            boolean open = false;
            Mod(String n, BooleanSupplier on, Consumer<Boolean> toggle, Runnable action) {
                name = n; this.on = on; this.toggle = toggle; this.action = action;
            }
        }

        static final class Panel {
            final String title;
            final List<Mod> mods = new ArrayList<>();
            int scroll = 0, x, w, y1, y2;
            Panel(String t) { title = t; }
        }

        record Hit(int x1, int y1, int x2, int y2, IntConsumer click, IntS slider) {}
        record BlockInfo(String id, String name, String lower) {}

        // ---------- builders ----------
        static void addItems(Mod m, Object[] items) {
            for (Object o : items) {
                if (o instanceof Setting s) m.settings.add(s);
                else if (o instanceof List<?> l) { for (Object e : l) m.settings.add((Setting) e); }
            }
        }

        static Mod mod(String name, BooleanSupplier on, Consumer<Boolean> toggle, Object... items) {
            Mod m = new Mod(name, on, toggle, null);
            addItems(m, items);
            return m;
        }

        static Mod actionMod(String name, Runnable action, Object... items) {
            Mod m = new Mod(name, null, null, action);
            addItems(m, items);
            return m;
        }

        static Mod settingsMod(String name, Object... items) {
            Mod m = new Mod(name, null, null, null);
            addItems(m, items);
            return m;
        }

        static IntS num(String name, int min, int max, boolean log, IntSupplier g, IntConsumer s, IntFunction<String> f) {
            return new IntS(name, min, max, log, g, s, f);
        }

        static BoolS bool(String name, BooleanSupplier g, Consumer<Boolean> s) { return new BoolS(name, g, s); }

        static TextS text(String name, Supplier<String> g, Consumer<String> s, int max) { return new TextS(name, g, s, max); }

        static LabelS label(Supplier<String> t) { return new LabelS(t, null); }

        static HeaderS header(String name) { return new HeaderS(name); }

        static List<Setting> color(String name, IntSupplier g, IntConsumer s) {
            List<Setting> l = new ArrayList<>();
            l.add(new LabelS(() -> name + ": " + String.format("#%06X", g.getAsInt() & 0xFFFFFF), g));
            l.add(num("R", 0, 255, false, () -> (g.getAsInt() >> 16) & 255,
                    v -> s.accept(0xFF000000 | (v << 16) | (g.getAsInt() & 0xFFFF)), v -> "" + v));
            l.add(num("G", 0, 255, false, () -> (g.getAsInt() >> 8) & 255,
                    v -> s.accept(0xFF000000 | (g.getAsInt() & 0xFF0000) | (v << 8) | (g.getAsInt() & 0xFF)), v -> "" + v));
            l.add(num("B", 0, 255, false, () -> g.getAsInt() & 255,
                    v -> s.accept(0xFF000000 | (g.getAsInt() & 0xFFFF00) | v), v -> "" + v));
            return l;
        }

        static BtnS keyBtn(String name, Supplier<KeyBinding> kb) {
            return new BtnS(name,
                    () -> listeningKey == kb.get() ? "> press a key <" : name + ": " + keyName(kb.get()),
                    () -> listeningKey = kb.get());
        }

        // ---------- shared state ----------
        static List<Panel> panels = null;
        static KeyBinding listeningKey = null;
        static boolean pendingOpenPicker = false;

        static List<BlockInfo> ALL_BLOCKS = null;
        static boolean selOnly = false;

        static final IntS PICK_R = new IntS("R", 0, 255, false, () -> (pickerColor >> 16) & 255,
                v -> pickerColor = 0xFF000000 | (v << 16) | (pickerColor & 0xFFFF), v -> "" + v);
        static final IntS PICK_G = new IntS("G", 0, 255, false, () -> (pickerColor >> 8) & 255,
                v -> pickerColor = 0xFF000000 | (pickerColor & 0xFF0000) | (v << 8) | (pickerColor & 0xFF), v -> "" + v);
        static final IntS PICK_B = new IntS("B", 0, 255, false, () -> pickerColor & 255,
                v -> pickerColor = 0xFF000000 | (pickerColor & 0xFFFF00) | v, v -> "" + v);

        static List<Panel> build() {
            List<Panel> ps = new ArrayList<>();

            // ===== AUTO SELL =====
            // 1) Auto Sell (on/off + the 4 main controls)  2) Sell Options  3) Timing  4) Presets
            Panel sell = new Panel("AUTO SELL");
            Mod autoSell = mod("Auto Sell", () -> enabled, v -> setEnabled(mc(), v),
                    header("Basics"),
                    label(() -> statusText(mc())),
                    text("Sell command", () -> command, s -> command = s.replaceFirst("^/", "").trim(), 64),
                    num("Sell at slots", 1, 36, false, () -> requiredSlots, v -> requiredSlots = v, v -> v + "/36"),
                    num("Items per batch", 1, 10, false, () -> itemsPerBatch,
                            v -> { itemsPerBatch = v; profBatch[activeProfile] = v; }, v -> "" + v),
                    num("Place delay", 1, 10_000, true, () -> placeDelayMs,
                            v -> { placeDelayMs = v; profDelay[activeProfile] = v; }, v -> fmtPause(v)));
            autoSell.open = true;
            sell.mods.add(autoSell);

            sell.mods.add(settingsMod("Sell Options",
                    header("Inventory"),
                    bool("Wait for full inv", () -> requireFullInv, v -> requireFullInv = v),
                    bool("Sell until empty", () -> sellUntilEmpty, v -> sellUntilEmpty = v),
                    bool("Only if has items", () -> onlyWhenInvHasItems, v -> onlyWhenInvHasItems = v),
                    bool("Include hotbar", () -> includeHotbar, v -> includeHotbar = v),
                    header("Picking"),
                    bool("Random pick", () -> randomPick, v -> randomPick = v),
                    header("Safety"),
                    bool("Pause if screen open", () -> pauseWhenScreenOpen, v -> pauseWhenScreenOpen = v),
                    num("Stuck limit", 1, 20, false, () -> stuckLimit, v -> stuckLimit = v, v -> v + " batches"),
                    header("Confirm button"),
                    text("Confirm names", () -> confirmKeyword, s -> confirmKeyword = s, 128)));

            sell.mods.add(settingsMod("Timing",
                    header("Between sells"),
                    num("Min pause", 1, 1_000_000, true, () -> minPauseMs, v -> minPauseMs = v, v -> fmtPause(v)),
                    num("Max pause", 1, 1_000_000, true, () -> maxPauseMs, v -> maxPauseMs = v, v -> fmtPause(v)),
                    header("Inside sell menu"),
                    num("Confirm delay", 1, 5_000, true, () -> confirmDelayMs, v -> confirmDelayMs = v, v -> fmtPause(v)),
                    num("Close delay", 1, 5_000, true, () -> closeDelayMs, v -> closeDelayMs = v, v -> fmtPause(v))));

            List<Setting> presetItems = new ArrayList<>();
            presetItems.add(header("Active preset"));
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                presetItems.add(bool(PROFILE_NAMES[i], () -> activeProfile == idx, v -> { if (v) applyProfile(idx); }));
            }
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                presetItems.add(header(PROFILE_NAMES[i] + " speed"));
                presetItems.add(num("Items per batch", 1, 10, false, () -> profBatch[idx],
                        v -> { profBatch[idx] = v; if (activeProfile == idx) itemsPerBatch = v; }, v -> "" + v));
                presetItems.add(num("Place delay", 1, 10_000, true, () -> profDelay[idx],
                        v -> { profDelay[idx] = v; if (activeProfile == idx) placeDelayMs = v; }, v -> fmtPause(v)));
            }
            sell.mods.add(settingsMod("Presets", presetItems));
            ps.add(sell);

            // ===== AUTOMATION =====
            Panel auto = new Panel("AUTOMATION");
            auto.mods.add(mod("Auto Reconnect", () -> autoReconnect, v -> autoReconnect = v,
                    num("Retry every", 1, 120, false, () -> reconnectDelaySec, v -> reconnectDelaySec = v, v -> v + "s"),
                    bool("Log reconnects", () -> logReconnect, v -> logReconnect = v)));
            auto.mods.add(mod("Auto Home", () -> autoHome, v -> {
                        autoHome = v;
                        nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    },
                    num("Every", 1, 120, false, () -> homeIntervalMin, v -> homeIntervalMin = v, v -> v + " min"),
                    text("Home command", () -> homeCommand, s -> homeCommand = s.replaceFirst("^/", "").trim(), 64),
                    num("Pause after", 0, 30, false, () -> homeWaitSec, v -> homeWaitSec = v, v -> v + "s")));
            auto.mods.add(mod("Auto Pay", () -> autoPay, v -> {
                        autoPay = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    },
                    num("Pay every", 1, 1000, true, () -> payIntervalMin, v -> {
                        payIntervalMin = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    }, v -> v >= 60 ? (v / 60) + "h " + (v % 60) + "m" : v + " min"),
                    text("Pay command", () -> payCommand, s -> payCommand = s.replaceFirst("^/", "").trim(), 100)));
            auto.mods.add(mod("Anti AFK", () -> antiAfk, v -> { antiAfk = v; afkNext = 0; },
                    num("Interval", 5, 300, false, () -> afkIntervalSec, v -> afkIntervalSec = v, v -> v + "s"),
                    bool("Look around", () -> afkLook, v -> afkLook = v),
                    bool("Swing arm", () -> afkSwing, v -> afkSwing = v),
                    bool("Jump", () -> afkJump, v -> afkJump = v)));
            ps.add(auto);

            // ===== RENDER =====
            Panel render = new Panel("VISUALS");
            render.mods.add(mod("Block ESP", () -> blockEsp, v -> setBlockEsp(mc(), v),
                    new BtnS("Select blocks", () -> "Select blocks (" + espBlocks.size() + ")", () -> pendingOpenPicker = true),
                    num("Range", 8, 128, false, () -> blockEspRange, v -> { blockEspRange = v; scanCooldown = 0; scanning = false; },
                            v -> v + " blocks"),
                    bool("Fill boxes", () -> blockEspFill, v -> blockEspFill = v)));
            render.mods.add(mod("Player ESP", () -> playerEsp, v -> setPlayerEsp(mc(), v),
                    bool("Fill boxes", () -> playerEspFill, v -> playerEspFill = v),
                    color("Colour", () -> playerEspColor, v -> playerEspColor = v)));
            render.mods.add(mod("Name Tags", () -> nameTags, v -> nameTags = v,
                    num("Size", 50, 400, false, () -> tagScale, v -> tagScale = v, v -> v + "%"),
                    num("Max distance", 16, 512, false, () -> tagMaxDist, v -> tagMaxDist = v, v -> v + "m"),
                    bool("Show health", () -> tagHealth, v -> tagHealth = v),
                    bool("Show distance", () -> tagDist, v -> tagDist = v),
                    color("Border", () -> tagColor, v -> tagColor = v)));
            render.mods.add(mod("Night Vision", () -> nightVision, v -> setNightVision(mc(), v),
                    num("Strength", 1, 1000, true, () -> nvPercent, v -> nvPercent = v, v -> v + "%")));
            render.mods.add(mod("Freecam", () -> freecamOn, v -> setFreecam(mc(), v),
                    num("Speed", 1, 300, false, () -> freecamSpeed, v -> freecamSpeed = v, v -> v + " b/s"),
                    label(() -> "WASD move, Space up"),
                    label(() -> "Shift down, Ctrl fast")));
            ps.add(render);

            // ===== CLIENT =====
            Panel client = new Panel("SETTINGS");
            client.mods.add(mod("HUD", () -> showHud, v -> showHud = v));
            client.mods.add(mod("Hide Drops", () -> hideDrops, v -> hideDrops = v));
            client.mods.add(mod("Hide Explosions", () -> hideExplosions, v -> hideExplosions = v));
            client.mods.add(actionMod("Reset Stats", ThirdyAutoSellClient::resetStats));
            client.mods.add(settingsMod("Keybinds",
                    keyBtn("Menu", () -> openKey),
                    keyBtn("Auto sell", () -> toggleKey),
                    keyBtn("Freecam", () -> freecamKey),
                    keyBtn("Block ESP", () -> blockEspKey),
                    keyBtn("Player ESP", () -> playerEspKey),
                    keyBtn("Night vision", () -> nightKey),
                    new BtnS("Reset keys", () -> "Reset to default", () -> {
                        rebind(openKey, GLFW.GLFW_KEY_RIGHT_SHIFT);
                        rebind(toggleKey, GLFW.GLFW_KEY_RIGHT_CONTROL);
                        rebind(freecamKey, GLFW.GLFW_KEY_Z);
                        rebind(blockEspKey, GLFW.GLFW_KEY_X);
                        rebind(playerEspKey, GLFW.GLFW_KEY_C);
                        rebind(nightKey, GLFW.GLFW_KEY_N);
                        listeningKey = null;
                    })));
            client.mods.add(actionMod("Save Config", ThirdyAutoSellClient::saveConfig));
            ps.add(client);

            // ===== INFO =====
            Panel info = new Panel("INFO");
            Mod stats = settingsMod("Live Stats",
                    new LabelS(() -> "Sold: " + fmtMoney(totalMoney), () -> GOLD),
                    label(() -> "Avg: " + avgPerHour()),
                    label(() -> "Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--")),
                    label(() -> "Cycles: " + sellCount),
                    label(() -> "Runtime: " + fmtTime(currentRunMs())),
                    label(() -> "Ping: " + (getPing(mc()) < 0 ? "--" : getPing(mc()) + " ms")),
                    label(() -> "TPS: " + (currentTps() < 0 ? "--" : String.format("%.1f", currentTps()))),
                    label(() -> "Profile: " + PROFILE_NAMES[activeProfile]),
                    label(() -> "Status: " + statusText(mc())),
                    label(() -> "Server: " + serverIp(mc())));
            stats.open = true;
            info.mods.add(stats);

            // Logs: reconnect events + player detector (IN / OUT)
            Mod logs = settingsMod("Logs",
                    header("Recent events"),
                    label(() -> logLine(0)), label(() -> logLine(1)), label(() -> logLine(2)),
                    label(() -> logLine(3)), label(() -> logLine(4)), label(() -> logLine(5)),
                    label(() -> logLine(6)), label(() -> logLine(7)), label(() -> logLine(8)),
                    label(() -> logLine(9)),
                    header("Options"),
                    bool("Write log file", () -> logToFile, v -> logToFile = v),
                    new BtnS("Clear log", () -> "Clear log", ThirdyAutoSellClient::clearLog));
            logs.open = true;
            info.mods.add(logs);

            info.mods.add(mod("Player Detector", () -> playerDetect, v -> { playerDetect = v; detectNear.clear(); },
                    header("Detection"),
                    num("Range", 8, 256, false, () -> detectRange, v -> detectRange = v, v -> v + " blocks"),
                    text("Ignore names", () -> detectIgnore, s -> detectIgnore = s, 128),
                    header("Alerts"),
                    bool("Chat warning", () -> detectChat, v -> detectChat = v),
                    bool("Sound", () -> detectSound, v -> detectSound = v),
                    bool("Log when leave", () -> detectLogLeave, v -> detectLogLeave = v)));

            info.mods.add(settingsMod("Money Tracker",
                    header("Counting"),
                    text("Money keywords", () -> moneyKeyword, s -> moneyKeyword = s, 128),
                    text("Ignore words", () -> moneyIgnore, s -> moneyIgnore = s, 128),
                    bool("Count action bar", () -> countActionBar, v -> countActionBar = v),
                    bool("Need $ symbol", () -> moneyNeedSymbol, v -> moneyNeedSymbol = v),
                    bool("Read sell menu total", () -> readSellMenu, v -> readSellMenu = v),
                    header("Result"),
                    label(() -> "Counted: " + fmtMoney(totalMoney) + " (" + moneyHits + ")"),
                    label(() -> "Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--")),
                    header("Debug"),
                    label(() -> "Counted msg: " + lastMoneyMsg),
                    label(() -> "Menu: " + lastGuiMsg),
                    label(() -> "Missed: " + lastDollarMsg),
                    label(() -> "Seen 1: " + seenLine(0)),
                    label(() -> "Seen 2: " + seenLine(1)),
                    label(() -> "Seen 3: " + seenLine(2))));
            ps.add(info);

            return ps;
        }

        // ---------- instance state ----------
        private final Map<TextS, TextFieldWidget> fields = new HashMap<>();
        private final List<Hit> hits = new ArrayList<>();
        private IntS dragSlider = null;
        private int dragX1, dragX2;
        private int clipY1, clipY2;

        private boolean pickerOpen = false;
        private TextFieldWidget menuSearch;
        private TextFieldWidget pickerSearch;
        private final List<BlockInfo> filtered = new ArrayList<>();
        private String lastQ = null;
        private boolean lastSelOnly = false;
        private int pickerScroll = 0;
        private int ox, oy, ow, oh;

        public ClickGui() { super(Text.literal("WATATAPS")); }

        @Override
        protected void init() {
            if (panels == null) panels = build();
            fields.clear();

            menuSearch = new TextFieldWidget(textRenderer, 0, 0, 220, 16, Text.empty());
            menuSearch.setMaxLength(48);
            menuSearch.setPlaceholder(Text.literal("Search modules/settings..."));
            menuSearch.visible = true;
            addSelectableChild(menuSearch);

            pickerSearch = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.empty());
            pickerSearch.setMaxLength(40);
            pickerSearch.setPlaceholder(Text.literal("Search blocks..."));
            pickerSearch.visible = false;
            addSelectableChild(pickerSearch);
        }

        @Override
        public boolean shouldPause() { return false; }

        // ---------- helpers ----------
        private TextFieldWidget fieldFor(TextS s) {
            TextFieldWidget f = fields.get(s);
            if (f == null) {
                f = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.empty());
                f.setMaxLength(s.max);
                f.setText(s.get.get());
                f.setChangedListener(s.set::accept);
                addSelectableChild(f);
                fields.put(s, f);
            }
            return f;
        }

        private void addHit(int x1, int y1, int x2, int y2, IntConsumer click, IntS slider) {
            y1 = Math.max(y1, clipY1);
            y2 = Math.min(y2, clipY2);
            if (y2 <= y1) return;
            hits.add(new Hit(x1, y1, x2, y2, click, slider));
        }

        private static double toT(IntS s, int v) {
            v = MathHelper.clamp(v, s.min, s.max);
            if (s.log) {
                double lo = Math.log10(s.min), hi = Math.log10(s.max);
                return (Math.log10(v) - lo) / (hi - lo);
            }
            return (v - s.min) / (double) (s.max - s.min);
        }

        private void applySlider(double mouseX) {
            if (dragSlider == null) return;
            IntS s = dragSlider;
            double t = MathHelper.clamp((mouseX - dragX1) / (double) Math.max(1, dragX2 - dragX1), 0.0, 1.0);
            int v;
            if (s.log) {
                double lo = Math.log10(s.min), hi = Math.log10(s.max);
                v = (int) Math.round(Math.pow(10, lo + t * (hi - lo)));
            } else {
                v = s.min + (int) Math.round(t * (s.max - s.min));
            }
            s.set.accept(MathHelper.clamp(v, s.min, s.max));
        }

        private static int rowH(Setting s) {
            if (s instanceof TextS) return 25;
            if (s instanceof LabelS) return 13;
            if (s instanceof HeaderS) return 14;
            return ROW_H;
        }

        private boolean panelMatches(Panel p, String q) {
            return q.isEmpty() || p.title.toLowerCase(Locale.ROOT).contains(q);
        }

        private boolean settingMatches(Setting s, String q) {
            if (q.isEmpty()) return true;
            if (s.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            if (s instanceof LabelS l) {
                try { return l.text.get().toLowerCase(Locale.ROOT).contains(q); }
                catch (Throwable ignored) { return false; }
            }
            return false;
        }

        private boolean moduleMatches(Mod m, String q) {
            if (q.isEmpty() || m.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            for (Setting s : m.settings) if (settingMatches(s, q)) return true;
            return false;
        }

        private boolean showSetting(Mod m, Setting s, String q) {
            if (q.isEmpty()) return m.open;
            if (m.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            return settingMatches(s, q);
        }

        private int measure(Panel p, String q) {
            int h = 0;
            for (Mod m : p.mods) {
                if (!panelMatches(p, q) && !moduleMatches(m, q)) continue;
                h += ROW_H;
                if (q.isEmpty() ? m.open : true) {
                    for (Setting s : m.settings) {
                        if (showSetting(m, s, q)) h += rowH(s);
                    }
                }
            }
            return h;
        }

        private void drawSwitch(DrawContext ctx, int x, int y, boolean on) {
            ctx.fill(x, y, x + 16, y + 8, on ? ACCENT_DIM : OFF_BG);
            ctx.fill(on ? x + 9 : x + 1, y + 1, on ? x + 15 : x + 7, y + 7, on ? ACCENT : 0xFF7A808A);
        }

        private void drawSlider(DrawContext ctx, IntS s, int x1, int y1, int x2, int y2) {
            int v = s.get.getAsInt();
            double t = toT(s, v);
            ctx.fill(x1, y1, x2, y2, OFF_BG);
            ctx.fill(x1, y1, x1 + (int) Math.round((x2 - x1) * t), y2, ACCENT_DIM);
            String txt = textRenderer.trimToWidth(s.name + ": " + s.fmt.apply(v), x2 - x1 - 4);
            ctx.drawTextWithShadow(textRenderer, txt, x1 + 3, y1 + (y2 - y1 - 8) / 2 + 1, TXT);
            addHit(x1, y1, x2, y2, null, s);
        }

        // ---------- rendering ----------
        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            ctx.fill(0, 0, width, height, 0x88000000);
            hits.clear();
            for (TextFieldWidget f : fields.values()) f.visible = false;
            pickerSearch.visible = false;

            if (pendingOpenPicker) { pendingOpenPicker = false; openPicker(); }

            // Header + quick search. Search accepts module names and setting names.
            ctx.drawTextWithShadow(textRenderer, Text.literal("WATATAPS").formatted(Formatting.BOLD), 10, 5, ACCENT);
            ctx.drawTextWithShadow(textRenderer, enabled ? "RUNNING" : "STOPPED", 10, 17, enabled ? GREEN : RED);

            menuSearch.visible = !pickerOpen;
            if (!pickerOpen) {
                int searchWidth = Math.min(300, Math.max(150, width - 210));
                menuSearch.setX(150);
                menuSearch.setY(5);
                menuSearch.setWidth(searchWidth);
                ctx.fill(147, 3, 151 + searchWidth, 23, BORDER);
                menuSearch.render(ctx, mx, my, delta);
            }

            drawPanels(ctx, mx, my);

            if (pickerOpen) {
                hits.clear();
                for (TextFieldWidget f : fields.values()) f.visible = false;
                drawPicker(ctx, mx, my);
            }

            String hint = pickerOpen
                    ? "Click = select / unselect   |   Right click a selected block = set colour   |   ESC = back"
                    : "Left click = toggle   |   Right click = settings   |   Wheel = scroll   |   ESC = close";
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(hint, width - 20), 10, height - 12, TXT_DIM);
        }

        private void drawPanels(DrawContext ctx, int mx, int my) {
            String q = menuSearch.getText().trim().toLowerCase(Locale.ROOT);
            List<Panel> visiblePanels = new ArrayList<>();
            for (Panel p : panels) {
                boolean hasMatch = panelMatches(p, q);
                if (!hasMatch) {
                    for (Mod m : p.mods) {
                        if (moduleMatches(m, q)) { hasMatch = true; break; }
                    }
                }
                if (hasMatch) visiblePanels.add(p);
            }

            int n = visiblePanels.size();
            if (n == 0) {
                ctx.drawTextWithShadow(textRenderer, "No matching modules/settings found", 12, 42, TXT_DIM);
                return;
            }

            int gap = 6;
            int pw = MathHelper.clamp((width - 12 - gap * (n - 1)) / n, 84, 180);
            int total = n * pw + (n - 1) * gap;
            int sx = (width - total) / 2;
            int top = 30;
            int maxView = Math.max(40, height - top - HDR_H - 24);

            for (int i = 0; i < n; i++) {
                Panel p = visiblePanels.get(i);
                int x = sx + i * (pw + gap);
                int content = measure(p, q);
                int view = Math.min(content, maxView);
                int maxScroll = Math.max(0, content - view);
                p.scroll = MathHelper.clamp(p.scroll, 0, maxScroll);
                int vy1 = top + HDR_H, vy2 = vy1 + view;
                p.x = x; p.w = pw; p.y1 = top; p.y2 = vy2;

                ctx.fill(x - 1, top - 1, x + pw + 1, vy2 + 1, BORDER);
                ctx.fill(x, top, x + pw, vy2, PANEL_BG);
                ctx.fill(x, top, x + pw, top + HDR_H, HEADER_BG);
                ctx.fill(x, top + HDR_H - 1, x + pw, top + HDR_H, BORDER);
                ctx.drawTextWithShadow(textRenderer, Text.literal(p.title).formatted(Formatting.BOLD), x + 6, top + 5, ACCENT);

                ctx.enableScissor(x, vy1, x + pw, vy2);
                clipY1 = vy1;
                clipY2 = vy2;
                int y = vy1 - p.scroll;
                for (Mod m : p.mods) {
                    if (!panelMatches(p, q) && !moduleMatches(m, q)) continue;

                    boolean expanded = q.isEmpty() ? m.open : true;
                    drawMod(ctx, m, x, y, pw, mx, my, !q.isEmpty());
                    y += ROW_H;
                    if (expanded) {
                        for (Setting s : m.settings) {
                            if (!showSetting(m, s, q)) continue;
                            int h = rowH(s);
                            if (y + h > vy1 && y < vy2) drawSetting(ctx, s, x, y, pw, h, mx, my);
                            y += h;
                        }
                    }
                }
                ctx.disableScissor();

                if (maxScroll > 0) {
                    int thumbH = Math.max(10, view * view / content);
                    int thumbY = vy1 + (int) ((view - thumbH) * (p.scroll / (double) maxScroll));
                    ctx.fill(x + pw - 2, thumbY, x + pw, thumbY + thumbH, ACCENT_DIM);
                }
            }
        }

        private void drawMod(DrawContext ctx, Mod m, int x, int y, int pw, int mx, int my, boolean searching) {
            if (y + ROW_H <= clipY1 || y >= clipY2) return;
            boolean on = m.on != null && m.on.getAsBoolean();
            boolean hover = mx >= x && mx < x + pw && my >= Math.max(y, clipY1) && my < Math.min(y + ROW_H, clipY2);
            if (hover) ctx.fill(x, y, x + pw, y + ROW_H, ROW_HOVER);
            if (on) ctx.fill(x, y, x + 2, y + ROW_H, ACCENT);

            boolean hasSettings = !m.settings.isEmpty();
            boolean hasSwitch = m.toggle != null;
            int nameW = pw - (hasSwitch ? 40 : 18);
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(m.name, nameW), x + 6, y + 3, on ? ACCENT : TXT);
            if (hasSwitch) drawSwitch(ctx, x + pw - 22, y + 3, on);
            if (hasSettings) {
                String sym = (m.open || searching) ? "-" : "+";
                int sxp = hasSwitch ? x + pw - 32 : x + pw - 12;
                ctx.drawTextWithShadow(textRenderer, sym, sxp, y + 3, TXT_DIM);
            }

            addHit(x, y, x + pw, y + ROW_H, btn -> {
                if (btn == 0) {
                    if (m.toggle != null) m.toggle.accept(!(m.on != null && m.on.getAsBoolean()));
                    else if (m.action != null) m.action.run();
                    else if (!m.settings.isEmpty()) m.open = !m.open;
                } else if (btn == 1 && !m.settings.isEmpty()) {
                    m.open = !m.open;
                }
            }, null);
            if (hasSwitch && hasSettings) {
                addHit(x + pw - 36, y, x + pw - 24, y + ROW_H, btn -> { if (btn == 0) m.open = !m.open; }, null);
            }
        }

        private void drawSetting(DrawContext ctx, Setting s, int x, int y, int pw, int h, int mx, int my) {
            ctx.fill(x, y, x + pw, y + h, SET_BG);
            int ix1 = x + 6, ix2 = x + pw - 6;

            if (s instanceof HeaderS hd) {
                String ht = textRenderer.trimToWidth(hd.name.toUpperCase(Locale.ROOT), pw - 14);
                ctx.drawTextWithShadow(textRenderer, ht, x + 6, y + 3, ACCENT);
                ctx.fill(x + 6, y + h - 2, x + pw - 6, y + h - 1, ACCENT_DIM);
            } else if (s instanceof BoolS b) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(b.name, pw - 34), x + 8, y + 3, TXT);
                drawSwitch(ctx, x + pw - 22, y + 3, b.get.getAsBoolean());
                addHit(x, y, x + pw, y + h, btn -> { if (btn == 0) b.set.accept(!b.get.getAsBoolean()); }, null);
            } else if (s instanceof IntS i) {
                drawSlider(ctx, i, ix1, y + 1, ix2, y + h - 1);
            } else if (s instanceof TextS t) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(t.name, pw - 12), x + 8, y + 2, TXT_DIM);
                TextFieldWidget f = fieldFor(t);
                f.setX(ix1);
                f.setY(y + 10);
                f.setWidth(ix2 - ix1);
                f.visible = true;
                f.render(ctx, mx, my, 0f);
            } else if (s instanceof BtnS b) {
                boolean hover = mx >= ix1 && mx < ix2 && my >= Math.max(y, clipY1) && my < Math.min(y + h, clipY2);
                ctx.fill(ix1, y + 1, ix2, y + h - 1, hover ? 0xFF3C424C : OFF_BG);
                String txt = textRenderer.trimToWidth(b.label.get(), ix2 - ix1 - 4);
                ctx.drawTextWithShadow(textRenderer, txt, (ix1 + ix2) / 2 - textRenderer.getWidth(txt) / 2, y + 3, TXT);
                addHit(ix1, y + 1, ix2, y + h - 1, btn -> { if (btn == 0) b.run.run(); }, null);
            } else if (s instanceof LabelS l) {
                int tw = pw - 14 - (l.color != null ? 14 : 0);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(l.text.get(), tw), x + 8, y + 2, TXT_DIM);
                if (l.color != null) ctx.fill(x + pw - 18, y + 2, x + pw - 6, y + h - 2, l.color.getAsInt() | 0xFF000000);
            }
        }

        // ---------- block picker ----------
        private void openPicker() {
            if (ALL_BLOCKS == null) {
                ALL_BLOCKS = new ArrayList<>();
                for (Block b : Registries.BLOCK) {
                    String id = Registries.BLOCK.getId(b).toString();
                    if (id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air")) continue;
                    String name = b.getName().getString();
                    ALL_BLOCKS.add(new BlockInfo(id, name, (name + " " + id).toLowerCase()));
                }
                ALL_BLOCKS.sort(Comparator.comparing(BlockInfo::name));
            }
            pickerOpen = true;
            pickerScroll = 0;
            lastQ = null;
            pickerSearch.setText("");
            setFocused(pickerSearch);
        }

        private void closePicker() {
            pickerOpen = false;
            pickerSearch.visible = false;
            setFocused(null);
            saveConfig();
        }

        private void refilter() {
            String q = pickerSearch.getText().toLowerCase().trim();
            filtered.clear();
            for (BlockInfo b : ALL_BLOCKS) {
                if (selOnly && !espBlocks.containsKey(b.id())) continue;
                if (!q.isEmpty() && !b.lower().contains(q)) continue;
                filtered.add(b);
            }
            lastQ = q;
            lastSelOnly = selOnly;
        }

        private void pickerButton(DrawContext ctx, int x1, int y1, int x2, int y2, String label, boolean active,
                                  int mx, int my, Runnable run) {
            boolean hover = mx >= x1 && mx < x2 && my >= y1 && my < y2;
            ctx.fill(x1, y1, x2, y2, active ? ACCENT_DIM : hover ? 0xFF3C424C : OFF_BG);
            String t = textRenderer.trimToWidth(label, x2 - x1 - 2);
            ctx.drawTextWithShadow(textRenderer, t, (x1 + x2) / 2 - textRenderer.getWidth(t) / 2, y1 + (y2 - y1 - 8) / 2 + 1, TXT);
            hits.add(new Hit(x1, y1, x2, y2, btn -> { if (btn == 0) run.run(); }, null));
        }

        private void drawPicker(DrawContext ctx, int mx, int my) {
            clipY1 = -10000;
            clipY2 = 10000;
            ow = Math.min(380, width - 20);
            oh = Math.min(270, height - 20);
            ox = (width - ow) / 2;
            oy = (height - oh) / 2;

            ctx.fill(ox - 1, oy - 1, ox + ow + 1, oy + oh + 1, ACCENT_DIM);
            ctx.fill(ox, oy, ox + ow, oy + oh, 0xFA0B0D11);
            ctx.fill(ox, oy, ox + ow, oy + HDR_H, HEADER_BG);
            ctx.drawTextWithShadow(textRenderer, Text.literal("BLOCK ESP - SELECT BLOCKS").formatted(Formatting.BOLD), ox + 8, oy + 5, ACCENT);
            String cnt = espBlocks.size() + " selected";
            ctx.drawTextWithShadow(textRenderer, cnt, ox + ow - 8 - textRenderer.getWidth(cnt), oy + 5, TXT_DIM);

            // search
            pickerSearch.setX(ox + 8);
            pickerSearch.setY(oy + 22);
            pickerSearch.setWidth(ow - 16);
            pickerSearch.visible = true;
            pickerSearch.render(ctx, mx, my, 0f);

            // presets
            int by = oy + 40, bh = 13, bw = (ow - 16 - 4 * 4) / 5;
            int bx = ox + 8;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Storage", false, mx, my, () -> applyPreset("storage"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Ores", false, mx, my, () -> applyPreset("ores"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Spawners", false, mx, my, () -> applyPreset("spawners"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Selected", selOnly, mx, my, () -> selOnly = !selOnly);
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Clear", false, mx, my, () -> { espBlocks.clear(); espChanged(); });

            if (lastQ == null || !pickerSearch.getText().toLowerCase().trim().equals(lastQ) || lastSelOnly != selOnly
                    || (selOnly && filtered.size() != espBlocks.size())) {
                refilter();
            }

            // list
            int ly1 = oy + 58, ly2 = oy + oh - 56;
            int rowH = 12;
            int visibleRows = Math.max(1, (ly2 - ly1) / rowH);
            int maxScroll = Math.max(0, filtered.size() - visibleRows);
            pickerScroll = MathHelper.clamp(pickerScroll, 0, maxScroll);
            ctx.fill(ox + 8, ly1, ox + ow - 8, ly2, 0x66000000);
            ctx.enableScissor(ox + 8, ly1, ox + ow - 8, ly2);
            for (int r = 0; r < visibleRows; r++) {
                int idx = pickerScroll + r;
                if (idx >= filtered.size()) break;
                BlockInfo b = filtered.get(idx);
                Integer col = espBlocks.get(b.id());
                boolean sel = col != null;
                int ry = ly1 + r * rowH;
                int rx1 = ox + 8, rx2 = ox + ow - 14;
                boolean hover = mx >= rx1 && mx < rx2 && my >= ry && my < ry + rowH && my >= ly1 && my < ly2;
                if (hover) ctx.fill(rx1, ry, rx2, ry + rowH, ROW_HOVER);
                ctx.fill(rx1 + 2, ry + 2, rx1 + 10, ry + 10, OFF_BG);
                if (sel) ctx.fill(rx1 + 3, ry + 3, rx1 + 9, ry + 9, ACCENT);
                ctx.fill(rx1 + 13, ry + 2, rx1 + 21, ry + 10, sel ? (col | 0xFF000000) : 0xFF22252B);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(b.name(), rx2 - rx1 - 28), rx1 + 25, ry + 2,
                        sel ? ACCENT : TXT);
                final String id = b.id();
                hits.add(new Hit(rx1, Math.max(ry, ly1), rx2, Math.min(ry + rowH, ly2), btn -> {
                    if (btn == 0) {
                        if (espBlocks.containsKey(id)) espBlocks.remove(id);
                        else espBlocks.put(id, pickerColor | 0xFF000000);
                        espChanged();
                        if (selOnly) lastQ = null;
                    } else if (btn == 1 && espBlocks.containsKey(id)) {
                        espBlocks.put(id, pickerColor | 0xFF000000);
                        espChanged();
                    }
                }, null));
            }
            ctx.disableScissor();
            if (maxScroll > 0) {
                int track = ly2 - ly1;
                int thumbH = Math.max(10, track * visibleRows / filtered.size());
                int thumbY = ly1 + (int) ((track - thumbH) * (pickerScroll / (double) maxScroll));
                ctx.fill(ox + ow - 12, thumbY, ox + ow - 8, thumbY + thumbH, ACCENT_DIM);
            }
            if (filtered.isEmpty()) {
                ctx.drawTextWithShadow(textRenderer, "No blocks found", ox + 14, ly1 + 4, TXT_DIM);
            }

            // colour editor
            int cy = oy + oh - 52;
            ctx.drawTextWithShadow(textRenderer, "Colour for new picks / right click", ox + 8, cy, TXT_DIM);
            ctx.fill(ox + ow - 8 - 22, cy - 1, ox + ow - 8, cy + 9, pickerColor | 0xFF000000);
            int sy1 = cy + 11, sy2 = sy1 + 13;
            int sw = (ow - 16 - 8) / 3;
            drawSlider(ctx, PICK_R, ox + 8, sy1, ox + 8 + sw, sy2);
            drawSlider(ctx, PICK_G, ox + 8 + sw + 4, sy1, ox + 8 + 2 * sw + 4, sy2);
            drawSlider(ctx, PICK_B, ox + 8 + 2 * (sw + 4), sy1, ox + 8 + 3 * sw + 8, sy2);

            int by2 = sy2 + 4, bw2 = (ow - 16 - 4) / 2;
            pickerButton(ctx, ox + 8, by2, ox + 8 + bw2, by2 + 13, "Apply colour to all selected", false, mx, my, () -> {
                for (Map.Entry<String, Integer> e : espBlocks.entrySet()) e.setValue(pickerColor | 0xFF000000);
                espChanged();
            });
            pickerButton(ctx, ox + 8 + bw2 + 4, by2, ox + ow - 8, by2 + 13, "Done", false, mx, my, this::closePicker);
        }

        // ---------- input ----------
        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            int btn = click.button();
            double mx = click.x(), my = click.y();

            if (listeningKey != null) { listeningKey = null; return true; }

            if (pickerOpen && (mx < ox || mx >= ox + ow || my < oy || my >= oy + oh)) {
                closePicker();
                return true;
            }

            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (mx >= h.x1() && mx < h.x2() && my >= h.y1() && my < h.y2()) {
                    setFocused(null);
                    if (h.slider() != null) {
                        if (btn == 0) {
                            dragSlider = h.slider();
                            dragX1 = h.x1();
                            dragX2 = h.x2();
                            applySlider(mx);
                        }
                    } else if (h.click() != null) {
                        h.click().accept(btn);
                    }
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean mouseDragged(Click click, double offsetX, double offsetY) {
            if (dragSlider != null) {
                applySlider(click.x());
                return true;
            }
            return super.mouseDragged(click, offsetX, offsetY);
        }

        @Override
        public boolean mouseReleased(Click click) {
            dragSlider = null;
            return super.mouseReleased(click);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            if (pickerOpen) {
                pickerScroll -= (int) Math.signum(verticalAmount) * 3;
                return true;
            }
            if (panels != null) {
                for (Panel p : panels) {
                    if (mouseX >= p.x && mouseX < p.x + p.w && mouseY >= p.y1 && mouseY < p.y2) {
                        p.scroll -= (int) Math.signum(verticalAmount) * 14;
                        return true;
                    }
                }
            }
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        // NOTE: for Minecraft BEFORE 1.21.9 use:  keyPressed(int keyCode, int scanCode, int modifiers)
        @Override
        public boolean keyPressed(KeyInput input) {
            if (listeningKey != null) {
                int code = input.key();
                if (code != GLFW.GLFW_KEY_ESCAPE) rebind(listeningKey, code);
                listeningKey = null;
                return true;
            }
            if (pickerOpen && input.key() == GLFW.GLFW_KEY_ESCAPE) {
                closePicker();
                return true;
            }
            return super.keyPressed(input);
        }

        @Override
        public void removed() { saveConfig(); }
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
        p.setProperty("moneyIgnore", moneyIgnore);
        p.setProperty("readSellMenu", String.valueOf(readSellMenu));
        p.setProperty("showHud", String.valueOf(showHud));
        p.setProperty("hideDrops", String.valueOf(hideDrops));
        p.setProperty("hideExplosions", String.valueOf(hideExplosions));
        p.setProperty("autoReconnect", String.valueOf(autoReconnect));
        p.setProperty("reconnectDelaySec", String.valueOf(reconnectDelaySec));
        p.setProperty("logReconnect", String.valueOf(logReconnect));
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

        // render
        p.setProperty("blockEsp", String.valueOf(blockEsp));
        p.setProperty("blockEspRange", String.valueOf(blockEspRange));
        p.setProperty("blockEspFill", String.valueOf(blockEspFill));
        p.setProperty("playerEsp", String.valueOf(playerEsp));
        p.setProperty("playerEspColor", String.valueOf(playerEspColor));
        p.setProperty("playerEspFill", String.valueOf(playerEspFill));
        p.setProperty("nameTags", String.valueOf(nameTags));
        p.setProperty("tagScale", String.valueOf(tagScale));
        p.setProperty("tagColor", String.valueOf(tagColor));
        p.setProperty("tagHealth", String.valueOf(tagHealth));
        p.setProperty("tagDist", String.valueOf(tagDist));
        p.setProperty("tagMaxDist", String.valueOf(tagMaxDist));
        p.setProperty("nightVision", String.valueOf(nightVision));
        p.setProperty("nvPercent", String.valueOf(nvPercent));
        p.setProperty("freecamSpeed", String.valueOf(freecamSpeed));
        p.setProperty("pickerColor", String.valueOf(pickerColor));

        // anti afk
        p.setProperty("antiAfk", String.valueOf(antiAfk));
        p.setProperty("afkIntervalSec", String.valueOf(afkIntervalSec));
        p.setProperty("afkLook", String.valueOf(afkLook));
        p.setProperty("afkSwing", String.valueOf(afkSwing));
        p.setProperty("afkJump", String.valueOf(afkJump));

        // player detector + log
        p.setProperty("playerDetect", String.valueOf(playerDetect));
        p.setProperty("detectRange", String.valueOf(detectRange));
        p.setProperty("detectChat", String.valueOf(detectChat));
        p.setProperty("detectSound", String.valueOf(detectSound));
        p.setProperty("detectLogLeave", String.valueOf(detectLogLeave));
        p.setProperty("detectIgnore", detectIgnore);
        p.setProperty("logToFile", String.valueOf(logToFile));

        // selected esp blocks: id=AARRGGBB;id=AARRGGBB
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : espBlocks.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(String.format("%08X", e.getValue()));
        }
        p.setProperty("espBlocks", sb.toString());

        try (OutputStream out = Files.newOutputStream(configFile())) {
            p.store(out, "WATATAPS config");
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
        moneyIgnore = p.getProperty("moneyIgnore", moneyIgnore);
        readSellMenu = getBool(p, "readSellMenu", readSellMenu);
        showHud = getBool(p, "showHud", showHud);
        hideDrops = getBool(p, "hideDrops", hideDrops);
        hideExplosions = getBool(p, "hideExplosions", hideExplosions);
        autoReconnect = getBool(p, "autoReconnect", autoReconnect);
        reconnectDelaySec = clamp(getInt(p, "reconnectDelaySec", reconnectDelaySec), 1, 120);
        logReconnect = getBool(p, "logReconnect", logReconnect);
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

        // render
        blockEsp = getBool(p, "blockEsp", blockEsp);
        blockEspRange = clamp(getInt(p, "blockEspRange", blockEspRange), 8, 128);
        blockEspFill = getBool(p, "blockEspFill", blockEspFill);
        playerEsp = getBool(p, "playerEsp", playerEsp);
        playerEspColor = getInt(p, "playerEspColor", playerEspColor) | 0xFF000000;
        playerEspFill = getBool(p, "playerEspFill", playerEspFill);
        nameTags = getBool(p, "nameTags", nameTags);
        tagScale = clamp(getInt(p, "tagScale", tagScale), 50, 400);
        tagColor = getInt(p, "tagColor", tagColor) | 0xFF000000;
        tagHealth = getBool(p, "tagHealth", tagHealth);
        tagDist = getBool(p, "tagDist", tagDist);
        tagMaxDist = clamp(getInt(p, "tagMaxDist", tagMaxDist), 16, 512);
        nightVision = getBool(p, "nightVision", nightVision);
        nvPercent = clamp(getInt(p, "nvPercent", nvPercent), 1, 1000);
        freecamSpeed = clamp(getInt(p, "freecamSpeed", freecamSpeed), 1, 300);
        pickerColor = getInt(p, "pickerColor", pickerColor) | 0xFF000000;

        // anti afk
        antiAfk = getBool(p, "antiAfk", antiAfk);
        afkIntervalSec = clamp(getInt(p, "afkIntervalSec", afkIntervalSec), 5, 300);
        afkLook = getBool(p, "afkLook", afkLook);
        afkSwing = getBool(p, "afkSwing", afkSwing);
        afkJump = getBool(p, "afkJump", afkJump);

        // player detector + log
        playerDetect = getBool(p, "playerDetect", playerDetect);
        detectRange = clamp(getInt(p, "detectRange", detectRange), 8, 256);
        detectChat = getBool(p, "detectChat", detectChat);
        detectSound = getBool(p, "detectSound", detectSound);
        detectLogLeave = getBool(p, "detectLogLeave", detectLogLeave);
        detectIgnore = p.getProperty("detectIgnore", detectIgnore);
        logToFile = getBool(p, "logToFile", logToFile);

        if (p.containsKey("espBlocks")) {
            espBlocks.clear();
            for (String part : p.getProperty("espBlocks", "").split(";")) {
                part = part.trim();
                int eq = part.lastIndexOf('=');
                if (eq <= 0) continue;
                try {
                    espBlocks.put(part.substring(0, eq), (int) Long.parseLong(part.substring(eq + 1), 16));
                } catch (NumberFormatException ignored) { }
            }
            espDefaultsPending = false;
        } else {
            espDefaultsPending = true;
        }
        espMapDirty = true;
    }
}package thirdy.autosell;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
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
    static String moneyIgnore = "balance,purse,wallet";   // text after these words is cut off (it shows your total, not a sale)
    static boolean readSellMenu = true;                   // also read the total from the sell menu's confirm button

    // money tracker runtime
    static long sellWindowUntil = 0;       // chat lines inside this window can be a sale message
    static long lastCountedAt = 0;
    static double lastSale = 0;
    static double pendingGuiAmount = 0;    // amount read from the sell menu, counted if chat does not report it
    static long guiAmountAt = 0;
    static String lastGuiMsg = "-";
    static final ArrayDeque<String> seenLines = new ArrayDeque<>();   // last chat lines seen while selling (debug)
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

    // ---- render / visuals ----
    static boolean blockEsp = false;
    static int blockEspRange = 48;
    static boolean blockEspFill = true;
    static boolean playerEsp = false;
    static int playerEspColor = 0xFFFF5555;
    static boolean playerEspFill = true;
    static boolean nameTags = false;
    static int tagScale = 150;               // percent
    static int tagColor = 0xFFFFD866;        // border / accent of the tag
    static boolean tagHealth = true;
    static boolean tagDist = true;
    static int tagMaxDist = 256;
    static boolean nightVision = false;
    static int nvPercent = 300;              // 1 - 1000 %
    static int freecamSpeed = 25;            // blocks / second

    // anti afk
    static boolean antiAfk = false;
    static int afkIntervalSec = 30;
    static boolean afkLook = true, afkSwing = true, afkJump = false;
    static long afkNext = 0, afkJumpRelease = 0;

    // block esp selection: block id -> ARGB colour
    static final Map<String, Integer> espBlocks = new LinkedHashMap<>();
    static final Map<Block, Integer> espBlockMap = new HashMap<>();
    static boolean espMapDirty = true;
    static boolean espDefaultsPending = true;
    static int pickerColor = 0xFFFFD866;

    record BlockHit(int x, int y, int z, int color) {}
    static volatile List<BlockHit> blockHits = List.of();
    static List<BlockHit> scanBuf = new ArrayList<>();
    static final List<int[]> scanChunks = new ArrayList<>();
    static boolean scanning = false;
    static int scanIdx = 0, scanCooldown = 0;

    // fov (to make the 2D ESP line up while sprinting etc.)
    static float fovMul = 1f, lastFovMul = 1f;

    // night vision
    static Field gammaField = null;
    static double origGamma = 0.5;
    static boolean nvApplied = false;

    // freecam (no mixin: a client-side fake player is used as the camera entity)
    static volatile boolean freecamOn = false;
    static double fcX, fcY, fcZ;
    static float fcYaw, fcPitch;
    static OtherClientPlayerEntity fakeCam = null;
    static float frozenYaw, frozenPitch;
    static long fcLastNs = 0;
    static Input savedInput = null;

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

    // home / pay state
    static long nextHome = 0;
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

    // debug info shown in the Money tracker
    static String lastMoneyMsg = "-";
    static String lastDollarMsg = "-";
    static String lastRaw = "";
    static long lastRawAt = 0;

    // ---- server info (ping / tps) ----
    static volatile long lastTimePacket = 0;
    static volatile double tps = 20.0;
    static volatile boolean tpsKnown = false;
    static final ArrayDeque<Long> timeSamples = new ArrayDeque<>();

    static KeyBinding openKey, toggleKey, freecamKey, blockEspKey, playerEspKey, nightKey;
    static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    record HudLine(String text, int color) {}

    // HUD text is rebuilt 5x per second instead of every frame (less garbage, higher FPS)
    static List<HudLine> hudLines = null;
    static long hudBuiltAt = 0;
    static String hudIp = "";
    static final java.text.SimpleDateFormat CLOCK = new java.text.SimpleDateFormat("hh:mm a");

    static String startText() { return CLOCK.format(new java.util.Date(startClock)); }

    /** A visual module threw an error: log it, tell the player, and let the caller switch that module off. */
    static void moduleFailed(MinecraftClient mc, String module, Throwable ex) {
        ex.printStackTrace();
        msg(mc, module + " crashed and was turned OFF (" + ex.getClass().getSimpleName() + ")");
    }

    static final int GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55, RED = 0xFFFF5555,
            GOLD = 0xFFFFD866, GRAY = 0xFFAAAAAA, WHITE = 0xFFFFFFFF, AQUA = 0xFF7FD6FF;

    static MinecraftClient mc() { return MinecraftClient.getInstance(); }

    @Override
    public void onInitializeClient() {
        loadConfig();
        applyProfile(activeProfile);
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY));
        freecamKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.freecam", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY));
        blockEspKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.blockesp", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY));
        playerEspKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.playeresp", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_C, CATEGORY));
        nightKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.nightvision", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register(this::renderHud);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> restoreGamma(client));

        // while flying in freecam, clicks must not hit / place anything
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);
        UseBlockCallback.EVENT.register((player, world, hand, hit) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) ->
                freecamOn ? ActionResult.FAIL : ActionResult.PASS);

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
                    freecamOn = false;
                    savedInput = null;
                    fakeCam = null;
                    afkNext = 0;
                    scanning = false;
                    blockHits = List.of();
                    schedule();
                    nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    if (client.inGameHud != null) {
                        client.inGameHud.getChatHud().addMessage(Text.literal(
                                "[WATATAPS] loaded. " + keyName(openKey) + " = menu, "
                                        + keyName(toggleKey) + " = on/off, "
                                        + keyName(freecamKey) + " = freecam"));
                    }
                }));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            state = State.IDLE;
            lastTickAt = 0;
            freecamOn = false;
            savedInput = null;
            fakeCam = null;
            if (autoReconnect && enabled && lastServer != null) {
                reconnectPending = true;
                reconnectAt = System.currentTimeMillis() + reconnectDelaySec * 1000L;
            }
        });
    }

    static String keyName(KeyBinding kb) {
        return kb.getBoundKeyLocalizedText().getString();
    }

    static void msg(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("[WATATAPS] " + s), true);
    }

    // ---------------- Server info ----------------
    /**
     * Called by the mixin every time the server sends a time update (once per 20 server ticks).
     * Only the main thread counts, and the TPS is averaged over the last ~12 packets.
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
    static final ArrayList<Integer> dropIds = new ArrayList<>();

    private static void removeDroppedItems(MinecraftClient mc) {
        if (mc.world == null) return;
        dropIds.clear();
        for (Entity e : mc.world.getEntities()) {
            if (e instanceof ItemEntity) dropIds.add(e.getId());
        }
        for (int i = 0; i < dropIds.size(); i++) {
            mc.world.removeEntity(dropIds.get(i), Entity.RemovalReason.DISCARDED);
        }
    }

    // ---------------- Money tracking ----------------
    static double parseAmount(String num, String suf) {
        double v = Double.parseDouble(num.replace(",", ""));
        switch (suf.toLowerCase()) {
            case "k" -> v *= 1_000;
            case "m" -> v *= 1_000_000;
            case "b" -> v *= 1_000_000_000;
            case "t" -> v *= 1_000_000_000_000.0;
            default -> { }
        }
        return v;
    }

    /** "Sold for $1,250. New balance: $50,000" -> "Sold for $1,250. New "  (the balance is never counted). */
    static String cutIgnored(String s) {
        String lower = s.toLowerCase();
        int cut = s.length();
        for (String w : moneyIgnore.toLowerCase().split(",")) {
            w = w.trim();
            if (w.isEmpty()) continue;
            int i = lower.indexOf(w);
            if (i >= 0 && i < cut) cut = i;
        }
        return s.substring(0, cut);
    }

    static String seenLine(int i) {
        Object[] a = seenLines.toArray();
        return i < a.length ? (String) a[a.length - 1 - i] : "-";
    }

    static void addSale(double v, String source, long now) {
        totalMoney += v;
        moneyHits++;
        lastSale = v;
        lastMoneyMsg = source;
        lastCountedAt = now;
    }

    // ---------------- Money tracking ----------------
    static void onServerMessage(String rawIn, boolean overlay) {
        if (!enabled) return;
        String raw0 = rawIn.replaceAll("\u00A7.", "");
        long now = System.currentTimeMillis();

        if (overlay && !countActionBar) return;

        // servers re-send the same chat / action bar line, which counted the same sale 2-3x.
        long window = overlay ? 3000 : 1000;
        if (raw0.equals(lastRaw) && now - lastRawAt < window) { lastRawAt = now; return; }
        lastRaw = raw0;
        lastRawAt = now;

        // while a sell is running, every line is a possible sale message (also remembered for the debug view)
        boolean inWindow = now < sellWindowUntil;
        if (inWindow) {
            seenLines.addLast(raw0);
            while (seenLines.size() > 4) seenLines.removeFirst();
        }

        String raw = cutIgnored(raw0);
        String lower = raw.toLowerCase();
        boolean hasSymbol = MONEY.matcher(raw).find();

        int kwAt = -1;
        for (String k : moneyKeyword.toLowerCase().split(",")) {
            k = k.trim();
            if (k.isEmpty()) continue;
            int i = lower.indexOf(k);
            if (i >= 0 && (kwAt < 0 || i < kwAt)) kwAt = i;
        }

        // no keyword: only accept it when it is inside the sell window AND has a money symbol
        if (kwAt < 0 && !(inWindow && hasSymbol)) {
            if (hasSymbol) lastDollarMsg = raw0;
            return;
        }

        try {
            double v = -1;
            Matcher m = MONEY.matcher(raw);
            boolean found = kwAt >= 0 ? (m.find(kwAt) || m.find(0)) : m.find(0);
            if (found) {
                v = parseAmount(m.group(1), m.group(2));
            } else if (!moneyNeedSymbol && kwAt >= 0) {
                // server without a money symbol: the biggest number in the line is the money
                Matcher n = NUMBER.matcher(raw);
                while (n.find()) {
                    double x = parseAmount(n.group(1), n.group(2));
                    if (x > v) v = x;
                }
            }
            if (v <= 0) {
                if (hasSymbol) lastDollarMsg = raw0;
                return;
            }
            addSale(v, raw0, now);
        } catch (NumberFormatException ignored) { }
    }

    /**
     * Reads the sale total from the sell menu (name + lore of the confirm button and of any slot called
     * "total / sell / confirm / worth ..."). Used as a backup when the server does not print the amount in chat.
     */
    static double readSellMenuAmount(net.minecraft.screen.GenericContainerScreenHandler handler,
                                     int containerSize, int confirmTarget) {
        List<Integer> idxs = new ArrayList<>();
        if (confirmTarget >= 0) idxs.add(confirmTarget);
        String[] hints = {"total", "sell", "confirm", "accept", "worth", "value", "receive", "earn"};
        for (int i = 0; i < containerSize; i++) {
            if (i == confirmTarget) continue;
            var slot = handler.slots.get(i);
            if (!slot.hasStack()) continue;
            String n = slot.getStack().getName().getString().toLowerCase();
            for (String h : hints) {
                if (n.contains(h)) { idxs.add(i); break; }
            }
        }
        for (int i : idxs) {
            ItemStack st = handler.slots.get(i).getStack();
            List<String> lines = new ArrayList<>();
            lines.add(st.getName().getString());
            LoreComponent lore = st.get(DataComponentTypes.LORE);
            if (lore != null) {
                for (Text t : lore.lines()) lines.add(t.getString());
            }
            for (String line : lines) {
                String clean = cutIgnored(line.replaceAll("\u00A7.", ""));
                Matcher m = MONEY.matcher(clean);
                if (m.find()) {
                    try {
                        double v = parseAmount(m.group(1), m.group(2));
                        if (v > 0) { lastGuiMsg = clean.trim(); return v; }
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        return 0;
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
        hudLines = null;
        lastGuiMsg = "-";
        lastSale = 0;
        pendingGuiAmount = 0;
        seenLines.clear();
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

    // =====================================================================
    //                         MODULE TOGGLES
    // =====================================================================
    static void setBlockEsp(MinecraftClient mc, boolean v) {
        blockEsp = v;
        scanning = false;
        scanCooldown = 0;
        msg(mc, "Block ESP " + (v ? "ON" : "OFF"));
    }

    static void setPlayerEsp(MinecraftClient mc, boolean v) {
        playerEsp = v;
        msg(mc, "Player ESP " + (v ? "ON" : "OFF"));
    }

    static void setNightVision(MinecraftClient mc, boolean v) {
        nightVision = v;
        if (!v) restoreGamma(mc);
        msg(mc, "Night Vision " + (v ? "ON (" + nvPercent + "%)" : "OFF"));
    }

    static void espChanged() {
        espMapDirty = true;
        scanning = false;
        scanCooldown = 0;
        blockHits = List.of();
    }

    static void rebuildEspMap() {
        espBlockMap.clear();
        for (Map.Entry<String, Integer> e : espBlocks.entrySet()) {
            Identifier id = Identifier.tryParse(e.getKey());
            if (id != null && Registries.BLOCK.containsId(id)) {
                espBlockMap.put(Registries.BLOCK.get(id), e.getValue());
            }
        }
        espMapDirty = false;
    }

    static boolean matchesPreset(String preset, String fullId) {
        String p = fullId.startsWith("minecraft:") ? fullId.substring(10) : fullId;
        return switch (preset) {
            case "storage" -> p.equals("chest") || p.equals("trapped_chest") || p.equals("ender_chest")
                    || p.equals("barrel") || p.equals("hopper") || p.equals("dispenser") || p.equals("dropper")
                    || p.endsWith("shulker_box") || p.equals("furnace") || p.equals("blast_furnace")
                    || p.equals("smoker");
            case "ores" -> p.endsWith("_ore") || p.equals("ancient_debris");
            case "spawners" -> p.equals("spawner") || p.equals("trial_spawner") || p.equals("vault");
            default -> false;
        };
    }

    static int presetColor(String preset) {
        return switch (preset) {
            case "storage" -> 0xFFFFAA00;
            case "ores" -> 0xFF55FFFF;
            case "spawners" -> 0xFFFF5555;
            default -> 0xFFFFFFFF;
        };
    }

    static void applyPreset(String preset) {
        for (Block b : Registries.BLOCK) {
            String id = Registries.BLOCK.getId(b).toString();
            if (matchesPreset(preset, id)) espBlocks.put(id, presetColor(preset));
        }
        espChanged();
    }

    // ---------------- Night vision (brightness 1% - 1000%) ----------------
    /** 100% = the vanilla "Bright" maximum. Above that we write the option value directly. */
    static void setGamma(MinecraftClient mc, double v) {
        try {
            if (gammaField == null) {
                String n = FabricLoader.getInstance().getMappingResolver().mapFieldName(
                        "named", "net.minecraft.client.option.SimpleOption", "value", "Ljava/lang/Object;");
                gammaField = SimpleOption.class.getDeclaredField(n);
                gammaField.setAccessible(true);
            }
            gammaField.set(mc.options.getGamma(), v);
        } catch (Throwable t) {
            // fallback: vanilla clamps the value to 100%
            mc.options.getGamma().setValue(Math.min(1.0, v));
        }
    }

    static void restoreGamma(MinecraftClient mc) {
        if (nvApplied && mc != null && mc.options != null) {
            setGamma(mc, origGamma);
        }
        nvApplied = false;
    }

    static void tickNightVision(MinecraftClient mc) {
        if (mc.options == null) return;
        if (nightVision) {
            if (!nvApplied) {
                origGamma = Math.min(1.0, mc.options.getGamma().getValue());
                nvApplied = true;
            }
            double target = nvPercent / 100.0;
            double cur = mc.options.getGamma().getValue();
            if (Math.abs(cur - target) > 1e-6) setGamma(mc, target);
        } else if (nvApplied) {
            restoreGamma(mc);
        }
    }

    // ---------------- Anti AFK ----------------
    static long afkInterval() {
        return (long) (afkIntervalSec * 1000L * (0.8 + RNG.nextDouble() * 0.4));
    }

    static void tickAntiAfk(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        if (afkJumpRelease != 0 && now >= afkJumpRelease) {
            mc.options.jumpKey.setPressed(false);
            afkJumpRelease = 0;
        }
        if (!antiAfk || mc.player == null) { afkNext = 0; return; }
        if (afkNext == 0) { afkNext = now + afkInterval(); return; }
        if (now < afkNext) return;
        afkNext = now + afkInterval();
        if (mc.currentScreen != null) return;

        if (afkLook && !freecamOn) {
            float d = (8 + RNG.nextInt(20)) * (RNG.nextBoolean() ? 1 : -1);
            mc.player.setYaw(mc.player.getYaw() + d);
            mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + (RNG.nextFloat() - 0.5f) * 6f, -60f, 60f));
        }
        if (afkSwing) mc.player.swingHand(Hand.MAIN_HAND);
        if (afkJump && !freecamOn) {
            mc.options.jumpKey.setPressed(true);
            afkJumpRelease = now + 150;
        }
    }

    // ---------------- Freecam ----------------
    static void setFreecam(MinecraftClient mc, boolean on) {
        if (on == freecamOn) return;
        if (on) {
            if (mc.player == null) return;
            Vec3d lp = mc.player.getLerpedPos(1f);
            fcX = lp.x;
            fcY = lp.y + mc.player.getEyeHeight(mc.player.getPose());
            fcZ = lp.z;
            fcYaw = mc.player.getYaw();
            fcPitch = mc.player.getPitch();
            frozenYaw = fcYaw;
            frozenPitch = fcPitch;
            savedInput = mc.player.input;
            mc.player.input = new Input();          // the real player stands still while you fly around
            fcLastNs = System.nanoTime();
            fakeCam = new OtherClientPlayerEntity(mc.world, mc.player.getGameProfile());
            freecamOn = true;
            applyFreecamCamera(mc);
            mc.setCameraEntity(fakeCam);
        } else {
            freecamOn = false;
            if (mc.player != null) {
                if (savedInput != null) mc.player.input = savedInput;
                mc.setCameraEntity(mc.player);
            }
            savedInput = null;
            fakeCam = null;
        }
        msg(mc, "Freecam " + (freecamOn ? "ON" : "OFF"));
    }

    /** Moves the fake camera entity to the freecam position (called every frame from the HUD callback). */
    static void applyFreecamCamera(MinecraftClient mc) {
        if (fakeCam == null) return;
        // camera sits ~1.62 above the entity, so lower the entity by that much
        fakeCam.refreshPositionAndAngles(fcX, fcY - 1.62, fcZ, fcYaw, fcPitch);
    }

    /** Moves the freecam (WASD + mouse). Called every frame and every tick. */
    static void freecamFrame() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - fcLastNs) / 1e9);
        fcLastNs = now;

        // mouse movement turned the real player -> move that rotation over to the freecam
        float dyaw = mc.player.getYaw() - frozenYaw;
        float dpitch = mc.player.getPitch() - frozenPitch;
        if (dyaw != 0f || dpitch != 0f) {
            fcYaw += dyaw;
            fcPitch = MathHelper.clamp(fcPitch + dpitch, -90f, 90f);
            mc.player.setYaw(frozenYaw);
            mc.player.setPitch(frozenPitch);
        }

        if (mc.currentScreen != null) return;
        double yr = Math.toRadians(fcYaw), pr = Math.toRadians(fcPitch);
        double sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
        double mx = 0, my = 0, mz = 0;
        if (mc.options.forwardKey.isPressed()) { mx += -sy * cp; my += -sp; mz += cy * cp; }
        if (mc.options.backKey.isPressed())    { mx -= -sy * cp; my -= -sp; mz -= cy * cp; }
        if (mc.options.rightKey.isPressed())   { mx += -cy; mz += -sy; }
        if (mc.options.leftKey.isPressed())    { mx -= -cy; mz -= -sy; }
        if (mc.options.jumpKey.isPressed())    my += 1;
        if (mc.options.sneakKey.isPressed())   my -= 1;
        double len = Math.sqrt(mx * mx + my * my + mz * mz);
        if (len > 0) {
            double speed = freecamSpeed * (mc.options.sprintKey.isPressed() ? 3.0 : 1.0);
            fcX += mx / len * speed * dt;
            fcY += my / len * speed * dt;
            fcZ += mz / len * speed * dt;
        }
    }

    // ---------------- Block ESP scan (time sliced) ----------------
    private static void tickBlockEsp(MinecraftClient mc) {
        if (!blockEsp || mc.world == null || mc.player == null || espBlockMap.isEmpty()) {
            if (!blockHits.isEmpty()) blockHits = List.of();
            scanning = false;
            return;
        }
        if (!scanning) {
            if (scanCooldown > 0) { scanCooldown--; return; }
            scanChunks.clear();
            final int pcx = MathHelper.floor(mc.player.getX()) >> 4;
            final int pcz = MathHelper.floor(mc.player.getZ()) >> 4;
            int cr = (blockEspRange >> 4) + 1;
            for (int dx = -cr; dx <= cr; dx++) {
                for (int dz = -cr; dz <= cr; dz++) scanChunks.add(new int[]{pcx + dx, pcz + dz});
            }
            scanChunks.sort(Comparator.comparingInt(a -> (a[0] - pcx) * (a[0] - pcx) + (a[1] - pcz) * (a[1] - pcz)));
            scanBuf = new ArrayList<>();
            scanIdx = 0;
            scanning = true;
        }
        // Small time budget per tick keeps scanning from causing noticeable client-side stutter.
        long t0 = System.nanoTime();
        while (scanIdx < scanChunks.size() && System.nanoTime() - t0 < 1_000_000L) {
            int[] c = scanChunks.get(scanIdx++);
            scanChunk(mc, c[0], c[1]);
        }
        if (scanIdx >= scanChunks.size()) {
            blockHits = scanBuf;
            scanning = false;
            scanCooldown = 40;      // rescan about every 2 seconds to reduce repeated chunk work
        }
    }

    private static void scanChunk(MinecraftClient mc, int cx, int cz) {
        WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(cx, cz);
        if (chunk == null) return;
        ChunkSection[] secs = chunk.getSectionArray();
        int bottom = chunk.getBottomSectionCoord();
        int px = MathHelper.floor(mc.player.getX());
        int py = MathHelper.floor(mc.player.getY());
        int pz = MathHelper.floor(mc.player.getZ());
        int r = blockEspRange;
        for (int i = 0; i < secs.length; i++) {
            ChunkSection sec = secs[i];
            if (sec == null || sec.isEmpty()) continue;
            int baseY = (bottom + i) << 4;
            if (baseY > py + r || baseY + 15 < py - r) continue;
            if (!sec.hasAny(st -> espBlockMap.containsKey(st.getBlock()))) continue;
            // only walk the part of the section that is inside the range box
            int yLo = Math.max(0, py - r - baseY), yHi = Math.min(15, py + r - baseY);
            int xLo = Math.max(0, px - r - (cx << 4)), xHi = Math.min(15, px + r - (cx << 4));
            int zLo = Math.max(0, pz - r - (cz << 4)), zHi = Math.min(15, pz + r - (cz << 4));
            if (yLo > yHi || xLo > xHi || zLo > zHi) continue;
            for (int ly = yLo; ly <= yHi; ly++) {
                for (int lz = zLo; lz <= zHi; lz++) {
                    for (int lx = xLo; lx <= xHi; lx++) {
                        BlockState st = sec.getBlockState(lx, ly, lz);
                        Integer col = espBlockMap.get(st.getBlock());
                        if (col == null) continue;
                        int wx = (cx << 4) + lx, wy = baseY + ly, wz = (cz << 4) + lz;
                        if (Math.abs(wx - px) > r || Math.abs(wy - py) > r || Math.abs(wz - pz) > r) continue;
                        if (scanBuf.size() >= 1200) return;
                        scanBuf.add(new BlockHit(wx, wy, wz, col));
                    }
                }
            }
        }
    }

    static void tickFov(MinecraftClient mc) {
        float target = 1f;
        if (mc.player != null) {
            target = mc.player.getFovMultiplier(mc.options.getPerspective().isFirstPerson(),
                    mc.options.getFovEffectScale().getValue().floatValue());
        }
        lastFovMul = fovMul;
        fovMul += (target - fovMul) * 0.5f;
        fovMul = MathHelper.clamp(fovMul, 0.1f, 1.5f);
    }

    // ---------------- Main loop ----------------
    private void tick(MinecraftClient mc) {
        while (openKey.wasPressed()) {
            if (mc.currentScreen == null && mc.player != null) mc.setScreen(new ClickGui());
        }
        while (toggleKey.wasPressed()) setEnabled(mc, !enabled);
        while (freecamKey.wasPressed()) setFreecam(mc, !freecamOn);
        while (blockEspKey.wasPressed()) setBlockEsp(mc, !blockEsp);
        while (playerEspKey.wasPressed()) setPlayerEsp(mc, !playerEsp);
        while (nightKey.wasPressed()) setNightVision(mc, !nightVision);

        if (mc.player == null || mc.getNetworkHandler() == null || mc.interactionManager == null) {
            state = State.IDLE;
            lastTickAt = 0;
            if (mc.player == null) { freecamOn = false; savedInput = null; fakeCam = null; }
            handleReconnect(mc);
            return;
        }

        // ---- visual modules (work even when the sell macro is OFF) ----
        if (mc.world != null) {
            if (espDefaultsPending) { espDefaultsPending = false; applyPreset("storage"); }
            if (espMapDirty) rebuildEspMap();
        }
        // every module runs on its own: if one breaks it is switched off and the sell macro keeps running
        try { tickFov(mc); } catch (Throwable ex) { fovMul = 1f; lastFovMul = 1f; }
        try {
            if (freecamOn) { freecamFrame(); applyFreecamCamera(mc); }
        } catch (Throwable ex) {
            moduleFailed(mc, "Freecam", ex);
            try { setFreecam(mc, false); } catch (Throwable ignored) { freecamOn = false; }
        }
        try { tickNightVision(mc); } catch (Throwable ex) { nightVision = false; moduleFailed(mc, "Night Vision", ex); }
        try { tickAntiAfk(mc); } catch (Throwable ex) { antiAfk = false; moduleFailed(mc, "Anti AFK", ex); }
        try {
            tickBlockEsp(mc);
        } catch (Throwable ex) {
            blockEsp = false; scanning = false; blockHits = List.of();
            moduleFailed(mc, "Block ESP", ex);
        }

        // no-lag: drop the item entities on the client (works even when the macro is OFF)
        if (hideDrops && mc.world != null && mc.player.age % 5 == 0) {
            try { removeDroppedItems(mc); } catch (Throwable ex) { hideDrops = false; moduleFailed(mc, "Hide Drops", ex); }
        }

        // money from the sell menu: if chat did not report this sale within 3s, count the menu amount
        if (pendingGuiAmount > 0) {
            long ns = System.currentTimeMillis();
            if (ns - guiAmountAt >= 3000) {
                if (lastCountedAt < guiAmountAt) addSale(pendingGuiAmount, "menu: " + lastGuiMsg, ns);
                pendingGuiAmount = 0;
            }
        }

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
                sellWindowUntil = now + 12_000;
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
                    if (readSellMenu) {
                        double amt = readSellMenuAmount(handler, containerSize, target);
                        if (amt > 0) { pendingGuiAmount = amt; guiAmountAt = now; }
                    }
                    mc.interactionManager.clickSlot(handler.syncId, target, 0, SlotActionType.PICKUP, mc.player);
                }
                sellWindowUntil = now + 8_000;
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

    // =====================================================================
    //                        2D PROJECTION + ESP
    // =====================================================================
    // All ESP is drawn in screen space on the HUD layer. That makes it see through walls and keeps it
    // independent of Minecraft's world render pipeline (which changes almost every version).
    static final class View {
        double cx, cy, cz, fx, fy, fz, rx, rz, ux, uy, uz, tan, aspect;
        float yaw, pitch;
        int w, h;
    }

    static final View V = new View();
    static final double[] PO = new double[3];
    static int bx1, by1, bx2, by2;

    static boolean updateView(MinecraftClient mc, float tp) {
        if (mc.player == null || mc.world == null) return false;
        if (!freecamOn && !mc.options.getPerspective().isFirstPerson()) return false;
        if (freecamOn) {
            V.cx = fcX; V.cy = fcY; V.cz = fcZ;
            V.yaw = fcYaw; V.pitch = fcPitch;
        } else {
            Vec3d lp = mc.player.getLerpedPos(tp);
            V.cx = lp.x;
            V.cy = lp.y + mc.player.getEyeHeight(mc.player.getPose());
            V.cz = lp.z;
            V.yaw = mc.player.getYaw(tp);
            V.pitch = mc.player.getPitch(tp);
        }
        double yr = Math.toRadians(V.yaw), pr = Math.toRadians(V.pitch);
        double sy = Math.sin(yr), cy = Math.cos(yr), sp = Math.sin(pr), cp = Math.cos(pr);
        V.fx = -sy * cp; V.fy = -sp; V.fz = cy * cp;
        V.rx = -cy; V.rz = -sy;
        V.ux = -sy * sp; V.uy = cp; V.uz = cy * sp;
        double fov = mc.options.getFov().getValue() * (double) MathHelper.lerp(tp, lastFovMul, fovMul);
        V.tan = Math.tan(Math.toRadians(fov) / 2.0);
        V.w = mc.getWindow().getScaledWidth();
        V.h = mc.getWindow().getScaledHeight();
        V.aspect = (double) V.w / (double) V.h;
        return true;
    }

    /** World point -> GUI-scaled screen point. Returns false when the point is behind the camera. */
    static boolean project(double x, double y, double z) {
        double dx = x - V.cx, dy = y - V.cy, dz = z - V.cz;
        double zc = dx * V.fx + dy * V.fy + dz * V.fz;
        if (zc < 0.05) return false;
        double xc = dx * V.rx + dz * V.rz;
        double yc = dx * V.ux + dy * V.uy + dz * V.uz;
        PO[0] = (xc / (zc * V.tan * V.aspect) * 0.5 + 0.5) * V.w;
        PO[1] = (0.5 - yc / (zc * V.tan) * 0.5) * V.h;
        PO[2] = zc;
        return true;
    }

    /** Projects the 8 corners of a box and stores the 2D bounding rectangle in bx1..by2. */
    static boolean projectBox(double x1, double y1, double z1, double x2, double y2, double z2) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            double x = (i & 1) == 0 ? x1 : x2;
            double y = (i & 2) == 0 ? y1 : y2;
            double z = (i & 4) == 0 ? z1 : z2;
            if (!project(x, y, z)) return false;
            if (PO[0] < minX) minX = PO[0];
            if (PO[0] > maxX) maxX = PO[0];
            if (PO[1] < minY) minY = PO[1];
            if (PO[1] > maxY) maxY = PO[1];
        }
        bx1 = (int) Math.floor(minX);
        by1 = (int) Math.floor(minY);
        bx2 = (int) Math.ceil(maxX);
        by2 = (int) Math.ceil(maxY);
        return true;
    }

    static void drawBox2D(DrawContext c, int x1, int y1, int x2, int y2, int color, boolean fill, int th) {
        if (x2 < 0 || y2 < 0 || x1 > V.w || y1 > V.h) return;
        if (x2 - x1 > 4000 || y2 - y1 > 4000) return;
        if (x2 - x1 < 2) x2 = x1 + 2;
        if (y2 - y1 < 2) y2 = y1 + 2;
        if (fill) c.fill(x1, y1, x2, y2, (color & 0x00FFFFFF) | 0x2A000000);
        c.fill(x1, y1, x2, y1 + th, color);
        c.fill(x1, y2 - th, x2, y2, color);
        c.fill(x1, y1, x1 + th, y2, color);
        c.fill(x2 - th, y1, x2, y2, color);
    }

    private void drawBlocks(DrawContext ctx) {
        double maxSq = (double) blockEspRange * blockEspRange * 1.3;
        int drawn = 0;
        for (BlockHit h : blockHits) {
            if (drawn >= 500) break;                          // hard cap per frame to protect FPS
            double dx = h.x() + 0.5 - V.cx, dy = h.y() + 0.5 - V.cy, dz = h.z() + 0.5 - V.cz;
            if (dx * dx + dy * dy + dz * dz > maxSq) continue;
            // cheap test first: project only the centre and skip anything that is off screen
            if (!project(h.x() + 0.5, h.y() + 0.5, h.z() + 0.5)) continue;
            int margin = Math.max(60, (int) (V.h / (PO[2] * V.tan) * 0.9));
            if (PO[0] < -margin || PO[0] > V.w + margin || PO[1] < -margin || PO[1] > V.h + margin) continue;
            if (!projectBox(h.x(), h.y(), h.z(), h.x() + 1, h.y() + 1, h.z() + 1)) continue;
            drawBox2D(ctx, bx1, by1, bx2, by2, h.color() | 0xFF000000, blockEspFill, 1);
            drawn++;
        }
    }

    private void drawPlayers(DrawContext ctx, MinecraftClient mc, float tp) {
        var tr = mc.textRenderer;
        for (var p : mc.world.getPlayers()) {
            boolean self = p == mc.player;
            if (self && !freecamOn) continue;
            if (p.isRemoved()) continue;
            Vec3d lp = p.getLerpedPos(tp);
            double w = p.getWidth() / 2.0, h = p.getHeight();
            double dx = lp.x - V.cx, dy = lp.y + h / 2.0 - V.cy, dz = lp.z - V.cz;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (playerEsp && projectBox(lp.x - w, lp.y, lp.z - w, lp.x + w, lp.y + h, lp.z + w)) {
                drawBox2D(ctx, bx1, by1, bx2, by2, playerEspColor | 0xFF000000, playerEspFill, 2);
            }
            if (nameTags && !self && dist <= tagMaxDist) drawTag(ctx, tr, p, lp, h, dist);
        }
    }

    /** Big, solid name tag: always the same size on screen, dark background, coloured border, health bar. */
    private void drawTag(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, PlayerEntity p,
                         Vec3d lp, double h, double dist) {
        if (!project(lp.x, lp.y + h + 0.25, lp.z)) return;
        float sx = (float) PO[0], sy = (float) PO[1];
        if (sx < -200 || sx > V.w + 200 || sy < -50 || sy > V.h + 50) return;

        float hp = p.getHealth() + p.getAbsorptionAmount();
        float max = Math.max(1f, p.getMaxHealth());
        float frac = MathHelper.clamp(hp / max, 0f, 1f);
        final int hcol = frac > 0.6f ? 0x55FF55 : frac > 0.3f ? 0xFFFF55 : 0xFF5555;

        MutableText t = Text.literal(p.getName().getString()).formatted(Formatting.BOLD);
        if (tagHealth) {
            t.append(Text.literal("  " + (Math.round(hp * 10f) / 10f) + " HP")
                    .styled(s -> s.withColor(hcol)));
        }
        if (tagDist) {
            t.append(Text.literal("  " + (int) dist + "m").styled(s -> s.withColor(0x7FD6FF)));
        }

        float scale = tagScale / 100f;
        int tw = tr.getWidth(t);
        int padX = 4, padY = 3;
        int boxW = tw + padX * 2, boxH = 9 + padY * 2 + 3;
        int x1 = -boxW / 2, y1 = -boxH - 3;

        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(sx, sy);
        ctx.getMatrices().scale(scale, scale);
        ctx.fill(x1 - 1, y1 - 1, x1 + boxW + 1, y1 + boxH + 1, tagColor | 0xFF000000);   // border
        ctx.fill(x1, y1, x1 + boxW, y1 + boxH, 0xF0000000);                              // solid background
        ctx.drawTextWithShadow(tr, t, x1 + padX, y1 + padY, 0xFFFFFFFF);
        ctx.fill(x1, y1 + boxH - 3, x1 + boxW, y1 + boxH, 0xFF2A2A2A);                   // health bar track
        ctx.fill(x1, y1 + boxH - 3, x1 + (int) (boxW * frac), y1 + boxH, 0xFF000000 | hcol);
        ctx.getMatrices().popMatrix();
    }

    private void renderEsp(DrawContext ctx, MinecraftClient mc, float tp) {
        if (!blockEsp && !playerEsp && !nameTags) return;
        if (!updateView(mc, tp)) return;
        if (blockEsp) drawBlocks(ctx);
        if (playerEsp || nameTags) drawPlayers(ctx, mc, tp);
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
        try {
            if (freecamOn && mc.player != null) { freecamFrame(); applyFreecamCamera(mc); }   // smooth per-frame update
        } catch (Throwable ex) {
            moduleFailed(mc, "Freecam", ex);
            try { setFreecam(mc, false); } catch (Throwable ignored) { freecamOn = false; }
        }
        if (mc.options.hudHidden || mc.player == null) return;

        // ESP / name tags (independent of the sell macro)
        try {
            renderEsp(ctx, mc, tc.getTickProgress(false));
        } catch (Throwable ex) {
            blockEsp = false; playerEsp = false; nameTags = false;
            moduleFailed(mc, "ESP", ex);
        }

        if (!showHud || !enabled) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        if (hudLines == null || now - hudBuiltAt >= 200) {
            String since = startClock == 0 ? "--" : startText();
            double t = currentTps();
            int ping = getPing(mc);
            hudIp = "IP: " + serverIp(mc);

            List<HudLine> built = new ArrayList<>();
            built.add(new HudLine(statusText(mc), WHITE));
            built.add(new HudLine("Profile: " + PROFILE_NAMES[activeProfile], AQUA));
            built.add(new HudLine("Cycles: " + sellCount, GRAY));
            built.add(new HudLine("Started: " + since, GRAY));
            built.add(new HudLine("Runtime: " + fmtTime(currentRunMs()), GRAY));
            built.add(new HudLine("Sold: " + fmtMoney(totalMoney), GOLD));
            built.add(new HudLine("Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--"), GOLD));
            built.add(new HudLine("Avg: " + avgPerHour(), GOLD));
            built.add(new HudLine("Ping: " + (ping < 0 ? "--" : ping + "ms"), pingColor(ping)));
            built.add(new HudLine("TPS: " + (t < 0 ? "--" : String.format("%.1f", t)), tpsColor(t)));
            built.add(new HudLine(autoHome ? "Home in: " + fmtTime(nextHome - now) : "Home: OFF", GRAY));
            built.add(new HudLine(autoPay ? "Pay in: " + fmtTime(nextPay - now) : "Pay: OFF", GRAY));
            built.add(new HudLine("Reconnects: " + reconnectAttempts, GRAY));

            hudLines = built;
            hudBuiltAt = now;
        }
        List<HudLine> lines = hudLines;

        // no background box and no side bar - text only
        ctx.drawTextWithShadow(tr, "WATATAPS", 6, 6, GREEN);
        ctx.drawTextWithShadow(tr, hudIp, 6, 18, AQUA);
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
            mc.player.sendMessage(Text.literal("[WATATAPS] " + (enabled ? "ON" : "OFF")), true);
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
    //                      CLICK GUI  (panel style)
    // =====================================================================
    // Left click  = toggle a module
    // Right click = open / close its settings
    // Mouse wheel = scroll a panel
    public static class ClickGui extends Screen {
        static final int ACCENT = 0xFF58C4FF, ACCENT_DIM = 0xFF245A78, BORDER = 0xFF23272F,
                PANEL_BG = 0xEE0B0D11, HEADER_BG = 0xF010141A, ROW_HOVER = 0x28FFFFFF, SET_BG = 0x66000000,
                TXT = 0xFFE8EAED, TXT_DIM = 0xFF8B919B, OFF_BG = 0xFF30343C;
        static final int ROW_H = 14, HDR_H = 18;

        // ---------- model ----------
        static abstract class Setting {
            final String name;
            Setting(String n) { name = n; }
        }

        static final class BoolS extends Setting {
            final BooleanSupplier get;
            final Consumer<Boolean> set;
            BoolS(String n, BooleanSupplier g, Consumer<Boolean> s) { super(n); get = g; set = s; }
        }

        static final class IntS extends Setting {
            final int min, max;
            final boolean log;
            final IntSupplier get;
            final IntConsumer set;
            final IntFunction<String> fmt;
            IntS(String n, int min, int max, boolean log, IntSupplier g, IntConsumer s, IntFunction<String> f) {
                super(n);
                this.min = min; this.max = max; this.log = log; get = g; set = s; fmt = f;
            }
        }

        static final class TextS extends Setting {
            final Supplier<String> get;
            final Consumer<String> set;
            final int max;
            TextS(String n, Supplier<String> g, Consumer<String> s, int max) { super(n); get = g; set = s; this.max = max; }
        }

        static final class BtnS extends Setting {
            final Supplier<String> label;
            final Runnable run;
            BtnS(String n, Supplier<String> l, Runnable r) { super(n); label = l; run = r; }
        }

        static final class LabelS extends Setting {
            final Supplier<String> text;
            final IntSupplier color;     // optional swatch
            LabelS(Supplier<String> t, IntSupplier c) { super(""); text = t; color = c; }
        }

        /** Small section title inside a module's settings (only for organising the menu). */
        static final class HeaderS extends Setting {
            HeaderS(String n) { super(n); }
        }

        static final class Mod {
            final String name;
            final BooleanSupplier on;
            final Consumer<Boolean> toggle;
            final Runnable action;
            final List<Setting> settings = new ArrayList<>();
            boolean open = false;
            Mod(String n, BooleanSupplier on, Consumer<Boolean> toggle, Runnable action) {
                name = n; this.on = on; this.toggle = toggle; this.action = action;
            }
        }

        static final class Panel {
            final String title;
            final List<Mod> mods = new ArrayList<>();
            int scroll = 0, x, w, y1, y2;
            Panel(String t) { title = t; }
        }

        record Hit(int x1, int y1, int x2, int y2, IntConsumer click, IntS slider) {}
        record BlockInfo(String id, String name, String lower) {}

        // ---------- builders ----------
        static void addItems(Mod m, Object[] items) {
            for (Object o : items) {
                if (o instanceof Setting s) m.settings.add(s);
                else if (o instanceof List<?> l) { for (Object e : l) m.settings.add((Setting) e); }
            }
        }

        static Mod mod(String name, BooleanSupplier on, Consumer<Boolean> toggle, Object... items) {
            Mod m = new Mod(name, on, toggle, null);
            addItems(m, items);
            return m;
        }

        static Mod actionMod(String name, Runnable action, Object... items) {
            Mod m = new Mod(name, null, null, action);
            addItems(m, items);
            return m;
        }

        static Mod settingsMod(String name, Object... items) {
            Mod m = new Mod(name, null, null, null);
            addItems(m, items);
            return m;
        }

        static IntS num(String name, int min, int max, boolean log, IntSupplier g, IntConsumer s, IntFunction<String> f) {
            return new IntS(name, min, max, log, g, s, f);
        }

        static BoolS bool(String name, BooleanSupplier g, Consumer<Boolean> s) { return new BoolS(name, g, s); }

        static TextS text(String name, Supplier<String> g, Consumer<String> s, int max) { return new TextS(name, g, s, max); }

        static LabelS label(Supplier<String> t) { return new LabelS(t, null); }

        static HeaderS header(String name) { return new HeaderS(name); }

        static List<Setting> color(String name, IntSupplier g, IntConsumer s) {
            List<Setting> l = new ArrayList<>();
            l.add(new LabelS(() -> name + ": " + String.format("#%06X", g.getAsInt() & 0xFFFFFF), g));
            l.add(num("R", 0, 255, false, () -> (g.getAsInt() >> 16) & 255,
                    v -> s.accept(0xFF000000 | (v << 16) | (g.getAsInt() & 0xFFFF)), v -> "" + v));
            l.add(num("G", 0, 255, false, () -> (g.getAsInt() >> 8) & 255,
                    v -> s.accept(0xFF000000 | (g.getAsInt() & 0xFF0000) | (v << 8) | (g.getAsInt() & 0xFF)), v -> "" + v));
            l.add(num("B", 0, 255, false, () -> g.getAsInt() & 255,
                    v -> s.accept(0xFF000000 | (g.getAsInt() & 0xFFFF00) | v), v -> "" + v));
            return l;
        }

        static BtnS keyBtn(String name, Supplier<KeyBinding> kb) {
            return new BtnS(name,
                    () -> listeningKey == kb.get() ? "> press a key <" : name + ": " + keyName(kb.get()),
                    () -> listeningKey = kb.get());
        }

        // ---------- shared state ----------
        static List<Panel> panels = null;
        static KeyBinding listeningKey = null;
        static boolean pendingOpenPicker = false;

        static List<BlockInfo> ALL_BLOCKS = null;
        static boolean selOnly = false;

        static final IntS PICK_R = new IntS("R", 0, 255, false, () -> (pickerColor >> 16) & 255,
                v -> pickerColor = 0xFF000000 | (v << 16) | (pickerColor & 0xFFFF), v -> "" + v);
        static final IntS PICK_G = new IntS("G", 0, 255, false, () -> (pickerColor >> 8) & 255,
                v -> pickerColor = 0xFF000000 | (pickerColor & 0xFF0000) | (v << 8) | (pickerColor & 0xFF), v -> "" + v);
        static final IntS PICK_B = new IntS("B", 0, 255, false, () -> pickerColor & 255,
                v -> pickerColor = 0xFF000000 | (pickerColor & 0xFFFF00) | v, v -> "" + v);

        static List<Panel> build() {
            List<Panel> ps = new ArrayList<>();

            // ===== AUTO SELL =====
            // 1) Auto Sell (on/off + the 4 main controls)  2) Sell Options  3) Timing  4) Presets
            Panel sell = new Panel("AUTO SELL");
            Mod autoSell = mod("Auto Sell", () -> enabled, v -> setEnabled(mc(), v),
                    header("Basics"),
                    label(() -> statusText(mc())),
                    text("Sell command", () -> command, s -> command = s.replaceFirst("^/", "").trim(), 64),
                    num("Sell at slots", 1, 36, false, () -> requiredSlots, v -> requiredSlots = v, v -> v + "/36"),
                    num("Items per batch", 1, 10, false, () -> itemsPerBatch,
                            v -> { itemsPerBatch = v; profBatch[activeProfile] = v; }, v -> "" + v),
                    num("Place delay", 1, 10_000, true, () -> placeDelayMs,
                            v -> { placeDelayMs = v; profDelay[activeProfile] = v; }, v -> fmtPause(v)));
            autoSell.open = true;
            sell.mods.add(autoSell);

            sell.mods.add(settingsMod("Sell Options",
                    header("Inventory"),
                    bool("Wait for full inv", () -> requireFullInv, v -> requireFullInv = v),
                    bool("Sell until empty", () -> sellUntilEmpty, v -> sellUntilEmpty = v),
                    bool("Only if has items", () -> onlyWhenInvHasItems, v -> onlyWhenInvHasItems = v),
                    bool("Include hotbar", () -> includeHotbar, v -> includeHotbar = v),
                    header("Picking"),
                    bool("Random pick", () -> randomPick, v -> randomPick = v),
                    header("Safety"),
                    bool("Pause if screen open", () -> pauseWhenScreenOpen, v -> pauseWhenScreenOpen = v),
                    num("Stuck limit", 1, 20, false, () -> stuckLimit, v -> stuckLimit = v, v -> v + " batches"),
                    header("Confirm button"),
                    text("Confirm names", () -> confirmKeyword, s -> confirmKeyword = s, 128)));

            sell.mods.add(settingsMod("Timing",
                    header("Between sells"),
                    num("Min pause", 1, 1_000_000, true, () -> minPauseMs, v -> minPauseMs = v, v -> fmtPause(v)),
                    num("Max pause", 1, 1_000_000, true, () -> maxPauseMs, v -> maxPauseMs = v, v -> fmtPause(v)),
                    header("Inside sell menu"),
                    num("Confirm delay", 1, 5_000, true, () -> confirmDelayMs, v -> confirmDelayMs = v, v -> fmtPause(v)),
                    num("Close delay", 1, 5_000, true, () -> closeDelayMs, v -> closeDelayMs = v, v -> fmtPause(v))));

            List<Setting> presetItems = new ArrayList<>();
            presetItems.add(header("Active preset"));
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                presetItems.add(bool(PROFILE_NAMES[i], () -> activeProfile == idx, v -> { if (v) applyProfile(idx); }));
            }
            for (int i = 0; i < PROFILE_NAMES.length; i++) {
                final int idx = i;
                presetItems.add(header(PROFILE_NAMES[i] + " speed"));
                presetItems.add(num("Items per batch", 1, 10, false, () -> profBatch[idx],
                        v -> { profBatch[idx] = v; if (activeProfile == idx) itemsPerBatch = v; }, v -> "" + v));
                presetItems.add(num("Place delay", 1, 10_000, true, () -> profDelay[idx],
                        v -> { profDelay[idx] = v; if (activeProfile == idx) placeDelayMs = v; }, v -> fmtPause(v)));
            }
            sell.mods.add(settingsMod("Presets", presetItems));
            ps.add(sell);

            // ===== AUTOMATION =====
            Panel auto = new Panel("AUTOMATION");
            auto.mods.add(mod("Auto Reconnect", () -> autoReconnect, v -> autoReconnect = v,
                    num("Retry every", 1, 120, false, () -> reconnectDelaySec, v -> reconnectDelaySec = v, v -> v + "s")));
            auto.mods.add(mod("Auto Home", () -> autoHome, v -> {
                        autoHome = v;
                        nextHome = System.currentTimeMillis() + homeIntervalMin * 60_000L;
                    },
                    num("Every", 1, 120, false, () -> homeIntervalMin, v -> homeIntervalMin = v, v -> v + " min"),
                    text("Home command", () -> homeCommand, s -> homeCommand = s.replaceFirst("^/", "").trim(), 64),
                    num("Pause after", 0, 30, false, () -> homeWaitSec, v -> homeWaitSec = v, v -> v + "s")));
            auto.mods.add(mod("Auto Pay", () -> autoPay, v -> {
                        autoPay = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    },
                    num("Pay every", 1, 1000, true, () -> payIntervalMin, v -> {
                        payIntervalMin = v;
                        nextPay = System.currentTimeMillis() + payIntervalMin * 60_000L;
                    }, v -> v >= 60 ? (v / 60) + "h " + (v % 60) + "m" : v + " min"),
                    text("Pay command", () -> payCommand, s -> payCommand = s.replaceFirst("^/", "").trim(), 100)));
            auto.mods.add(mod("Anti AFK", () -> antiAfk, v -> { antiAfk = v; afkNext = 0; },
                    num("Interval", 5, 300, false, () -> afkIntervalSec, v -> afkIntervalSec = v, v -> v + "s"),
                    bool("Look around", () -> afkLook, v -> afkLook = v),
                    bool("Swing arm", () -> afkSwing, v -> afkSwing = v),
                    bool("Jump", () -> afkJump, v -> afkJump = v)));
            ps.add(auto);

            // ===== RENDER =====
            Panel render = new Panel("VISUALS");
            render.mods.add(mod("Block ESP", () -> blockEsp, v -> setBlockEsp(mc(), v),
                    new BtnS("Select blocks", () -> "Select blocks (" + espBlocks.size() + ")", () -> pendingOpenPicker = true),
                    num("Range", 8, 128, false, () -> blockEspRange, v -> { blockEspRange = v; scanCooldown = 0; scanning = false; },
                            v -> v + " blocks"),
                    bool("Fill boxes", () -> blockEspFill, v -> blockEspFill = v)));
            render.mods.add(mod("Player ESP", () -> playerEsp, v -> setPlayerEsp(mc(), v),
                    bool("Fill boxes", () -> playerEspFill, v -> playerEspFill = v),
                    color("Colour", () -> playerEspColor, v -> playerEspColor = v)));
            render.mods.add(mod("Name Tags", () -> nameTags, v -> nameTags = v,
                    num("Size", 50, 400, false, () -> tagScale, v -> tagScale = v, v -> v + "%"),
                    num("Max distance", 16, 512, false, () -> tagMaxDist, v -> tagMaxDist = v, v -> v + "m"),
                    bool("Show health", () -> tagHealth, v -> tagHealth = v),
                    bool("Show distance", () -> tagDist, v -> tagDist = v),
                    color("Border", () -> tagColor, v -> tagColor = v)));
            render.mods.add(mod("Night Vision", () -> nightVision, v -> setNightVision(mc(), v),
                    num("Strength", 1, 1000, true, () -> nvPercent, v -> nvPercent = v, v -> v + "%")));
            render.mods.add(mod("Freecam", () -> freecamOn, v -> setFreecam(mc(), v),
                    num("Speed", 1, 300, false, () -> freecamSpeed, v -> freecamSpeed = v, v -> v + " b/s"),
                    label(() -> "WASD move, Space up"),
                    label(() -> "Shift down, Ctrl fast")));
            ps.add(render);

            // ===== CLIENT =====
            Panel client = new Panel("SETTINGS");
            client.mods.add(mod("HUD", () -> showHud, v -> showHud = v));
            client.mods.add(mod("Hide Drops", () -> hideDrops, v -> hideDrops = v));
            client.mods.add(mod("Hide Explosions", () -> hideExplosions, v -> hideExplosions = v));
            client.mods.add(actionMod("Reset Stats", ThirdyAutoSellClient::resetStats));
            client.mods.add(settingsMod("Keybinds",
                    keyBtn("Menu", () -> openKey),
                    keyBtn("Auto sell", () -> toggleKey),
                    keyBtn("Freecam", () -> freecamKey),
                    keyBtn("Block ESP", () -> blockEspKey),
                    keyBtn("Player ESP", () -> playerEspKey),
                    keyBtn("Night vision", () -> nightKey),
                    new BtnS("Reset keys", () -> "Reset to default", () -> {
                        rebind(openKey, GLFW.GLFW_KEY_RIGHT_SHIFT);
                        rebind(toggleKey, GLFW.GLFW_KEY_RIGHT_CONTROL);
                        rebind(freecamKey, GLFW.GLFW_KEY_Z);
                        rebind(blockEspKey, GLFW.GLFW_KEY_X);
                        rebind(playerEspKey, GLFW.GLFW_KEY_C);
                        rebind(nightKey, GLFW.GLFW_KEY_N);
                        listeningKey = null;
                    })));
            client.mods.add(actionMod("Save Config", ThirdyAutoSellClient::saveConfig));
            ps.add(client);

            // ===== INFO =====
            Panel info = new Panel("INFO");
            Mod stats = settingsMod("Live Stats",
                    new LabelS(() -> "Sold: " + fmtMoney(totalMoney), () -> GOLD),
                    label(() -> "Avg: " + avgPerHour()),
                    label(() -> "Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--")),
                    label(() -> "Cycles: " + sellCount),
                    label(() -> "Runtime: " + fmtTime(currentRunMs())),
                    label(() -> "Ping: " + (getPing(mc()) < 0 ? "--" : getPing(mc()) + " ms")),
                    label(() -> "TPS: " + (currentTps() < 0 ? "--" : String.format("%.1f", currentTps()))),
                    label(() -> "Profile: " + PROFILE_NAMES[activeProfile]),
                    label(() -> "Status: " + statusText(mc())),
                    label(() -> "Server: " + serverIp(mc())));
            stats.open = true;
            info.mods.add(stats);
            info.mods.add(settingsMod("Money Tracker",
                    header("Counting"),
                    text("Money keywords", () -> moneyKeyword, s -> moneyKeyword = s, 128),
                    text("Ignore words", () -> moneyIgnore, s -> moneyIgnore = s, 128),
                    bool("Count action bar", () -> countActionBar, v -> countActionBar = v),
                    bool("Need $ symbol", () -> moneyNeedSymbol, v -> moneyNeedSymbol = v),
                    bool("Read sell menu total", () -> readSellMenu, v -> readSellMenu = v),
                    header("Result"),
                    label(() -> "Counted: " + fmtMoney(totalMoney) + " (" + moneyHits + ")"),
                    label(() -> "Last sale: " + (lastSale > 0 ? fmtMoney(lastSale) : "--")),
                    header("Debug"),
                    label(() -> "Counted msg: " + lastMoneyMsg),
                    label(() -> "Menu: " + lastGuiMsg),
                    label(() -> "Missed: " + lastDollarMsg),
                    label(() -> "Seen 1: " + seenLine(0)),
                    label(() -> "Seen 2: " + seenLine(1)),
                    label(() -> "Seen 3: " + seenLine(2))));
            ps.add(info);

            return ps;
        }

        // ---------- instance state ----------
        private final Map<TextS, TextFieldWidget> fields = new HashMap<>();
        private final List<Hit> hits = new ArrayList<>();
        private IntS dragSlider = null;
        private int dragX1, dragX2;
        private int clipY1, clipY2;

        private boolean pickerOpen = false;
        private TextFieldWidget menuSearch;
        private TextFieldWidget pickerSearch;
        private final List<BlockInfo> filtered = new ArrayList<>();
        private String lastQ = null;
        private boolean lastSelOnly = false;
        private int pickerScroll = 0;
        private int ox, oy, ow, oh;

        public ClickGui() { super(Text.literal("WATATAPS")); }

        @Override
        protected void init() {
            if (panels == null) panels = build();
            fields.clear();

            menuSearch = new TextFieldWidget(textRenderer, 0, 0, 220, 16, Text.empty());
            menuSearch.setMaxLength(48);
            menuSearch.setPlaceholder(Text.literal("Search modules/settings..."));
            menuSearch.visible = true;
            addSelectableChild(menuSearch);

            pickerSearch = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.empty());
            pickerSearch.setMaxLength(40);
            pickerSearch.setPlaceholder(Text.literal("Search blocks..."));
            pickerSearch.visible = false;
            addSelectableChild(pickerSearch);
        }

        @Override
        public boolean shouldPause() { return false; }

        // ---------- helpers ----------
        private TextFieldWidget fieldFor(TextS s) {
            TextFieldWidget f = fields.get(s);
            if (f == null) {
                f = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.empty());
                f.setMaxLength(s.max);
                f.setText(s.get.get());
                f.setChangedListener(s.set::accept);
                addSelectableChild(f);
                fields.put(s, f);
            }
            return f;
        }

        private void addHit(int x1, int y1, int x2, int y2, IntConsumer click, IntS slider) {
            y1 = Math.max(y1, clipY1);
            y2 = Math.min(y2, clipY2);
            if (y2 <= y1) return;
            hits.add(new Hit(x1, y1, x2, y2, click, slider));
        }

        private static double toT(IntS s, int v) {
            v = MathHelper.clamp(v, s.min, s.max);
            if (s.log) {
                double lo = Math.log10(s.min), hi = Math.log10(s.max);
                return (Math.log10(v) - lo) / (hi - lo);
            }
            return (v - s.min) / (double) (s.max - s.min);
        }

        private void applySlider(double mouseX) {
            if (dragSlider == null) return;
            IntS s = dragSlider;
            double t = MathHelper.clamp((mouseX - dragX1) / (double) Math.max(1, dragX2 - dragX1), 0.0, 1.0);
            int v;
            if (s.log) {
                double lo = Math.log10(s.min), hi = Math.log10(s.max);
                v = (int) Math.round(Math.pow(10, lo + t * (hi - lo)));
            } else {
                v = s.min + (int) Math.round(t * (s.max - s.min));
            }
            s.set.accept(MathHelper.clamp(v, s.min, s.max));
        }

        private static int rowH(Setting s) {
            if (s instanceof TextS) return 25;
            if (s instanceof LabelS) return 13;
            if (s instanceof HeaderS) return 14;
            return ROW_H;
        }

        private boolean panelMatches(Panel p, String q) {
            return q.isEmpty() || p.title.toLowerCase(Locale.ROOT).contains(q);
        }

        private boolean settingMatches(Setting s, String q) {
            if (q.isEmpty()) return true;
            if (s.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            if (s instanceof LabelS l) {
                try { return l.text.get().toLowerCase(Locale.ROOT).contains(q); }
                catch (Throwable ignored) { return false; }
            }
            return false;
        }

        private boolean moduleMatches(Mod m, String q) {
            if (q.isEmpty() || m.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            for (Setting s : m.settings) if (settingMatches(s, q)) return true;
            return false;
        }

        private boolean showSetting(Mod m, Setting s, String q) {
            if (q.isEmpty()) return m.open;
            if (m.name.toLowerCase(Locale.ROOT).contains(q)) return true;
            return settingMatches(s, q);
        }

        private int measure(Panel p, String q) {
            int h = 0;
            for (Mod m : p.mods) {
                if (!panelMatches(p, q) && !moduleMatches(m, q)) continue;
                h += ROW_H;
                if (q.isEmpty() ? m.open : true) {
                    for (Setting s : m.settings) {
                        if (showSetting(m, s, q)) h += rowH(s);
                    }
                }
            }
            return h;
        }

        private void drawSwitch(DrawContext ctx, int x, int y, boolean on) {
            ctx.fill(x, y, x + 16, y + 8, on ? ACCENT_DIM : OFF_BG);
            ctx.fill(on ? x + 9 : x + 1, y + 1, on ? x + 15 : x + 7, y + 7, on ? ACCENT : 0xFF7A808A);
        }

        private void drawSlider(DrawContext ctx, IntS s, int x1, int y1, int x2, int y2) {
            int v = s.get.getAsInt();
            double t = toT(s, v);
            ctx.fill(x1, y1, x2, y2, OFF_BG);
            ctx.fill(x1, y1, x1 + (int) Math.round((x2 - x1) * t), y2, ACCENT_DIM);
            String txt = textRenderer.trimToWidth(s.name + ": " + s.fmt.apply(v), x2 - x1 - 4);
            ctx.drawTextWithShadow(textRenderer, txt, x1 + 3, y1 + (y2 - y1 - 8) / 2 + 1, TXT);
            addHit(x1, y1, x2, y2, null, s);
        }

        // ---------- rendering ----------
        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            ctx.fill(0, 0, width, height, 0x88000000);
            hits.clear();
            for (TextFieldWidget f : fields.values()) f.visible = false;
            pickerSearch.visible = false;

            if (pendingOpenPicker) { pendingOpenPicker = false; openPicker(); }

            // Header + quick search. Search accepts module names and setting names.
            ctx.drawTextWithShadow(textRenderer, Text.literal("WATATAPS").formatted(Formatting.BOLD), 10, 5, ACCENT);
            ctx.drawTextWithShadow(textRenderer, enabled ? "RUNNING" : "STOPPED", 10, 17, enabled ? GREEN : RED);

            menuSearch.visible = !pickerOpen;
            if (!pickerOpen) {
                int searchWidth = Math.min(300, Math.max(150, width - 210));
                menuSearch.setX(150);
                menuSearch.setY(5);
                menuSearch.setWidth(searchWidth);
                ctx.fill(147, 3, 151 + searchWidth, 23, BORDER);
                menuSearch.render(ctx, mx, my, delta);
            }

            drawPanels(ctx, mx, my);

            if (pickerOpen) {
                hits.clear();
                for (TextFieldWidget f : fields.values()) f.visible = false;
                drawPicker(ctx, mx, my);
            }

            String hint = pickerOpen
                    ? "Click = select / unselect   |   Right click a selected block = set colour   |   ESC = back"
                    : "Left click = toggle   |   Right click = settings   |   Wheel = scroll   |   ESC = close";
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(hint, width - 20), 10, height - 12, TXT_DIM);
        }

        private void drawPanels(DrawContext ctx, int mx, int my) {
            String q = menuSearch.getText().trim().toLowerCase(Locale.ROOT);
            List<Panel> visiblePanels = new ArrayList<>();
            for (Panel p : panels) {
                boolean hasMatch = panelMatches(p, q);
                if (!hasMatch) {
                    for (Mod m : p.mods) {
                        if (moduleMatches(m, q)) { hasMatch = true; break; }
                    }
                }
                if (hasMatch) visiblePanels.add(p);
            }

            int n = visiblePanels.size();
            if (n == 0) {
                ctx.drawTextWithShadow(textRenderer, "No matching modules/settings found", 12, 42, TXT_DIM);
                return;
            }

            int gap = 6;
            int pw = MathHelper.clamp((width - 12 - gap * (n - 1)) / n, 84, 180);
            int total = n * pw + (n - 1) * gap;
            int sx = (width - total) / 2;
            int top = 30;
            int maxView = Math.max(40, height - top - HDR_H - 24);

            for (int i = 0; i < n; i++) {
                Panel p = visiblePanels.get(i);
                int x = sx + i * (pw + gap);
                int content = measure(p, q);
                int view = Math.min(content, maxView);
                int maxScroll = Math.max(0, content - view);
                p.scroll = MathHelper.clamp(p.scroll, 0, maxScroll);
                int vy1 = top + HDR_H, vy2 = vy1 + view;
                p.x = x; p.w = pw; p.y1 = top; p.y2 = vy2;

                ctx.fill(x - 1, top - 1, x + pw + 1, vy2 + 1, BORDER);
                ctx.fill(x, top, x + pw, vy2, PANEL_BG);
                ctx.fill(x, top, x + pw, top + HDR_H, HEADER_BG);
                ctx.fill(x, top + HDR_H - 1, x + pw, top + HDR_H, BORDER);
                ctx.drawTextWithShadow(textRenderer, Text.literal(p.title).formatted(Formatting.BOLD), x + 6, top + 5, ACCENT);

                ctx.enableScissor(x, vy1, x + pw, vy2);
                clipY1 = vy1;
                clipY2 = vy2;
                int y = vy1 - p.scroll;
                for (Mod m : p.mods) {
                    if (!panelMatches(p, q) && !moduleMatches(m, q)) continue;

                    boolean expanded = q.isEmpty() ? m.open : true;
                    drawMod(ctx, m, x, y, pw, mx, my, !q.isEmpty());
                    y += ROW_H;
                    if (expanded) {
                        for (Setting s : m.settings) {
                            if (!showSetting(m, s, q)) continue;
                            int h = rowH(s);
                            if (y + h > vy1 && y < vy2) drawSetting(ctx, s, x, y, pw, h, mx, my);
                            y += h;
                        }
                    }
                }
                ctx.disableScissor();

                if (maxScroll > 0) {
                    int thumbH = Math.max(10, view * view / content);
                    int thumbY = vy1 + (int) ((view - thumbH) * (p.scroll / (double) maxScroll));
                    ctx.fill(x + pw - 2, thumbY, x + pw, thumbY + thumbH, ACCENT_DIM);
                }
            }
        }

        private void drawMod(DrawContext ctx, Mod m, int x, int y, int pw, int mx, int my, boolean searching) {
            if (y + ROW_H <= clipY1 || y >= clipY2) return;
            boolean on = m.on != null && m.on.getAsBoolean();
            boolean hover = mx >= x && mx < x + pw && my >= Math.max(y, clipY1) && my < Math.min(y + ROW_H, clipY2);
            if (hover) ctx.fill(x, y, x + pw, y + ROW_H, ROW_HOVER);
            if (on) ctx.fill(x, y, x + 2, y + ROW_H, ACCENT);

            boolean hasSettings = !m.settings.isEmpty();
            boolean hasSwitch = m.toggle != null;
            int nameW = pw - (hasSwitch ? 40 : 18);
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(m.name, nameW), x + 6, y + 3, on ? ACCENT : TXT);
            if (hasSwitch) drawSwitch(ctx, x + pw - 22, y + 3, on);
            if (hasSettings) {
                String sym = (m.open || searching) ? "-" : "+";
                int sxp = hasSwitch ? x + pw - 32 : x + pw - 12;
                ctx.drawTextWithShadow(textRenderer, sym, sxp, y + 3, TXT_DIM);
            }

            addHit(x, y, x + pw, y + ROW_H, btn -> {
                if (btn == 0) {
                    if (m.toggle != null) m.toggle.accept(!(m.on != null && m.on.getAsBoolean()));
                    else if (m.action != null) m.action.run();
                    else if (!m.settings.isEmpty()) m.open = !m.open;
                } else if (btn == 1 && !m.settings.isEmpty()) {
                    m.open = !m.open;
                }
            }, null);
            if (hasSwitch && hasSettings) {
                addHit(x + pw - 36, y, x + pw - 24, y + ROW_H, btn -> { if (btn == 0) m.open = !m.open; }, null);
            }
        }

        private void drawSetting(DrawContext ctx, Setting s, int x, int y, int pw, int h, int mx, int my) {
            ctx.fill(x, y, x + pw, y + h, SET_BG);
            int ix1 = x + 6, ix2 = x + pw - 6;

            if (s instanceof HeaderS hd) {
                String ht = textRenderer.trimToWidth(hd.name.toUpperCase(Locale.ROOT), pw - 14);
                ctx.drawTextWithShadow(textRenderer, ht, x + 6, y + 3, ACCENT);
                ctx.fill(x + 6, y + h - 2, x + pw - 6, y + h - 1, ACCENT_DIM);
            } else if (s instanceof BoolS b) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(b.name, pw - 34), x + 8, y + 3, TXT);
                drawSwitch(ctx, x + pw - 22, y + 3, b.get.getAsBoolean());
                addHit(x, y, x + pw, y + h, btn -> { if (btn == 0) b.set.accept(!b.get.getAsBoolean()); }, null);
            } else if (s instanceof IntS i) {
                drawSlider(ctx, i, ix1, y + 1, ix2, y + h - 1);
            } else if (s instanceof TextS t) {
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(t.name, pw - 12), x + 8, y + 2, TXT_DIM);
                TextFieldWidget f = fieldFor(t);
                f.setX(ix1);
                f.setY(y + 10);
                f.setWidth(ix2 - ix1);
                f.visible = true;
                f.render(ctx, mx, my, 0f);
            } else if (s instanceof BtnS b) {
                boolean hover = mx >= ix1 && mx < ix2 && my >= Math.max(y, clipY1) && my < Math.min(y + h, clipY2);
                ctx.fill(ix1, y + 1, ix2, y + h - 1, hover ? 0xFF3C424C : OFF_BG);
                String txt = textRenderer.trimToWidth(b.label.get(), ix2 - ix1 - 4);
                ctx.drawTextWithShadow(textRenderer, txt, (ix1 + ix2) / 2 - textRenderer.getWidth(txt) / 2, y + 3, TXT);
                addHit(ix1, y + 1, ix2, y + h - 1, btn -> { if (btn == 0) b.run.run(); }, null);
            } else if (s instanceof LabelS l) {
                int tw = pw - 14 - (l.color != null ? 14 : 0);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(l.text.get(), tw), x + 8, y + 2, TXT_DIM);
                if (l.color != null) ctx.fill(x + pw - 18, y + 2, x + pw - 6, y + h - 2, l.color.getAsInt() | 0xFF000000);
            }
        }

        // ---------- block picker ----------
        private void openPicker() {
            if (ALL_BLOCKS == null) {
                ALL_BLOCKS = new ArrayList<>();
                for (Block b : Registries.BLOCK) {
                    String id = Registries.BLOCK.getId(b).toString();
                    if (id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air")) continue;
                    String name = b.getName().getString();
                    ALL_BLOCKS.add(new BlockInfo(id, name, (name + " " + id).toLowerCase()));
                }
                ALL_BLOCKS.sort(Comparator.comparing(BlockInfo::name));
            }
            pickerOpen = true;
            pickerScroll = 0;
            lastQ = null;
            pickerSearch.setText("");
            setFocused(pickerSearch);
        }

        private void closePicker() {
            pickerOpen = false;
            pickerSearch.visible = false;
            setFocused(null);
            saveConfig();
        }

        private void refilter() {
            String q = pickerSearch.getText().toLowerCase().trim();
            filtered.clear();
            for (BlockInfo b : ALL_BLOCKS) {
                if (selOnly && !espBlocks.containsKey(b.id())) continue;
                if (!q.isEmpty() && !b.lower().contains(q)) continue;
                filtered.add(b);
            }
            lastQ = q;
            lastSelOnly = selOnly;
        }

        private void pickerButton(DrawContext ctx, int x1, int y1, int x2, int y2, String label, boolean active,
                                  int mx, int my, Runnable run) {
            boolean hover = mx >= x1 && mx < x2 && my >= y1 && my < y2;
            ctx.fill(x1, y1, x2, y2, active ? ACCENT_DIM : hover ? 0xFF3C424C : OFF_BG);
            String t = textRenderer.trimToWidth(label, x2 - x1 - 2);
            ctx.drawTextWithShadow(textRenderer, t, (x1 + x2) / 2 - textRenderer.getWidth(t) / 2, y1 + (y2 - y1 - 8) / 2 + 1, TXT);
            hits.add(new Hit(x1, y1, x2, y2, btn -> { if (btn == 0) run.run(); }, null));
        }

        private void drawPicker(DrawContext ctx, int mx, int my) {
            clipY1 = -10000;
            clipY2 = 10000;
            ow = Math.min(380, width - 20);
            oh = Math.min(270, height - 20);
            ox = (width - ow) / 2;
            oy = (height - oh) / 2;

            ctx.fill(ox - 1, oy - 1, ox + ow + 1, oy + oh + 1, ACCENT_DIM);
            ctx.fill(ox, oy, ox + ow, oy + oh, 0xFA0B0D11);
            ctx.fill(ox, oy, ox + ow, oy + HDR_H, HEADER_BG);
            ctx.drawTextWithShadow(textRenderer, Text.literal("BLOCK ESP - SELECT BLOCKS").formatted(Formatting.BOLD), ox + 8, oy + 5, ACCENT);
            String cnt = espBlocks.size() + " selected";
            ctx.drawTextWithShadow(textRenderer, cnt, ox + ow - 8 - textRenderer.getWidth(cnt), oy + 5, TXT_DIM);

            // search
            pickerSearch.setX(ox + 8);
            pickerSearch.setY(oy + 22);
            pickerSearch.setWidth(ow - 16);
            pickerSearch.visible = true;
            pickerSearch.render(ctx, mx, my, 0f);

            // presets
            int by = oy + 40, bh = 13, bw = (ow - 16 - 4 * 4) / 5;
            int bx = ox + 8;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Storage", false, mx, my, () -> applyPreset("storage"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Ores", false, mx, my, () -> applyPreset("ores"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Spawners", false, mx, my, () -> applyPreset("spawners"));
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Selected", selOnly, mx, my, () -> selOnly = !selOnly);
            bx += bw + 4;
            pickerButton(ctx, bx, by, bx + bw, by + bh, "Clear", false, mx, my, () -> { espBlocks.clear(); espChanged(); });

            if (lastQ == null || !pickerSearch.getText().toLowerCase().trim().equals(lastQ) || lastSelOnly != selOnly
                    || (selOnly && filtered.size() != espBlocks.size())) {
                refilter();
            }

            // list
            int ly1 = oy + 58, ly2 = oy + oh - 56;
            int rowH = 12;
            int visibleRows = Math.max(1, (ly2 - ly1) / rowH);
            int maxScroll = Math.max(0, filtered.size() - visibleRows);
            pickerScroll = MathHelper.clamp(pickerScroll, 0, maxScroll);
            ctx.fill(ox + 8, ly1, ox + ow - 8, ly2, 0x66000000);
            ctx.enableScissor(ox + 8, ly1, ox + ow - 8, ly2);
            for (int r = 0; r < visibleRows; r++) {
                int idx = pickerScroll + r;
                if (idx >= filtered.size()) break;
                BlockInfo b = filtered.get(idx);
                Integer col = espBlocks.get(b.id());
                boolean sel = col != null;
                int ry = ly1 + r * rowH;
                int rx1 = ox + 8, rx2 = ox + ow - 14;
                boolean hover = mx >= rx1 && mx < rx2 && my >= ry && my < ry + rowH && my >= ly1 && my < ly2;
                if (hover) ctx.fill(rx1, ry, rx2, ry + rowH, ROW_HOVER);
                ctx.fill(rx1 + 2, ry + 2, rx1 + 10, ry + 10, OFF_BG);
                if (sel) ctx.fill(rx1 + 3, ry + 3, rx1 + 9, ry + 9, ACCENT);
                ctx.fill(rx1 + 13, ry + 2, rx1 + 21, ry + 10, sel ? (col | 0xFF000000) : 0xFF22252B);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(b.name(), rx2 - rx1 - 28), rx1 + 25, ry + 2,
                        sel ? ACCENT : TXT);
                final String id = b.id();
                hits.add(new Hit(rx1, Math.max(ry, ly1), rx2, Math.min(ry + rowH, ly2), btn -> {
                    if (btn == 0) {
                        if (espBlocks.containsKey(id)) espBlocks.remove(id);
                        else espBlocks.put(id, pickerColor | 0xFF000000);
                        espChanged();
                        if (selOnly) lastQ = null;
                    } else if (btn == 1 && espBlocks.containsKey(id)) {
                        espBlocks.put(id, pickerColor | 0xFF000000);
                        espChanged();
                    }
                }, null));
            }
            ctx.disableScissor();
            if (maxScroll > 0) {
                int track = ly2 - ly1;
                int thumbH = Math.max(10, track * visibleRows / filtered.size());
                int thumbY = ly1 + (int) ((track - thumbH) * (pickerScroll / (double) maxScroll));
                ctx.fill(ox + ow - 12, thumbY, ox + ow - 8, thumbY + thumbH, ACCENT_DIM);
            }
            if (filtered.isEmpty()) {
                ctx.drawTextWithShadow(textRenderer, "No blocks found", ox + 14, ly1 + 4, TXT_DIM);
            }

            // colour editor
            int cy = oy + oh - 52;
            ctx.drawTextWithShadow(textRenderer, "Colour for new picks / right click", ox + 8, cy, TXT_DIM);
            ctx.fill(ox + ow - 8 - 22, cy - 1, ox + ow - 8, cy + 9, pickerColor | 0xFF000000);
            int sy1 = cy + 11, sy2 = sy1 + 13;
            int sw = (ow - 16 - 8) / 3;
            drawSlider(ctx, PICK_R, ox + 8, sy1, ox + 8 + sw, sy2);
            drawSlider(ctx, PICK_G, ox + 8 + sw + 4, sy1, ox + 8 + 2 * sw + 4, sy2);
            drawSlider(ctx, PICK_B, ox + 8 + 2 * (sw + 4), sy1, ox + 8 + 3 * sw + 8, sy2);

            int by2 = sy2 + 4, bw2 = (ow - 16 - 4) / 2;
            pickerButton(ctx, ox + 8, by2, ox + 8 + bw2, by2 + 13, "Apply colour to all selected", false, mx, my, () -> {
                for (Map.Entry<String, Integer> e : espBlocks.entrySet()) e.setValue(pickerColor | 0xFF000000);
                espChanged();
            });
            pickerButton(ctx, ox + 8 + bw2 + 4, by2, ox + ow - 8, by2 + 13, "Done", false, mx, my, this::closePicker);
        }

        // ---------- input ----------
        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            int btn = click.button();
            double mx = click.x(), my = click.y();

            if (listeningKey != null) { listeningKey = null; return true; }

            if (pickerOpen && (mx < ox || mx >= ox + ow || my < oy || my >= oy + oh)) {
                closePicker();
                return true;
            }

            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (mx >= h.x1() && mx < h.x2() && my >= h.y1() && my < h.y2()) {
                    setFocused(null);
                    if (h.slider() != null) {
                        if (btn == 0) {
                            dragSlider = h.slider();
                            dragX1 = h.x1();
                            dragX2 = h.x2();
                            applySlider(mx);
                        }
                    } else if (h.click() != null) {
                        h.click().accept(btn);
                    }
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean mouseDragged(Click click, double offsetX, double offsetY) {
            if (dragSlider != null) {
                applySlider(click.x());
                return true;
            }
            return super.mouseDragged(click, offsetX, offsetY);
        }

        @Override
        public boolean mouseReleased(Click click) {
            dragSlider = null;
            return super.mouseReleased(click);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            if (pickerOpen) {
                pickerScroll -= (int) Math.signum(verticalAmount) * 3;
                return true;
            }
            if (panels != null) {
                for (Panel p : panels) {
                    if (mouseX >= p.x && mouseX < p.x + p.w && mouseY >= p.y1 && mouseY < p.y2) {
                        p.scroll -= (int) Math.signum(verticalAmount) * 14;
                        return true;
                    }
                }
            }
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        // NOTE: for Minecraft BEFORE 1.21.9 use:  keyPressed(int keyCode, int scanCode, int modifiers)
        @Override
        public boolean keyPressed(KeyInput input) {
            if (listeningKey != null) {
                int code = input.key();
                if (code != GLFW.GLFW_KEY_ESCAPE) rebind(listeningKey, code);
                listeningKey = null;
                return true;
            }
            if (pickerOpen && input.key() == GLFW.GLFW_KEY_ESCAPE) {
                closePicker();
                return true;
            }
            return super.keyPressed(input);
        }

        @Override
        public void removed() { saveConfig(); }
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
        p.setProperty("moneyIgnore", moneyIgnore);
        p.setProperty("readSellMenu", String.valueOf(readSellMenu));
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

        // render
        p.setProperty("blockEsp", String.valueOf(blockEsp));
        p.setProperty("blockEspRange", String.valueOf(blockEspRange));
        p.setProperty("blockEspFill", String.valueOf(blockEspFill));
        p.setProperty("playerEsp", String.valueOf(playerEsp));
        p.setProperty("playerEspColor", String.valueOf(playerEspColor));
        p.setProperty("playerEspFill", String.valueOf(playerEspFill));
        p.setProperty("nameTags", String.valueOf(nameTags));
        p.setProperty("tagScale", String.valueOf(tagScale));
        p.setProperty("tagColor", String.valueOf(tagColor));
        p.setProperty("tagHealth", String.valueOf(tagHealth));
        p.setProperty("tagDist", String.valueOf(tagDist));
        p.setProperty("tagMaxDist", String.valueOf(tagMaxDist));
        p.setProperty("nightVision", String.valueOf(nightVision));
        p.setProperty("nvPercent", String.valueOf(nvPercent));
        p.setProperty("freecamSpeed", String.valueOf(freecamSpeed));
        p.setProperty("pickerColor", String.valueOf(pickerColor));

        // anti afk
        p.setProperty("antiAfk", String.valueOf(antiAfk));
        p.setProperty("afkIntervalSec", String.valueOf(afkIntervalSec));
        p.setProperty("afkLook", String.valueOf(afkLook));
        p.setProperty("afkSwing", String.valueOf(afkSwing));
        p.setProperty("afkJump", String.valueOf(afkJump));

        // selected esp blocks: id=AARRGGBB;id=AARRGGBB
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : espBlocks.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(String.format("%08X", e.getValue()));
        }
        p.setProperty("espBlocks", sb.toString());

        try (OutputStream out = Files.newOutputStream(configFile())) {
            p.store(out, "WATATAPS config");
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
        moneyIgnore = p.getProperty("moneyIgnore", moneyIgnore);
        readSellMenu = getBool(p, "readSellMenu", readSellMenu);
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

        // render
        blockEsp = getBool(p, "blockEsp", blockEsp);
        blockEspRange = clamp(getInt(p, "blockEspRange", blockEspRange), 8, 128);
        blockEspFill = getBool(p, "blockEspFill", blockEspFill);
        playerEsp = getBool(p, "playerEsp", playerEsp);
        playerEspColor = getInt(p, "playerEspColor", playerEspColor) | 0xFF000000;
        playerEspFill = getBool(p, "playerEspFill", playerEspFill);
        nameTags = getBool(p, "nameTags", nameTags);
        tagScale = clamp(getInt(p, "tagScale", tagScale), 50, 400);
        tagColor = getInt(p, "tagColor", tagColor) | 0xFF000000;
        tagHealth = getBool(p, "tagHealth", tagHealth);
        tagDist = getBool(p, "tagDist", tagDist);
        tagMaxDist = clamp(getInt(p, "tagMaxDist", tagMaxDist), 16, 512);
        nightVision = getBool(p, "nightVision", nightVision);
        nvPercent = clamp(getInt(p, "nvPercent", nvPercent), 1, 1000);
        freecamSpeed = clamp(getInt(p, "freecamSpeed", freecamSpeed), 1, 300);
        pickerColor = getInt(p, "pickerColor", pickerColor) | 0xFF000000;

        // anti afk
        antiAfk = getBool(p, "antiAfk", antiAfk);
        afkIntervalSec = clamp(getInt(p, "afkIntervalSec", afkIntervalSec), 5, 300);
        afkLook = getBool(p, "afkLook", afkLook);
        afkSwing = getBool(p, "afkSwing", afkSwing);
        afkJump = getBool(p, "afkJump", afkJump);

        if (p.containsKey("espBlocks")) {
            espBlocks.clear();
            for (String part : p.getProperty("espBlocks", "").split(";")) {
                part = part.trim();
                int eq = part.lastIndexOf('=');
                if (eq <= 0) continue;
                try {
                    espBlocks.put(part.substring(0, eq), (int) Long.parseLong(part.substring(eq + 1), 16));
                } catch (NumberFormatException ignored) { }
            }
            espDefaultsPending = false;
        } else {
            espDefaultsPending = true;
        }
        espMapDirty = true;
    }
}
