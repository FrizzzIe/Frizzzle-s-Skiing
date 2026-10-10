package dev.ski.paint;

import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

public final class WorkshopEntity extends BlockEntity implements Container, MenuProvider {
    private ItemStack board = ItemStack.EMPTY;
    public boolean flipped;
    private UUID editor;

    public WorkshopEntity(BlockPos pos, BlockState state) {
        super(Workshop.ENTITY, pos, state);
    }

    public boolean rack() {
        return getBlockState().is(Workshop.RACK);
    }

    public boolean allowed(Player p) {
        return level != null
                && !p.isSpectator()
                && level.mayInteract(p, worldPosition)
                && stillValid(p);
    }

    public boolean busy() {
        if (editor == null || level == null || level.getServer() == null) return false;
        ServerPlayer p = level.getServer().getPlayerList().getPlayer(editor);
        if (p == null || !(p.containerMenu instanceof WorkshopMenu menu) || menu.station != this) {
            editor = null;
            return false;
        }
        return true;
    }

    public void release(Player player) {
        if (player.getUUID().equals(editor)) editor = null;
    }

    public boolean editing(Player player) {
        return player.getUUID().equals(editor);
    }

    public void changed() {
        setChanged();
        if (level != null)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public void sound() {
        if (level != null)
            level.playSound(
                    null,
                    worldPosition,
                    SoundEvents.ARMOR_EQUIP_LEATHER.value(),
                    SoundSource.BLOCKS,
                    0.65F,
                    1);
    }

    public void message(Player player, String key) {
        player.displayClientMessage(Component.translatable("workshop.ski." + key), true);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.ski.workshop");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        if (!allowed(player) || busy() || board.isEmpty()) return null;
        editor = player.getUUID();
        return new WorkshopMenu(id, inventory, this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider);
        if (!board.isEmpty()) tag.put("Board", board.save(provider));
        tag.putBoolean("Flipped", flipped);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
        board = ItemStack.parse(provider, tag.getCompound("Board")).orElse(ItemStack.EMPTY);
        flipped = tag.getBoolean("Flipped");
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider provider) {
        return saveWithoutMetadata(provider);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public int getContainerSize() {
        return 1;
    }

    @Override
    public boolean isEmpty() {
        return board.isEmpty();
    }

    @Override
    public ItemStack getItem(int slot) {
        return slot == 0 ? board : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int count) {
        if (slot != 0) return ItemStack.EMPTY;
        ItemStack out = board.split(count);
        changed();
        return out;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        if (slot != 0) return ItemStack.EMPTY;
        ItemStack out = board;
        board = ItemStack.EMPTY;
        return out;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (slot == 0) {
            board = stack;
            changed();
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return Container.stillValidBlockEntity(this, player);
    }

    @Override
    public void clearContent() {
        board = ItemStack.EMPTY;
        changed();
    }
}
