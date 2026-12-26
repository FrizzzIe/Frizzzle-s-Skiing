package dev.ski.client.map;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.ski.Ski;
import dev.ski.client.guide.RouteGuide;
import dev.ski.core.route.Route;
import dev.ski.core.route.RouteRecommender.Recommendation;
import dev.ski.network.MapPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.lwjgl.opengl.GL11;

/**
 * Builds and renders the cached 3D topographic diorama mesh and 3D draped routes for {@link MapScreen}.
 * Mesh construction runs asynchronously on {@link MapHud#worker()} only when the composed map changes;
 * camera rotation, tilt, and zoom simply update matrices on the GPU.
 */
final class MapTerrain3D {
	private static final int MAX_GRID = 257;

	@Nullable private static VertexBuffer surfaceVbo;
	@Nullable private static VertexBuffer skirtVbo;
	private static boolean hasSurface;
	private static boolean hasSkirt;
	@Nullable private static MapPayload uploadedMap;
	@Nullable private static MapPayload buildingMap;
	@Nullable private static CompletableFuture<BuiltMesh> building;

	private static double originX;
	private static double originZ;
	private static float minY = 0F;
	private static float maxY = 256F;
	private static float medianY = 64F;

	private MapTerrain3D() {
	}

	static float minY() { return minY; }
	static float maxY() { return maxY; }
	static float medianY() { return medianY; }
	static boolean hasSurface() { return hasSurface && uploadedMap != null && surfaceVbo != null; }

	static boolean sameBounds(@Nullable MapPayload a, @Nullable MapPayload b) {
		return a != null && b != null && a.fromX() == b.fromX() && a.fromZ() == b.fromZ()
				&& (long) a.side() * a.scale() == (long) b.side() * b.scale();
	}

	static boolean matches(@Nullable MapPayload map) {
		return hasSurface && surfaceVbo != null && map != null && uploadedMap == map;
	}

	static boolean matchesBounds(@Nullable MapPayload map) {
		return hasSurface && surfaceVbo != null && sameBounds(uploadedMap, map);
	}

	static final class BuiltMesh implements AutoCloseable {
		final MapPayload map;
		final double originX;
		final double originZ;
		final float minY;
		final float maxY;
		final float medianY;
		@Nullable ByteBufferBuilder surfaceBuf;
		@Nullable MeshData surface;
		@Nullable ByteBufferBuilder skirtBuf;
		@Nullable MeshData skirt;

		BuiltMesh(MapPayload map, double originX, double originZ, float minY, float maxY, float medianY,
				@Nullable ByteBufferBuilder surfaceBuf, @Nullable MeshData surface,
				@Nullable ByteBufferBuilder skirtBuf, @Nullable MeshData skirt) {
			this.map = map;
			this.originX = originX;
			this.originZ = originZ;
			this.minY = minY;
			this.maxY = maxY;
			this.medianY = medianY;
			this.surfaceBuf = surfaceBuf;
			this.surface = surface;
			this.skirtBuf = skirtBuf;
			this.skirt = skirt;
		}

		@Override
		public void close() {
			if (surface != null) {
				surface.close();
				surface = null;
			}
			if (skirt != null) {
				skirt.close();
				skirt = null;
			}
			closeBuilders();
		}

		void closeBuilders() {
			if (surfaceBuf != null) {
				surfaceBuf.close();
				surfaceBuf = null;
			}
			if (skirtBuf != null) {
				skirtBuf.close();
				skirtBuf = null;
			}
		}
	}

	static void sync(@Nullable MapPayload map) {
		if (building != null && building.isDone()) {
			BuiltMesh built = null;
			try {
				built = building.join();
			} catch (CompletionException failure) {
				Ski.LOGGER.warn("Could not build 3D map mesh", failure.getCause());
			} catch (RuntimeException failure) {
				Ski.LOGGER.warn("Could not build 3D map mesh", failure);
			}
			building = null;
			buildingMap = null;
			if (built != null) {
				if (built.map == map) {
					upload(built);
				} else {
					built.close();
				}
			}
		}
		if (map != null && map != uploadedMap && map != buildingMap && building == null) {
			buildingMap = map;
			building = CompletableFuture.supplyAsync(() -> buildMesh(map), MapHud.worker());
		}
	}

	static void uploadPrepared(@Nullable BuiltMesh built) {
		if (built == null) {
			return;
		}
		if (building != null) {
			CompletableFuture<BuiltMesh> stale = building;
			building = null;
			buildingMap = null;
			stale.whenComplete((mesh, err) -> {
				if (mesh != null) mesh.close();
			});
		}
		upload(built);
	}

	private static void upload(BuiltMesh built) {
		try {
			if (built.surface != null) {
				if (surfaceVbo == null) {
					surfaceVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
				}
				surfaceVbo.bind();
				surfaceVbo.upload(built.surface);
				built.surface = null;
				VertexBuffer.unbind();
				hasSurface = true;
			} else {
				hasSurface = false;
			}
			if (built.skirt != null) {
				if (skirtVbo == null) {
					skirtVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
				}
				skirtVbo.bind();
				skirtVbo.upload(built.skirt);
				built.skirt = null;
				VertexBuffer.unbind();
				hasSkirt = true;
			} else {
				hasSkirt = false;
			}
			uploadedMap = built.map;
			originX = built.originX;
			originZ = built.originZ;
			minY = built.minY;
			maxY = built.maxY;
			medianY = built.medianY;
		} finally {
			built.close();
		}
	}

	static void clear() {
		if (building != null) {
			building.whenComplete((built, err) -> {
				if (built != null) built.close();
			});
			building = null;
		}
		buildingMap = null;
		uploadedMap = null;
		hasSurface = false;
		hasSkirt = false;
		if (surfaceVbo != null) {
			VertexBuffer buf = surfaceVbo;
			surfaceVbo = null;
			if (RenderSystem.isOnRenderThread()) buf.close();
			else RenderSystem.recordRenderCall(buf::close);
		}
		if (skirtVbo != null) {
			VertexBuffer buf = skirtVbo;
			skirtVbo = null;
			if (RenderSystem.isOnRenderThread()) buf.close();
			else RenderSystem.recordRenderCall(buf::close);
		}
	}

	@Nullable
	static BuiltMesh buildMesh(MapPayload map) {
		int side = map.side();
		double mapOriginX = map.fromX() + side * map.scale() * 0.5;
		double mapOriginZ = map.fromZ() + side * map.scale() * 0.5;
		if (side < 2) {
			return new BuiltMesh(map, mapOriginX, mapOriginZ, 0F, 256F, 64F, null, null, null, null);
		}

		int step = Math.max(1, (side - 1 + MAX_GRID - 2) / (MAX_GRID - 1));
		int baseCount = (side - 1) / step + 1;
		boolean extra = (side - 1) % step != 0;
		int grid = baseCount + (extra ? 1 : 0);
		int[] idx = new int[grid];
		for (int i = 0; i < baseCount; i++) {
			idx[i] = i * step;
		}
		if (extra) {
			idx[grid - 1] = side - 1;
		}

		float[] hGrid = new float[grid * grid];
		boolean[] sGrid = new boolean[grid * grid];
		float seenMin = Float.POSITIVE_INFINITY;
		float seenMax = Float.NEGATIVE_INFINITY;
		double seenSum = 0.0;
		int seenCount = 0;

		for (int gz = 0; gz < grid; gz++) {
			int row = idx[gz] * side;
			for (int gx = 0; gx < grid; gx++) {
				int cell = row + idx[gx];
				int gIdx = gx + gz * grid;
				boolean seen = map.seen(cell);
				sGrid[gIdx] = seen;
				if (seen) {
					float h = map.height(cell);
					hGrid[gIdx] = h;
					if (h < seenMin) seenMin = h;
					if (h > seenMax) seenMax = h;
					seenSum += h;
					seenCount++;
				}
			}
		}

		if (seenCount == 0) {
			return new BuiltMesh(map, mapOriginX, mapOriginZ, 0F, 256F, 64F, null, null, null, null);
		}
		float outMedianY = (float) (seenSum / seenCount);
		float relief = Math.max(16F, seenMax - seenMin);
		float span = side * (float) map.scale();
		float baseY = seenMin - Math.max(6F, Math.min(48F, Math.max(span * 0.008F, relief * 0.08F)));

		float[] xPos = new float[grid];
		float[] zPos = new float[grid];
		float[] uCoord = new float[grid];
		float[] vCoord = new float[grid];
		for (int i = 0; i < grid; i++) {
			int c = idx[i];
			xPos[i] = (float) (map.fromX() + (c + 0.5) * map.scale() - mapOriginX);
			zPos[i] = (float) (map.fromZ() + (c + 0.5) * map.scale() - mapOriginZ);
			uCoord[i] = (c + 0.5F) / side;
			vCoord[i] = (c + 0.5F) / side;
		}

		int quads = grid - 1;
		int[] shadeGrid = new int[grid * grid];
		for (int gz = 0; gz < grid; gz++) {
			for (int gx = 0; gx < grid; gx++) {
				int gIdx = gx + gz * grid;
				if (!sGrid[gIdx]) {
					shadeGrid[gIdx] = 0xFFFFFFFF;
					continue;
				}
				int lx = gx > 0 && sGrid[gIdx - 1] ? gx - 1 : gx;
				int rx = gx + 1 < grid && sGrid[gIdx + 1] ? gx + 1 : gx;
				int nz = gz > 0 && sGrid[gIdx - grid] ? gz - 1 : gz;
				int sz = gz + 1 < grid && sGrid[gIdx + grid] ? gz + 1 : gz;
				float dxWorld = Math.max(1F, xPos[rx] - xPos[lx]);
				float dzWorld = Math.max(1F, zPos[sz] - zPos[nz]);
				float dhdx = rx == lx ? 0F : (hGrid[rx + gz * grid] - hGrid[lx + gz * grid]) / dxWorld;
				float dhdz = sz == nz ? 0F : (hGrid[gx + sz * grid] - hGrid[gx + nz * grid]) / dzWorld;
				float invLen = 1F / (float) Math.sqrt(dhdx * dhdx + 1F + dhdz * dhdz);
				float dot = (-dhdx * 0.45F + 0.78F - dhdz * 0.43F) * invLen;
				// MapRaster already bakes Swiss hillshading; add only a light 3D relief micro-accent with cool shadows.
				float rel = dot - 0.78F;
				float rMul = Mth.clamp(0.99F + rel * 0.08F, 0.92F, 1.02F);
				float gMul = Mth.clamp(0.995F + rel * 0.06F, 0.94F, 1.02F);
				float bMul = Mth.clamp(1.00F + rel * 0.035F, 0.965F, 1.02F);
				int cr = Mth.clamp(Math.round(rMul * 255F), 0, 255);
				int cg = Mth.clamp(Math.round(gMul * 255F), 0, 255);
				int cb = Mth.clamp(Math.round(bMul * 255F), 0, 255);
				shadeGrid[gIdx] = 0xFF000000 | (cr << 16) | (cg << 8) | cb;
			}
		}

		boolean[] present = new boolean[quads * quads];
		int presentCount = 0;
		for (int gz = 0; gz < quads; gz++) {
			int row = gz * grid;
			for (int gx = 0; gx < quads; gx++) {
				int g00 = row + gx;
				if (sGrid[g00] && sGrid[g00 + 1] && sGrid[g00 + grid] && sGrid[g00 + grid + 1]) {
					present[gx + gz * quads] = true;
					presentCount++;
				}
			}
		}

		if (presentCount == 0) {
			return new BuiltMesh(map, mapOriginX, mapOriginZ, seenMin, seenMax, outMedianY, null, null, null, null);
		}

		ByteBufferBuilder surfaceBuf = null;
		ByteBufferBuilder skirtBuf = null;
		MeshData surfaceMesh = null;
		MeshData skirtMesh = null;
		try {
			surfaceBuf = new ByteBufferBuilder(Math.max(4096, presentCount * 4 * 24 + 1024));
			BufferBuilder surfaceBuilder = new BufferBuilder(surfaceBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
			for (int gz = 0; gz < quads; gz++) {
				int row = gz * grid;
				float z0 = zPos[gz], z1 = zPos[gz + 1];
				float v0 = vCoord[gz], v1 = vCoord[gz + 1];
				for (int gx = 0; gx < quads; gx++) {
					if (!present[gx + gz * quads]) continue;
					int g00 = row + gx;
					int g10 = g00 + 1;
					int g01 = g00 + grid;
					int g11 = g01 + 1;
					float x0 = xPos[gx], x1 = xPos[gx + 1];
					float u0 = uCoord[gx], u1 = uCoord[gx + 1];

					// CCW (+Y upward) winding: (0,0) -> (0,1) -> (1,1) -> (1,0)
					surfaceBuilder.addVertex(x0, hGrid[g00], z0).setUv(u0, v0).setColor(shadeGrid[g00]);
					surfaceBuilder.addVertex(x0, hGrid[g01], z1).setUv(u0, v1).setColor(shadeGrid[g01]);
					surfaceBuilder.addVertex(x1, hGrid[g11], z1).setUv(u1, v1).setColor(shadeGrid[g11]);
					surfaceBuilder.addVertex(x1, hGrid[g10], z0).setUv(u1, v0).setColor(shadeGrid[g10]);
				}
			}
			surfaceMesh = surfaceBuilder.build();

			int skirtEdges = 0;
			for (int gz = 0; gz < quads; gz++) {
				for (int gx = 0; gx < quads; gx++) {
					int q = gx + gz * quads;
					if (!present[q]) continue;
					if (gz == 0 || !present[q - quads]) skirtEdges++;
					if (gz == quads - 1 || !present[q + quads]) skirtEdges++;
					if (gx == 0 || !present[q - 1]) skirtEdges++;
					if (gx == quads - 1 || !present[q + 1]) skirtEdges++;
				}
			}

			if (skirtEdges > 0) {
				skirtBuf = new ByteBufferBuilder(Math.max(2048, skirtEdges * 4 * 16 + 512));
				BufferBuilder skirtBuilder = new BufferBuilder(skirtBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
				for (int gz = 0; gz < quads; gz++) {
					int row = gz * grid;
					float z0 = zPos[gz], z1 = zPos[gz + 1];
					for (int gx = 0; gx < quads; gx++) {
						int q = gx + gz * quads;
						if (!present[q]) continue;
						int g00 = row + gx;
						int g10 = g00 + 1;
						int g01 = g00 + grid;
						int g11 = g01 + 1;
						float x0 = xPos[gx], x1 = xPos[gx + 1];
						float h00 = hGrid[g00], h10 = hGrid[g10], h01 = hGrid[g01], h11 = hGrid[g11];

						if (gz == 0 || !present[q - quads]) {
							// North (-Z) outward CCW
							skirtBuilder.addVertex(x1, h10, z0).setColor(0xFF283342);
							skirtBuilder.addVertex(x1, baseY, z0).setColor(0xFF10151D);
							skirtBuilder.addVertex(x0, baseY, z0).setColor(0xFF10151D);
							skirtBuilder.addVertex(x0, h00, z0).setColor(0xFF283342);
						}
						if (gz == quads - 1 || !present[q + quads]) {
							// South (+Z) outward CCW
							skirtBuilder.addVertex(x0, h01, z1).setColor(0xFF39475A);
							skirtBuilder.addVertex(x0, baseY, z1).setColor(0xFF161D28);
							skirtBuilder.addVertex(x1, baseY, z1).setColor(0xFF161D28);
							skirtBuilder.addVertex(x1, h11, z1).setColor(0xFF39475A);
						}
						if (gx == 0 || !present[q - 1]) {
							// West (-X) outward CCW
							skirtBuilder.addVertex(x0, h00, z0).setColor(0xFF2D3A4B);
							skirtBuilder.addVertex(x0, baseY, z0).setColor(0xFF121821);
							skirtBuilder.addVertex(x0, baseY, z1).setColor(0xFF121821);
							skirtBuilder.addVertex(x0, h01, z1).setColor(0xFF2D3A4B);
						}
						if (gx == quads - 1 || !present[q + 1]) {
							// East (+X) outward CCW
							skirtBuilder.addVertex(x1, h11, z1).setColor(0xFF324052);
							skirtBuilder.addVertex(x1, baseY, z1).setColor(0xFF141A24);
							skirtBuilder.addVertex(x1, baseY, z0).setColor(0xFF141A24);
							skirtBuilder.addVertex(x1, h10, z0).setColor(0xFF324052);
						}
					}
				}
				skirtMesh = skirtBuilder.build();
			}

			BuiltMesh built = new BuiltMesh(map, mapOriginX, mapOriginZ, seenMin, seenMax, outMedianY,
					surfaceBuf, surfaceMesh, skirtBuf, skirtMesh);
			surfaceBuf = null;
			surfaceMesh = null;
			skirtBuf = null;
			skirtMesh = null;
			return built;
		} finally {
			if (surfaceMesh != null) surfaceMesh.close();
			if (skirtMesh != null) skirtMesh.close();
			if (surfaceBuf != null) surfaceBuf.close();
			if (skirtBuf != null) skirtBuf.close();
		}
	}

	static void render(GuiGraphics graphics, MapHud.Sheet sheet, MapView3D view, double zoom,
			@Nullable Route activeRoute, int activeAt,
			List<Recommendation> suggestions, int hoveredSuggestion, int[] suggestColours) {
		sync(sheet.map());
		if (!matchesBounds(sheet.map())) {
			return;
		}
		sheet.linearFilter(true);
		graphics.flush();

		RenderSystem.clearDepth(1.0);
		RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
		RenderSystem.enableDepthTest();
		RenderSystem.depthFunc(GL11.GL_LEQUAL);
		RenderSystem.depthMask(true);
		RenderSystem.enableCull();
		RenderSystem.disableBlend();
		RenderSystem.setShaderColor(1F, 1F, 1F, 1F);

		try {
			Matrix4f terrainMV = new Matrix4f(view.view())
					.translate((float) (originX - view.targetX()), 0F, (float) (originZ - view.targetZ()))
					.scale(1F, view.exaggeration(), 1F);

			RenderSystem.setShaderTexture(0, sheet.textureId());
			surfaceVbo.bind();
			surfaceVbo.drawWithShader(terrainMV, view.projection(), GameRenderer.getPositionTexColorShader());
			VertexBuffer.unbind();

			if (hasSkirt && skirtVbo != null && view.exaggeration() > 0.02F) {
				skirtVbo.bind();
				skirtVbo.drawWithShader(terrainMV, view.projection(), GameRenderer.getPositionColorShader());
				VertexBuffer.unbind();
			}

			drawRoutes3D(uploadedMap, view, zoom, activeRoute, activeAt, suggestions, hoveredSuggestion, suggestColours);
		} finally {
			RenderSystem.depthMask(true);
			RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
			RenderSystem.disableDepthTest();
			RenderSystem.enableCull();
			RenderSystem.enableBlend();
			RenderSystem.defaultBlendFunc();
			RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
		}
	}

	private static void drawRoutes3D(MapPayload map, MapView3D view, double zoom,
			@Nullable Route activeRoute, int activeAt,
			List<Recommendation> suggestions, int hoveredSuggestion, int[] suggestColours) {
		boolean hasActive = activeRoute != null && activeRoute.size > 1;
		boolean hasSuggestions = !suggestions.isEmpty();
		if (!hasActive && !hasSuggestions) {
			return;
		}

		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.disableCull();
		RenderSystem.depthMask(false);

		BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
		int by = Math.max(1, (int) Math.round(3.0 / Math.max(zoom, 0.0125)));
		float exag = view.exaggeration();
		float lift = Math.max(0.4F, (float) (view.distance() * 0.0022));
		float pixelScale = (float) (2.0 * Math.tan(Math.toRadians(MapView3D.FOV_DEG * 0.5)) / Math.max(1, view.height()));

		if (hasActive) {
			int from = Math.min(activeAt, activeRoute.size - 1);
			for (int pass = 0; pass < 2; pass++) {
				float wide = pass == 0 ? 1.8F : 1.0F;
				float passLift = pass == 0 ? lift * 0.85F : lift;
				for (int i = from; i < activeRoute.size - 1; i += by) {
					int to = Math.min(activeRoute.size - 1, i + by);
					float[] routeColour = RouteGuide.colour(activeRoute, to);
					int col = pass == 0 ? MapHud.casing(routeColour) : MapHud.solid(routeColour);
					emitRibbonSegment(builder, map, view, exag, passLift, pixelScale, wide, col, activeRoute, i, to);
				}
			}
		}

		if (hasSuggestions) {
			for (int layer = 0; layer < 2; layer++) {
				for (int idx = 0; idx < suggestions.size(); idx++) {
					boolean hovered = idx == hoveredSuggestion;
					if ((layer == 0) == hovered) {
						continue;
					}
					Route r = suggestions.get(idx).route();
					if (r.size < 2) continue;
					int baseColour = suggestColours[idx % suggestColours.length];
					float outlineW = hovered ? 2.8F : 1.8F;
					float lineW = hovered ? 1.7F : 1.05F;
					int outlineCol = hovered ? 0xE0000000 : 0x88000000;
					for (int pass = 0; pass < 2; pass++) {
						float wide = pass == 0 ? outlineW : lineW;
						float passLift = pass == 0 ? lift * 0.85F : lift;
						for (int i = 0; i < r.size - 1; i += by) {
							int to = Math.min(r.size - 1, i + by);
							float[] hoveredCol = hovered ? RouteGuide.colour(r, to) : null;
							int col = pass == 0 ? (hovered ? MapHud.casing(hoveredCol) : outlineCol)
									: hovered ? MapHud.solid(hoveredCol) : baseColour;
							emitRibbonSegment(builder, map, view, exag, passLift, pixelScale, wide, col, r, i, to);
						}
					}
				}
			}
		}

		MeshData routeMesh = builder.build();
		if (routeMesh == null) {
			return;
		}

		RenderSystem.backupProjectionMatrix();
		RenderSystem.setProjectionMatrix(view.projection(), VertexSorting.DISTANCE_TO_ORIGIN);
		Matrix4fStack mvStack = RenderSystem.getModelViewStack();
		mvStack.pushMatrix();
		mvStack.set(view.view());
		RenderSystem.applyModelViewMatrix();
		try {
			RenderSystem.setShader(GameRenderer::getPositionColorShader);
			BufferUploader.drawWithShader(routeMesh);
		} finally {
			mvStack.popMatrix();
			RenderSystem.applyModelViewMatrix();
			RenderSystem.restoreProjectionMatrix();
		}
	}

	private static void emitRibbonSegment(BufferBuilder builder, MapPayload map, MapView3D view,
			float exag, float lift, float pixelScale, float pixelWidth, int col, Route route, int i, int to) {
		double wx0 = route.x[i], wz0 = route.z[i];
		double wx1 = route.x[to], wz1 = route.z[to];
		float h0 = MapView3D.sampleHeight(map, wx0, wz0);
		float h1 = MapView3D.sampleHeight(map, wx1, wz1);
		float ay = (Float.isNaN(h0) ? route.ground[i] : Math.max(route.ground[i], h0)) * exag + lift;
		float by = (Float.isNaN(h1) ? route.ground[to] : Math.max(route.ground[to], h1)) * exag + lift;
		float ax = (float) (wx0 - view.targetX()), az = (float) (wz0 - view.targetZ());
		float bx = (float) (wx1 - view.targetX()), bz = (float) (wz1 - view.targetZ());

		float dx = bx - ax, dy = by - ay, dz = bz - az;
		float lenSq = dx * dx + dy * dy + dz * dz;
		if (lenSq < 1e-6F) {
			return;
		}
		float invLen = 1F / (float) Math.sqrt(lenSq);
		float tx = dx * invLen, ty = dy * invLen, tz = dz * invLen;

		float mx = 0.5F * (ax + bx), my = 0.5F * (ay + by), mz = 0.5F * (az + bz);
		float cx = view.eyeX() - mx, cy = view.eyeY() - my, cz = view.eyeZ() - mz;
		float dist = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
		if (dist < 1e-4F) {
			return;
		}

		// side = normalize(dir x toCam)
		float sx = ty * cz - tz * cy;
		float sy = tz * cx - tx * cz;
		float sz = tx * cy - ty * cx;
		float sLen = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
		if (sLen < 1e-5F) {
			sx = -tz;
			sy = 0F;
			sz = tx;
			sLen = (float) Math.sqrt(sx * sx + sz * sz);
			if (sLen < 1e-5F) return;
		}
		float halfW = dist * pixelWidth * pixelScale;
		float ox = sx / sLen * halfW;
		float oy = sy / sLen * halfW;
		float oz = sz / sLen * halfW;

		builder.addVertex(ax - ox, ay - oy, az - oz).setColor(col);
		builder.addVertex(ax + ox, ay + oy, az + oz).setColor(col);
		builder.addVertex(bx + ox, by + oy, bz + oz).setColor(col);
		builder.addVertex(bx - ox, by - oy, bz - oz).setColor(col);
	}
}
