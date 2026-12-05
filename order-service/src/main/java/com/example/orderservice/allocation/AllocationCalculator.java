package com.example.orderservice.allocation;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Splits an order-level discount (and the points behind it) across legs in proportion to their gross amounts.
 * Each share is rounded down; the whole-VND remainder goes to the leg with the largest gross, ties broken by the
 * lowest leg id, so the split is deterministic and the net amounts sum exactly to the order net.
 */
public final class AllocationCalculator {

    public record Share(UUID legId, long gross) {}

    public record Split(UUID legId, long gross, long discount, long net, long points) {}

    private AllocationCalculator() {
    }

    public static List<Split> allocate(List<Share> shares, long discount, long points) {
        if (discount < 0 || points < 0) throw new IllegalArgumentException("discount and points must not be negative");
        long totalGross = 0;
        for (Share share : shares) {
            if (share.gross() < 0) throw new IllegalArgumentException("gross must not be negative");
            totalGross = Math.addExact(totalGross, share.gross());
        }
        if (discount > totalGross) throw new IllegalArgumentException("discount exceeds the order gross amount");
        if (shares.isEmpty()) {
            if (discount != 0 || points != 0) throw new IllegalArgumentException("a discount needs at least one leg");
            return List.of();
        }
        long[] discounts = proRata(shares, discount, totalGross);
        long[] pointShares = proRata(shares, points, totalGross);
        List<Split> splits = new ArrayList<>(shares.size());
        long netSum = 0;
        for (int i = 0; i < shares.size(); i++) {
            Share share = shares.get(i);
            long net = share.gross() - discounts[i];
            if (net < 0) throw new IllegalStateException("allocated discount exceeds a leg's gross amount");
            netSum += net;
            splits.add(new Split(share.legId(), share.gross(), discounts[i], net, pointShares[i]));
        }
        if (netSum != totalGross - discount) throw new IllegalStateException("allocation does not sum to the order net amount");
        return splits;
    }

    private static long[] proRata(List<Share> shares, long amount, long totalGross) {
        long[] parts = new long[shares.size()];
        if (amount == 0 || totalGross == 0) {
            if (amount != 0) parts[largest(shares)] = amount;
            return parts;
        }
        long assigned = 0;
        BigInteger total = BigInteger.valueOf(totalGross);
        for (int i = 0; i < shares.size(); i++) {
            parts[i] = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(shares.get(i).gross())).divide(total).longValueExact();
            assigned += parts[i];
        }
        parts[largest(shares)] += amount - assigned;
        return parts;
    }

    private static int largest(List<Share> shares) {
        Comparator<Integer> byGrossThenLowestId = Comparator.<Integer>comparingLong(i -> shares.get(i).gross())
                .thenComparing(i -> shares.get(i).legId().toString(), Comparator.reverseOrder());
        int best = 0;
        for (int i = 1; i < shares.size(); i++) {
            if (byGrossThenLowestId.compare(i, best) > 0) best = i;
        }
        return best;
    }
}
