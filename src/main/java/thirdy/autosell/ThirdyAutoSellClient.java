package thirdy.playernear;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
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
 * Player Near  -  separate client mod.
 *
 *  1) "Player near N" list: how many players are close to you + their names (and distance) below it.
 *  2) Target panel (next to it): the player you HIT - head, name, armor durability and the left-hand item.
 *
 * Config: config/thirdyplayernear.properties
 */
public class ThirdyPlayerNearClient implements ClientModInitializer {
    // ---- config ----
    static int range = 64;               // how far (blocks) a player counts as "near"
    static int targetSeconds = 8;        // how long the target panel stays after your last hit
    static int maxNames = 8;             // max names shown in the near list
    static boolean showDistance = true;  // show "12m" next to each name
    static boolean onlyTabList = false;  // true = ignore NPCs that are not in the tab list
    static boolean anchorRight = true;   // true = panels at the right side, false = left side
    static int posX = 6;                 // distance from the screen edge
    static int posY = 30;                // distance from the top

    // ---- target ----
    static UUID targetId = null;
    static long targetUntil = 0;

    // ---- cached near list (rebuilt 5x per second) ----
    record NearLine(String name, String dist) {}
    static final List<NearLine> nearLines = new ArrayList<>();
    static int nearCount = 0;
    static long builtAt = 0;

    static boolean failed = false;

    static final int WHITE = 0xFFFFFFFF, GRAY = 0xFFAAAAAA, GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55,
            RED = 0xFFFF5555, ACCENT = 0xFF58C4FF, BG = 0x99000000;
    static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    static final String[] ARMOR_NAMES = {"Helmet", "Chestplate", "Leggings", "Boots"};

    @Override
    public void onInitializeClient() {
        loadConfig();

        // remember the last player you hit
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (world.isClient() && entity instanceof PlayerEntity victim && victim != player) {
                targetId = victim.getUuid();
                targetUntil = System.currentTimeMillis() + targetSeconds * 1000L;
            }
            return ActionResult.PASS;
        });

        HudRenderCallback.EVENT.register(this::render);
    }

    // ---------------- helpers ----------------
    static int durColor(int percent) {
        return percent > 60 ? GREEN : percent > 30 ? YELLOW : RED;
    }

    static int percent(ItemStack s) {
        int max = s.getMaxDamage();
        return max <= 0 ? 100 : (max - s.getDamage()) * 100 / max;
    }

    static String durText(ItemStack s) {
        int max = s.getMaxDamage();
        int left = max - s.getDamage();
        return left + "/" + max + " (" + percent(s) + "%)";
    }

    private void rebuildNear(MinecraftClient mc) {
        List<AbstractClientPlayerEntity> list = new ArrayList<>();
        for (AbstractClientPlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player || p.isSpectator()) continue;
            if (mc.player.distanceTo(p) > range) continue;
            if (onlyTabList && (mc.getNetworkHandler() == null
                    || mc.getNetworkHandler().getPlayerListEntry(p.getUuid()) == null)) continue;
            list.add(p);
        }
        list.sort(Comparator.comparingDouble(p -> mc.player.distanceTo(p)));

        nearCount = list.size();
        nearLines.clear();
        for (int i = 0; i < list.size() && i < maxNames; i++) {
            AbstractClientPlayerEntity p = list.get(i);
            nearLines.add(new NearLine(p.getName().getString(),
                    showDistance ? Math.round(mc.player.distanceTo(p)) + "m" : ""));
        }
        if (list.size() > maxNames) nearLines.add(new NearLine("+" + (list.size() - maxNames) + " more", ""));
    }

    // ---------------- HUD ----------------
    private void render(DrawContext ctx, net.minecraft.client.render.RenderTickCounter tc) {
        if (failed) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden) return;
        try {
            long now = System.currentTimeMillis();
            if (now - builtAt >= 200) { rebuildNear(mc); builtAt = now; }
            TextRenderer tr = mc.textRenderer;

            // ----- panel A: Player near -----
            String head = "Player near " + nearCount;
            int wA = tr.getWidth(head);
            for (NearLine l : nearLines) {
                wA = Math.max(wA, tr.getWidth(l.name()) + (l.dist().isEmpty() ? 0 : 6 + tr.getWidth(l.dist())));
            }
            wA += 12;
            int hA = 6 + 12 + nearLines.size() * 10 + 4;

            // ----- panel B: target (only after you hit a player) -----
            PlayerEntity t = (targetId != null && now < targetUntil) ? mc.world.getPlayerByUuid(targetId) : null;
            if (t != null && !t.isAlive()) t = null;

            int wB = 0, hB = 0;
            String[] rows = new String[5];
            ItemStack[] stacks = new ItemStack[5];
            if (t != null) {
                for (int i = 0; i < 4; i++) stacks[i] = t.getEquippedStack(ARMOR[i]);
                stacks[4] = t.getEquippedStack(EquipmentSlot.OFFHAND);

                for (int i = 0; i < 4; i++) {
                    rows[i] = stacks[i].isEmpty() ? ARMOR_NAMES[i] + ": -"
                            : (stacks[i].isDamageable() ? durText(stacks[i]) : "no durability");
                }
                ItemStack off = stacks[4];
                if (off.isEmpty()) {
                    rows[4] = "Left hand: -";
                } else {
                    String n = off.getName().getString();
                    if (off.getCount() > 1) n += " x" + off.getCount();
                    if (off.isDamageable()) n += "  " + durText(off);
                    rows[4] = "Left: " + n;
                }
                wB = 4 + 16 + 4 + tr.getWidth(t.getName().getString()) + 8;
                for (String r : rows) wB = Math.max(wB, 4 + 20 + tr.getWidth(r) + 8);
                hB = 4 + 20 + 5 * 18 + 2;
            }

            // ----- positions: B sits right next to A -----
            int sw = ctx.getScaledWindowWidth();
            int xA, xB;
            if (anchorRight) {
                xA = sw - posX - wA;
                xB = xA - 4 - wB;
            } else {
                xA = posX;
                xB = xA + wA + 4;
            }
            int y = posY;

            // draw A
            ctx.fill(xA, y, xA + wA, y + hA, BG);
            ctx.fill(xA, y, xA + 2, y + hA, ACCENT);
            ctx.drawTextWithShadow(tr, "Player near ", xA + 6, y + 5, WHITE);
            ctx.drawTextWithShadow(tr, String.valueOf(nearCount), xA + 6 + tr.getWidth("Player near "), y + 5,
                    nearCount == 0 ? GREEN : RED);
            int ly = y + 18;
            for (NearLine l : nearLines) {
                ctx.drawTextWithShadow(tr, l.name(), xA + 6, ly, WHITE);
                if (!l.dist().isEmpty()) {
                    ctx.drawTextWithShadow(tr, l.dist(), xA + 6 + tr.getWidth(l.name()) + 6, ly, GRAY);
                }
                ly += 10;
            }

            // draw B
            if (t != null) {
                ctx.fill(xB, y, xB + wB, y + hB, BG);
                ctx.fill(xB, y, xB + 2, y + hB, ACCENT);

                PlayerListEntry entry = mc.getNetworkHandler() == null ? null
                        : mc.getNetworkHandler().getPlayerListEntry(t.getUuid());
                if (entry != null) PlayerSkinDrawer.draw(ctx, entry.getSkinTextures(), xB + 6, y + 4, 16);
                else ctx.fill(xB + 6, y + 4, xB + 22, y + 20, GRAY);
                ctx.drawTextWithShadow(tr, t.getName().getString(), xB + 26, y + 8, WHITE);

                int ry = y + 26;
                for (int i = 0; i < 5; i++) {
                    ItemStack s = stacks[i];
                    if (!s.isEmpty()) {
                        ctx.drawItem(s, xB + 6, ry);
                        ctx.drawStackOverlay(tr, s, xB + 6, ry);
                    }
                    int color = GRAY;
                    if (!s.isEmpty()) color = s.isDamageable() ? durColor(percent(s)) : WHITE;
                    ctx.drawTextWithShadow(tr, rows[i], xB + 6 + 20, ry + 4, color);
                    ry += 18;
                }
            }
        } catch (Throwable ex) {
            failed = true;      // never crash the game because of the HUD
            ex.printStackTrace();
        }
    }

    // ---------------- Config ----------------
    static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("thirdyplayernear.properties");
    }

    static void saveConfig() {
        Properties p = new Properties();
        p.setProperty("range", String.valueOf(range));
        p.setProperty("targetSeconds", String.valueOf(targetSeconds));
        p.setProperty("maxNames", String.valueOf(maxNames));
        p.setProperty("showDistance", String.valueOf(showDistance));
        p.setProperty("onlyTabList", String.valueOf(onlyTabList));
        p.setProperty("anchorRight", String.valueOf(anchorRight));
        p.setProperty("posX", String.valueOf(posX));
        p.setProperty("posY", String.valueOf(posY));
        try (OutputStream out = Files.newOutputStream(configFile())) {
            p.store(out, "Player Near config");
        } catch (IOException e) { e.printStackTrace(); }
    }

    static int geti(Properties p, String key, int def) {
        return Integer.parseInt(p.getProperty(key, String.valueOf(def)).trim());
    }

    static boolean getb(Properties p, String key, boolean def) {
        return Boolean.parseBoolean(p.getProperty(key, String.valueOf(def)).trim());
    }

    static void loadConfig() {
        Properties p = new Properties();
        try {
            if (!Files.exists(configFile())) { saveConfig(); return; }
            try (InputStream in = Files.newInputStream(configFile())) { p.load(in); }
            range = Math.max(1, geti(p, "range", range));
            targetSeconds = Math.max(1, geti(p, "targetSeconds", targetSeconds));
            maxNames = Math.max(1, geti(p, "maxNames", maxNames));
            showDistance = getb(p, "showDistance", showDistance);
            onlyTabList = getb(p, "onlyTabList", onlyTabList);
            anchorRight = getb(p, "anchorRight", anchorRight);
            posX = geti(p, "posX", posX);
            posY = geti(p, "posY", posY);
        } catch (IOException | NumberFormatException e) { e.printStackTrace(); }
    }
}
