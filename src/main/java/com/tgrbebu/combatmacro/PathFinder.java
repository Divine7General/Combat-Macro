package com.tgrbebu.combatmacro;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Grid A* for walking the End island.
 *
 * <p>Cell = the ground block (x, y, z). The feet height of a cell is the top of that block's
 * collision shape (full block = +1.0, bottom slab = +0.5, soul sand = +0.875, ...).
 * A cell is walkable when its top is 0.5..1.0 and the player box (1.8 high) is clear above it.
 *
 * <p>Moves: 8 directions, up to 1 block up (with jump clearance) and up to 1 block down.
 * No big drops, no column with no floor (void). Diagonal moves need both corner columns open.
 *
 * <p>Cost = distance + step cost + wall penalty. Wall penalty = kWallPenalty per blocked or
 * void neighbour, so the path prefers the middle of open ground instead of hugging walls.
 *
 * <p>Everything is pre-snapshot into primitive arrays, then A* runs on a flat array grid with a
 * binary heap and decrease-key. One search is a few hundred microseconds.
 */
public final class PathFinder {
	private static final int[][] DIRS = {
			{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
	};
	private static final float SQRT2 = 1.4142135f;

	public static final class Result {
		/** Stand positions (feet) in walk order. The start cell is not included. Empty = already at the goal cell. */
		public final Vec3[] points;
		public final float cost;
		public final int expanded;
		public final int cells;
		public final long nanos;

		Result(Vec3[] points, float cost, int expanded, int cells, long nanos) {
			this.points = points;
			this.cost = cost;
			this.expanded = expanded;
			this.cells = cells;
			this.nanos = nanos;
		}
	}

	private final BlockGetter world;
	private final int minX, minY, minZ;
	private final int sizeX, sizeY, sizeZ;
	private final int centerX, centerY, centerZ;

	// terrain snapshot cache: rebuilt only after the player moves kGridCacheMove blocks
	private static PathFinder cache;

	// world snapshot (block collision shape vertical extent, relative to the block)
	private final float[] top;   // -1 = no collision
	private final float[] bot;

	// A* state
	private final float[] g;
	private final float[] f;
	private final float[] penalty; // cached wall penalty per cell, -1 = unknown
	private final int[] parent;
	private final byte[] state;    // 0 fresh, 1 open, 2 closed
	private final int[] heap;
	private final float[] heapF;
	private final int[] heapPos;
	private int heapSize;

	private PathFinder(BlockGetter world, int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, int centerX, int centerY, int centerZ) {
		this.world = world;
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.sizeX = sizeX;
		this.sizeY = sizeY;
		this.sizeZ = sizeZ;
		this.centerX = centerX;
		this.centerY = centerY;
		this.centerZ = centerZ;
		int n = sizeX * sizeY * sizeZ;
		this.top = new float[n];
		this.bot = new float[n];
		this.g = new float[n];
		this.f = new float[n];
		this.penalty = new float[n];
		this.parent = new int[n];
		this.state = new byte[n];
		this.heap = new int[n];
		this.heapF = new float[n];
		this.heapPos = new int[n];
	}

	/**
	 * Finds a safe walking path from the player feet position to a stand cell next to the target.
	 *
	 * @return the result, or null when no path / goal exists
	 */
	public static Result find(BlockGetter world, double sx, double sy, double sz, double tx, double ty, double tz) {
		long t0 = System.nanoTime();
		int bx = Mth.floor(sx), by = Mth.floor(sy), bz = Mth.floor(sz);
		PathFinder pf = cache;
		if (pf == null || pf.world != world
				|| Math.abs(bx - pf.centerX) > MacroConfig.kGridCacheMove
				|| Math.abs(bz - pf.centerZ) > MacroConfig.kGridCacheMove
				|| Math.abs(by - pf.centerY) > MacroConfig.kGridCacheMove) {
			int r = MacroConfig.kGridRadius;
			int minX = bx - r, minY = by - MacroConfig.kGridDown, minZ = bz - r;
			int sizeX = r * 2 + 1, sizeY = MacroConfig.kGridDown + MacroConfig.kGridUp + 1, sizeZ = r * 2 + 1;
			pf = new PathFinder(world, minX, minY, minZ, sizeX, sizeY, sizeZ, bx, by, bz);
			pf.snapshot();
			cache = pf;
		}
		return pf.run(t0, sx, sy, sz, tx, ty, tz);
	}

	private Result run(long t0, double sx, double sy, double sz, double tx, double ty, double tz) {
		// start cell: standable cell in the player column, nearest below the player feet
		int sgx = Mth.floor(sx), sgz = Mth.floor(sz);
		int start = -1;
		double startFeet = 0;
		int gy0 = Mth.floor(sy - 0.05);
		for (int d = 0; d <= 2 && start < 0; d++) {
			int gy = gy0 - d;
			double feet = standFeetAt(sgx, gy, sgz);
			if (!Double.isNaN(feet) && sy - feet <= 2.05) {
				start = idx(sgx - minX, gy - minY, sgz - minZ);
				startFeet = feet;
			}
		}
		if (start < 0) {
			return new Result(null, 0, 0, sizeX * sizeY * sizeZ, System.nanoTime() - t0);
		}

		// goal cell: closest-to-player standable cell within reach of the target
		int goal = -1;
		double goalFeet = 0;
		double bestGoalDist = Double.MAX_VALUE;
		int tgx = Mth.floor(tx), tgz = Mth.floor(tz), tgy = Mth.floor(ty - 0.05);
		int scan = Mth.ceil(MacroConfig.kGoalScanRadius);
		for (int dx = -scan; dx <= scan; dx++) {
			for (int dz = -scan; dz <= scan; dz++) {
				int gx = tgx + dx, gz = tgz + dz;
				for (int d = -MacroConfig.kGoalScanY; d <= MacroConfig.kGoalScanY; d++) {
					int gy = tgy + d;
					double feet = standFeetAt(gx, gy, gz);
					if (Double.isNaN(feet)) {
						continue;
					}
					double ddx = gx + 0.5 - tx, ddz = gz + 0.5 - tz, ddy = feet - ty;
					if (Math.sqrt(ddx * ddx + ddz * ddz + ddy * ddy) > MacroConfig.kGoalMaxReach) {
						continue;
					}
					double pd = (gx + 0.5 - sx) * (gx + 0.5 - sx) + (gz + 0.5 - sz) * (gz + 0.5 - sz);
					if (pd < bestGoalDist) {
						bestGoalDist = pd;
						goal = idx(gx - minX, gy - minY, gz - minZ);
						goalFeet = feet;
					}
				}
			}
		}
		if (goal < 0) {
			return new Result(null, 0, 0, sizeX * sizeY * sizeZ, System.nanoTime() - t0);
		}

		int gix = (goal / sizeX) % sizeZ;
		int giz = goal / sizeX / sizeZ;

		// A*
		Arrays.fill(g, Float.POSITIVE_INFINITY);
		Arrays.fill(f, Float.POSITIVE_INFINITY);
		Arrays.fill(state, (byte) 0);
		Arrays.fill(penalty, -1f);
		Arrays.fill(heapPos, -1);
		heapSize = 0;

		g[start] = 0f;
		parent[start] = -1;
		state[start] = 1;
		push(start, heuristic(start, startFeet, goalFeet, gix, giz));

		boolean found = false;
		int expanded = 0;
		while (heapSize > 0 && expanded < MacroConfig.kMaxExpansions) {
			int cur = pop();
			if (cur == goal) {
				found = true;
				break;
			}
			state[cur] = 2;
			expanded++;
			expand(cur, gix, giz, goalFeet);
		}

		int cells = sizeX * sizeY * sizeZ;
		if (!found) {
			return new Result(null, 0, expanded, cells, System.nanoTime() - t0);
		}

		// reconstruct
		int n = 0;
		for (int c = goal; c != -1 && c != start; c = parent[c]) {
			n++;
		}
		Vec3[] pts = new Vec3[n];
		int c = goal;
		for (int i = n - 1; i >= 0; i--) {
			int ix = c % sizeX;
			int rest = c / sizeX;
			int iz = rest % sizeZ;
			int iy = rest / sizeZ;
			pts[i] = new Vec3(minX + ix + 0.5, minY + iy + top[c], minZ + iz + 0.5);
			c = parent[c];
		}
		return new Result(pts, g[goal], expanded, cells, System.nanoTime() - t0);
	}

	private void snapshot() {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int iy = 0; iy < sizeY; iy++) {
			int wy = minY + iy;
			for (int iz = 0; iz < sizeZ; iz++) {
				int wz = minZ + iz;
				for (int ix = 0; ix < sizeX; ix++) {
					int id = idx(ix, iy, iz);
					BlockState st = world.getBlockState(pos.set(minX + ix, wy, wz));
					if (st.isAir()) {
						top[id] = -1f;
						bot[id] = -1f;
						continue;
					}
					VoxelShape shape = st.getCollisionShape(world, pos);
					if (shape.isEmpty()) {
						top[id] = -1f;
						bot[id] = -1f;
					} else {
						top[id] = (float) shape.max(Direction.Axis.Y);
						bot[id] = (float) shape.min(Direction.Axis.Y);
					}
				}
			}
		}
	}

	private void expand(int cur, int gix, int giz, double goalFeet) {
		int ix = cur % sizeX;
		int rest = cur / sizeX;
		int iz = rest % sizeZ;
		int gy = rest / sizeZ;
		double feet = minY + gy + top[cur];
		float gCur = g[cur];

		for (int[] d : DIRS) {
			int dx = d[0], dz = d[1];
			int nx = ix + dx, nz = iz + dz;
			if (nx < 0 || nx >= sizeX || nz < 0 || nz >= sizeZ) {
				continue;
			}
			boolean diag = dx != 0 && dz != 0;
			if (diag && (!hasStandNear(ix + dx, iz, feet) || !hasStandNear(ix, iz + dz, feet))) {
				continue;
			}
			for (int step = 0; step < 3; step++) {
				int ngy = gy + (step == 0 ? 0 : (step == 1 ? 1 : -1));
				if (ngy < 0 || ngy >= sizeY) {
					continue;
				}
				int nid = idx(nx, ngy, nz);
				float t = top[nid];
				if (t < 0.5f || t > 1.001f) {
					continue;
				}
				if (state[nid] == 2) {
					continue;
				}
				double nf = minY + ngy + t;
				double dy = nf - feet;
				if (dy > 1.02 || dy < -1.05) {
					continue;
				}
				// normal clearance, or jump clearance when the step goes up
				if (!clear(nx, ngy, nz, dy > 0.05 ? nf : nf + 0.02, dy > 0.05 ? nf + 2.3 : nf + 1.78)) {
					continue;
				}
				float cost = diag ? SQRT2 : 1.0f;
				if (dy > 0.05) {
					cost += MacroConfig.kStepUpCost * (float) (1.0 + dy);
				} else if (dy < -0.05) {
					cost += MacroConfig.kStepDownCost * (float) (-dy);
				}
				cost += wallPenalty(nx, ngy, nz, nf);
				float ng = gCur + cost;
				if (ng < g[nid] - 1e-5f) {
					g[nid] = ng;
					parent[nid] = cur;
					state[nid] = 1;
					push(nid, ng + heuristic(nid, nf, goalFeet, gix, giz));
				}
			}
		}
	}

	/** Feet Y of a standable cell, or NaN. */
	private double standFeetAt(int wx, int wy, int wz) {
		int ix = wx - minX, iy = wy - minY, iz = wz - minZ;
		if (ix < 0 || ix >= sizeX || iz < 0 || iz >= sizeZ || iy < 0 || iy >= sizeY) {
			return Double.NaN;
		}
		int id = idx(ix, iy, iz);
		float t = top[id];
		if (t < 0.5f || t > 1.001f) {
			return Double.NaN;
		}
		double feet = wy + t;
		if (!clear(ix, iy, iz, feet + 0.02, feet + 1.78)) {
			return Double.NaN;
		}
		return feet;
	}

	/** True when the column (ix, iz) has a standable cell with feet within 1.05 of refFeet. */
	private boolean hasStandNear(int ix, int iz, double refFeet) {
		if (ix < 0 || ix >= sizeX || iz < 0 || iz >= sizeZ) {
			return false;
		}
		int base = Mth.floor(refFeet - 0.05) - minY;
		for (int d = -1; d <= 1; d++) {
			int gy = base + d;
			if (gy < 0 || gy >= sizeY) {
				continue;
			}
			int id = idx(ix, gy, iz);
			float t = top[id];
			if (t < 0.5f || t > 1.001f) {
				continue;
			}
			double feet = minY + gy + t;
			if (Math.abs(feet - refFeet) > 1.05) {
				continue;
			}
			if (clear(ix, gy, iz, feet + 0.02, feet + 1.78)) {
				return true;
			}
		}
		return false;
	}

	/** True when the vertical player box [lo, hi] is free of collision shapes in column (ix, iz) starting at gy. */
	private boolean clear(int ix, int gy, int iz, double lo, double hi) {
		int baseY = minY + gy;
		for (int dy = 0; dy <= 2; dy++) {
			int iy = gy + dy;
			if (iy >= sizeY) {
				return false;
			}
			int id = idx(ix, iy, iz);
			float t = top[id];
			if (t < 0f) {
				continue;
			}
			double b0 = baseY + dy + bot[id];
			double b1 = baseY + dy + t;
			if (b1 > lo && b0 < hi) {
				return false;
			}
		}
		return true;
	}

	private float wallPenalty(int ix, int gy, int iz, double feet) {
		int id = idx(ix, gy, iz);
		float p = penalty[id];
		if (p >= 0f) {
			return p;
		}
		int open = 0;
		for (int[] d : DIRS) {
			if (hasStandNear(ix + d[0], iz + d[1], feet)) {
				open++;
			}
		}
		p = (8 - open) * MacroConfig.kWallPenalty;
		penalty[id] = p;
		return p;
	}

	private float heuristic(int id, double feet, double goalFeet, int gix, int giz) {
		int ix = id % sizeX;
		int rest = id / sizeX;
		int iz = rest % sizeZ;
		int dx = Math.abs(gix - ix), dz = Math.abs(giz - iz);
		int dmin = Math.min(dx, dz), dmax = Math.max(dx, dz);
		float h = dmax + 0.41421356f * dmin;
		if (goalFeet > feet) {
			h += MacroConfig.kStepUpCost * (float) (goalFeet - feet);
		} else if (feet > goalFeet) {
			h += MacroConfig.kStepDownCost * (float) (feet - goalFeet);
		}
		return h;
	}

	// ---- binary heap with decrease-key ----

	private void push(int id, float score) {
		int p = heapPos[id];
		if (p < 0) {
			p = heapSize++;
			heap[p] = id;
			heapPos[id] = p;
		}
		heapF[p] = score;
		f[id] = score;
		while (p > 0) {
			int up = (p - 1) >> 1;
			if (heapF[up] <= heapF[p]) {
				break;
			}
			swap(up, p);
			p = up;
		}
	}

	private int pop() {
		int best = heap[0];
		heapPos[best] = -2;
		heapSize--;
		if (heapSize > 0) {
			heap[0] = heap[heapSize];
			heapF[0] = heapF[heapSize];
			heapPos[heap[0]] = 0;
			int p = 0;
			while (true) {
				int l = (p << 1) + 1, r = l + 1, m = p;
				if (l < heapSize && heapF[l] < heapF[m]) {
					m = l;
				}
				if (r < heapSize && heapF[r] < heapF[m]) {
					m = r;
				}
				if (m == p) {
					break;
				}
				swap(m, p);
				p = m;
			}
		}
		return best;
	}

	private void swap(int a, int b) {
		int id = heap[a];
		heap[a] = heap[b];
		heap[b] = id;
		float sc = heapF[a];
		heapF[a] = heapF[b];
		heapF[b] = sc;
		heapPos[heap[a]] = a;
		heapPos[heap[b]] = b;
	}

	private int idx(int ix, int iy, int iz) {
		return (iy * sizeZ + iz) * sizeX + ix;
	}
}
