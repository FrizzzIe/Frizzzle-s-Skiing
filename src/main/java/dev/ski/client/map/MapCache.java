package dev.ski.client.map;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import dev.ski.Ski;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import org.jetbrains.annotations.Nullable;

/** A worker-owned atlas. Real, finer observations win; unknown cells never erase explored ground. */
final class MapCache {
	static final int TILE = 128;
	private static final int TILE_SHIFT = 7, TILE_MASK = TILE - 1;
	private static final int MAGIC = 0x534B4931, VERSION = 8, LIMIT = 256;
	static final int DISK_LIMIT = 4096;
	static final long DISK_MAX_BYTES = 128L * 1024 * 1024;
	private static final Pattern TILE_FILE = Pattern.compile("(1|2|4|8|16|32|64|128|256|512)_-?\\d+_-?\\d+\\.ski");
	/** One more than the pyramid's levels: quality is source (64 seen, 32 LOD, 16 exact, 0 preview) plus this less level. */
	private static final int LEVELS = Integer.numberOfTrailingZeros(MapAskPayload.SCALE_MOST) + 1;
	/** A display falls back to cells this many times as wide at the most; wider ones would only smear the view. */
	private static final int FALLBACK_LEVELS = 6;
	static final int EXACT_QUALITY = 16;
	private final Path directory;
	private final int limit, diskLimit;
	private final long diskMaxBytes;
	private final Set<Key> saved = ConcurrentHashMap.newKeySet();
	private final LinkedHashMap<Key, Tile> tiles = new LinkedHashMap<>(32, 0.75F, true);
	/** Dirty tiles evicted from resident memory wait here for DISK_WRITER so WORKER never writes files directly. */
	private final LinkedHashMap<Key, DirtyTile> pendingSaves = new LinkedHashMap<>();
	/** Snapshots currently queued or being written on DISK_WRITER; read on WORKER before falling back to disk. */
	private final Map<Key, DirtyTile> inFlightSaves = new HashMap<>();
	private long revision;
	private boolean warned;

	record Snapshot(MapPayload map, boolean complete, long revision) {}
	record DirtyTile(Path target, int scale, int x, int z, short[] height, byte[] land, byte[] quality) {}
	record SaveOutcome(List<DirtyTile> written, List<DirtyTile> failed, List<String> pruned) {}
	private record Key(int scale, int x, int z) {
		String filename() { return scale + "_" + x + "_" + z + ".ski"; }
	}
	private static final class Tile {
		final short[] height = new short[TILE * TILE];
		final byte[] land = new byte[TILE * TILE], quality = new byte[TILE * TILE];
		boolean dirty;
	}

	MapCache(Path directory) {
		this(directory, LIMIT, DISK_LIMIT, DISK_MAX_BYTES);
	}

	MapCache(Path directory, int limit) {
		this(directory, limit, DISK_LIMIT, DISK_MAX_BYTES);
	}

	MapCache(Path directory, int limit, int diskLimit, long diskMaxBytes) {
		this.directory = directory;
		this.limit = Math.max(1, limit);
		this.diskLimit = Math.max(1, diskLimit);
		this.diskMaxBytes = Math.max(1L, diskMaxBytes);
		if (Files.isDirectory(directory)) {
			try (var files = Files.list(directory)) {
				files.forEach(path -> {
					Key key = parseKey(path.getFileName().toString());
					if (key != null) saved.add(key);
				});
			} catch (IOException failure) {
				warn(failure);
			}
			pruneSaved(Set.of());
		}
	}

	@Nullable
	private static Key parseKey(String name) {
		if (!TILE_FILE.matcher(name).matches()) return null;
		String[] parts = name.substring(0, name.length() - 4).split("_");
		try {
			return new Key(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
		} catch (NumberFormatException ignored) {
			return null;
		}
	}

	static Path directory(Path root, String world, String dimension) {
		return root.resolve(hash(world)).resolve(hash(dimension));
	}

	private static String hash(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException impossible) {
			throw new AssertionError(impossible);
		}
	}

	long revision() { return revision; }
	int residentTiles() { return tiles.size(); }

	/** Exact requested resolution only: a coarse display fallback must not prevent finer LOD imports. */
	boolean[] recorded(MapAskPayload asked) {
		int side = 2 * asked.half() + 1;
		int fromX = asked.x() - asked.half() * asked.scale();
		int fromZ = asked.z() - asked.half() * asked.scale();
		boolean[] recorded = new boolean[side * side];
		Cursor cursor = new Cursor(asked.scale());
		for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
			recorded[x + z * side] = cursor.at(fromX + x * asked.scale(), fromZ + z * asked.scale()) >= 32;
		}
		return recorded;
	}

	/**
	 * Computes a compact 1-bit-per-tile mask for {@code area} indicating which tiles still need
	 * exact ({@code quality >= EXACT_QUALITY}) cells. Returns {@code new byte[0]} if every tile is already exact,
	 * {@code null} if every tile is missing (no mask needed on the wire), or a packed bitmask otherwise.
	 */
	@Nullable
	byte[] missingTileMask(MapAskPayload area, int tileSize) {
		int side = 2 * area.half() + 1;
		int fromX = area.x() - area.half() * area.scale(), fromZ = area.z() - area.half() * area.scale();
		int across = (side + tileSize - 1) / tileSize;
		int total = across * across;
		byte[] mask = new byte[(total + 7) >> 3];
		Cursor cursor = new Cursor(area.scale());
		int missingCount = 0;
		for (int tz = 0; tz < across; tz++) {
			int z0 = tz * tileSize, z1 = Math.min(side, z0 + tileSize);
			for (int tx = 0; tx < across; tx++) {
				int x0 = tx * tileSize, x1 = Math.min(side, x0 + tileSize);
				boolean missing = false;
				for (int z = z0; z < z1 && !missing; z++) {
					int wz = fromZ + z * area.scale();
					for (int x = x0; x < x1; x++) {
						if (cursor.at(fromX + x * area.scale(), wz) < EXACT_QUALITY) {
							missing = true;
							break;
						}
					}
				}
				if (missing) {
					int bit = tx + tz * across;
					mask[bit >> 3] |= (byte) (1 << (bit & 7));
					missingCount++;
				}
			}
		}
		if (missingCount == 0) return new byte[0];
		if (missingCount == total) return null;
		return mask;
	}

	void merge(MapPayload map) {
		if (mergeInto(map)) revision++;
	}

	boolean mergeAll(List<MapPayload> maps) {
		boolean changed = false;
		for (MapPayload map : maps) changed |= mergeInto(map);
		if (changed) revision++;
		return changed;
	}

	private boolean mergeInto(MapPayload map) {
		boolean changed = false;
		// Keep a pyramid so zooming out never has to load every full-resolution tile in a large region.
		for (int scale = map.scale(); scale <= MapAskPayload.SCALE_MOST; scale *= 2) {
			int firstX = Math.floorDiv(map.fromX(), scale), firstZ = Math.floorDiv(map.fromZ(), scale);
			int lastX = Math.floorDiv(map.fromX() + map.side() * map.scale() - 1, scale);
			int lastZ = Math.floorDiv(map.fromZ() + map.side() * map.scale() - 1, scale);
			for (int tz = firstZ >> TILE_SHIFT; tz <= lastZ >> TILE_SHIFT; tz++) {
				for (int tx = firstX >> TILE_SHIFT; tx <= lastX >> TILE_SHIFT; tx++) {
					Key key = new Key(scale, tx, tz);
					Tile tile = null;
					for (int z = Math.max(firstZ, tz * TILE); z <= Math.min(lastZ, (tz + 1) * TILE - 1); z++) {
						for (int x = Math.max(firstX, tx * TILE); x <= Math.min(lastX, (tx + 1) * TILE - 1); x++) {
							int sourceX = Math.floorDiv(x * scale + scale / 2 - map.fromX(), map.scale());
							int sourceZ = Math.floorDiv(z * scale + scale / 2 - map.fromZ(), map.scale());
							if (sourceX < 0 || sourceZ < 0 || sourceX >= map.side() || sourceZ >= map.side()) continue;
							int source = sourceX + sourceZ * map.side();
							if (!map.seen(source)) continue;
							if (tile == null) tile = tile(key, true);
							int cell = (x & TILE_MASK) + (z & TILE_MASK) * TILE;
							int base = map.observed(source) ? 64 : map.cached(source) ? 32 : map.preview(source) ? 0 : EXACT_QUALITY;
							int quality = base + LEVELS - Integer.numberOfTrailingZeros(map.scale());
							if (quality < tile.quality[cell]) continue;
							if (quality == tile.quality[cell] && tile.height[cell] == map.height()[source] && tile.land[cell] == map.land()[source]) continue;
							tile.height[cell] = map.height()[source];
							tile.land[cell] = map.land()[source];
							tile.quality[cell] = (byte) quality;
							tile.dirty = changed = true;
						}
					}
				}
			}
		}
		return changed;
	}

	Snapshot compose(MapAskPayload asked) {
		return compose(asked, 1);
	}

	/** Display more of the recorded detail without changing the area or resolution requested from the server. */
	Snapshot compose(MapAskPayload asked, int detail) {
		if ((detail != 1 && detail != 2 && detail != 4) || detail > asked.scale()) {
			throw new IllegalArgumentException("Invalid display detail");
		}
		int side = (2 * asked.half() + 1) * detail, scale = asked.scale() / detail;
		int fromX = asked.x() - asked.half() * asked.scale() - asked.scale() / 2;
		int fromZ = asked.z() - asked.half() * asked.scale() - asked.scale() / 2;
		short[] heights = new short[side * side];
		byte[] land = new byte[side * side];
		Arrays.fill(land, (byte) 3);
		Cursor[] coarse = new Cursor[Math.min(FALLBACK_LEVELS, LEVELS - Integer.numberOfTrailingZeros(asked.scale()))];
		for (int i = 0; i < coarse.length; i++) coarse[i] = new Cursor(asked.scale() << i);
		Cursor[] fine = new Cursor[Integer.numberOfTrailingZeros(detail)];
		for (int i = 0; i < fine.length; i++) fine[i] = new Cursor(scale << i);
		boolean complete = true;
		int coarseSide = 2 * asked.half() + 1;
		for (int z = 0; z < coarseSide; z++) {
			for (int x = 0; x < coarseSide; x++) {
				int worldX = fromX + x * asked.scale(), worldZ = fromZ + z * asked.scale();
				// Read the fallback once for each requested cell, rather than for every display pixel.
				int best = 0;
				boolean exactAtAsked = false;
				short high = 0;
				byte ground = 3;
				for (int i = 0; i < coarse.length; i++) {
					Cursor cursor = coarse[i];
					int quality = cursor.at(worldX + asked.scale() / 2, worldZ + asked.scale() / 2);
					// Macro preview cells render immediately but still allow exact server upgrades; exact prediction completes the view.
					if (i == 0 && quality < EXACT_QUALITY) complete = false;
					if (quality > 0) {
						best = quality;
						exactAtAsked = i == 0 && quality >= EXACT_QUALITY;
						high = cursor.tile.height[cursor.cell];
						ground = cursor.tile.land[cursor.cell];
						break;
					}
				}
				for (int dz = 0; dz < detail; dz++) {
					for (int dx = 0; dx < detail; dx++) {
						int cell = x * detail + dx + (z * detail + dz) * side, finer = 0;
						for (Cursor cursor : fine) {
							int quality = cursor.at(worldX + dx * scale + scale / 2, worldZ + dz * scale + scale / 2);
							if (quality > 0) {
								finer = quality;
								heights[cell] = cursor.tile.height[cursor.cell];
								land[cell] = cursor.tile.land[cursor.cell];
								break;
							}
						}
						if (finer == 0 || (finer < EXACT_QUALITY && exactAtAsked)) {
							heights[cell] = high;
							land[cell] = ground;
						}
					}
				}
			}
		}
		return new Snapshot(new MapPayload(fromX, fromZ, scale, side, heights, land), complete, revision);
	}

	/** Holds the tile across adjacent pixels, avoiding a hash lookup/allocation for every sample. */
	private final class Cursor {
		final int scale, shift;
		int x = Integer.MIN_VALUE, z, cell;
		Tile tile;
		Cursor(int scale) {
			this.scale = scale;
			this.shift = Integer.numberOfTrailingZeros(scale);
		}
		int at(int worldX, int worldZ) {
			int sx = worldX >> shift, sz = worldZ >> shift;
			int tx = sx >> TILE_SHIFT, tz = sz >> TILE_SHIFT;
			if (tx != x || tz != z) {
				x = tx;
				z = tz;
				tile = tile(new Key(scale, x, z), false);
			}
			cell = (sx & TILE_MASK) + (sz & TILE_MASK) * TILE;
			return tile == null ? 0 : tile.quality[cell];
		}
	}

	private static Tile materialize(DirtyTile snapshot, boolean dirty) {
		Tile tile = new Tile();
		System.arraycopy(snapshot.height, 0, tile.height, 0, tile.height.length);
		System.arraycopy(snapshot.land, 0, tile.land, 0, tile.land.length);
		System.arraycopy(snapshot.quality, 0, tile.quality, 0, tile.quality.length);
		tile.dirty = dirty;
		return tile;
	}

	private Tile tile(Key key, boolean create) {
		Tile tile = tiles.get(key);
		if (tile != null) return tile;
		DirtyTile pending = pendingSaves.remove(key);
		if (pending != null) {
			tile = materialize(pending, true);
		}
		if (tile == null) {
			DirtyTile inFlight = inFlightSaves.get(key);
			if (inFlight != null) {
				tile = materialize(inFlight, false);
			}
		}
		if (tile == null && saved.contains(key)) {
			// Own the file separately: a corrupt gzip header can throw before its wrapper is constructed.
			try (var file = Files.newInputStream(directory.resolve(key.filename()));
					DataInputStream input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(file)))) {
				int magic = input.readInt(), version = input.readInt();
				if (magic != MAGIC || version < 1 || version > VERSION || input.readInt() != key.scale || input.readInt() != key.x || input.readInt() != key.z) {
					throw new IOException("Invalid map tile header");
				}
				tile = new Tile();
				for (int cell = 0; cell < tile.height.length; cell++) tile.height[cell] = input.readShort();
				input.readFully(tile.land);
				input.readFully(tile.quality);
				if (input.read() != -1) throw new IOException("Trailing map tile data");
				// Before version 5 the pyramid stopped at 32 blocks, six levels, so the level bonus was six less the level.
				int levels = version < 5 ? 6 : LEVELS;
				for (byte quality : tile.quality) {
					if (quality < 0 || quality > 64 + levels) throw new IOException("Invalid map tile quality");
				}
				if (version < VERSION) {
					// Refresh old predictions, including Alpine's earlier freeride estimates from biome lookups.
					// Preserve actual observations (>=64) and imported LOD data (>=32), re-ranked for the deeper pyramid.
					for (int cell = 0; cell < tile.quality.length; cell++) {
						if (tile.quality[cell] > 0 && tile.quality[cell] < 32) {
							tile.quality[cell] = 0;
							tile.height[cell] = 0;
							tile.land[cell] = 3;
						} else if (tile.quality[cell] > 0) {
							tile.quality[cell] += (byte) (LEVELS - levels);
						}
					}
					tile.dirty = true;
				}
			} catch (NoSuchFileException evicted) {
				saved.remove(key);
				tile = null;
			} catch (IOException failure) {
				warn(failure);
				saved.remove(key);
				tile = null;
			}
		}
		if (tile == null && !create) return null;
		if (tile == null) tile = new Tile();
		while (tiles.size() >= limit) {
			var oldest = tiles.entrySet().iterator().next();
			Key oldKey = oldest.getKey();
			Tile oldTile = oldest.getValue();
			if (oldTile.dirty) {
				pendingSaves.put(oldKey, snapshotDirty(oldKey, oldTile));
				oldTile.dirty = false;
				saved.add(oldKey);
			}
			tiles.remove(oldKey);
		}
		tiles.put(key, tile);
		return tile;
	}

	private DirtyTile snapshotDirty(Key key, Tile tile) {
		return new DirtyTile(directory.resolve(key.filename()), key.scale, key.x, key.z,
				tile.height.clone(), tile.land.clone(), tile.quality.clone());
	}

	void flush() {
		Set<String> keep = new HashSet<>();
		for (Key key : tiles.keySet()) keep.add(key.filename());
		List<DirtyTile> dirty = drainDirtyForSave();
		List<DirtyTile> written = new ArrayList<>(dirty.size());
		List<DirtyTile> failed = new ArrayList<>();
		for (DirtyTile tile : dirty) {
			if (writeFile(tile.target, tile.scale, tile.x, tile.z, tile.height, tile.land, tile.quality)) {
				written.add(tile);
				keep.add(tile.target.getFileName().toString());
			} else {
				failed.add(tile);
			}
		}
		List<String> pruned = pruneDirectory(directory, diskLimit, diskMaxBytes, keep);
		completeSave(new SaveOutcome(written, failed, pruned));
	}

	/** Snapshots dirty resident and evicted tiles so GZIP compression and atomic moves execute single-threadedly on DISK_WRITER. */
	List<DirtyTile> drainDirtyForSave() {
		LinkedHashMap<Key, DirtyTile> batch = new LinkedHashMap<>(pendingSaves.size() + tiles.size());
		if (!pendingSaves.isEmpty()) {
			batch.putAll(pendingSaves);
			pendingSaves.clear();
		}
		for (Map.Entry<Key, Tile> entry : tiles.entrySet()) {
			Tile tile = entry.getValue();
			if (!tile.dirty) continue;
			Key key = entry.getKey();
			batch.put(key, snapshotDirty(key, tile));
			tile.dirty = false;
		}
		for (Map.Entry<Key, DirtyTile> entry : batch.entrySet()) {
			inFlightSaves.put(entry.getKey(), entry.getValue());
			saved.add(entry.getKey());
		}
		return new ArrayList<>(batch.values());
	}

	/** Completes a DISK_WRITER batch on WORKER, releasing in-flight snapshots and recovering failed writes. */
	void completeSave(SaveOutcome outcome) {
		for (DirtyTile ok : outcome.written()) {
			Key key = new Key(ok.scale(), ok.x(), ok.z());
			inFlightSaves.remove(key, ok);
			saved.add(key);
		}
		for (DirtyTile fail : outcome.failed()) {
			Key key = new Key(fail.scale(), fail.x(), fail.z());
			inFlightSaves.remove(key, fail);
			Tile resident = tiles.get(key);
			if (resident != null) {
				resident.dirty = true;
			} else if (!pendingSaves.containsKey(key) && !inFlightSaves.containsKey(key)) {
				pendingSaves.put(key, fail);
				saved.add(key);
			}
		}
		notePruned(outcome.pruned());
	}

	/** Recovers every tile in {@code batch} as failed when DISK_WRITER aborts unexpectedly. */
	void abortSave(List<DirtyTile> batch) {
		if (batch == null || batch.isEmpty()) return;
		completeSave(new SaveOutcome(List.of(), batch, List.of()));
	}

	/** Synchronizes the in-memory saved set after DISK_WRITER prunes old files from disk. */
	void notePruned(List<String> removedFilenames) {
		for (String filename : removedFilenames) {
			Key key = parseKey(filename);
			if (key != null && !tiles.containsKey(key) && !pendingSaves.containsKey(key) && !inFlightSaves.containsKey(key)) {
				saved.remove(key);
			}
		}
	}

	static SaveOutcome writeBatchOutcome(List<DirtyTile> batch) {
		return writeBatchOutcome(batch, DISK_LIMIT, DISK_MAX_BYTES);
	}

	static SaveOutcome writeBatchOutcome(List<DirtyTile> batch, int maxFiles, long maxBytes) {
		List<DirtyTile> written = new ArrayList<>(batch.size());
		List<DirtyTile> failed = new ArrayList<>();
		Map<Path, Set<String>> protectedByDir = new HashMap<>();
		Set<Path> writtenDirs = new HashSet<>();
		for (DirtyTile tile : batch) {
			Path parent = tile.target.getParent();
			if (parent != null) {
				protectedByDir.computeIfAbsent(parent, k -> new HashSet<>()).add(tile.target.getFileName().toString());
			}
		}
		for (DirtyTile tile : batch) {
			if (writeFile(tile.target, tile.scale, tile.x, tile.z, tile.height, tile.land, tile.quality)) {
				written.add(tile);
				Path parent = tile.target.getParent();
				if (parent != null) writtenDirs.add(parent);
			} else {
				failed.add(tile);
			}
		}
		List<String> removed = new ArrayList<>();
		for (Path dir : writtenDirs) {
			removed.addAll(pruneDirectory(dir, maxFiles, maxBytes, protectedByDir.getOrDefault(dir, Set.of())));
		}
		return new SaveOutcome(written, failed, removed);
	}

	static List<String> writeBatch(List<DirtyTile> batch) {
		return writeBatchOutcome(batch, DISK_LIMIT, DISK_MAX_BYTES).pruned();
	}

	static List<String> writeBatch(List<DirtyTile> batch, int maxFiles, long maxBytes) {
		return writeBatchOutcome(batch, maxFiles, maxBytes).pruned();
	}

	private void pruneSaved(Set<String> keep) {
		notePruned(pruneDirectory(directory, diskLimit, diskMaxBytes, keep));
	}

	private record DiskEntry(Path path, String name, long size, long modified) {}

	static List<String> pruneDirectory(Path directory, int maxFiles, long maxBytes, Set<String> keep) {
		if (directory == null || !Files.isDirectory(directory)) return List.of();
		List<DiskEntry> entries = new ArrayList<>();
		long totalBytes = 0;
		long staleBefore = System.currentTimeMillis() - 3_600_000L;
		try (var stream = Files.list(directory)) {
			for (Path path : (Iterable<Path>) stream::iterator) {
				String name = path.getFileName().toString();
				try {
					BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
					if (!attrs.isRegularFile()) continue;
					if (name.endsWith(".ski.tmp")) {
						if (attrs.lastModifiedTime().toMillis() < staleBefore) {
							Files.deleteIfExists(path);
						}
						continue;
					}
					if (!TILE_FILE.matcher(name).matches()) continue;
					long size = attrs.size();
					totalBytes += size;
					entries.add(new DiskEntry(path, name, size, attrs.lastModifiedTime().toMillis()));
				} catch (IOException ignored) {
					// Skip files that vanished concurrently.
				}
			}
		} catch (IOException failure) {
			Ski.LOGGER.warn("Could not inspect Ski map cache directory {}", directory, failure);
			return List.of();
		}
		if (entries.size() <= maxFiles && totalBytes <= maxBytes) return List.of();
		entries.sort(Comparator.comparingLong(DiskEntry::modified).thenComparing(DiskEntry::name));
		List<String> removed = new ArrayList<>();
		int remaining = entries.size();
		for (DiskEntry entry : entries) {
			if (remaining <= maxFiles && totalBytes <= maxBytes) break;
			if (keep.contains(entry.name)) continue;
			try {
				if (Files.deleteIfExists(entry.path)) {
					removed.add(entry.name);
					remaining--;
					totalBytes -= entry.size;
				}
			} catch (IOException ignored) {
				// Leave locked files for the next prune pass.
			}
		}
		return removed;
	}

	private static boolean writeFile(Path target, int scale, int x, int z, short[] height, byte[] land, byte[] quality) {
		Path directory = target.getParent();
		Path temporary = directory.resolve(target.getFileName() + ".tmp");
		try {
			Files.createDirectories(directory);
			try (var file = Files.newOutputStream(temporary);
					DataOutputStream output = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(file)))) {
				output.writeInt(MAGIC);
				output.writeInt(VERSION);
				output.writeInt(scale);
				output.writeInt(x);
				output.writeInt(z);
				for (short h : height) output.writeShort(h);
				output.write(land);
				output.write(quality);
			}
			try {
				Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException unsupported) {
				Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
			}
			return true;
		} catch (IOException failure) {
			Ski.LOGGER.warn("Some Ski map tiles could not be read or saved in {}", directory, failure);
			return false;
		}
	}

	private void warn(IOException failure) {
		if (!warned) Ski.LOGGER.warn("Some Ski map tiles could not be read or saved in {}", directory, failure);
		warned = true;
	}
}
