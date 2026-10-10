package dev.ski.paint;

import net.minecraft.world.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;

import java.io.*;
import java.util.function.Consumer;

public final class WorkshopMenu extends AbstractContainerMenu {
    public final WorkshopEntity station;
    private ByteArrayOutputStream upload;
    private int uploadId, nextPart, totalParts, uploadRevision, uploadOperation;
    private long uploadAt;

    public WorkshopMenu(int id, Inventory inv) {
        this(id, inv, null);
    }

    public WorkshopMenu(int id, Inventory inv, WorkshopEntity station) {
        super(Workshop.MENU, id);
        this.station = station;
        addSlot(
                new Slot(station == null ? new SimpleContainer(1) : station, 0, -1000, -1000) {
                    @Override
                    public boolean mayPlace(ItemStack stack) {
                        return false;
                    }

                    @Override
                    public boolean mayPickup(Player player) {
                        return false;
                    }
                });
    }

    public ItemStack board() {
        return getSlot(0).getItem();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return station == null
                || station.allowed(player) && station.editing(player) && !station.isEmpty();
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (station != null) station.release(player);
        upload = null;
    }

    public static int pigmentCost(BoardDesign old, BoardDesign next) {
        // Charge for new or transformed marks, but neither layer housekeeping nor undo refunds
        // paint.
        java.util.Set<String> existing = new java.util.HashSet<>();
        for (var l : old.layers) for (var m : l.marks) existing.add(signature(l.surface, m));
        int count = 0;
        for (var l : next.layers)
            for (var m : l.marks) if (!existing.contains(signature(l.surface, m))) count++;
        for (int s = 0; s < 4; s++) if (old.base[s] != next.base[s]) count += 4;
        if (old.binding != next.binding || old.edge != next.edge) count += 2;
        return (count + 15) / 16;
    }

    private static String signature(int surface, BoardDesign.Mark m) {
        return surface
                + ":"
                + m.tool()
                + ":"
                + m.color()
                + ":"
                + m.second()
                + ":"
                + m.radius()
                + ":"
                + m.opacity()
                + ":"
                + m.angle()
                + ":"
                + m.text()
                + ":"
                + java.util.Arrays.toString(m.points());
    }

    public static int available(Player p, Item item) {
        int n = 0;
        for (ItemStack s : p.getInventory().items) if (s.is(item)) n += s.getCount();
        return n;
    }

    public static boolean spend(Player p, Item item, int count) {
        if (p.isCreative() || count <= 0) return true;
        if (available(p, item) < count) return false;
        for (ItemStack s : p.getInventory().items)
            if (s.is(item)) {
                int n = Math.min(count, s.getCount());
                s.shrink(n);
                count -= n;
                if (count == 0) break;
            }
        p.getInventory().setChanged();
        return true;
    }

    public void receive(Player p, WorkshopPayload packet, Consumer<WorkshopResult> reply) {
        if (station == null || !stillValid(p) || packet.menu() != containerId) return;
        if (packet.operation() == 2) {
            station.flipped = !station.flipped;
            station.changed();
            reply.accept(new WorkshopResult(containerId, DesignData.revision(board()), "flipped"));
            return;
        }
        if (packet.part() == 0) {
            upload = new ByteArrayOutputStream();
            uploadId = packet.batch();
            nextPart = 0;
            totalParts = packet.total();
            uploadRevision = packet.revision();
            uploadOperation = packet.operation();
            uploadAt = p.level().getGameTime();
        }
        if (upload == null
                || packet.batch() != uploadId
                || packet.part() != nextPart
                || packet.total() != totalParts
                || packet.revision() != uploadRevision
                || packet.operation() != uploadOperation
                || p.level().getGameTime() - uploadAt > 200
                || upload.size() + packet.data().length > BoardDesign.MAX_BYTES) {
            upload = null;
            reply.accept(
                    new WorkshopResult(containerId, DesignData.revision(board()), "upload_error"));
            return;
        }
        upload.writeBytes(packet.data());
        nextPart++;
        if (nextPart != totalParts) return;
        byte[] data = upload.toByteArray();
        upload = null;
        if (DesignData.revision(board()) != uploadRevision) {
            reply.accept(new WorkshopResult(containerId, DesignData.revision(board()), "conflict"));
            return;
        }
        try {
            BoardDesign next = BoardDesign.decode(data), old = DesignData.read(board());
            next.author = p.getName().getString();
            int cost = pigmentCost(old, next);
            if (!p.isCreative() && available(p, Workshop.PIGMENT) < cost) {
                reply.accept(new WorkshopResult(containerId, uploadRevision, "pigment"));
                return;
            }
            if (uploadOperation == 1 && !p.isCreative() && available(p, Items.PAPER) < 1) {
                reply.accept(new WorkshopResult(containerId, uploadRevision, "paper"));
                return;
            }
            // Validate the final server-authored document before consuming any materials.
            next.encode();
            DesignData.write(board(), next);
            spend(p, Workshop.PIGMENT, cost);
            if (uploadOperation == 1) {
                ItemStack template = new ItemStack(Workshop.TEMPLATE);
                DesignData.write(template, next);
                spend(p, Items.PAPER, 1);
                if (!p.getInventory().add(template)) p.drop(template, false);
            }
            station.changed();
            broadcastChanges();
            reply.accept(
                    new WorkshopResult(
                            containerId,
                            DesignData.revision(board()),
                            uploadOperation == 1 ? "template_saved" : "saved"));
        } catch (IOException | IllegalArgumentException ex) {
            reply.accept(new WorkshopResult(containerId, DesignData.revision(board()), "invalid"));
        }
    }
}
