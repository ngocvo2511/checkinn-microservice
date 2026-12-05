package com.example.orderservice.allocation;

import com.example.orderservice.allocation.AllocationCalculator.Share;
import com.example.orderservice.allocation.AllocationCalculator.Split;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AllocationCalculatorTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    @Test
    void specExampleSplitsTheDiscountProRata() {
        List<Split> splits = AllocationCalculator.allocate(List.of(new Share(A, 3_000_000), new Share(B, 1_200_000),
                new Share(C, 800_000)), 100_000, 1_000);
        assertThat(splits).extracting(Split::discount).containsExactly(60_000L, 24_000L, 16_000L);
        assertThat(splits).extracting(Split::net).containsExactly(2_940_000L, 1_176_000L, 784_000L);
        assertThat(splits).extracting(Split::points).containsExactly(600L, 240L, 160L);
        assertThat(splits.stream().mapToLong(Split::net).sum()).isEqualTo(4_900_000);
    }

    @Test
    void roundingRemainderGoesToTheLargestLeg() {
        List<Split> splits = AllocationCalculator.allocate(List.of(new Share(A, 100_001), new Share(B, 300_001),
                new Share(C, 200_001)), 100, 7);
        assertThat(splits).extracting(Split::discount).containsExactly(16L, 51L, 33L);
        assertThat(splits).extracting(Split::points).containsExactly(1L, 4L, 2L);
        assertThat(splits.stream().mapToLong(Split::discount).sum()).isEqualTo(100);
    }

    @Test
    void equalGrossTiesGiveTheRemainderToTheLowestLegId() {
        List<Split> splits = AllocationCalculator.allocate(List.of(new Share(C, 100), new Share(A, 100), new Share(B, 100)), 100, 0);
        assertThat(splits).extracting(Split::legId, Split::discount).containsExactly(
                org.assertj.core.groups.Tuple.tuple(C, 33L), org.assertj.core.groups.Tuple.tuple(A, 34L),
                org.assertj.core.groups.Tuple.tuple(B, 33L));
    }

    @Test
    void netAlwaysSumsToTheOrderNet() {
        Random random = new Random(20270101L);
        for (int round = 0; round < 2_000; round++) {
            List<Share> shares = new ArrayList<>();
            long gross = 0;
            for (int i = 0, n = 1 + random.nextInt(6); i < n; i++) {
                long amount = random.nextInt(5) == 0 ? 0 : 1 + random.nextInt(9_000_000);
                shares.add(new Share(UUID.randomUUID(), amount));
                gross += amount;
            }
            long discount = gross == 0 ? 0 : (long) (random.nextDouble() * gross / 2);
            long points = discount / 100;
            List<Split> splits = AllocationCalculator.allocate(shares, discount, points);
            assertThat(splits.stream().mapToLong(Split::net).sum()).isEqualTo(gross - discount);
            assertThat(splits.stream().mapToLong(Split::points).sum()).isEqualTo(points);
            assertThat(splits).allMatch(s -> s.discount() >= 0 && s.net() >= 0 && s.discount() <= s.gross());
        }
    }

    @Test
    void noDiscountLeavesNetEqualToGross() {
        assertThat(AllocationCalculator.allocate(List.of(new Share(A, 5), new Share(B, 7)), 0, 0))
                .allMatch(s -> s.net() == s.gross() && s.discount() == 0);
        assertThat(AllocationCalculator.allocate(List.of(), 0, 0)).isEmpty();
    }

    @Test
    void aDiscountAboveTheGrossIsRejected() {
        assertThatThrownBy(() -> AllocationCalculator.allocate(List.of(new Share(A, 10)), 11, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
