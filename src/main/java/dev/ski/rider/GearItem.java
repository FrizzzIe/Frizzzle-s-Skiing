package dev.ski.rider;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

/** Skis or a snowboard, worn on the feet. They are not armour, so the armour layer does not try to draw them. */
public class GearItem extends Item implements Equipable {
	/** Set on skis that are carried rather than stood on, though they are in the place for boots. */
	private static final String STOWED = "ski_stowed";

	/** Which of them this is. */
	public final Gear gear;

	public GearItem(Gear gear, Properties properties) {
		super(properties);
		this.gear = gear;
	}

	@Override
	public EquipmentSlot getEquipmentSlot() {
		return EquipmentSlot.FEET;
	}

	@Override
	public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
		// Skis put on by hand are put on to be stood on.
		stow(player.getItemInHand(hand), false);
		return swapWithEquipmentSlot(this, level, player, hand);
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
		if (dev.ski.workshop.DesignData.bytes(stack).length != 0) {
			var design = dev.ski.workshop.DesignData.read(stack);
			if (!design.title.isEmpty()) tooltip.add(Component.literal(design.title).withStyle(ChatFormatting.AQUA));
			if (!design.author.isEmpty()) tooltip.add(Component.translatable("workshop.ski.author", design.author).withStyle(ChatFormatting.GRAY));
		}
		if (stowed(stack)) {
			tooltip.add(Component.translatable(getDescriptionId() + ".stowed").withStyle(ChatFormatting.GRAY));
		}
	}

	/** Whether a player stands on skis. */
	public static boolean wornBy(Player player) {
		ItemStack stack = player.getItemBySlot(EquipmentSlot.FEET);
		return stack.getItem() instanceof GearItem && !stowed(stack);
	}

	/** Whether a player has skis with them that could be stood on or stepped out of. */
	public static boolean carriedBy(Player player) {
		return player.getItemBySlot(EquipmentSlot.FEET).getItem() instanceof GearItem;
	}

	public static boolean stowed(ItemStack stack) {
		return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(STOWED);
	}

	public static void stow(ItemStack stack, boolean stowed) {
		if (stowed(stack) != stowed) {
			CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
				if (stowed) {
					tag.putBoolean(STOWED, true);
				} else {
					tag.remove(STOWED);
				}
			});
		}
	}

	/** Steps a player out of the skis they have on, or back into them. To be called on the server. */
	public static void toggle(Player player) {
		ItemStack stack = player.getItemBySlot(EquipmentSlot.FEET);
		if (!(stack.getItem() instanceof GearItem) || player.isSpectator() || RiderState.of(player).isCrashing()) {
			return;
		}
		boolean stowed = !stowed(stack);
		stow(stack, stowed);
		String what = ((GearItem) stack.getItem()).gear == Gear.BOARD ? "message.ski.board." : "message.ski.";
		player.displayClientMessage(Component.translatable(what + (stowed ? "stowed" : "worn")), true);
		player.level().playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.ARMOR_EQUIP_GENERIC.value(), SoundSource.PLAYERS, 1, stowed ? 0.8F : 1.1F);
	}
}
