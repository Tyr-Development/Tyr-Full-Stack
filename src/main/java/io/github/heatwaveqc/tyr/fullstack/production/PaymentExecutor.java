package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.Predicate;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.Allocation;

/**
 * Executes at most one bound debit per invocation. The caller owns stable source identity,
 * authorization, loaded-chunk access, shared-resource reservation and a durable journal store.
 * No output is emitted here. A provider that throws or returns an invalid receipt leaves an
 * in-flight marker; only explicit reconciliation can clear uncertainty.
 */
public final class PaymentExecutor {
    private PaymentExecutor() {}

    public interface Source {
        /** Nonmutating exact native extraction quote for this allocation. */
        long available(long requested);
        /** Measured native debit; zero/partial results are allowed, unknown effects must throw. */
        long debit(long requested);
    }

    @FunctionalInterface public interface Resolver {
        Optional<Source> resolve(Allocation allocation);
    }

    @FunctionalInterface public interface Store {
        /** Must persist/publish this snapshot before returning, or throw before further effects. */
        void write(PaymentJournal journal);
    }

    public enum Status { BLOCKED, PROGRESSED, PAID, UNCERTAIN }
    public record Result(PaymentJournal journal, Status status) {}

    /**
     * One synchronous attempt. Preflight every required presence before any debit.
     * A short/throwing debit abandons the operation; never replay or produce unpaid output.
     * Ordinary Minecraft save ordering applies, not cross-chunk atomicity.
     */
    public enum AttemptResult { PAID, UNFUNDED, INTERRUPTED, FAILED }

    public static boolean payOnce(ProductionPlanner.Plan plan,Resolver resolver,java.util.function.BooleanSupplier eligible) {
        return payOnceResult(plan,resolver,eligible)==AttemptResult.PAID;
    }

    /** Distinguish known missing funding from an interrupted or uncertain provider effect. */
    public static AttemptResult payOnceResult(ProductionPlanner.Plan plan,Resolver resolver,
                                               java.util.function.BooleanSupplier eligible) {
        try {
            if (!eligible.getAsBoolean()) return AttemptResult.INTERRUPTED;
            for (var allocation:plan.allocations()) {
                var presence=presence(resolver,allocation,allocation.required());
                if (presence!=AttemptResult.PAID) return presence;
            }
            for (var allocation:plan.allocations()) {
                if (!eligible.getAsBoolean()) return AttemptResult.INTERRUPTED;
                var source=resolver.resolve(allocation);
                if (source.isEmpty()) return AttemptResult.UNFUNDED;
                long available=source.orElseThrow().available(allocation.required());
                if (available<0 || available>allocation.required()) return AttemptResult.FAILED;
                if (available<allocation.required()) return AttemptResult.UNFUNDED;
                if (!eligible.getAsBoolean()) return AttemptResult.INTERRUPTED;
                if (allocation.debit()>0 && source.orElseThrow().debit(allocation.debit())!=allocation.debit())
                    return AttemptResult.FAILED;
            }
            for (var allocation:plan.allocations()) {
                long remaining=allocation.required()-allocation.debit();
                if (remaining==0) continue;
                var presence=presence(resolver,allocation,remaining);
                if (presence!=AttemptResult.PAID) return presence;
            }
            return eligible.getAsBoolean()?AttemptResult.PAID:AttemptResult.INTERRUPTED;
        } catch (RuntimeException failed) {
            return AttemptResult.FAILED;
        }
    }

    private static AttemptResult presence(Resolver resolver,Allocation allocation,long required) {
        var source=resolver.resolve(allocation);
        if (source.isEmpty()) return AttemptResult.UNFUNDED;
        long available=source.orElseThrow().available(required);
        if (available<0 || available>required) return AttemptResult.FAILED;
        return available==required?AttemptResult.PAID:AttemptResult.UNFUNDED;
    }

    public static Result advance(PaymentJournal journal, Resolver resolver, Store store,
                                 Predicate<PaymentJournal> stillEligible) {
        Objects.requireNonNull(journal);
        Objects.requireNonNull(resolver);
        Objects.requireNonNull(store);
        Objects.requireNonNull(stillEligible);
        if (journal.inFlight() >= 0) return new Result(journal, Status.UNCERTAIN);
        if (!stillEligible.test(journal)) return new Result(journal, Status.BLOCKED);

        var sources = new ArrayList<Source>();
        int next = -1;
        for (int i = 0; i < journal.paid().size(); i++) {
            long required = journal.outstandingPresence(i);
            Source source = null;
            if (required > 0) {
                var resolved = resolver.resolve(journal.plan().allocations().get(i));
                if (resolved.isEmpty()) return new Result(journal, Status.BLOCKED);
                source = resolved.orElseThrow();
                long available = source.available(required);
                if (available != required) return new Result(journal, Status.BLOCKED);
            }
            sources.add(source);
            if (next == -1 && journal.remaining(i) > 0) next = i;
        }
        if (next == -1) return new Result(journal, Status.PAID);

        // No world debit if publishing the in-flight intent failed.
        var started = journal.begin(next);
        store.write(started);
        PaymentJournal received;
        try {
            received = started.record(sources.get(next).debit(started.remaining(next)));
        } catch (RuntimeException uncertain) {
            return new Result(started, Status.UNCERTAIN);
        }
        // Do not swallow a store failure: caller must recover the in-flight marker, never retry.
        store.write(received);
        // Revalidate any retained presence and final eligibility on the next advance, before PAID.
        return new Result(received, received.paid().equals(journal.paid()) ? Status.BLOCKED : Status.PROGRESSED);
    }
}
