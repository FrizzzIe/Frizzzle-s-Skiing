package dev.ski.client;

import dev.ski.paint.*;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;

public final class WorkshopClient {
    public static Consumer<WorkshopPayload> send = p -> {};
    public static Consumer<ToolPayload> tool = p -> {};

    private WorkshopClient() {}

    public static void init() {
        BoardLettering.reset();
        PaintTool.configure = (p, h) -> Minecraft.getInstance().setScreen(new PaintToolScreen(h));
    }

    public static void result(WorkshopResult result) {
        if (Minecraft.getInstance().screen instanceof WorkshopScreen screen) screen.result(result);
    }

    private static Path draft(ItemStack stack, int revision) {
        Minecraft mc = Minecraft.getInstance();
        String server = mc.getCurrentServer() == null ? "local" : mc.getCurrentServer().ip;
        String identity = server + ":" + DesignData.id(stack) + ":" + revision;
        try {
            return mc.gameDirectory
                    .toPath()
                    .resolve("ski-workshop-drafts")
                    .resolve(
                            HexFormat.of()
                                            .formatHex(
                                                    MessageDigest.getInstance("SHA-256")
                                                            .digest(
                                                                    identity.getBytes(
                                                                            java.nio.charset
                                                                                    .StandardCharsets
                                                                                    .UTF_8)))
                                    + ".ski");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static BoardDesign loadDraft(ItemStack stack, int revision) {
        Path path = draft(stack, revision);
        try {
            if (Files.isRegularFile(path) && Files.size(path) <= BoardDesign.MAX_BYTES)
                return BoardDesign.decode(Files.readAllBytes(path));
        } catch (IOException ex) {
            dev.ski.Ski.LOGGER.warn("Could not restore board draft", ex);
        }
        return null;
    }

    public static boolean saveDraft(ItemStack stack, int revision, BoardDesign design) {
        Path path = draft(stack, revision),
                temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            byte[] data = design.encode();
            Files.createDirectories(path.getParent());
            Files.write(temporary, data);
            try {
                Files.move(
                        temporary,
                        path,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ex) {
            dev.ski.Ski.LOGGER.warn("Could not save board draft", ex);
            return false;
        }
    }

    public static void deleteDraft(ItemStack stack, int revision) {
        try {
            Files.deleteIfExists(draft(stack, revision));
        } catch (IOException ex) {
            dev.ski.Ski.LOGGER.warn("Could not remove saved board draft", ex);
        }
    }
}
