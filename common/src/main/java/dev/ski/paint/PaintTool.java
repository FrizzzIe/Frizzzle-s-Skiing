package dev.ski.paint;

import dev.ski.paint.BoardDesign.*;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import org.joml.Vector3f;

import java.io.IOException;
import java.util.*;
import java.util.function.BiConsumer;

public final class PaintTool extends Item {
    public static BiConsumer<Player, InteractionHand> configure = (p, h) -> {};
    public final boolean spray;
    private static final Map<LivingEntity, Trail> TRAILS = new WeakHashMap<>();

    private record Trail(WorkshopEntity station, int surface, int layer, int mark, long time) {}

    public PaintTool(boolean spray, Properties properties) {
        super(properties);
        this.spray = spray;
    }

    private static int value(ItemStack s, String key, int fallback) {
        var t = s.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return t.contains(key) ? t.getInt(key) : fallback;
    }

    public static int color(ItemStack s) {
        return value(s, "ski_paint_color", 0xff27b9d4) | 0xff000000;
    }

    public static int radius(ItemStack s) {
        return BoardDesign.clamp(value(s, "ski_paint_radius", 10), 1, 48);
    }

    public static int opacity(ItemStack s) {
        return BoardDesign.clamp(value(s, "ski_paint_opacity", 80), 1, 255);
    }

    public static int ink(ItemStack s) {
        return BoardDesign.clamp(value(s, "ski_paint_ink", 512), 0, 2048);
    }

    public static void settings(ItemStack s, int color, int radius, int opacity) {
        CustomData.update(
                DataComponents.CUSTOM_DATA,
                s,
                t -> {
                    t.putInt("ski_paint_color", color | 0xff000000);
                    t.putInt("ski_paint_radius", BoardDesign.clamp(radius, 1, 48));
                    t.putInt("ski_paint_opacity", BoardDesign.clamp(opacity, 1, 255));
                });
    }

    private static void ink(ItemStack s, int n) {
        CustomData.update(DataComponents.CUSTOM_DATA, s, t -> t.putInt("ski_paint_ink", n));
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        return ctx.getPlayer() == null
                ? InteractionResult.PASS
                : use(ctx.getLevel(), ctx.getPlayer(), ctx.getHand()).getResult();
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player p, InteractionHand hand) {
        ItemStack stack = p.getItemInHand(hand),
                other =
                        p.getItemInHand(
                                hand == InteractionHand.MAIN_HAND
                                        ? InteractionHand.OFF_HAND
                                        : InteractionHand.MAIN_HAND);
        if (other.getItem() instanceof DyeItem dye) {
            if (!level.isClientSide) {
                settings(
                        stack,
                        dye.getDyeColor().getTextureDiffuseColor(),
                        radius(stack),
                        opacity(stack));
                if (ink(stack) < 2048) {
                    ink(stack, Math.min(2048, ink(stack) + 256));
                    other.consume(1, p);
                }
                p.displayClientMessage(
                        Component.translatable("workshop.ski.refilled", ink(stack)), true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        if (p.isShiftKeyDown()) {
            if (level.isClientSide) configure.accept(p, hand);
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        if (!p.isSpectator()) {
            p.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        return InteractionResultHolder.pass(stack);
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 72000;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.NONE;
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remaining) {
        TRAILS.remove(entity);
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remaining) {
        if (level.isClientSide || !(entity instanceof Player p) || (remaining & 1) != 0) return;
        BoardRay.Hit hit = BoardRay.pick(p);
        if (hit == null) return;
        WorkshopEntity station = hit.station();
        if (!station.allowed(p)
                || !p.mayUseItemAt(station.getBlockPos(), net.minecraft.core.Direction.UP, stack))
            return;
        if (station.busy()) {
            station.message(p, "busy");
            p.stopUsingItem();
            return;
        }
        if (!p.isCreative() && ink(stack) == 0) {
            station.message(p, "empty_ink");
            p.stopUsingItem();
            return;
        }
        int side = hit.x() / BoardDesign.WIDTH,
                x = hit.x() % BoardDesign.WIDTH,
                surface = side * 2 + (station.flipped ? 1 : 0);
        BoardDesign design = DesignData.read(station.getItem(0));
        int layerIndex = -1;
        for (int i = design.layers.size() - 1; i >= 0; i--) {
            Layer l = design.layers.get(i);
            if (l.surface == surface && !l.locked && l.visible) {
                layerIndex = i;
                break;
            }
        }
        if (layerIndex < 0) {
            if (design.layers.size() >= BoardDesign.MAX_LAYERS) {
                station.message(p, "capacity");
                return;
            }
            design.layers.add(new Layer("Spray", surface));
            layerIndex = design.layers.size() - 1;
        }
        Layer layer = design.layers.get(layerIndex);
        int
                r =
                        BoardDesign.clamp(
                                (int) (radius(stack) * (spray ? 0.5 + hit.distance() * 0.3 : 1)),
                                1,
                                48),
                alpha = spray ? opacity(stack) : 255;
        Trail trail = TRAILS.get(p);
        boolean append =
                trail != null
                        && trail.station == station
                        && trail.surface == surface
                        && trail.layer == layerIndex
                        && level.getGameTime() - trail.time <= 4
                        && trail.mark < layer.marks.size();
        Mark mark =
                new Mark(
                        spray ? Tool.SPRAY : Tool.BRUSH,
                        color(stack),
                        color(stack),
                        r,
                        alpha,
                        0,
                        "",
                        new int[] {x, hit.y()});
        int index = layer.marks.size();
        try {
            if (append) {
                Mark old = layer.marks.get(trail.mark);
                if (old.tool() == mark.tool()
                        && old.color() == mark.color()
                        && old.radius() == r
                        && old.points().length < 2048
                        && design.points() < BoardDesign.MAX_POINTS) {
                    int[] points = Arrays.copyOf(old.points(), old.points().length + 2);
                    points[points.length - 2] = x;
                    points[points.length - 1] = hit.y();
                    mark = new Mark(old.tool(), old.color(), old.second(), r, alpha, 0, "", points);
                    layer.marks.set(trail.mark, mark);
                    index = trail.mark;
                } else design.add(layer, mark);
            } else design.add(layer, mark);
            design.author = p.getName().getString();
            DesignData.write(station.getItem(0), design);
            station.changed();
            TRAILS.put(p, new Trail(station, surface, layerIndex, index, level.getGameTime()));
            if (!p.isCreative()) ink(stack, ink(stack) - 1);
            if (level instanceof ServerLevel server) {
                int c = color(stack);
                server.sendParticles(
                        new DustParticleOptions(
                                new Vector3f(
                                        (c >> 16 & 255) / 255F,
                                        (c >> 8 & 255) / 255F,
                                        (c & 255) / 255F),
                                spray ? 0.65F : 0.3F),
                        hit.position().x,
                        hit.position().y + 0.025,
                        hit.position().z,
                        spray ? 4 : 1,
                        0.035,
                        0.015,
                        0.035,
                        0);
            }
            if (remaining % 10 == 0)
                level.playSound(
                        null,
                        station.getBlockPos(),
                        spray ? SoundEvents.FIRE_EXTINGUISH : SoundEvents.BRUSH_GENERIC,
                        SoundSource.BLOCKS,
                        0.12F,
                        spray ? 1.5F : 1);
        } catch (IOException | IllegalStateException ex) {
            station.message(p, "capacity");
            p.stopUsingItem();
        }
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return ink(stack) < 512;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.min(13, Math.round(ink(stack) * 13F / 512));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return color(stack) & 0xffffff;
    }

    @Override
    public void appendHoverText(
            ItemStack s, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("workshop.ski.tool_hint").withStyle(ChatFormatting.GRAY));
        lines.add(
                Component.translatable("workshop.ski.ink", ink(s)).withStyle(ChatFormatting.AQUA));
    }
}
