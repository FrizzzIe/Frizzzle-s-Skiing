package dev.ski.network;

import dev.ski.core.route.Route;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ProfilePayloadTest {
	@Test
	void requestsPreserveProfileTokenSpeedAndDestination() {
		for (Route.Mode mode : Route.Mode.values()) {
			ProfileAskPayload original = new ProfileAskPayload(731, mode, new WayAskPayload(4096, 1.25F, 0.3F, true, -1234.5, 456.25));
			FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
			try {
				ProfileAskPayload.CODEC.encode(buffer, original);
				assertEquals(original, ProfileAskPayload.CODEC.decode(buffer));
				assertEquals(0, buffer.readableBytes());
			} finally { buffer.release(); }
		}
	}

	@Test
	void responsesPreserveRequestIdentityAndRouteGeometryIncludingNoRoute() {
		Route route = Route.of(new double[] {-17.5, 23.5}, new double[] {10.5, 50.5}, new float[] {200, 180}, new byte[] {0, 0});
		for (Route original : new Route[] {route, null}) {
			ProfileWayPayload payload = new ProfileWayPayload(924, Route.Mode.FAST, WayPayload.of(original));
			FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
			try {
				ProfileWayPayload.CODEC.encode(buffer, payload);
				ProfileWayPayload decoded = ProfileWayPayload.CODEC.decode(buffer);
				assertEquals(payload.request(), decoded.request());
				assertEquals(payload.mode(), decoded.mode());
				assertArrayEquals(payload.way().x(), decoded.way().x(), 0.00001);
				assertArrayEquals(payload.way().z(), decoded.way().z(), 0.00001);
				assertArrayEquals(payload.way().ground(), decoded.way().ground());
				assertArrayEquals(payload.way().surface(), decoded.way().surface());
				assertEquals(original == null, decoded.way().route() == null);
				assertEquals(0, buffer.readableBytes());
			} finally { buffer.release(); }
		}
	}

	@Test
	void originalRequestEncodingAndUnknownProfileRemainUsable() {
		WayAskPayload ask = new WayAskPayload(1024, 0.8F, 0.25F, false, 0, 0);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			WayAskPayload.CODEC.encode(buffer, ask);
			assertEquals(ask, WayAskPayload.CODEC.decode(buffer));
			assertEquals(Route.Mode.BALANCED, ask.wish(0, 0).mode());
			buffer.clear().writeVarInt(13).writeVarInt(999);
			WayAskPayload.CODEC.encode(buffer, ask);
			assertEquals(Route.Mode.BALANCED, ProfileAskPayload.CODEC.decode(buffer).mode());
		} finally { buffer.release(); }
	}
}
