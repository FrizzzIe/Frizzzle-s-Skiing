package dev.ski.paint;

import com.mojang.serialization.MapCodec;

import dev.ski.SkisItem;

import net.minecraft.core.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;

public final class WorkshopBlock extends BaseEntityBlock {
    private static final MapCodec<WorkshopBlock> CODEC =
            simpleCodec(p -> new WorkshopBlock(false, p));
    private static final MapCodec<WorkshopBlock> RACK_CODEC =
            simpleCodec(p -> new WorkshopBlock(true, p));
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public final boolean rack;

    public WorkshopBlock(boolean rack, Properties properties) {
        super(properties);
        this.rack = rack;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return rack ? RACK_CODEC : CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected VoxelShape getShape(
            BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return rack ? Block.box(2, 0, 2, 14, 16, 14) : Block.box(0, 0, 0, 16, 11, 16);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WorkshopEntity(pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(
            ItemStack stack,
            BlockState state,
            Level level,
            BlockPos pos,
            Player player,
            InteractionHand hand,
            BlockHitResult hit) {
        if (stack.getItem() instanceof PaintTool || stack.getItem() instanceof DesignTemplate)
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        if (stack.getItem() instanceof SkisItem
                && level.getBlockEntity(pos) instanceof WorkshopEntity station) {
            if (!level.isClientSide && station.getItem(0).isEmpty() && station.allowed(player)) {
                ItemStack board = stack.copyWithCount(1);
                DesignData.identify(board);
                station.setItem(0, board);
                stack.consume(1, player);
                station.sound();
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(
            BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide
                && level.getBlockEntity(pos) instanceof WorkshopEntity station
                && station.allowed(player)) {
            if (player.isShiftKeyDown()) {
                if (station.busy()) station.message(player, "busy");
                else {
                    ItemStack board = station.removeItemNoUpdate(0);
                    if (!board.isEmpty() && !player.getInventory().add(board))
                        player.drop(board, false);
                    station.changed();
                    station.sound();
                }
            } else if (station.getItem(0).isEmpty()) station.message(player, "insert");
            else if (rack) {
                station.flipped = !station.flipped;
                station.changed();
            } else if (station.busy()) station.message(player, "busy");
            else player.openMenu(station);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(
            BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock())
                && level.getBlockEntity(pos) instanceof WorkshopEntity station)
            Containers.dropContents(level, pos, station);
        super.onRemove(state, level, pos, next, moving);
    }
}
