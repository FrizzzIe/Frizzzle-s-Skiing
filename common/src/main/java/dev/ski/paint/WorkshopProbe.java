package dev.ski.paint;

import com.google.gson.*;

import dev.ski.*;
import dev.ski.paint.BoardDesign.*;

import net.minecraft.core.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.nio.file.*;
import java.util.*;

/** Opt-in end-to-end development fixture. Never runs in a normal game. */
public final class WorkshopProbe {
    public static final boolean ENABLED = Boolean.getBoolean("ski.workshop.probe");
    private static int ticks, joinedAt = -1, savedAt = -1;
    private static final BlockPos BENCH = new BlockPos(0, 81, 0), RACK = new BlockPos(2, 81, 0);
    private static final JsonObject REPORT = new JsonObject();

    private WorkshopProbe() {}

    public static void start(MinecraftServer server) {
        if (!ENABLED) return;
        var level = server.overworld();
        level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, server);
        for (int x = -6; x <= 6; x++)
            for (int z = -6; z <= 6; z++) {
                level.setBlock(new BlockPos(x, 80, z), Blocks.SNOW_BLOCK.defaultBlockState(), 3);
                for (int y = 81; y <= 86; y++)
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
            }
        level.setDefaultSpawnPos(new BlockPos(0, 81, 3), 180);
        level.setDayTime(6000);
        level.setBlock(BENCH, Workshop.BENCH.defaultBlockState(), 3);
        level.setBlock(RACK, Workshop.RACK.defaultBlockState(), 3);
        BoardDesign design = fixture();
        ItemStack board = new ItemStack(SkiItems.SNOWBOARD);
        try {
            DesignData.write(board, design);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        ((WorkshopEntity) level.getBlockEntity(BENCH)).setItem(0, board);
        ((WorkshopEntity) level.getBlockEntity(RACK)).setItem(0, board.copy());
        REPORT.addProperty("server_loaded", true);
    }

    public static BoardDesign fixture() {
        BoardDesign d = new BoardDesign();
        d.title = "雪山 · 极光";
        d.author = "frizzzle";
        d.binding = 0xff243c51;
        d.edge = 0xffa7c6ce;
        Layer l = d.layers.get(0);
        l.name = "极光底色";
        l.marks.add(
                new Mark(
                        Tool.GRADIENT,
                        0xff243451,
                        0xff3ccdb7,
                        1,
                        255,
                        0,
                        "",
                        new int[] {0, 0, 127, 511}));
        Layer details = new Layer("山峰与签名", 0);
        d.layers.add(details);
        details.marks.add(
                new Mark(Tool.STENCIL, 0xffd5f4f0, 0, 53, 235, 0, "mountain", new int[] {64, 260}));
        details.marks.add(
                new Mark(Tool.STENCIL, 0xffecda93, 0, 12, 255, 0, "star", new int[] {76, 84}));
        details.marks.add(
                new Mark(Tool.TEXT, 0xfff2fbf5, 0, 18, 255, 0, "雪山", new int[] {64, 420}));
        d.layers.get(1).name = "板底条纹";
        d.layers
                .get(1)
                .marks
                .add(
                        new Mark(
                                Tool.STENCIL,
                                0xff38bfc1,
                                0,
                                62,
                                255,
                                20,
                                "stripes",
                                new int[] {64, 256}));
        return d;
    }

    private static void check(boolean condition, String key) {
        REPORT.addProperty(key, condition);
        if (!condition) throw new IllegalStateException(key);
    }

    public static void tick(MinecraftServer server) {
        if (!ENABLED) return;
        ticks++;
        if (savedAt >= 0 && ticks - savedAt == 320) {
            server.halt(false);
            return;
        }
        if (server.getPlayerList().getPlayers().isEmpty()) return;
        ServerPlayer p =
                server.getPlayerList().getPlayers().stream()
                        .filter(player -> !player.getName().getString().equals("WorkshopObserver"))
                        .findFirst()
                        .orElse(null);
        if (p == null) return;
        var level = server.overworld();
        WorkshopEntity station = (WorkshopEntity) level.getBlockEntity(BENCH);
        try {
            if (joinedAt < 0) {
                joinedAt = ticks;
                p.setGameMode(GameType.CREATIVE);
                p.getInventory().clearContent();
                p.teleportTo(level, 0.5, 81, 2.8, 180, 21);
                p.getInventory().add(new ItemStack(Workshop.SPRAY));
                p.getInventory().add(new ItemStack(Workshop.BRUSH));
                p.getInventory().add(new ItemStack(Workshop.PIGMENT, 64));
                p.getInventory().add(new ItemStack(Items.PAPER, 16));
            }
            if (ticks - joinedAt == 50) {
                p.openMenu(station);
                check(p.containerMenu instanceof WorkshopMenu, "menu_opened");
            }
            if (savedAt < 0 && DesignData.read(station.getItem(0)).title.equals("工坊验证 · 雪")) {
                savedAt = ticks;
                check(WorkshopMenu.available(p, Workshop.TEMPLATE) > 0, "blueprint_created");
                check(
                        DesignData.read(station.getItem(0)).author.equals(p.getName().getString()),
                        "server_author");
                var nbt = station.saveWithFullMetadata(level.registryAccess());
                var restored =
                        BlockEntity.loadStatic(
                                BENCH, station.getBlockState(), nbt, level.registryAccess());
                check(
                        restored instanceof WorkshopEntity
                                && Arrays.equals(
                                        DesignData.bytes(station.getItem(0)),
                                        DesignData.bytes(((WorkshopEntity) restored).getItem(0))),
                        "block_entity_nbt_roundtrip");
                ItemStack restoredItem =
                        ItemStack.parse(
                                        level.registryAccess(),
                                        station.getItem(0).save(level.registryAccess()))
                                .orElseThrow();
                check(
                        Arrays.equals(
                                DesignData.bytes(station.getItem(0)),
                                DesignData.bytes(restoredItem)),
                        "item_nbt_roundtrip");
                check(
                        station.createMenu(99, p.getInventory(), p) == null,
                        "concurrent_editor_blocked");
                for (ServerPlayer other : server.getPlayerList().getPlayers()) {
                    if (other.getName().getString().equals("WorkshopObserver"))
                        check(
                                station.allowed(other)
                                        && station.createMenu(99, other.getInventory(), other)
                                                == null,
                                "second_player_edit_lock");
                }
                WorkshopMenu menu = (WorkshopMenu) p.containerMenu;
                byte[] original = DesignData.bytes(station.getItem(0));
                var responses = new ArrayList<WorkshopResult>();
                byte[] data = original;
                int total =
                        (data.length + WorkshopPayload.PART_SIZE - 1) / WorkshopPayload.PART_SIZE;
                for (int i = 0; i < total; i++)
                    menu.receive(
                            p,
                            new WorkshopPayload(
                                    menu.containerId,
                                    0,
                                    17,
                                    0,
                                    i,
                                    total,
                                    Arrays.copyOfRange(
                                            data,
                                            i * WorkshopPayload.PART_SIZE,
                                            Math.min(
                                                    data.length,
                                                    (i + 1) * WorkshopPayload.PART_SIZE))),
                            responses::add);
                check(
                        responses.size() == 1
                                && responses.get(0).message().equals("conflict")
                                && Arrays.equals(original, DesignData.bytes(station.getItem(0))),
                        "stale_save_rejected");
                responses.clear();
                menu.receive(
                        p,
                        new WorkshopPayload(
                                menu.containerId,
                                DesignData.revision(station.getItem(0)),
                                18,
                                0,
                                1,
                                2,
                                new byte[] {1, 2}),
                        responses::add);
                check(
                        responses.size() == 1 && responses.get(0).message().equals("upload_error"),
                        "out_of_order_rejected");
                BoardDesign large = DesignData.read(station.getItem(0));
                Random random = new Random(79);
                Layer extra = new Layer("Network validation", 0);
                large.layers.add(extra);
                for (int i = 0; i < 3000; i++)
                    extra.marks.add(
                            new Mark(
                                    Tool.STENCIL,
                                    random.nextInt() | 0xff000000,
                                    random.nextInt(),
                                    8,
                                    255,
                                    random.nextInt(360),
                                    Long.toHexString(random.nextLong()),
                                    new int[] {
                                        10 + random.nextInt(108), 20 + random.nextInt(470)
                                    }));
                byte[] largeBytes = large.encode();
                check(largeBytes.length > WorkshopPayload.PART_SIZE, "multipart_fixture");
                p.setGameMode(GameType.SURVIVAL);
                responses.clear();
                int pigment = WorkshopMenu.available(p, Workshop.PIGMENT);
                total =
                        (largeBytes.length + WorkshopPayload.PART_SIZE - 1)
                                / WorkshopPayload.PART_SIZE;
                for (int i = 0; i < total; i++)
                    menu.receive(
                            p,
                            new WorkshopPayload(
                                    menu.containerId,
                                    DesignData.revision(station.getItem(0)),
                                    19,
                                    0,
                                    i,
                                    total,
                                    Arrays.copyOfRange(
                                            largeBytes,
                                            i * WorkshopPayload.PART_SIZE,
                                            Math.min(
                                                    largeBytes.length,
                                                    (i + 1) * WorkshopPayload.PART_SIZE))),
                            responses::add);
                check(
                        responses.size() == 1
                                && responses.get(0).message().equals("pigment")
                                && WorkshopMenu.available(p, Workshop.PIGMENT) == pigment
                                && Arrays.equals(original, DesignData.bytes(station.getItem(0))),
                        "multipart_survival_rejected_atomically");
                p.getInventory().add(new ItemStack(Workshop.PIGMENT, 192));
                int supplied = WorkshopMenu.available(p, Workshop.PIGMENT);
                int expectedCost =
                        WorkshopMenu.pigmentCost(DesignData.read(station.getItem(0)), large);
                responses.clear();
                for (int i = 0; i < total; i++) {
                    menu.receive(
                            p,
                            new WorkshopPayload(
                                    menu.containerId,
                                    DesignData.revision(station.getItem(0)),
                                    20,
                                    0,
                                    i,
                                    total,
                                    Arrays.copyOfRange(
                                            largeBytes,
                                            i * WorkshopPayload.PART_SIZE,
                                            Math.min(
                                                    largeBytes.length,
                                                    (i + 1) * WorkshopPayload.PART_SIZE))),
                            responses::add);
                }
                check(
                        responses.size() == 1
                                && responses.get(0).message().equals("saved")
                                && DesignData.read(station.getItem(0)).marks() == large.marks()
                                && supplied - WorkshopMenu.available(p, Workshop.PIGMENT)
                                        == expectedCost,
                        "multipart_survival_saved_with_exact_cost");
                DesignData.write(station.getItem(0), BoardDesign.decode(original));
                station.changed();
                menu.broadcastChanges();
                p.setGameMode(GameType.CREATIVE);
                REPORT.addProperty("saved_revision", DesignData.revision(station.getItem(0)));
                REPORT.addProperty("saved_marks", DesignData.read(station.getItem(0)).marks());
                Files.createDirectories(server.getServerDirectory().resolve("workshop-evidence"));
            }
            if (savedAt >= 0 && ticks - savedAt == 130) {
                p.setItemSlot(EquipmentSlot.FEET, station.getItem(0).copy());
                REPORT.addProperty(
                        "world_painted",
                        DesignData.revision(station.getItem(0))
                                > REPORT.get("saved_revision").getAsInt());
                ItemStack template =
                        p.getInventory().items.stream()
                                .filter(s -> s.is(Workshop.TEMPLATE))
                                .findFirst()
                                .orElseThrow();
                ItemStack held = p.getMainHandItem();
                p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, template.copy());
                var hit =
                        new net.minecraft.world.phys.BlockHitResult(
                                net.minecraft.world.phys.Vec3.atCenterOf(RACK),
                                Direction.UP,
                                RACK,
                                false);
                Workshop.TEMPLATE.useOn(
                        new net.minecraft.world.item.context.UseOnContext(
                                p, net.minecraft.world.InteractionHand.MAIN_HAND, hit));
                check(
                        Arrays.equals(
                                DesignData.bytes(template),
                                DesignData.bytes(
                                        ((WorkshopEntity) level.getBlockEntity(RACK)).getItem(0))),
                        "blueprint_replicated");
                p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
            }
            if (savedAt >= 0 && ticks - savedAt == 195) p.teleportTo(level, 0.5, 81, 6, 180, -20);
            if (savedAt >= 0 && ticks - savedAt == 225) {
                p.setGameMode(GameType.SURVIVAL);
                p.getInventory().setItem(9, station.getItem(0).copy());
            }
            if (savedAt >= 0 && ticks - savedAt == 220) {
                REPORT.addProperty("complete", true);
                REPORT.addProperty(
                        "board_design_sha256", digest(DesignData.bytes(station.getItem(0))));
                REPORT.addProperty(
                        "rack_design_sha256",
                        digest(
                                DesignData.bytes(
                                        ((WorkshopEntity) level.getBlockEntity(RACK)).getItem(0))));
                write(server);
                server.saveEverything(true, true, true);
            }
        } catch (Exception ex) {
            REPORT.addProperty("failure", ex.toString());
            REPORT.addProperty("complete", false);
            Ski.LOGGER.error("Workshop validation failed", ex);
            write(server);
            server.halt(false);
        }
    }

    public static String digest(byte[] data) {
        try {
            return HexFormat.of()
                    .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void write(MinecraftServer server) {
        try {
            Path dir = server.getServerDirectory().resolve("workshop-evidence");
            Files.createDirectories(dir);
            Files.writeString(
                    dir.resolve("server.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(REPORT));
        } catch (Exception ex) {
            Ski.LOGGER.error("Could not write validation evidence", ex);
        }
    }
}
