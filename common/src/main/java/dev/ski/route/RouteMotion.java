package dev.ski.route;

import dev.ski.rider.Physics;
import dev.ski.terrain.Terrain;

/** A longitudinal planning estimate, in blocks and ticks; it does not move the player. */
final class RouteMotion {
	static final double GRIP = 0.1;
	double speed, store, air, vertical, ticks, airborneTicks, loss;

	RouteMotion(double speed) { this.speed = Math.max(0, Math.min(4, speed)); }

	void set(RouteMotion other) {
		speed = other.speed; store = other.store; air = other.air; vertical = other.vertical;
		ticks = airborneTicks = loss = 0;
	}

	RouteMotion copy() {
		RouteMotion result = new RouteMotion(speed);
		result.set(this);
		return result;
	}

	/** A bend of this curvature needs lateral acceleration v²/r; excess speed must be shed. */
	void turn(double curvature, Terrain.Surface surface, double steep) {
		if (curvature < 1.0E-6) return;
		double limit = Math.sqrt(GRIP * surface.grip / (Math.sqrt(1 + steep * steep) * curvature));
		if (speed > limit) {
			loss += speed - limit;
			ticks += (speed - limit) / 0.025;
			store *= limit * limit / Math.max(0.01, speed * speed);
			speed = limit;
		}
	}

	/**
	 * Follow a sampled profile. Negative vertical curvature can require more downward acceleration than
	 * gravity provides; flight then carries horizontal speed and vertical velocity until landing.
	 * A concave profile redirects speed without inventing energy. Terrain steps are represented by fitted
	 * slopes for contact, and actual elevation differences for potential energy.
	 */
	void advance(double along, double rise, double beforeSlope, double afterSlope, Terrain.Surface surface) {
		advance(along, rise, beforeSlope, afterSlope, surface, 1);
	}

	void advance(double along, double rise, double beforeSlope, double afterSlope, Terrain.Surface surface, int resolution) {
		// A coarse grid has no terrain observations between its samples; integrate at that resolution.
		int parts = Math.max(1, (int) Math.ceil(along / Math.max(2, resolution)));
		double ds = along / parts, dh = rise / parts;
		for (int part = 0; part < parts; part++) {
			double a = beforeSlope + (afterSlope - beforeSlope) * part / parts;
			double b = beforeSlope + (afterSlope - beforeSlope) * (part + 1) / parts;
			double came = speed, dt = ds / Math.max(0.2, speed);
			boolean flight = air > 0 || speed * speed * (b - a) / ds < -Physics.GRAVITY;
			if (flight) {
				if (air <= 0) vertical = speed * a;
				// Compare flight with the smooth fitted profile, so one-block stairs do not act as ramps.
				double groundChange = (a + b) * 0.5 * ds;
				air += vertical * dt - 0.5 * Physics.GRAVITY * dt * dt - groundChange;
				vertical -= Physics.GRAVITY * dt;
				speed *= Math.exp(-0.004 * dt);
				airborneTicks += dt;
				if (air <= 0) {
					double into = Math.max(0, (speed * b - vertical) / Math.sqrt(1 + b * b));
					speed = Math.max(0, (speed + vertical * b) / (1 + b * b));
					speed *= 1 - Math.min(0.12, Math.max(0, into - 0.4) * 0.2);
					loss += Math.max(0, came - speed);
					store *= Math.min(1, speed * speed / Math.max(0.01, came * came));
					air = 0;
				}
			} else {
				double worth = 1 + a * a, energy = speed * speed * worth / 2;
				double gravity = -Physics.SLIDE * dh;
				// Forward skiing tucks above walking speed, as in Physics.
				double drag = speed > 0.25 ? Physics.DRAG_TUCK : Physics.DRAG;
				double resistance = (surface.friction + drag * surface.drag * speed * speed * speed) * ds * worth;
				if (surface.skiable() && gravity > 0) store = Math.min(Physics.STORE_MOST, store + Physics.SAVED * Math.min(gravity, resistance));
				double remaining = Math.max(0, energy + gravity - resistance);
				if (surface.skiable() && remaining < energy) {
					double paid = Math.min(store, energy - remaining);
					remaining += paid;
					store -= paid;
				}
				speed = Math.min(4, Math.sqrt(2 * remaining / (1 + b * b)));
				if (!surface.skiable()) { speed = 0.12; store = 0; }
				else speed = Math.max(surface.push, speed);
				vertical = speed * b;
				dt = 2 * ds / Math.max(0.24, came + speed);
			}
			ticks += dt;
		}
	}
}
