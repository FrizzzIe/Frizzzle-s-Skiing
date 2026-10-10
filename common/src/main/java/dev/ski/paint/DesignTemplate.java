package dev.ski.paint;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;

import java.io.IOException;
import java.util.List;

public final class DesignTemplate extends Item {
    public DesignTemplate(Properties p) {
        super(p);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (!(ctx.getLevel().getBlockEntity(ctx.getClickedPos()) instanceof WorkshopEntity station)
                || ctx.getPlayer() == null) return InteractionResult.PASS;
        var p = ctx.getPlayer();
        if (!ctx.getLevel().isClientSide && station.allowed(p) && !station.isEmpty()) {
            if (station.busy()) station.message(p, "busy");
            else if (DesignData.bytes(ctx.getItemInHand()).length == 0)
                station.message(p, "blank_template");
            else
                try {
                    BoardDesign d = BoardDesign.decode(DesignData.bytes(ctx.getItemInHand()));
                    int cost = WorkshopMenu.pigmentCost(DesignData.read(station.getItem(0)), d);
                    if (!p.isCreative() && WorkshopMenu.available(p, Workshop.PIGMENT) < cost)
                        station.message(p, "pigment");
                    else {
                        DesignData.write(station.getItem(0), d);
                        WorkshopMenu.spend(p, Workshop.PIGMENT, cost);
                        station.changed();
                        station.sound();
                        station.message(p, "saved");
                    }
                } catch (IOException ex) {
                    station.message(p, "invalid");
                }
        }
        return InteractionResult.sidedSuccess(ctx.getLevel().isClientSide);
    }

    @Override
    public void appendHoverText(
            ItemStack s, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
        BoardDesign d = DesignData.read(s);
        if (!d.title.isEmpty())
            lines.add(Component.literal(d.title).withStyle(ChatFormatting.AQUA));
        if (!d.author.isEmpty())
            lines.add(
                    Component.translatable("workshop.ski.author", d.author)
                            .withStyle(ChatFormatting.GRAY));
        lines.add(
                Component.translatable("workshop.ski.template_hint")
                        .withStyle(ChatFormatting.GRAY));
    }
}
