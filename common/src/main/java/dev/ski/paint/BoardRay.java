package dev.ski.paint;

import net.minecraft.core.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

import java.util.HashSet;

/** Picks the board plane, including the tips extending outside the workbench's block. */
public final class BoardRay {
    public record Hit(WorkshopEntity station, int x, int y, Vec3 position, double distance) {}

    private BoardRay() {}

    public static Hit pick(Player p) {
        Vec3 eye = p.getEyePosition(), direction = p.getLookAngle();
        if (Math.abs(direction.y) < 1e-5) return null;
        var level = p.level();
        HashSet<BlockPos> checked = new HashSet<>();
        Hit nearest = null;
        for (double t = 0; t <= 5; t += 0.4) {
            BlockPos center = BlockPos.containing(eye.add(direction.scale(t)));
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dy = -1; dy <= 0; dy++) {
                        BlockPos pos = center.offset(dx, dy, dz);
                        if (!checked.add(pos) || !level.hasChunkAt(pos)) continue;
                        if (!(level.getBlockEntity(pos) instanceof WorkshopEntity station)
                                || station.rack()
                                || station.isEmpty()) continue;
                        double distance = (pos.getY() + 0.76 - eye.y) / direction.y;
                        if (distance < 0
                                || distance > 5
                                || nearest != null && distance >= nearest.distance) continue;
                        Vec3 at = eye.add(direction.scale(distance));
                        double yaw =
                                Math.toRadians(
                                        station.getBlockState()
                                                .getValue(WorkshopBlock.FACING)
                                                .toYRot());
                        double x = at.x - pos.getX() - 0.5, z = at.z - pos.getZ() - 0.5;
                        double localX = x * Math.cos(yaw) + z * Math.sin(yaw),
                                localZ = -x * Math.sin(yaw) + z * Math.cos(yaw);
                        boolean board =
                                station.getItem(0).getItem() instanceof dev.ski.SkisItem item
                                        && item.gear == dev.ski.SkiGear.BOARD;
                        double half = board ? 3.65 / 16.0 : 1.65 / 16.0;
                        // Skis are laid side by side, with one shared tool coordinate for their
                        // matching design.
                        int side = 0;
                        if (!board) {
                            side = localX > 0 ? 1 : 0;
                            localX += side == 0 ? 0.15 : -0.15;
                        }
                        int u = (int) Math.floor((localX / half + 1) * BoardDesign.WIDTH / 2),
                                v =
                                        (int)
                                                Math.floor(
                                                        (localZ + (board ? 15 : 17) / 16.0)
                                                                / (30 / 16.0)
                                                                * BoardDesign.HEIGHT);
                        if (!BoardRaster.inside(u, v, board)) continue;
                        BlockHitResult obstruction =
                                level.clip(
                                        new ClipContext(
                                                eye,
                                                at,
                                                ClipContext.Block.COLLIDER,
                                                ClipContext.Fluid.NONE,
                                                p));
                        if (obstruction.getType() != HitResult.Type.MISS
                                && obstruction.getLocation().distanceTo(eye) + 0.03 < distance)
                            continue;
                        nearest =
                                new Hit(
                                        station,
                                        u + (side == 1 ? BoardDesign.WIDTH : 0),
                                        v,
                                        at,
                                        distance);
                    }
        }
        return nearest;
    }
}
