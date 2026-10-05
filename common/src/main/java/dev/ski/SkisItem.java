package dev.ski;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Skis, worn on the feet. They are not armour, so the armour layer does not try to draw them. */
public class SkisItem extends Item implements Equipable {
	public SkisItem(Properties properties) {
		super(properties);
	}

	@Override
	public EquipmentSlot getEquipmentSlot() {
		return EquipmentSlot.FEET;
	}

	@Override
	public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
		return swapWithEquipmentSlot(this, level, player, hand);
	}

	public static boolean wornBy(Player player) {
		return player.getItemBySlot(EquipmentSlot.FEET).getItem() instanceof SkisItem;
	}
}
