                if (showTargetHealth) targetWidth = Math.max(targetWidth, 150);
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
