package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Invoice;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CombinationFinderTest {
    private static final LocalDate D = LocalDate.of(2024, 12, 1);

    private static CombinationFinder finder(String tolerance) {
        BigDecimal t = new BigDecimal(tolerance);
        return new CombinationFinder(() -> t);
    }

    private static long nextId = 1;

    /** An invoice with the given remaining amount and a fixed id (the finder reads only id and remaining). */
    private static Invoice inv(String remaining) {
        Invoice i = new Invoice(1L, "INV-" + nextId, new BigDecimal(remaining), "INR", D, D);
        try {
            Field f = Invoice.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(i, nextId++);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        return i;
    }

    private static List<Invoice> invs(String... amounts) {
        List<Invoice> out = new ArrayList<>();
        for (String a : amounts) out.add(inv(a));
        return out;
    }

    private static List<String> sums(List<List<Invoice>> found) {
        return found.stream().map(c -> c.stream().map(i -> i.getRemaining().toPlainString()).toList().toString()).toList();
    }

    @Test
    void combination_size_capped_at_max_split_invoices() {
        List<Invoice> c = invs("10.00", "20.00", "30.00", "40.00", "999.00");
        CombinationFinder f = finder("0.00");
        assertThat(f.find(new BigDecimal("100.00"), c, 3, Duration.ofSeconds(5))).isEmpty();
        List<List<Invoice>> four = f.find(new BigDecimal("100.00"), c, 4, Duration.ofSeconds(5));
        assertThat(four).hasSize(1);
        assertThat(four.get(0)).hasSize(4);
    }

    @Test
    void single_invoices_are_not_returned_because_the_classifier_handles_them() {
        List<Invoice> c = invs("100.00", "60.00", "40.00");
        List<List<Invoice>> found = finder("0.00").find(new BigDecimal("100.00"), c, 6, Duration.ofSeconds(5));
        assertThat(found).hasSize(1);
        assertThat(found.get(0)).hasSize(2);
    }

    @Test
    void combination_search_stops_at_time_limit_and_returns_partial() {
        // 600+400 is found at once. Combinations with the 200s fill the result list later, and the near misses cost nodes.
        List<String> amounts = new ArrayList<>(List.of("600.00", "400.00", "200.00", "200.00", "200.00", "200.00", "200.00"));
        for (int i = 0; i < 53; i++) amounts.add("100.03");
        List<Invoice> c = invs(amounts.toArray(new String[0]));
        CombinationFinder f = finder("0.00");
        List<List<Invoice>> full = f.find(new BigDecimal("1000.00"), c, 10, Duration.ofSeconds(30));
        assertThat(full).hasSize(CombinationFinder.MAX_RESULTS);

        // A clock that moves 1 ms on every read: a 1 ms limit is over at the second check, 32 nodes in.
        AtomicLong clock = new AtomicLong();
        List<List<Invoice>> partial = f.find(new BigDecimal("1000.00"), c, 10, Duration.ofMillis(1),
                () -> clock.addAndGet(1_000_000));
        assertThat(partial).isNotEmpty();
        assertThat(partial.size()).isLessThan(full.size());
        assertThat(sums(partial).get(0)).isEqualTo("[600.00, 400.00]");
        // Whatever was returned is a valid combination.
        for (List<Invoice> combo : partial) {
            assertThat(combo.stream().map(Invoice::getRemaining).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo("1000.00");
        }
    }

    @Test
    void a_limit_that_is_already_over_returns_an_empty_list_without_throwing() {
        List<Invoice> c = invs("600.00", "400.00");
        assertThat(finder("0.00").find(new BigDecimal("1000.00"), c, 6, Duration.ZERO)).isEmpty();
    }

    @Test
    void a_real_clock_limit_on_a_hard_instance_returns_quickly() {
        // 60 amounts 90.00, 90.10, 90.20 ... all end in a zero cent, so no sum can be 740.05. Eight of
        // them add up to about 740, so bounds prune nothing and the search space (millions of subsets) cannot
        // finish: the 100 ms limit has to end it.
        List<Invoice> c = new ArrayList<>();
        for (int i = 0; i < 60; i++) c.add(inv(BigDecimal.valueOf(9_000 + 10L * i, 2).toPlainString()));
        long t0 = System.nanoTime();
        CombinationFinder.Combos r = finder("0.00").findResult(new BigDecimal("740.05"), c, 10, Duration.ofMillis(100),
                System::nanoTime);
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(3));
        assertThat(r.timedOut()).isTrue();
    }

    @Test
    void the_result_says_whether_the_search_timed_out() {
        List<Invoice> c = invs("600.00", "400.00", "100.00");
        CombinationFinder.Combos done = finder("0.00").findResult(new BigDecimal("1000.00"), c, 3, Duration.ofSeconds(5),
                System::nanoTime);
        assertThat(done.timedOut()).isFalse();
        assertThat(done.combinations()).hasSize(1);
        AtomicLong clock = new AtomicLong();
        CombinationFinder.Combos zero = finder("0.00").findResult(new BigDecimal("1000.00"), c, 3, Duration.ZERO,
                () -> clock.addAndGet(1_000_000));
        assertThat(zero.timedOut()).isTrue();
        assertThat(zero.combinations()).isEmpty();
    }

    @Test
    void best_first_order_is_smaller_size_then_closer_sum_then_earlier_candidates() {
        // Tolerance 0.50: 99.80 + 0.30 = 100.10 (off by 0.10) beats 60 + 40.45 (off by 0.45) at the same size.
        List<Invoice> c = invs("60.00", "40.45", "99.80", "0.30", "20.00", "30.00", "50.00");
        List<List<Invoice>> found = finder("0.50").find(new BigDecimal("100.00"), c, 3, Duration.ofSeconds(5));
        assertThat(sums(found).get(0)).isEqualTo("[99.80, 0.30]");
        assertThat(sums(found).get(1)).isEqualTo("[60.00, 40.45]");
        // Size 2 results all come before any size 3 result.
        int firstThree = -1;
        for (int i = 0; i < found.size(); i++) if (found.get(i).size() == 3 && firstThree < 0) firstThree = i;
        for (int i = 0; i < found.size(); i++) if (found.get(i).size() == 2 && firstThree >= 0) assertThat(i).isLessThan(firstThree);
    }

    @Test
    void duplicate_sum_combinations_are_ordered_deterministically_by_candidate_position() {
        List<Invoice> c = invs("50.00", "50.00", "50.00", "50.00");
        List<List<Invoice>> a = finder("0.00").find(new BigDecimal("100.00"), c, 2, Duration.ofSeconds(5));
        List<List<Invoice>> b = finder("0.00").find(new BigDecimal("100.00"), new ArrayList<>(c), 2, Duration.ofSeconds(5));
        assertThat(a).hasSize(6);
        assertThat(ids(a)).isEqualTo(ids(b));
        // Earlier candidates (better scores) first: positions (0,1) (0,2) (0,3) (1,2) (1,3) (2,3).
        long base = c.get(0).getId();
        assertThat(ids(a)).containsExactly(
                List.of(base, base + 1), List.of(base, base + 2), List.of(base, base + 3),
                List.of(base + 1, base + 2), List.of(base + 1, base + 3), List.of(base + 2, base + 3));
    }

    @Test
    void zero_negative_and_non_positive_candidates_are_ignored() {
        List<Invoice> c = invs("0.00", "-50.00", "70.00", "30.00", "100.00");
        List<List<Invoice>> found = finder("0.00").find(new BigDecimal("100.00"), c, 6, Duration.ofSeconds(5));
        assertThat(sums(found)).containsExactly("[70.00, 30.00]");
        assertThat(finder("0.00").find(BigDecimal.ZERO, c, 6, Duration.ofSeconds(5))).isEmpty();
        assertThat(finder("0.00").find(new BigDecimal("-5"), c, 6, Duration.ofSeconds(5))).isEmpty();
    }

    @Test
    void identical_candidate_lists_give_identical_results_every_time() {
        List<Invoice> c = invs("25.00", "25.00", "50.00", "50.00", "100.00", "75.00", "25.00");
        List<List<Invoice>> first = finder("0.00").find(new BigDecimal("150.00"), c, 4, Duration.ofSeconds(5));
        for (int i = 0; i < 5; i++) {
            assertThat(ids(finder("0.00").find(new BigDecimal("150.00"), c, 4, Duration.ofSeconds(5))))
                    .isEqualTo(ids(first));
        }
    }

    @Test
    void four_decimal_and_two_decimal_amounts_sum_without_rounding_loss() {
        List<Invoice> c = invs("0.1000", "0.2000", "0.3333", "0.6667", "1234.5678", "4321.0001");
        CombinationFinder f = finder("0.00");
        assertThat(sums(f.find(new BigDecimal("0.3000"), c, 3, Duration.ofSeconds(5)))).containsExactly("[0.1000, 0.2000]");
        assertThat(sums(f.find(new BigDecimal("1.0000"), c, 3, Duration.ofSeconds(5)))).containsExactly("[0.3333, 0.6667]");
        assertThat(sums(f.find(new BigDecimal("5555.5679"), c, 3, Duration.ofSeconds(5)))).containsExactly("[1234.5678, 4321.0001]");
        // INR style 2 decimal amounts that doubles cannot add exactly.
        List<Invoice> inr = invs("0.10", "0.20", "10.07", "20.14");
        assertThat(sums(f.find(new BigDecimal("0.30"), inr, 2, Duration.ofSeconds(5)))).containsExactly("[0.10, 0.20]");
        assertThat(sums(f.find(new BigDecimal("30.21"), inr, 2, Duration.ofSeconds(5)))).containsExactly("[10.07, 20.14]");
    }

    @Test
    void tolerance_boundary_is_inclusive_and_one_minor_unit_more_is_excluded() {
        List<Invoice> c = invs("60.00", "39.95");
        assertThat(finder("0.05").find(new BigDecimal("100.00"), c, 2, Duration.ofSeconds(5))).hasSize(1);
        assertThat(finder("0.0499").find(new BigDecimal("100.00"), c, 2, Duration.ofSeconds(5))).isEmpty();
        assertThat(finder("0.00").find(new BigDecimal("100.00"), c, 2, Duration.ofSeconds(5))).isEmpty();
    }

    @Test
    void the_candidate_list_is_capped_before_the_search() {
        List<String> amounts = new ArrayList<>();
        for (int i = 0; i < 70; i++) amounts.add("1.00");
        amounts.add("5.00");   // position 70: beyond the cap of 60 candidates, never considered
        amounts.add("7.00");
        List<Invoice> c = invs(amounts.toArray(new String[0]));
        assertThat(finder("0.00").find(new BigDecimal("12.00"), c, 2, Duration.ofSeconds(5))).isEmpty();
    }

    @Test
    void result_count_is_capped() {
        List<String> amounts = new ArrayList<>();
        for (int i = 0; i < 40; i++) amounts.add("5.00");
        assertThat(finder("0.00").find(new BigDecimal("10.00"), invs(amounts.toArray(new String[0])), 2, Duration.ofSeconds(5)))
                .hasSize(CombinationFinder.MAX_RESULTS);
    }

    @Test
    void invalid_arguments_give_an_empty_result() {
        assertThat(finder("0.00").find(new BigDecimal("10"), List.of(), 3, Duration.ofSeconds(1))).isEmpty();
        assertThat(finder("0.00").find(new BigDecimal("10"), invs("5", "5"), 1, Duration.ofSeconds(1))).isEmpty();
        assertThat(finder("0.00").find(null, invs("5", "5"), 3, Duration.ofSeconds(1))).isEmpty();
    }

    private static List<List<Long>> ids(List<List<Invoice>> found) {
        return found.stream().map(c -> c.stream().map(Invoice::getId).sorted().toList()).toList();
    }
}
