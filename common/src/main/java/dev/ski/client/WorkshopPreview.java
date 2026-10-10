package dev.ski.client;

import dev.ski.paint.WorkshopProbe;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.InteractionHand;

/** Drives the real screen and vanilla use-item networking in an isolated development client. */
public final class WorkshopPreview {
    private static int ticks, openedAt = -1, worldAt = -1;
    private static boolean hidden;

    private WorkshopPreview() {}

    public static void tick(Minecraft mc) {
        if (!WorkshopProbe.ENABLED) return;
        ticks++;
        if (ticks > 2400) {
            mc.stop();
            return;
        }
        mc.getToasts().clear();
        if (!hidden) {
            hidden = true;
            mc.options.pauseOnLostFocus = false;
            mc.options.guiScale().set(2);
            mc.options.languageCode = "zh_cn";
            mc.getLanguageManager().setSelected("zh_cn");
            mc.reloadResourcePacks();
            org.lwjgl.glfw.GLFW.glfwHideWindow(mc.getWindow().getWindow());
        }
        if (Boolean.getBoolean("ski.workshop.watcher")) {
            watch(mc);
            return;
        }
        if (mc.screen instanceof WorkshopScreen screen && !screen.getMenu().board().isEmpty()) {
            if (openedAt < 0) openedAt = ticks;
            int age = ticks - openedAt;
            if (age == 30) shot(mc, "workshop-canvas.png");
            if (age == 40) screen.probe(0);
            if (age == 55) shot(mc, "workshop-layers.png");
            if (age == 65) screen.probe(1);
            if (age == 85) shot(mc, "workshop-preview.png");
            if (age == 95) screen.probe(2);
            if (age == 115) shot(mc, "workshop-drawing.png");
            if (age == 125) screen.probe(3);
            if (age == 155) shot(mc, "workshop-saved.png");
            if (age == 158) screen.probe(4);
            if (age == 160) {
                mc.options.guiScale().set(3);
                mc.resizeDisplay();
            }
            if (age == 164) shot(mc, "workshop-small-ui.png");
            if (age == 165) {
                screen.onClose();
                mc.options.guiScale().set(2);
                mc.resizeDisplay();
                worldAt = ticks;
            }
        }
        if (worldAt >= 0 && mc.player != null) {
            int age = ticks - worldAt;
            if (age == 20) {
                mc.player.setYRot(180);
                mc.player.setXRot(21);
                mc.player.getInventory().selected = 0;
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            }
            if (age == 65) {
                mc.gameMode.releaseUsingItem(mc.player);
                shot(mc, "workshop-world.png");
            }
            if (age == 135) mc.player.setXRot(75);
            if (age == 145) shot(mc, "workshop-worn.png");
            if (age == 165) {
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
                mc.player.setXRot(-20);
            }
            if (age == 185) shot(mc, "workshop-third-person.png");
            if (age == 200)
                mc.setScreen(
                        new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
            if (age == 220) shot(mc, "workshop-inventory.png");
        }
        if (worldAt >= 0 && ticks - worldAt == 250) mc.stop();
    }

    private static void watch(Minecraft mc) {
        if (mc.level != null && mc.player != null) {
            mc.player.setYRot(180);
            mc.player.setXRot(20);
            var bench = mc.level.getBlockEntity(new net.minecraft.core.BlockPos(0, 81, 0));
            var rack = mc.level.getBlockEntity(new net.minecraft.core.BlockPos(2, 81, 0));
            if (bench instanceof dev.ski.paint.WorkshopEntity b
                    && rack instanceof dev.ski.paint.WorkshopEntity r
                    && dev.ski.paint.DesignData.revision(b.getItem(0)) > 4
                    && dev.ski.paint.DesignData.revision(r.getItem(0)) > 1) {
                var report = new com.google.gson.JsonObject();
                report.addProperty(
                        "edited_board_received",
                        dev.ski.paint.DesignData.read(b.getItem(0)).title.equals("工坊验证 · 雪"));
                report.addProperty(
                        "world_paint_received",
                        dev.ski.paint.DesignData.read(b.getItem(0)).marks() > 7);
                report.addProperty(
                        "blueprint_board_received",
                        dev.ski.paint.DesignData.read(r.getItem(0)).title.equals("工坊验证 · 雪"));
                report.addProperty(
                        "board_design_sha256",
                        WorkshopProbe.digest(dev.ski.paint.DesignData.bytes(b.getItem(0))));
                report.addProperty(
                        "rack_design_sha256",
                        WorkshopProbe.digest(dev.ski.paint.DesignData.bytes(r.getItem(0))));
                try {
                    var folder = mc.gameDirectory.toPath().resolve("workshop-evidence");
                    java.nio.file.Files.createDirectories(folder);
                    java.nio.file.Files.writeString(
                            folder.resolve("observer.json"), report.toString());
                    shot(mc, "workshop-observer.png");
                    mc.stop();
                } catch (java.io.IOException ex) {
                    dev.ski.Ski.LOGGER.error("Workshop observer validation failed", ex);
                    mc.stop();
                }
            }
        }
        if (ticks > 2400) mc.stop();
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(
                mc.gameDirectory,
                name,
                mc.getMainRenderTarget(),
                message -> dev.ski.Ski.LOGGER.info("Workshop screenshot: {}", message.getString()));
    }
}
