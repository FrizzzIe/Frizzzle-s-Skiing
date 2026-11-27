package dev.ski.client.map;

import dev.ski.network.MapPayload;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Pure camera, projection, heightfield interpolation, and ray-heightfield picking math for the 3D map diorama.
 * Operates in target-relative coordinates to preserve single-precision stability far from world origin.
 */
final class MapView3D {
	static final float DEFAULT_YAW = 0F, DEFAULT_PITCH = 45F, MIN_PITCH = 18F, MAX_PITCH = 82F, FLAT_PITCH = 90F, FOV_DEG = 42F;

	record Hit(double x, double y, double z, boolean onTerrain) {}

	private float yawDeg = DEFAULT_YAW;
	private float pitchDeg = DEFAULT_PITCH;
	private float renderYawDeg = DEFAULT_YAW;
	private float renderPitchDeg = DEFAULT_PITCH;
	private float lastBlend = 1.0F;

	private double targetX, targetY, targetZ;
	private double distance = 128.0;
	private float exaggeration = 1.0F;
	private int width = 1, height = 1;
	private float eyeX, eyeY, eyeZ;

	private final Matrix4f projection = new Matrix4f();
	private final Matrix4f view = new Matrix4f();
	private final Matrix4f viewProj = new Matrix4f();
	private final Matrix4f invViewProj = new Matrix4f();
	private final Vector4f scratchVec = new Vector4f();

	float yawDeg() { return yawDeg; }
	float pitchDeg() { return pitchDeg; }
	float renderYawDeg() { return renderYawDeg; }
	float renderPitchDeg() { return renderPitchDeg; }
	double targetX() { return targetX; }
	double targetY() { return targetY; }
	double targetZ() { return targetZ; }
	double distance() { return distance; }
	float exaggeration() { return exaggeration; }
	int width() { return width; }
	int height() { return height; }
	float eyeX() { return eyeX; }
	float eyeY() { return eyeY; }
	float eyeZ() { return eyeZ; }
	Matrix4f projection() { return projection; }
	Matrix4f view() { return view; }

	/** Keeps close/mid views at 1:1 block height and adds modest macro relief only at wide scales. */
	static float exaggeration(double zoom) {
		double u = Mth.clamp((-Math.log(Math.max(zoom, 1e-4)) / Math.log(2.0) - 1.0) / 5.5, 0.0, 1.0);
		return (float) (1.0 + 0.38 * Math.pow(u, 1.35));
	}

	private void syncRenderAngles() {
		this.renderYawDeg = Mth.wrapDegrees(Mth.wrapDegrees(yawDeg) * lastBlend);
		this.renderPitchDeg = Mth.lerp(lastBlend, FLAT_PITCH, pitchDeg);
	}

	void orbit(double dragX, double dragY) {
		yawDeg = Mth.wrapDegrees((float) (yawDeg - dragX * 0.45));
		pitchDeg = Mth.clamp((float) (pitchDeg + dragY * 0.35), MIN_PITCH, MAX_PITCH);
		syncRenderAngles();
	}

	void resetOrientation() {
		yawDeg = DEFAULT_YAW;
		pitchDeg = DEFAULT_PITCH;
		syncRenderAngles();
	}

	boolean approachOrientation(float targetYaw, float targetPitch, float alpha) {
		float dYaw = Mth.wrapDegrees(targetYaw - yawDeg);
		float dPitch = targetPitch - pitchDeg;
		boolean moving;
		if (Math.abs(dYaw) < 0.05F && Math.abs(dPitch) < 0.05F) {
			yawDeg = Mth.wrapDegrees(targetYaw);
			pitchDeg = Mth.clamp(targetPitch, MIN_PITCH, MAX_PITCH);
			moving = false;
		} else {
			yawDeg = Mth.wrapDegrees(yawDeg + dYaw * alpha);
			pitchDeg = Mth.clamp(pitchDeg + dPitch * alpha, MIN_PITCH, MAX_PITCH);
			moving = true;
		}
		syncRenderAngles();
		return moving;
	}

	float playerArrowYaw(float playerYaw) {
		return playerYaw + renderYawDeg;
	}

	void configure(double targetX, double targetY, double targetZ, double zoom, int width, int height) {
		configure(targetX, targetY, targetZ, zoom, width, height, 1.0F);
	}

	void configure(double targetX, double targetY, double targetZ, double zoom, int width, int height, float blend) {
		this.targetX = targetX;
		this.targetY = targetY;
		this.targetZ = targetZ;
		this.width = Math.max(1, width);
		this.height = Math.max(1, height);

		float b = Mth.clamp(blend, 0F, 1F);
		this.lastBlend = b;
		syncRenderAngles();
		float reliefScale = b <= 0F ? 0F : (float) Math.pow(b, 1.15);
		this.exaggeration = exaggeration(zoom) * reliefScale;
		this.distance = Math.max(24.0, this.height / (2.0 * Math.max(zoom, 1e-4) * Math.tan(Math.toRadians(FOV_DEG * 0.5))));

		float near = Math.max(1.0F, (float) (distance * 0.04));
		float far = Math.max(near + 2000.0F, (float) (distance * 8.0));
		projection.identity().setPerspective((float) Math.toRadians(FOV_DEG), (float) this.width / this.height, near, far);

		double yawRad = Math.toRadians(renderYawDeg);
		double pitchRad = Math.toRadians(renderPitchDeg);
		double cosP = Math.cos(pitchRad), sinP = Math.sin(pitchRad);
		double sinY = Math.sin(yawRad), cosY = Math.cos(yawRad);
		float centerY = (float) (targetY * exaggeration);
		eyeX = (float) (distance * cosP * sinY);
		eyeY = centerY + (float) (distance * sinP);
		eyeZ = (float) (distance * cosP * cosY);
		// Analytical up vector perpendicular to forward stays singularity-free at pitch = 90 deg.
		float upX = (float) (-sinP * sinY);
		float upY = (float) cosP;
		float upZ = (float) (-sinP * cosY);

		view.identity().setLookAt(eyeX, eyeY, eyeZ, 0F, centerY, 0F, upX, upY, upZ);
		viewProj.set(projection).mul(view);
		invViewProj.set(viewProj).invert();
	}

	/** Projects a world coordinate into GUI screen pixels and NDC depth in {@code out[0..2]}. */
	boolean project(double wx, double wy, double wz, double[] out) {
		scratchVec.set((float) (wx - targetX), (float) (wy * exaggeration), (float) (wz - targetZ), 1F);
		viewProj.transform(scratchVec);
		if (scratchVec.w <= 1e-4F) {
			return false;
		}
		float invW = 1F / scratchVec.w;
		float ndcX = scratchVec.x * invW;
		float ndcY = scratchVec.y * invW;
		float ndcZ = scratchVec.z * invW;
		if (ndcZ < -1F || ndcZ > 1F) {
			return false;
		}
		out[0] = (ndcX * 0.5 + 0.5) * width;
		out[1] = (0.5 - ndcY * 0.5) * height;
		out[2] = ndcZ;
		return true;
	}

	/** Bilinearly samples height in blocks at world {@code (wx, wz)} across seen cells; {@code NaN} if unseen. */
	static float sampleHeight(@Nullable MapPayload map, double wx, double wz) {
		if (map == null) {
			return Float.NaN;
		}
		int side = map.side(), scale = map.scale();
		double fx = (wx - map.fromX()) / scale - 0.5;
		double fz = (wz - map.fromZ()) / scale - 0.5;
		if (fx < -0.5 || fz < -0.5 || fx > side - 0.5 || fz > side - 0.5) {
			return Float.NaN;
		}
		int x0 = Mth.clamp(Mth.floor(fx), 0, side - 1);
		int z0 = Mth.clamp(Mth.floor(fz), 0, side - 1);
		int x1 = Math.min(side - 1, x0 + 1);
		int z1 = Math.min(side - 1, z0 + 1);
		float tx = (float) Mth.clamp(fx - x0, 0.0, 1.0);
		float tz = (float) Mth.clamp(fz - z0, 0.0, 1.0);

		float sum = 0F, weightSum = 0F;
		float w00 = (1F - tx) * (1F - tz);
		float w10 = tx * (1F - tz);
		float w01 = (1F - tx) * tz;
		float w11 = tx * tz;

		int c00 = x0 + z0 * side;
		if (map.seen(c00)) { sum += map.height(c00) * w00; weightSum += w00; }
		if (x1 != x0) {
			int c10 = x1 + z0 * side;
			if (map.seen(c10)) { sum += map.height(c10) * w10; weightSum += w10; }
		}
		if (z1 != z0) {
			int c01 = x0 + z1 * side;
			if (map.seen(c01)) { sum += map.height(c01) * w01; weightSum += w01; }
		}
		if (x1 != x0 && z1 != z0) {
			int c11 = x1 + z1 * side;
			if (map.seen(c11)) { sum += map.height(c11) * w11; weightSum += w11; }
		}
		return weightSum > 1e-4F ? sum / weightSum : Float.NaN;
	}

	boolean screenRay(double screenX, double screenY, double[] outOriginRel, double[] outDir) {
		float ndcX = (float) (screenX / width * 2.0 - 1.0);
		float ndcY = (float) (1.0 - screenY / height * 2.0);
		Vector4f nearPt = new Vector4f(ndcX, ndcY, -1F, 1F);
		Vector4f farPt = new Vector4f(ndcX, ndcY, 1F, 1F);
		invViewProj.transform(nearPt);
		invViewProj.transform(farPt);
		if (Math.abs(nearPt.w) < 1e-6F || Math.abs(farPt.w) < 1e-6F) {
			return false;
		}
		double nx = nearPt.x / nearPt.w, ny = nearPt.y / nearPt.w, nz = nearPt.z / nearPt.w;
		double fx = farPt.x / farPt.w, fy = farPt.y / farPt.w, fz = farPt.z / farPt.w;
		double dx = fx - nx, dy = fy - ny, dz = fz - nz;
		double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (len < 1e-6) {
			return false;
		}
		outOriginRel[0] = nx;
		outOriginRel[1] = ny;
		outOriginRel[2] = nz;
		outDir[0] = dx / len;
		outDir[1] = dy / len;
		outDir[2] = dz / len;
		return true;
	}

	@Nullable
	Hit pickPlane(double screenX, double screenY, double worldY) {
		double[] ro = new double[3], rd = new double[3];
		if (!screenRay(screenX, screenY, ro, rd) || Math.abs(rd[1]) < 1e-5) {
			return null;
		}
		double t = (worldY * exaggeration - ro[1]) / rd[1];
		if (t <= 0.0 || t > distance * 16.0) {
			return null;
		}
		return new Hit(targetX + ro[0] + rd[0] * t, worldY, targetZ + ro[2] + rd[2] * t, false);
	}

	@Nullable
	Hit pick(@Nullable MapPayload map, double screenX, double screenY, float minY, float maxY) {
		if (exaggeration < 1e-4F) {
			Hit flat = pickPlane(screenX, screenY, targetY);
			if (flat != null && map != null) {
				float h = sampleHeight(map, flat.x(), flat.z());
				return Float.isNaN(h) ? flat : new Hit(flat.x(), h, flat.z(), true);
			}
			return flat;
		}
		double[] ro = new double[3], rd = new double[3];
		if (!screenRay(screenX, screenY, ro, rd)) {
			return null;
		}
		if (map != null) {
			double minX = map.fromX() - targetX;
			double maxX = map.fromX() + (double) map.side() * map.scale() - targetX;
			double minZ = map.fromZ() - targetZ;
			double maxZ = map.fromZ() + (double) map.side() * map.scale() - targetZ;
			double boxMinY = (Math.min(minY, maxY) - 8.0) * exaggeration;
			double boxMaxY = (Math.max(minY, maxY) + 8.0) * exaggeration;

			double tMin = 0.0, tMax = distance * 16.0;
			double[] bounds = {minX, maxX, boxMinY, boxMaxY, minZ, maxZ};
			boolean hitBox = true;
			for (int axis = 0; axis < 3; axis++) {
				double o = ro[axis], d = rd[axis], bMin = bounds[axis * 2], bMax = bounds[axis * 2 + 1];
				if (Math.abs(d) < 1e-8) {
					if (o < bMin || o > bMax) {
						hitBox = false;
						break;
					}
				} else {
					double inv = 1.0 / d;
					double t1 = (bMin - o) * inv, t2 = (bMax - o) * inv;
					if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
					tMin = Math.max(tMin, t1);
					tMax = Math.min(tMax, t2);
					if (tMin > tMax) {
						hitBox = false;
						break;
					}
				}
			}

			if (hitBox && tMax > 0.0) {
				double t0 = Math.max(0.0, tMin);
				double span = tMax - t0;
				double dt = Math.max(map.scale() * 0.5, span / 512.0);
				int steps = Math.max(1, Math.min(512, (int) Math.ceil(span / dt)));
				dt = span / steps;

				double tPrev = t0;
				boolean hadPrevAbove = false;
				for (int i = 0; i <= steps; i++) {
					double t = t0 + i * dt;
					double wx = targetX + ro[0] + rd[0] * t;
					double wz = targetZ + ro[2] + rd[2] * t;
					double ry = ro[1] + rd[1] * t;
					float h = sampleHeight(map, wx, wz);
					if (!Float.isNaN(h) && ry <= h * exaggeration) {
						if (!hadPrevAbove) {
							return new Hit(wx, h, wz, true);
						}
						double lo = tPrev, hi = t;
						for (int iter = 0; iter < 8; iter++) {
							double mid = 0.5 * (lo + hi);
							double mx = targetX + ro[0] + rd[0] * mid;
							double mz = targetZ + ro[2] + rd[2] * mid;
							double my = ro[1] + rd[1] * mid;
							float mh = sampleHeight(map, mx, mz);
							if (Float.isNaN(mh) || my > mh * exaggeration) {
								lo = mid;
							} else {
								hi = mid;
							}
						}
						double hitX = targetX + ro[0] + rd[0] * hi;
						double hitZ = targetZ + ro[2] + rd[2] * hi;
						float hitH = sampleHeight(map, hitX, hitZ);
						return new Hit(hitX, Float.isNaN(hitH) ? h : hitH, hitZ, true);
					}
					tPrev = t;
					hadPrevAbove = !Float.isNaN(h) && ry > h * exaggeration;
				}
			}
		}
		return pickPlane(screenX, screenY, targetY);
	}
}
