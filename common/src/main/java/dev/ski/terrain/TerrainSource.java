package dev.ski.terrain;

/** A job-owned view of saved terrain. A missing or unreliable column returns null. */
public interface TerrainSource extends AutoCloseable {
	/** Matches the planner's ground classifications. */
	enum Kind { OPEN, TREE, WET, UNSEEN, WOODED }

	record Sample(float height, Kind kind, Terrain.Surface surface, int scale) {
		public Sample {
			if (!Float.isFinite(height) || kind == null || kind == Kind.UNSEEN || surface == null
					|| scale < 1 || scale > 32 || Integer.bitCount(scale) != 1) {
				throw new IllegalArgumentException("Invalid cached terrain sample");
			}
		}
	}

	Sample at(int x, int z, int scale);

	@Override
	default void close() {}
}
