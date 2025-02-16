package com.openreconcile.matching;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.Invoice;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Bounded subset-sum: which groups of 2..maxSize invoices have remaining amounts adding up to a payment.
 *
 * <p>Amounts are converted to integer units of 0.0001 ({@link MinorUnits}) so the arithmetic is exact. A sum
 * matches when it is within AMOUNT_TOLERANCE of the target, boundary included.
 *
 * <p>Bounds that keep it cheap at any ledger size:
 * <ul>
 *   <li>Only the first {@value #MAX_CANDIDATES} candidates are searched. The caller passes them best score
 *       first, so the list order is the score order. Zero, negative and unreadable amounts are dropped.</li>
 *   <li>Combination size grows one at a time (2, 3, ... maxSize), so smaller groups are always found first.
 *       The search of one size is a depth-bounded walk over candidates sorted from large to small, pruned
 *       by the smallest and largest sums still reachable. Depth never exceeds maxSize (at most 10).</li>
 *   <li>The search stops as soon as {@value #MAX_RESULTS} results are in hand after a finished size, or
 *       {@value #MAX_COLLECT} results of one size are collected, or {@value #MAX_NODES} nodes are visited.</li>
 *   <li>The clock is read every {@value #CLOCK_EVERY} nodes. When the limit is over, the search stops and
 *       returns what it has. It never throws because of time.</li>
 * </ul>
 *
 * <p>Results are best first: fewer invoices, then a sum closer to the target, then earlier candidates (a
 * better score, since the input is sorted by score), then the candidate positions as a final tie break. The
 * same input therefore always gives the same output. Invoices inside one combination keep the input order.
 * Single invoices are not returned: {@link MatchClassifier} handles those.
 */
@Component
public class CombinationFinder {
    static final int MAX_CANDIDATES = 60;
    static final int MAX_RESULTS = 20;
    static final int MAX_COLLECT = 2000;
    static final long MAX_NODES = 5_000_000L;
    static final int CLOCK_EVERY = 32;

    private final Supplier<BigDecimal> tolerance;

    @Autowired
    public CombinationFinder(SettingsService settings) {
        this(() -> settings.getDecimal(SettingKey.AMOUNT_TOLERANCE));
    }

    /** For tests: the tolerance comes from a supplier instead of the settings table. */
    CombinationFinder(Supplier<BigDecimal> tolerance) {
        this.tolerance = tolerance;
    }

    /** The combinations and whether the time limit (or the node cap) ended the search early. */
    public record Combos(List<List<Invoice>> combinations, boolean timedOut) {}

    /** As {@link #findResult}, keeping only the combinations. */
    public List<List<Invoice>> find(BigDecimal amount, List<Invoice> candidates, int maxSize, Duration limit) {
        return findResult(amount, candidates, maxSize, limit, System::nanoTime).combinations();
    }

    List<List<Invoice>> find(BigDecimal amount, List<Invoice> candidates, int maxSize, Duration limit,
                             LongSupplier nanoClock) {
        return findResult(amount, candidates, maxSize, limit, nanoClock).combinations();
    }

    /** Same search, also telling the caller when it was cut short, so the result may be incomplete. */
    public Combos findResult(BigDecimal amount, List<Invoice> candidates, int maxSize, Duration limit,
                             LongSupplier nanoClock) {
        if (amount == null || candidates == null || candidates.isEmpty() || maxSize < 2) return new Combos(List.of(), false);
        long target;
        long tolerance;
        try {
            target = MinorUnits.toUnits(amount);
            tolerance = MinorUnits.toleranceUnits(this.tolerance.get());
        } catch (ArithmeticException e) {
            return new Combos(List.of(), false);
        }
        if (target <= 0) return new Combos(List.of(), false);

        List<Invoice> used = new ArrayList<>();
        List<Long> unitList = new ArrayList<>();
        for (Invoice inv : candidates) {
            if (used.size() == MAX_CANDIDATES) break;
            if (inv == null || inv.getRemaining() == null) continue;
            long u;
            try {
                u = MinorUnits.toUnits(inv.getRemaining());
            } catch (ArithmeticException e) {
                continue;
            }
            if (u <= 0) continue;
            used.add(inv);
            unitList.add(u);
        }
        long[] units = unitList.stream().mapToLong(Long::longValue).toArray();
        Subsets found = subsets(units, target, tolerance, 2, Math.min(maxSize, units.length), limit, nanoClock);
        List<List<Invoice>> out = new ArrayList<>(found.found().size());
        for (int[] s : found.found()) {
            List<Invoice> combo = new ArrayList<>(s.length);
            for (int idx : s) combo.add(used.get(idx));
            out.add(combo);
        }
        return new Combos(out, found.timedOut());
    }

    /** Index sets found by {@link #subsets} and whether the search was cut short by time or the node cap. */
    record Subsets(List<int[]> found, boolean timedOut) {}

    /**
     * The core search on integer units. Returns index sets (ascending inside each set) into {@code units},
     * best first, at most {@link #MAX_RESULTS}. Only positive units are used. Sizes minSize..maxSize.
     */
    static Subsets subsets(long[] units, long target, long tolerance, int minSize, int maxSize,
                           Duration limit, LongSupplier nanoClock) {
        int n = units.length;
        if (n == 0 || minSize < 1 || maxSize < minSize || target <= 0) return new Subsets(List.of(), false);
        long deadline = nanoClock.getAsLong() + Math.max(0L, limit.toNanos());
        // Sort positions by amount, largest first, ties by position so the walk is deterministic.
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, Comparator.<Integer>comparingLong(i -> -units[i]).thenComparingInt(i -> i));
        long[] sorted = new long[n];
        for (int i = 0; i < n; i++) sorted[i] = units[order[i]];
        long[] prefix = new long[n + 1];
        for (int i = 0; i < n; i++) prefix[i + 1] = prefix[i] + sorted[i];

        Walk walk = new Walk(sorted, prefix, target, tolerance, deadline, nanoClock);
        List<int[]> found = new ArrayList<>();
        for (int size = minSize; size <= maxSize && !walk.stop; size++) {
            walk.begin(size);
            walk.dfs(0, 0, 0L);
            for (int[] positions : walk.results) {
                int[] original = new int[positions.length];
                for (int k = 0; k < positions.length; k++) original[k] = order[positions[k]];
                Arrays.sort(original);
                found.add(original);
            }
            walk.results.clear();
            if (found.size() >= MAX_RESULTS) break;
        }
        found.sort((a, b) -> compare(a, b, units, target));
        return new Subsets(found.size() > MAX_RESULTS ? new ArrayList<>(found.subList(0, MAX_RESULTS)) : found, walk.timedOut);
    }

    private static int compare(int[] a, int[] b, long[] units, long target) {
        if (a.length != b.length) return Integer.compare(a.length, b.length);
        long da = Math.abs(sum(a, units) - target);
        long db = Math.abs(sum(b, units) - target);
        if (da != db) return Long.compare(da, db);
        long ra = 0;
        long rb = 0;
        for (int x : a) ra += x;
        for (int x : b) rb += x;
        if (ra != rb) return Long.compare(ra, rb);
        return Arrays.compare(a, b);
    }

    private static long sum(int[] idx, long[] units) {
        long s = 0;
        for (int i : idx) s += units[i];
        return s;
    }

    /** One exact-size walk at a time. Recursion depth equals the size being searched (at most 10). */
    private static final class Walk {
        private final long[] sorted;
        private final long[] prefix;
        private final long target;
        private final long tolerance;
        private final long deadline;
        private final LongSupplier clock;
        private final int n;
        final List<int[]> results = new ArrayList<>();
        boolean stop;
        boolean timedOut;
        private long nodes;
        private int size;
        private int[] chosen;

        Walk(long[] sorted, long[] prefix, long target, long tolerance, long deadline, LongSupplier clock) {
            this.sorted = sorted;
            this.prefix = prefix;
            this.target = target;
            this.tolerance = tolerance;
            this.deadline = deadline;
            this.clock = clock;
            this.n = sorted.length;
        }

        void begin(int size) {
            this.size = size;
            this.chosen = new int[size];
        }

        void dfs(int from, int depth, long sum) {
            int left = size - depth - 1;   // picks still to make after the one in this loop
            for (int i = from; i + left < n; i++) {
                if (stop) return;
                if ((nodes++ & (CLOCK_EVERY - 1)) == 0 && clock.getAsLong() - deadline > 0) {
                    stop = true;
                    timedOut = true;
                    return;
                }
                if (nodes > MAX_NODES) {
                    stop = true;
                    timedOut = true;
                    return;
                }
                long ns = sum + sorted[i];
                // Too big even with the smallest possible finish: try a smaller item.
                long minRest = prefix[n] - prefix[n - left];
                if (ns + minRest > target + tolerance) continue;
                // Too small even with the largest possible finish: every later item is smaller still.
                long maxRest = prefix[i + 1 + left] - prefix[i + 1];
                if (ns + maxRest + tolerance < target) break;
                chosen[depth] = i;
                if (left == 0) {
                    if (Math.abs(ns - target) <= tolerance) {
                        results.add(chosen.clone());
                        if (results.size() >= MAX_COLLECT) {
                            stop = true;
                            return;
                        }
                    }
                } else {
                    dfs(i + 1, depth + 1, ns);
                }
            }
        }
    }
}
