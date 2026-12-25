package dev.ski.client.workshop;

import dev.ski.network.WorkshopResultPayload;
import dev.ski.core.workshop.BoardDesign;
import dev.ski.workshop.DesignData;
import dev.ski.workshop.PaintTool;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;

public final class WorkshopClient {
	static final int MAX_DRAFTS = 64;
	static final long MAX_DRAFT_AGE_MS = 30L * 24 * 60 * 60 * 1000L;
	private static final long STALE_TMP_AGE_MS = 3_600_000L;

	private WorkshopClient() {}

	public static void init() {
		BoardLettering.reset();
		PaintTool.configure = (p, h) -> Minecraft.getInstance().setScreen(new PaintToolScreen(h));
	}

	public static void result(WorkshopResultPayload result) {
		if (Minecraft.getInstance().screen instanceof WorkshopScreen screen) screen.result(result);
	}

	private static Path draft(ItemStack stack, int revision) {
		Minecraft mc = Minecraft.getInstance();
		String server = mc.getCurrentServer() == null ? "local" : mc.getCurrentServer().ip;
		String identity = server + ":" + DesignData.id(stack) + ":" + revision;
		try {
			return mc.gameDirectory
					.toPath()
					.resolve("ski-workshop-drafts")
					.resolve(
							HexFormat.of()
											.formatHex(
													MessageDigest.getInstance("SHA-256")
															.digest(
																	identity.getBytes(
																			java.nio.charset
																					.StandardCharsets
																					.UTF_8)))
									+ ".ski");
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public static BoardDesign loadDraft(ItemStack stack, int revision) {
		Path path = draft(stack, revision);
		try {
			if (Files.isRegularFile(path) && Files.size(path) <= BoardDesign.MAX_BYTES)
				return BoardDesign.decode(Files.readAllBytes(path));
		} catch (IOException ex) {
			dev.ski.Ski.LOGGER.warn("Could not restore board draft", ex);
		}
		return null;
	}

	public static boolean saveDraft(ItemStack stack, int revision, BoardDesign design) {
		Path path = draft(stack, revision),
				temporary = path.resolveSibling(path.getFileName() + ".tmp");
		try {
			byte[] data = design.encode();
			Files.createDirectories(path.getParent());
			Files.write(temporary, data);
			try {
				Files.move(
						temporary,
						path,
						StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException ex) {
				Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
			}
			pruneDrafts(path.getParent(), MAX_DRAFTS, MAX_DRAFT_AGE_MS, System.currentTimeMillis(), path);
			return true;
		} catch (IOException ex) {
			dev.ski.Ski.LOGGER.warn("Could not save board draft", ex);
			return false;
		}
	}

	public static void deleteDraft(ItemStack stack, int revision) {
		try {
			Files.deleteIfExists(draft(stack, revision));
		} catch (IOException ex) {
			dev.ski.Ski.LOGGER.warn("Could not remove saved board draft", ex);
		}
	}

	private record DraftFile(Path path, long modified) {}

	static void pruneDrafts(Path folder, int maxFiles, long maxAgeMillis, long nowMillis, @Nullable Path keep) {
		if (folder == null || !Files.isDirectory(folder)) return;
		List<DraftFile> drafts = new ArrayList<>();
		long expireBefore = nowMillis - Math.max(0L, maxAgeMillis);
		long staleTmpBefore = nowMillis - STALE_TMP_AGE_MS;
		Path keepName = keep == null ? null : keep.getFileName();
		try (var stream = Files.list(folder)) {
			for (Path path : (Iterable<Path>) stream::iterator) {
				String name = path.getFileName().toString();
				try {
					BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
					if (!attrs.isRegularFile()) continue;
					long modified = attrs.lastModifiedTime().toMillis();
					if (name.endsWith(".ski.tmp")) {
						if (modified < staleTmpBefore) Files.deleteIfExists(path);
						continue;
					}
					if (!name.endsWith(".ski")) continue;
					if (keepName != null && keepName.equals(path.getFileName())) {
						drafts.add(new DraftFile(path, Long.MAX_VALUE));
						continue;
					}
					if (modified < expireBefore) {
						Files.deleteIfExists(path);
						continue;
					}
					drafts.add(new DraftFile(path, modified));
				} catch (IOException ignored) {
					// Ignore files removed concurrently.
				}
			}
		} catch (IOException ex) {
			dev.ski.Ski.LOGGER.warn("Could not prune workshop drafts in {}", folder, ex);
			return;
		}
		if (drafts.size() <= maxFiles) return;
		drafts.sort(Comparator.comparingLong(DraftFile::modified));
		int excess = drafts.size() - maxFiles;
		for (int i = 0; i < excess; i++) {
			DraftFile oldest = drafts.get(i);
			if (oldest.modified == Long.MAX_VALUE) continue;
			try {
				Files.deleteIfExists(oldest.path);
			} catch (IOException ignored) {
				// Leave locked files for the next prune pass.
			}
		}
	}
}
