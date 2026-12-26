package dev.ski.core.route;

import java.util.Arrays;

import dev.ski.core.math.Maths;

/**
 * Shared line-of-sight corner cutting, ~1-block resampling, and obstacle-aware Laplacian smoothing
 * for grid-searched paths in {@link RouteFinder} and {@link RouteRecommender}.
 */
final class PathSmoother {
	static final int CUT = 32;
	static final float CUT_STEEPER = 0.05F;

	private PathSmoother() {
	}

	record Resampled(double[] x, double[] z, int count) {
	}

	/**
	 * Trims redundant grid staircase corners using line-of-sight checks against {@link Ground#straight},
	 * returning indices into {@code cells} for each kept corner.
	 */
	static int[] cutCorners(Ground country, int[] cells, byte[] moved, double gentle) {
		int count = cells.length;
		float[] gradX = country.gradX, gradZ = country.gradZ;
		int[] corners = new int[count];
		int cornered = 0;
		corners[cornered++] = 0;
		float[] roughs = new float[CUT + 1], steeps = new float[CUT + 1], downs = new float[CUT + 1];
		byte[] nears = new byte[CUT + 1];
		for (int i = 0; i < count - 1;) {
			int to = i + 1;
			float rough = country.rough[cells[i]], steep = country.steep[cells[i]], down = 0;
			byte near = country.near[cells[i]];
			for (int j = i + 1; j <= Math.min(count - 1, i + CUT); j++) {
				rough = roughs[j - i] = Math.max(rough, country.rough[cells[j]]);
				steep = steeps[j - i] = Math.max(steep, country.steep[cells[j]]);
				near = nears[j - i] = (byte) Math.max(near, country.near[cells[j]] == 0 ? 0 : 3 - country.near[cells[j]]);
				down = downs[j - i] = Math.max(down, -(float) (gradX[cells[j]] * RouteFinder.MOVE_X[moved[j]] + gradZ[cells[j]] * RouteFinder.MOVE_Z[moved[j]]));
			}
			for (int j = Math.min(count - 1, i + CUT); j > i + 1; j--) {
				if (country.straight(cells[i], cells[j], roughs[j - i] + 0.1F,
						Math.max(steeps[j - i], (float) StepCostModel.STEEPEST),
						nears[j - i], (float) Math.max(downs[j - i], gentle) + CUT_STEEPER)) {
					to = j;
					break;
				}
			}
			corners[cornered++] = to;
			i = to;
		}
		return Arrays.copyOf(corners, cornered);
	}

	/**
	 * Resamples corner cell centers to ~1-block spacing in cell-space coordinates and applies
	 * {@code passes} iterations of obstacle-aware Laplacian smoothing.
	 */
	static Resampled resampleAndSmooth(Ground country, int[] cells, int[] corners, int passes, boolean clampCell) {
		int side = country.side, scale = country.scale;
		int count = cells.length;
		double[] pointX = new double[(count * 2 + 1) * scale];
		double[] pointZ = new double[(count * 2 + 1) * scale];
		int points = 0;
		for (int corner = 0; corner < corners.length - 1; corner++) {
			int a = cells[corners[corner]], b = cells[corners[corner + 1]];
			double fromX = a % side + 0.5, fromZ = a / side + 0.5, toX = b % side + 0.5, toZ = b / side + 0.5;
			int steps = Math.max(1, (int) Math.round(Math.hypot(toX - fromX, toZ - fromZ) * scale));
			if (points + steps + 1 >= pointX.length) {
				int nextCap = Math.max(pointX.length * 2, points + steps + 2);
				pointX = Arrays.copyOf(pointX, nextCap);
				pointZ = Arrays.copyOf(pointZ, nextCap);
			}
			for (int step = 0; step < steps; step++) {
				pointX[points] = Maths.lerp((double) step / steps, fromX, toX);
				pointZ[points++] = Maths.lerp((double) step / steps, fromZ, toZ);
			}
		}
		int lastCell = cells[count - 1];
		pointX[points] = lastCell % side + 0.5;
		pointZ[points++] = lastCell / side + 0.5;

		byte[] kind = country.kind;
		for (int pass = 0; pass < passes; pass++) {
			double beforeX = pointX[0], beforeZ = pointZ[0];
			for (int i = 1; i < points - 1; i++) {
				double roundX = (beforeX + 2 * pointX[i] + pointX[i + 1]) / 4;
				double roundZ = (beforeZ + 2 * pointZ[i] + pointZ[i + 1]) / 4;
				beforeX = pointX[i];
				beforeZ = pointZ[i];
				int cx = clampCell ? Maths.clamp(Maths.floor(roundX), 0, side - 1) : Maths.floor(roundX);
				int cz = clampCell ? Maths.clamp(Maths.floor(roundZ), 0, side - 1) : Maths.floor(roundZ);
				int cell = cx + cz * side;
				// Not round a corner that is there for something to be gone around.
				if (Ground.open(kind[cell]) && country.near[cell] != 1) {
					pointX[i] = roundX;
					pointZ[i] = roundZ;
				}
			}
		}
		return new Resampled(pointX, pointZ, points);
	}
}
