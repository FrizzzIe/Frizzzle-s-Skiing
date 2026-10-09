package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class SkiProfilePayloadTest {
	@Test
	void requestsPreserveProfileTokenSpeedAndDestination() {
		for (SkiRoute.Mode mode : SkiRoute.Mode.values()) {
			SkiProfileAskPayload original = new SkiProfileAskPayload(731, mode, new SkiAskPayload(4096, 1.25F, 0.3F, true, -1234.5, 456.25));
			FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
			try {
				SkiProfileAskPayload.CODEC.encode(buffer, original);
				assertEquals(original, SkiProfileAskPayload.CODEC.decode(buffer));
				assertEquals(0, buffer.readableBytes());
			} finally { buffer.release(); }
		}
	}

	@Test
	void responsesPreserveRequestIdentityAndRouteGeometryIncludingNoRoute() {
		SkiRoute route = SkiRoute.of(new double[] {-17.5, 23.5}, new double[] {10.5, 50.5}, new float[] {200, 180}, new byte[] {0, 0});
		for (SkiRoute original : new SkiRoute[] {route, null}) {
			SkiProfileWayPayload payload = new SkiProfileWayPayload(924, SkiRoute.Mode.FAST, SkiWayPayload.of(original));
			FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
			try {
				SkiProfileWayPayload.CODEC.encode(buffer, payload);
				SkiProfileWayPayload decoded = SkiProfileWayPayload.CODEC.decode(buffer);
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
		SkiAskPayload ask = new SkiAskPayload(1024, 0.8F, 0.25F, false, 0, 0);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			SkiAskPayload.CODEC.encode(buffer, ask);
			assertEquals(ask, SkiAskPayload.CODEC.decode(buffer));
			assertEquals(SkiRoute.Mode.BALANCED, ask.wish(0, 0).mode());
			buffer.clear().writeVarInt(13).writeVarInt(999);
			SkiAskPayload.CODEC.encode(buffer, ask);
			assertEquals(SkiRoute.Mode.BALANCED, SkiProfileAskPayload.CODEC.decode(buffer).mode());
		} finally { buffer.release(); }
	}
}
