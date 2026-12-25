package dev.ski.client.workshop;

import dev.ski.Ski;
import dev.ski.client.workshop.Editor.Mode;
import dev.ski.core.workshop.BoardDesign;
import dev.ski.core.workshop.BoardDesign.Mark;
import dev.ski.probe.WorkshopProbe;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.InteractionHand;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

/** Drives the real screen and vanilla use-item networking in an isolated development client. */
public final class WorkshopPreview {
	private static int ticks, openedAt = -1, worldAt = -1;
	private static boolean hidden;

	private WorkshopPreview() {}

	public static void tick(Minecraft mc) {
		if (!WorkshopProbe.ENABLED) return;
		ticks++;
		if (ticks > 2400) {
			mc.stop();
			return;
		}
		mc.getToasts().clear();
		if (!hidden) {
			hidden = true;
			mc.options.pauseOnLostFocus = false;
			mc.options.guiScale().set(2);
			mc.options.languageCode = "zh_cn";
			mc.getLanguageManager().setSelected("zh_cn");
			mc.reloadResourcePacks();
			org.lwjgl.glfw.GLFW.glfwHideWindow(mc.getWindow().getWindow());
		}
		if (Boolean.getBoolean("ski.workshop.watcher")) {
			watch(mc);
			return;
		}
		if (mc.screen instanceof WorkshopScreen screen && !screen.getMenu().board().isEmpty()) {
			if (openedAt < 0) openedAt = ticks;
			int age = ticks - openedAt;
			if (age == 30) shot(mc, "workshop-canvas.png");
			if (age == 40) probe(mc, screen, 0);
			if (age == 55) shot(mc, "workshop-layers.png");
			if (age == 65) probe(mc, screen, 1);
			if (age == 85) shot(mc, "workshop-preview.png");
			if (age == 95) probe(mc, screen, 2);
			if (age == 115) shot(mc, "workshop-drawing.png");
			if (age == 125) probe(mc, screen, 3);
			if (age == 155) shot(mc, "workshop-saved.png");
			if (age == 158) probe(mc, screen, 4);
			if (age == 160) {
				mc.options.guiScale().set(3);
				mc.resizeDisplay();
			}
			if (age == 164) shot(mc, "workshop-small-ui.png");
			if (age == 165) {
				screen.onClose();
				mc.options.guiScale().set(2);
				mc.resizeDisplay();
				worldAt = ticks;
			}
		}
		if (worldAt >= 0 && mc.player != null) {
			int age = ticks - worldAt;
			if (age == 20) {
				mc.player.setYRot(180);
				mc.player.setXRot(21);
				mc.player.getInventory().selected = 0;
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			}
			if (age == 65) {
				mc.gameMode.releaseUsingItem(mc.player);
				shot(mc, "workshop-world.png");
			}
			if (age == 135) mc.player.setXRot(75);
			if (age == 145) shot(mc, "workshop-worn.png");
			if (age == 165) {
				mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
				mc.player.setXRot(-20);
			}
			if (age == 185) shot(mc, "workshop-third-person.png");
			if (age == 200)
				mc.setScreen(
						new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
			if (age == 220) shot(mc, "workshop-inventory.png");
		}
		if (worldAt >= 0 && ticks - worldAt == 250) mc.stop();
	}

	private static void watch(Minecraft mc) {
		if (mc.level != null && mc.player != null) {
			mc.player.setYRot(180);
			mc.player.setXRot(20);
			var bench = mc.level.getBlockEntity(new net.minecraft.core.BlockPos(0, 81, 0));
			var rack = mc.level.getBlockEntity(new net.minecraft.core.BlockPos(2, 81, 0));
			if (bench instanceof dev.ski.workshop.WorkshopEntity b
					&& rack instanceof dev.ski.workshop.WorkshopEntity r
					&& dev.ski.workshop.DesignData.revision(b.getItem(0)) > 4
					&& dev.ski.workshop.DesignData.revision(r.getItem(0)) > 1) {
				var report = new com.google.gson.JsonObject();
				report.addProperty(
						"edited_board_received",
						dev.ski.workshop.DesignData.read(b.getItem(0)).title.equals("工坊验证 · 雪"));
				report.addProperty(
						"world_paint_received",
						dev.ski.workshop.DesignData.read(b.getItem(0)).marks() > 7);
				report.addProperty(
						"blueprint_board_received",
						dev.ski.workshop.DesignData.read(r.getItem(0)).title.equals("工坊验证 · 雪"));
				report.addProperty(
						"board_design_sha256",
						WorkshopProbe.digest(dev.ski.workshop.DesignData.bytes(b.getItem(0))));
				report.addProperty(
						"rack_design_sha256",
						WorkshopProbe.digest(dev.ski.workshop.DesignData.bytes(r.getItem(0))));
				try {
					var folder = mc.gameDirectory.toPath().resolve("workshop-evidence");
					java.nio.file.Files.createDirectories(folder);
					java.nio.file.Files.writeString(
							folder.resolve("observer.json"), report.toString());
					shot(mc, "workshop-observer.png");
					mc.stop();
				} catch (java.io.IOException ex) {
					dev.ski.Ski.LOGGER.error("Workshop observer validation failed", ex);
					mc.stop();
				}
			}
		}
		if (ticks > 2400) mc.stop();
	}

	private static void probe(Minecraft mc, WorkshopScreen screen, int phase) {
		Editor editor = screen.editor;
		if (editor == null) return;
		if (phase == 0) screen.tab = 0;
		if (phase == 1) screen.threeDMain = true;
		if (phase == 2) {
			screen.threeDMain = false;
			// The corner preview would sit over the strokes below; paint through real mouse input.
			screen.showPip = false;
			screen.clearHotZones();
			screen.rotateCanvas(1);
			screen.title.setValue("工坊验证 · 雪");
			screen.textBox.setValue("滑雪");
			editor.text("滑雪");
			editor.mode(Mode.TEXT);
			editor.size(16);
			editor.primary = 0xfff3dc91;
			BoardCanvasView.Point at = screen.view().toScreen(64.5, 110.5);
			screen.mouseClicked(at.x(), at.y(), 0);
			screen.mouseReleased(at.x(), at.y(), 0);
			editor.mode(Mode.BRUSH);
			editor.size(5);
			editor.primary = 0xffeff8ed;
			at = screen.view().toScreen(35.5, 210.5);
			screen.mouseClicked(at.x(), at.y(), 0);
			for (int i = 1; i <= 8; i++) {
				BoardCanvasView.Point next = screen.view().toScreen(35.5 + i * 3, 210.5 + i * 4);
				screen.mouseDragged(next.x(), next.y(), 0, next.x() - at.x(), next.y() - at.y());
				at = next;
			}
			screen.mouseReleased(at.x(), at.y(), 0);
			probeRotation(mc, screen, editor);
			screen.showPip = true;
		}
		if (phase == 3) screen.send(1);
		if (phase == 4) {
			try {
				BoardDesign draft = editor.design.copy();
				draft.title = "草稿恢复验证";
				boolean written = WorkshopClient.saveDraft(screen.source, screen.revision, draft);
				BoardDesign restored = WorkshopClient.loadDraft(screen.source, screen.revision);
				boolean recovered = restored != null && Arrays.equals(draft.encode(), restored.encode());
				WorkshopClient.deleteDraft(screen.source, screen.revision);
				boolean removed = WorkshopClient.loadDraft(screen.source, screen.revision) == null;
				var report = new com.google.gson.JsonObject();
				report.addProperty("draft_written", written);
				report.addProperty("draft_restored", recovered);
				report.addProperty("draft_deleted_after_save", removed);
				var folder = mc.gameDirectory.toPath().resolve("workshop-evidence");
				Files.createDirectories(folder);
				Files.writeString(folder.resolve("client.json"), report.toString());
				if (!written || !recovered || !removed) throw new IOException("Draft validation failed");
			} catch (IOException ex) {
				Ski.LOGGER.error("Workshop client validation failed", ex);
			}
		}
	}

	private static void probeRotation(Minecraft mc, WorkshopScreen screen, Editor editor) {
		try {
			byte[] original = editor.design.encode();
			int steps = editor.undo.size();
			for (int i = 0; i < 4; i++) screen.rotateCanvas(1);
			boolean viewOnly = Arrays.equals(original, editor.design.encode()) && editor.undo.size() == steps;
			Mark stroke = editor.layer().marks.getLast();
			int[] expected = new int[18];
			for (int i = 0; i <= 8; i++) {
				expected[i * 2] = 35 + i * 3;
				expected[i * 2 + 1] = 210 + i * 4;
			}
			boolean painted = Arrays.equals(expected, stroke.points());
			BoardCanvasView.Point start = screen.view().toScreen(35.5, 210.5);
			BoardCanvasView.Point end = screen.view().toScreen(39.5, 204.5);
			editor.mode(Mode.SELECT);
			screen.mouseClicked(start.x(), start.y(), 0);
			screen.mouseDragged(end.x(), end.y(), 0, end.x() - start.x(), end.y() - start.y());
			screen.mouseReleased(end.x(), end.y(), 0);
			boolean moved = Arrays.equals(stroke.moved(4, -6, 1, 0).points(), editor.layer().marks.getLast().points());
			editor.undo();
			editor.mode(Mode.BRUSH);
			boolean restored = Arrays.equals(original, editor.design.encode());
			BoardCanvasView.Point cursor = screen.view().toScreen(58.5, 240.5);
			screen.mouseScrolled(cursor.x(), cursor.y(), 0, 2);
			BoardCanvasView.Point zoomed = screen.view().toDocument(cursor.x(), cursor.y());
			boolean anchored = Math.abs(zoomed.x() - 58.5) < 1.0E-8 && Math.abs(zoomed.y() - 240.5) < 1.0E-8;
			screen.mouseClicked(cursor.x(), cursor.y(), 1);
			screen.mouseDragged(cursor.x() + 12, cursor.y() - 7, 1, 12, -7);
			screen.mouseReleased(cursor.x() + 12, cursor.y() - 7, 1);
			BoardCanvasView.Point panned = screen.view().toDocument(cursor.x() + 12, cursor.y() - 7);
			boolean pan = Math.abs(panned.x() - 58.5) < 1.0E-8 && Math.abs(panned.y() - 240.5) < 1.0E-8;
			screen.fitView();
			var report = new com.google.gson.JsonObject();
			report.addProperty("rotated_view_without_design_or_history_changes", viewOnly);
			report.addProperty("horizontal_stroke_coordinates", painted);
			report.addProperty("rotated_mark_drag", moved);
			report.addProperty("undo_preserves_design", restored);
			report.addProperty("zoom_keeps_cursor_anchor", anchored);
			report.addProperty("pan_follows_mouse", pan);
			var folder = mc.gameDirectory.toPath().resolve("workshop-evidence");
			Files.createDirectories(folder);
			Files.writeString(folder.resolve("rotation.json"), report.toString());
			if (!viewOnly || !painted || !moved || !restored || !anchored || !pan)
				throw new IOException("Canvas rotation validation failed");
		} catch (IOException ex) {
			Ski.LOGGER.error("Workshop rotation validation failed", ex);
		}
	}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(
				mc.gameDirectory,
				name,
				mc.getMainRenderTarget(),
				message -> dev.ski.Ski.LOGGER.info("Workshop screenshot: {}", message.getString()));
	}
}
