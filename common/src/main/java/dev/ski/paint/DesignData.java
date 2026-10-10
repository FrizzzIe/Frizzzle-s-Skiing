package dev.ski.paint;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.io.IOException;
import java.util.UUID;

/** Keeps drawings on the actual item, alongside other mods' custom data. */
public final class DesignData {
    public static final String DRAWING = "ski_design",
            REVISION = "ski_design_revision",
            ID = "ski_board_id";

    private DesignData() {}

    public static byte[] bytes(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag()
                .getByteArray(DRAWING);
    }

    public static int revision(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag()
                .getInt(REVISION);
    }

    public static String id(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag()
                .getString(ID);
    }

    public static BoardDesign read(ItemStack stack) {
        byte[] data = bytes(stack);
        if (data.length != 0)
            try {
                return BoardDesign.decode(data);
            } catch (IOException ignored) {
            }
        return new BoardDesign();
    }

    public static void identify(ItemStack stack) {
        if (id(stack).isEmpty())
            CustomData.update(
                    DataComponents.CUSTOM_DATA,
                    stack,
                    tag -> tag.putString(ID, UUID.randomUUID().toString()));
    }

    public static void write(ItemStack stack, BoardDesign design) throws IOException {
        byte[] data = design.encode();
        identify(stack);
        CustomData.update(
                DataComponents.CUSTOM_DATA,
                stack,
                tag -> {
                    tag.putByteArray(DRAWING, data);
                    tag.putInt(REVISION, tag.getInt(REVISION) + 1);
                });
    }
}
