package thirdy.playernear;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

/**
 * Thirdy Player Near - Fabric client mod for Minecraft 1.21.11.
 * Displays nearby players and a panel for the last player you attacked.
 */
public class ThirdyPlayerNearClient implements ClientModInitializer {
    private static final String MOD_ID = "thirdyplayernear";

    // Config defaults
    private static int range = 64;
    private static int targetSeconds = 8;
    private static int maxNames = 8;
    private static boolean showDistance = true;
    private static boolean onlyTabList = false;
    private static boolean anchorRight = true;
    private static boolean showTargetHealth = true;
    private static int posX = 6;
    private static int posY = 30;

    private static UUID targetId;
    private static long targetUntil;
    private static long lastBuildTime;
    private static int nearCount;
    private static final List<NearLine> nearLines = new ArrayList<>();

    private record NearLine(String name, String distance) {}

    private static final int WHITE = 0xFFFFFFFF;
    private static final int MUTED = 0xFFB8C2D0;
    private static final int GREEN = 0xFF55E69A;
    private static final int YELLOW = 0xFFFFD166;
    private static final int RED = 0xFFFF6B6B;
    private static final int ACCENT = 0xFF65BFFF;
    private static final int PANEL = 0xD9101722;
    private static final int PANEL_TOP = 0xF01D2A3A;
    private static final int BORDER = 0xFF34465C;

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final String[] ARMOR_NAMES = {"Helmet", "Chestplate", "Leggings", "Boots"};

    @Override
    public void onInitializeClient() {
        loadConfig();

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient() && !player.isSpectator()
                    && entity instanceof PlayerEntity victim && victim != player) {
                targetId = victim.getUuid();
                targetUntil = System.currentTimeMillis() + targetSeconds * 1000L;
            }
            return ActionResult.PASS;
        });

        // Use the modern Fabric HUD API instead of deprecated HudRenderCallback.
        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                Identifier.of(MOD_ID, "player_near_hud"),
                ThirdyPlayerNearClient::render
        );
    }

    private static int durabilityPercent(ItemStack stack) {
        int max = stack.getMaxDamage();
        if (max <= 0) return 100;
        return Math.max(0, (max - stack.getDamage()) * 100 / max);
    }

    private static int durabilityColor(int percent) {
        if (percent > 60) return GREEN;
        if (percent > 30) return YELLOW;
        return RED;
    }

    private static String durabilityText(ItemStack stack) {
        int max = stack.getMaxDamage();
        int remaining = Math.max(0, max - stack.getDamage());
        return remaining + "/" + max + "  " + durabilityPercent(stack) + "%";
    }

    private static void rebuildNear(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return;

        List<AbstractClientPlayerEntity> players = new ArrayList<>();
        for (AbstractClientPlayerEntity other : mc.world.getPlayers()) {
            if (other == mc.player || other.isSpectator() || !other.isAlive()) continue;
            double distance = mc.player.distanceTo(other);
            if (distance > range) continue;
            if (onlyTabList && (mc.getNetworkHandler() == null
                    || mc.getNetworkHandler().getPlayerListEntry(other.getUuid()) == null)) continue;
            players.add(other);
        }

        players.sort(Comparator.comparingDouble(mc.player::distanceTo));
        nearCount = players.size();
        nearLines.clear();

        int limit = Math.min(players.size(), maxNames);
        for (int i = 0; i < limit; i++) {
            AbstractClientPlayerEntity other = players.get(i);
            String distance = showDistance
                    ? Math.round(mc.player.distanceTo(other)) + "m"
                    : "";
            nearLines.add(new NearLine(other.getName().getString(), distance));
        }
        if (players.size() > maxNames) {
            nearLines.add(new NearLine("+" + (players.size() - maxNames) + " more", ""));
        }
    }

    private static void render(DrawContext context, net.minecraft.client.render.RenderTickCounter tickCounter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden) return;

        try {
            long now = System.currentTimeMillis();
            if (now - lastBuildTime >= 200) {
                rebuildNear(mc);
                lastBuildTime = now;
            }

            TextRenderer text = mc.textRenderer;
            PlayerEntity target = targetId != null && now < targetUntil
                    ? mc.world.getPlayerByUuid(targetId) : null;
            if (target != null && !target.isAlive()) target = null;

            int nearWidth = text.getWidth("NEARBY PLAYERS  " + nearCount) + 20;
            for (NearLine line : nearLines) {
                int lineWidth = text.getWidth(line.name()) + (line.distance().isEmpty()
                        ? 0 : 8 + text.getWidth(line.distance()));                if (showTargetHealth) targetWidth = Math.max(targetWidth, 150);
                targetHeight = 25 + 5 * 18 + (showTargetHealth ? 17 : 0) + 5;
            }

            int screenWidth = context.getScaledWindowWidth();
            int xNear = anchorRight ? screenWidth - posX - nearWidth : posX;
            int xTarget = anchorRight ? xNear - targetWidth - 5 : xNear + nearWidth + 5;
            int y = Math.max(2, posY);

            // Nearby players card
            drawPanel(context, xNear, y, nearWidth, nearHeight);
            context.drawTextWithShadow(text, "NEARBY PLAYERS", xNear + 8, y + 7, WHITE);
            String countText = String.valueOf(nearCount);
            int countColor = nearCount == 0 ? GREEN : ACCENT;
            context.drawTextWithShadow(text, countText,
                    xNear + nearWidth - 8 - text.getWidth(countText), y + 7, countColor);

            int lineY = y + 24;
            if (nearLines.isEmpty()) {
                context.drawTextWithShadow(text, "No players in range", xNear + 8, lineY, MUTED);
            } else {
                for (NearLine line : nearLines) {
                    context.drawTextWithShadow(text, line.name(), xNear + 8, lineY, WHITE);
                    if (!line.distance().isEmpty()) {
                        context.drawTextWithShadow(text, line.distance(),
                                xNear + nearWidth - 8 - text.getWidth(line.distance()), lineY, MUTED);
                    }
                    lineY += 12;
                }
            }

            // Last attacked player card
            if (target != null) {
                drawPanel(context, xTarget, y, targetWidth, targetHeight);
                PlayerListEntry entry = mc.getNetworkHandler() == null ? null
                        : mc.getNetworkHandler().getPlayerListEntry(target.getUuid());
                if (entry != null) {
                    PlayerSkinDrawer.draw(context, entry.getSkinTextures(), xTarget + 8, y + 5, 16);
                } else {
                    context.fill(xTarget + 8, y + 5, xTarget + 24, y + 21, BORDER);
                }

                context.drawTextWithShadow(text, target.getName().getString(), xTarget + 30, y + 7, WHITE);
                int infoY = y + 27;
                if (showTargetHealth) {
                    float maxHealth = Math.max(1.0F, target.getMaxHealth());
                    float health = Math.max(0.0F, target.getHealth());
                    int barWidth = Math.max(50, targetWidth - 18);
                    context.fill(xTarget + 8, infoY, xTarget + 8 + barWidth, infoY + 5, 0xFF303944);
                    int filled = Math.round(barWidth * Math.min(1.0F, health / maxHealth));
                    context.fill(xTarget + 8, infoY, xTarget + 8 + filled, infoY + 5,
                            health / maxHealth > 0.5F ? GREEN : health / maxHealth > 0.25F ? YELLOW : RED);
                    String healthText = String.format(java.util.Locale.ROOT, "%.1f / %.1f HP", health, maxHealth);
                    context.drawTextWithShadow(text, healthText, xTarget + 8, infoY + 7, MUTED);
                    infoY += 19;
                }

                for (int i = 0; i < equipment.length; i++) {
                    ItemStack stack = equipment[i];
                    if (!stack.isEmpty()) {
                        context.drawItem(stack, xTarget + 8, infoY - 2);
                        context.drawStackOverlay(text, stack, xTarget + 8, infoY - 2);
                    }
                    int color = MUTED;
                    if (!stack.isEmpty()) color = stack.isDamageable()
                            ? durabilityColor(durabilityPercent(stack)) : WHITE;
                    context.drawTextWithShadow(text, rows[i], xTarget + 30, infoY + 2, color);
                    infoY += 18;
                }
            }
        } catch (RuntimeException exception) {
            // A HUD rendering problem should not repeatedly break the whole game.
            System.err.println("[Thirdy Player Near] HUD render error: " + exception.getMessage());
        }
    }

    private static void drawPanel(DrawContext context, int x, int y, int width, int height) {
        context.fill(x, y, x + width, y + height, PANEL);
        context.fill(x, y, x + width, y + 21, PANEL_TOP);
        context.fill(x, y, x + 2, y + height, ACCENT);
        context.fill(x + 2, y, x + width, y + 1, BORDER);
        context.fill(x + 2, y + height - 1, x + width, y + height, BORDER);
    }

    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("thirdyplayernear.properties");
    }

    private static void saveConfig() {
        Properties properties = new Properties();
        properties.setProperty("range", String.valueOf(range));
        properties.setProperty("targetSeconds", String.valueOf(targetSeconds));
        properties.setProperty("maxNames", String.valueOf(maxNames));
        properties.setProperty("showDistance", String.valueOf(showDistance));
        properties.setProperty("onlyTabList", String.valueOf(onlyTabList));
        properties.setProperty("anchorRight", String.valueOf(anchorRight));
        properties.setProperty("showTargetHealth", String.valueOf(showTargetHealth));
        properties.setProperty("posX", String.valueOf(posX));
        properties.setProperty("posY", String.valueOf(posY));
        try {
            Files.createDirectories(configFile().getParent());
            try (OutputStream output = Files.newOutputStream(configFile())) {
                properties.store(output, "Thirdy Player Near configuration");
            }
        } catch (IOException exception) {
            System.err.println("[Thirdy Player Near] Could not save config: " + exception.getMessage());
        }
    }

    private static int getInt(Properties properties, String key, int fallback, int min, int max) {
        try {
            return Math.max(min, Math.min(max,
                    Integer.parseInt(properties.getProperty(key, String.valueOf(fallback)).trim())));
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static boolean getBoolean(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        return value == null ? fallback : Boolean.parseBoolean(value.trim());
    }

    private static void loadConfig() {
        Path file = configFile();
        if (!Files.exists(file)) {
            saveConfig();
            return;
        }

        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
            range = getInt(properties, "range", range, 1, 512);
            targetSeconds = getInt(properties, "targetSeconds", targetSeconds, 1, 120);
            maxNames = getInt(properties, "maxNames", maxNames, 1, 32);
            showDistance = getBoolean(properties, "showDistance", showDistance);
            onlyTabList = getBoolean(properties, "onlyTabList", onlyTabList);
            anchorRight = getBoolean(properties, "anchorRight", anchorRight);
            showTargetHealth = getBoolean(properties, "showTargetHealth", showTargetHealth);
            posX = getInt(properties, "posX", posX, 0, 10000);
            posY = getInt(properties, "posY", posY, 0, 10000);
        } catch (IOException exception) {
            System.err.println("[Thirdy Player Near] Could not load config: " + exception.getMessage());
        }
    }
}
