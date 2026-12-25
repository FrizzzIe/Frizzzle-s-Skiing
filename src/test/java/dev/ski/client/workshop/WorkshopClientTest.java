package dev.ski.client.workshop;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkshopClientTest {
	@TempDir Path folder;

	@Test
	void pruneDraftsRemovesExpiredExcessAndStaleTempFilesWhileKeepingCurrent() throws Exception {
		long now = System.currentTimeMillis();
		Path expired = folder.resolve("expired.ski");
		Files.writeString(expired, "old");
		Files.setLastModifiedTime(expired, FileTime.fromMillis(now - 40L * 24 * 60 * 60 * 1000L));

		Path staleTmp = folder.resolve("abandoned.ski.tmp");
		Files.writeString(staleTmp, "tmp");
		Files.setLastModifiedTime(staleTmp, FileTime.fromMillis(now - 7_200_000L));

		Path[] fresh = new Path[5];
		for (int i = 0; i < fresh.length; i++) {
			fresh[i] = folder.resolve("draft_" + i + ".ski");
			Files.writeString(fresh[i], "data" + i);
			Files.setLastModifiedTime(fresh[i], FileTime.fromMillis(now - (5 - i) * 60_000L));
		}

		WorkshopClient.pruneDrafts(folder, 3, WorkshopClient.MAX_DRAFT_AGE_MS, now, fresh[0]);

		assertFalse(Files.exists(expired), "draft older than max age should be pruned");
		assertFalse(Files.exists(staleTmp), "stale temp file should be removed");
		assertTrue(Files.exists(fresh[0]), "active kept draft must never be deleted");
		assertFalse(Files.exists(fresh[1]), "oldest excess draft should be pruned");
		assertFalse(Files.exists(fresh[2]), "second oldest excess draft should be pruned");
		assertTrue(Files.exists(fresh[3]));
		assertTrue(Files.exists(fresh[4]));
	}
}
