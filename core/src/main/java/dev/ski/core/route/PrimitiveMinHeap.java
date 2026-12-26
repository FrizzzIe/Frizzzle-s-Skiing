package dev.ski.core.route;

import java.util.Arrays;

/**
 * Allocation-free primitive min-heaps shared by {@link RouteFinder}, {@link RouteProfiles},
 * and {@link RouteRecommender}.
 */
final class PrimitiveMinHeap {
	private PrimitiveMinHeap() {
	}

	/**
	 * Min-heap packing a non-negative float key in the high 32 bits and an int id in the low 32 bits.
	 * Because IEEE-754 non-negative float bit patterns preserve numerical order, a single {@code long}
	 * comparison orders both cost and id tie-breaks with zero object overhead.
	 */
	static final class FloatKey {
		long[] items;
		int size;

		FloatKey(int initialCapacity) {
			this.items = new long[Math.max(16, initialCapacity)];
		}

		void add(float cost, int id) {
			if (size == items.length) {
				items = Arrays.copyOf(items, size * 2);
			}
			long item = ((long) Float.floatToIntBits(cost) << 32) | (id & 0xFFFFFFFFL);
			int at = size++;
			while (at > 0 && items[(at - 1) >> 1] > item) {
				items[at] = items[(at - 1) >> 1];
				at = (at - 1) >> 1;
			}
			items[at] = item;
		}

		long poll() {
			long first = items[0], last = items[--size];
			int at = 0;
			while (2 * at + 1 < size) {
				int child = 2 * at + 1;
				if (child + 1 < size && items[child + 1] < items[child]) {
					child++;
				}
				if (items[child] >= last) {
					break;
				}
				items[at] = items[child];
				at = child;
			}
			items[at] = last;
			return first;
		}
	}

	/**
	 * Min-heap with arbitrary signed {@code double} priority and deterministic tie-breaking by
	 * smaller {@code int} id (which also serves as insertion order when ids are assigned sequentially).
	 */
	static final class DoubleKey {
		private double[] priorities;
		private int[] ids;
		int size;

		DoubleKey(int initialCapacity) {
			int cap = Math.max(16, initialCapacity);
			this.priorities = new double[cap];
			this.ids = new int[cap];
		}

		void add(double priority, int id) {
			if (size == ids.length) {
				int next = size * 2;
				priorities = Arrays.copyOf(priorities, next);
				ids = Arrays.copyOf(ids, next);
			}
			int at = size++;
			while (at > 0) {
				int parent = (at - 1) >> 1;
				if (less(priorities[parent], ids[parent], priority, id)) break;
				priorities[at] = priorities[parent];
				ids[at] = ids[parent];
				at = parent;
			}
			priorities[at] = priority;
			ids[at] = id;
		}

		int poll() {
			int first = ids[0];
			int lastIdx = --size;
			double lastP = priorities[lastIdx];
			int lastId = ids[lastIdx];
			int at = 0;
			while (2 * at + 1 < size) {
				int child = 2 * at + 1;
				if (child + 1 < size && less(priorities[child + 1], ids[child + 1], priorities[child], ids[child])) {
					child++;
				}
				if (less(lastP, lastId, priorities[child], ids[child])) break;
				priorities[at] = priorities[child];
				ids[at] = ids[child];
				at = child;
			}
			priorities[at] = lastP;
			ids[at] = lastId;
			return first;
		}

		private static boolean less(double pA, int idA, double pB, int idB) {
			return pA < pB || (pA == pB && idA < idB);
		}
	}
}
