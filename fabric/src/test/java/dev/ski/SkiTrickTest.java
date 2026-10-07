package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class SkiTrickTest {
	private static final float EXACT = 1.0E-3F;

	@Test
	void rotationBuildsUpAStepAtATimeAndCoastsDownWhenLessIsAsked() {
		assertEquals(2, SkiPhysics.spin(0, 18), EXACT);
		assertEquals(18, SkiPhysics.spin(17, 18), EXACT);
		assertEquals(3, SkiPhysics.spin(5, -18), EXACT);
		assertEquals(10.8F, SkiPhysics.spin(18, 0), EXACT);
		// Half stick asks for half the rate, and what there is beyond that goes as it would with the stick let go.
		assertEquals(14.4F, SkiPhysics.spin(18, 9), EXACT);
		assertEquals(-14.4F, SkiPhysics.spin(-18, -9), EXACT);
	}

	@Test
	void tiltFromUprightCombinesBothAxes() {
		assertEquals(0, SkiPhysics.askew(0, 0), EXACT);
		assertEquals(90, SkiPhysics.askew(90, 0), EXACT);
		assertEquals(40, SkiPhysics.askew(0, -40), EXACT);
		assertEquals(180, SkiPhysics.askew(180, 0), EXACT);
		assertEquals(60, SkiPhysics.askew(45, 45), 0.01F);
		// Half over forwards and half over sideways is the right way up, facing the other way.
		assertEquals(0, SkiPhysics.askew(180, 180), 0.1F);
		assertEquals(30, SkiPhysics.askew(150, -180), 0.1F);
	}

	@Test
	void spinsAreCountedInHalfTurnsWithALittleForgivenAtTheEnd() {
		assertEquals(0, SkiPhysics.spun(0));
		assertEquals(0, SkiPhysics.spun(134));
		assertEquals(180, SkiPhysics.spun(135));
		assertEquals(-180, SkiPhysics.spun(-140));
		assertEquals(180, SkiPhysics.spun(314));
		assertEquals(360, SkiPhysics.spun(320));
		assertEquals(-720, SkiPhysics.spun(-700));
	}

	@Test
	void flipPayloadCarriesBothAxes() {
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			SkiFlipPayload.CODEC.encode(buffer, new SkiFlipPayload(7, -412.5F, 93.25F));
			SkiFlipPayload decoded = SkiFlipPayload.CODEC.decode(buffer);
			assertEquals(7, decoded.skier());
			assertEquals(-412.5F, decoded.flip());
			assertEquals(93.25F, decoded.wheel());
			assertEquals(0, buffer.readableBytes());
		} finally {
			buffer.release();
		}
	}
}
