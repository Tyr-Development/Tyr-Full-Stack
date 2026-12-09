package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable single-identity bulk count. T is an immutable stack identity supplied by the
 * native adapter (including components and native max stack size), not a mutable ItemStack.
 * Snapshot records are persistence inputs; native serialization is a separate boundary.
 */
public record BulkOutput<T>(T identity, int stackLimit, long count) {
    public BulkOutput {
        if (count < 0 || (count == 0 && (identity != null || stackLimit != 0))
            || (count > 0 && (identity == null || stackLimit < 1 || stackLimit > 99)))
            throw new IllegalArgumentException("Invalid bulk output snapshot");
    }

    public static <T> BulkOutput<T> empty() { return new BulkOutput<>(null, 0, 0); }

    public boolean congested() { return count > stackLimit; }

    public boolean canAppend(T item, int nativeLimit, long amount, long capacity) {
        Objects.requireNonNull(item);
        if (nativeLimit < 1 || nativeLimit > 99 || amount <= 0 || capacity < 1)
            throw new IllegalArgumentException("Invalid bulk append quote");
        return (count == 0 || (identity.equals(item) && stackLimit == nativeLimit))
            && count <= capacity && amount <= capacity - count;
    }

    /** A producer may append only after payment has been proven by the owning runtime. */
    public Optional<BulkOutput<T>> append(T item, int nativeLimit, long amount, long capacity) {
        return canAppend(item, nativeLimit, amount, capacity)
            ? Optional.of(new BulkOutput<>(item, nativeLimit, count + amount))
            : Optional.empty();
    }

    /** At most a legal native stack per transfer; simulations simply discard this immutable result. */
    public int offer(int requested) {
        if (requested < 0) throw new IllegalArgumentException("Negative extraction");
        return (int) Math.min(count, Math.min(stackLimit, requested));
    }

    /** Apply only the amount actually accepted/extracted. Rejection and capacity reductions never void items. */
    public BulkOutput<T> removeAccepted(int accepted) {
        if (accepted < 0 || accepted > offer(Integer.MAX_VALUE))
            throw new IllegalArgumentException("Invalid extraction receipt");
        return accepted == count ? empty() : new BulkOutput<>(identity, stackLimit, count - accepted);
    }

    public static boolean supportsCycle(long capacity, int nativeLimit, long maximumCycleOutput) {
        if (capacity < 1 || nativeLimit < 1 || nativeLimit > 99 || maximumCycleOutput < 0)
            throw new IllegalArgumentException("Invalid capacity quote");
        return capacity >= nativeLimit && maximumCycleOutput <= capacity - nativeLimit;
    }
}
