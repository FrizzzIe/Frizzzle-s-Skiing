package dev.ski.rider;

import dev.ski.core.rider.Forces;
import dev.ski.core.terrain.Surface;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * What a skier stands on: a pair of skis, or one board with both feet across it. They slide on the same snow
 * by the same edges, and what is here is where they differ, which is what there is to choose between them by.
 *
 * <p>Skis come with poles, and so get about where there is no hill to do it: over the flat, up a slope, and
 * sideways out of a corner. They are the faster in a tuck, there being less of a skier to the wind than of
 * someone who stands across the way they go.
 *
 * <p>A board has no poles. On the flat there is a foot to push with, which is slow, and it goes up nothing
 * to speak of: {@link GearItem#toggle} is how to get up a hill. What it has for that is a way to stop. Put
 * across the way it goes it is all edge, where skis have a snowplough: see {@link Physics#SWING}. And there
 * is more of it to lie on what gives, so that it goes over powder and water more easily.
 */
public enum Gear {
	SKIS(true, false, 1, 0.02, true, true, Forces.DRAG_TUCK, 2.5, Physics.SKIM, Surface.POWDER.drag, 0.4F, 1, 0.5),
	BOARD(false, true, 0.6, 0.012, false, false, Forces.DRAG / 4, 2, 0.3, 0.95, 0.25F, 1.4, 0.45);

	/** Whether there are poles in the hands: to push on at speed where the ground allows it, and to be seen. */
	public final boolean poles;
	/** Whether going slower is done by turning across the way that is gone, and not in a snowplough. */
	public final boolean across;
	/** How much of the speed that a surface lets a skier get to by pushing, this gets to. */
	public final double push;
	/** Pushing off: the speed it adds each tick. */
	public final double shove;
	/** Whether a push holds against a slope, so that hills can be climbed. Without it they can as far as a push is more than the hill's pull, and no steeper. */
	public final boolean climbs;
	/** Whether a step to the side can be taken, standing or nearly. */
	public final boolean sidesteps;
	/** Drag in a tuck, as {@link Physics#DRAG} is standing. */
	public final double tuck;
	/** Slipping faster than this many times what the edges hold, they let go, and slide. */
	public final double loose;
	/** Water holds up what goes at least this fast over it: see {@link Physics#SKIM}. */
	public final double skim;
	/** The drag of powder, as against that of snow that has been pressed. */
	public final double powder;
	/** How deep it is shown to run in powder snow, in blocks. It is held up by it all the same. */
	public final float sink;
	/**
	 * How much less it sinks into the deep snow of Microvoxel than skis do: as their width over its, which for a board
	 * is more, as it has more to lie on. See {@link dev.ski.core.terrain.Powder#rest}.
	 */
	public final double spread;
	/** How wide a trench it leaves in that snow, in blocks. */
	public final double track;

	Gear(boolean poles, boolean across, double push, double shove, boolean climbs, boolean sidesteps, double tuck, double loose, double skim, double powder,
			float sink, double spread, double track) {
		this.poles = poles;
		this.across = across;
		this.push = push;
		this.shove = shove;
		this.climbs = climbs;
		this.sidesteps = sidesteps;
		this.tuck = tuck;
		this.loose = loose;
		this.skim = skim;
		this.powder = powder;
		this.sink = sink;
		this.spread = spread;
		this.track = track;
	}

	/** How much a surface drags on this, as against snow on skis. */
	public double drag(Surface surface) {
		return surface == Surface.POWDER ? powder : surface.drag;
	}

	/** What a player stands on, or null if it is their own feet: what is carried and not stood on is not it. */
	public static Gear of(Player player) {
		ItemStack stack = player.getItemBySlot(EquipmentSlot.FEET);
		return stack.getItem() instanceof GearItem worn && !GearItem.stowed(stack) ? worn.gear : null;
	}
}
