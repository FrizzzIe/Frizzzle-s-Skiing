package dev.ski.client;

/** Chooses atlas samples close to one physical screen pixel, retaining detail when the GUI is scaled up. */
final class SkiMapDetail {
	private SkiMapDetail() {}

	static int choose(int scale, double zoom, double guiScale) {
		int detail = 1;
		while (detail < 4 && detail * 2 <= scale && scale * zoom * guiScale / (detail * 2) >= 1) {
			detail *= 2;
		}
		return detail;
	}
}
