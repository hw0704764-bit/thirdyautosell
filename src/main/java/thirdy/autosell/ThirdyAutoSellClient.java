package thirdy.autosell;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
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

public class ThirdyAutoSellClient implements ClientModInitializer {
    // ---- config (config/thirdyautosell.properties) ----
    static String command = "sell";      // command sent, no slash. Change to match your server.
    static int minDelaySec = 20;          // slow on purpose
    static int maxDelaySec = 45;
    static boolean onlyWhenInvHasItems = true;
    static boolean pauseWhenScreenOpen = true;

    static boolean enabled = false;
    static long nextRun = 0;
    static int sellCount = 0;
    static final Random RNG = new Random();

    static KeyBinding toggleKey, reloadKey;
    static final KeyBinding.Category CATEGORY = KeyBinding.Category.create(Identifier.of("thirdyautosell", "main"));

    @Override
    public void onInitializeClient() {
        loadConfig();
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY));
        reloadKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.thirdyautosell.reload", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register((ctx, tickCounter) -> {
            if (!enabled) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            long left = Math.max(0, (nextRun - System.currentTimeMillis()) / 1000);
            ctx.drawTextWithShadow(mc.textRenderer,
                    "thirdyAUTOSELL ON | next: " + left + "s | sells: " + sellCount, 6, 6, 0xFF55FF55);
        });
    }

    private void tick(MinecraftClient mc) {
        while (reloadKey.wasPressed()) { loadConfig(); say(mc, "Config reloaded."); }
        while (toggleKey.wasPressed()) {
            enabled = !enabled;
            schedule();
            say(mc, enabled ? "ON" : "OFF");
        }
        if (!enabled || mc.player == null || mc.getNetworkHandler() == null) return;
        if (pauseWhenScreenOpen && mc.currentScreen != null) return;
        if (System.currentTimeMillis() < nextRun) return;

        schedule();
        if (onlyWhenInvHasItems && !hasItems(mc)) return;

        mc.getNetworkHandler().sendChatCommand(command);
        sellCount++;
    }

    private static boolean hasItems(MinecraftClient mc) {
        var inv = mc.player.getInventory();
        for (int i = 9; i < 36; i++) if (!inv.getStack(i).isEmpty()) return true; // skip hotbar
        return false;
    }

    private static void schedule() {
        int lo = Math.max(5, Math.min(minDelaySec, maxDelaySec));
        int hi = Math.max(lo, maxDelaySec);
        nextRun = System.currentTimeMillis() + (lo + RNG.nextInt(hi - lo + 1)) * 1000L + RNG.nextInt(1000);
    }

    private static void say(MinecraftClient mc, String msg) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("[thirdyAUTOSELL] " + msg), true);
    }

    private static void loadConfig() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("thirdyautosell.properties");
        Properties p = new Properties();
        try {
            if (Files.exists(file)) {
                try (InputStream in = Files.newInputStream(file)) { p.load(in); }
            } else {
                p.setProperty("command", command);
                p.setProperty("minDelaySec", String.valueOf(minDelaySec));
                p.setProperty("maxDelaySec", String.valueOf(maxDelaySec));
                p.setProperty("onlyWhenInvHasItems", String.valueOf(onlyWhenInvHasItems));
                p.setProperty("pauseWhenScreenOpen", String.valueOf(pauseWhenScreenOpen));
                try (OutputStream out = Files.newOutputStream(file)) { p.store(out, "thirdyAUTOSELL config"); }
            }
            command = p.getProperty("command", command).replaceFirst("^/", "");
            minDelaySec = Integer.parseInt(p.getProperty("minDelaySec", "" + minDelaySec));
            maxDelaySec = Integer.parseInt(p.getProperty("maxDelaySec", "" + maxDelaySec));
            onlyWhenInvHasItems = Boolean.parseBoolean(p.getProperty("onlyWhenInvHasItems", "" + onlyWhenInvHasItems));
            pauseWhenScreenOpen = Boolean.parseBoolean(p.getProperty("pauseWhenScreenOpen", "" + pauseWhenScreenOpen));
        } catch (IOException | NumberFormatException e) {
            e.printStackTrace();
        }
    }
}
