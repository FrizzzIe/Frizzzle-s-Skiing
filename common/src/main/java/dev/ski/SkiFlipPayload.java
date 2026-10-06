package dev.ski;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * How far over a skier has turned in the air, which is not to be told from how they are seen to move. The
 * client that moves them sends it for as long as it changes, and the server passes it on to everyone who sees
 * them. That is the skier's own client too: it knows better and has no use for it, but whatever records what
 * that client is sent, to show it again, has the skier in it as one more player seen from outside.
 *
 * @param skier the id of the player, which is whoever sent it when a client did
 * @param flip  as {@link SkiState#flip}
 */
public record SkiFlipPayload(int skier, float flip) implements CustomPacketPayload {
	public static final Type<SkiFlipPayload> TYPE = new Type<>(Ski.id("flip"));
	public static final StreamCodec<ByteBuf, SkiFlipPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, SkiFlipPayload::skier, ByteBufCodecs.FLOAT, SkiFlipPayload::flip, SkiFlipPayload::new);

	/** What a server passes on of this, having had it from a player: nobody turns over who is not on skis. */
	public SkiFlipPayload from(Player player) {
		return new SkiFlipPayload(player.getId(), SkisItem.wornBy(player) && Float.isFinite(flip) ? flip : 0);
	}

	/** Had by a client, in whose world the skier is then seen so. */
	public void seen(Level level) {
		if (level.getEntity(skier) instanceof Player player && !player.isLocalPlayer()) {
			SkiState.of(player).told = flip;
		}
	}

	@Override
	public Type<SkiFlipPayload> type() {
		return TYPE;
	}
}
