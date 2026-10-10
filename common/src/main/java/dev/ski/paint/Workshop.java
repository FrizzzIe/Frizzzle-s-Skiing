package dev.ski.paint;

import dev.ski.Ski;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class Workshop {
    public static final WorkshopBlock BENCH =
            new WorkshopBlock(
                    false,
                    BlockBehaviour.Properties.of()
                            .strength(2.5F)
                            .sound(SoundType.WOOD)
                            .noOcclusion());
    public static final WorkshopBlock RACK =
            new WorkshopBlock(
                    true,
                    BlockBehaviour.Properties.of().strength(2).sound(SoundType.WOOD).noOcclusion());
    public static final BlockEntityType<WorkshopEntity> ENTITY =
            BlockEntityType.Builder.of(WorkshopEntity::new, BENCH, RACK).build(null);
    public static MenuType<WorkshopMenu> MENU;
    public static final Item BENCH_ITEM = new BlockItem(BENCH, new Item.Properties());
    public static final Item RACK_ITEM = new BlockItem(RACK, new Item.Properties());
    public static final Item SPRAY = new PaintTool(true, new Item.Properties().stacksTo(1));
    public static final Item BRUSH = new PaintTool(false, new Item.Properties().stacksTo(1));
    public static final Item PIGMENT = new Item(new Item.Properties());
    public static final Item TEMPLATE = new DesignTemplate(new Item.Properties().stacksTo(1));

    public static void blocks() {
        Registry.register(BuiltInRegistries.BLOCK, Ski.id("workshop"), BENCH);
        Registry.register(BuiltInRegistries.BLOCK, Ski.id("board_rack"), RACK);
    }

    public static void entities() {
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Ski.id("workshop"), ENTITY);
    }

    public static void menus(MenuType<WorkshopMenu> type) {
        MENU = Registry.register(BuiltInRegistries.MENU, Ski.id("workshop"), type);
    }

    public static void items() {
        Registry.register(BuiltInRegistries.ITEM, Ski.id("workshop"), BENCH_ITEM);
        Registry.register(BuiltInRegistries.ITEM, Ski.id("board_rack"), RACK_ITEM);
        Registry.register(BuiltInRegistries.ITEM, Ski.id("spray_can"), SPRAY);
        Registry.register(BuiltInRegistries.ITEM, Ski.id("paintbrush"), BRUSH);
        Registry.register(BuiltInRegistries.ITEM, Ski.id("pigment"), PIGMENT);
        Registry.register(BuiltInRegistries.ITEM, Ski.id("design_template"), TEMPLATE);
    }

    private Workshop() {}
}
