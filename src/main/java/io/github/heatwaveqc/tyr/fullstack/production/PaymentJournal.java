package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;

/**
 * Immutable, bound production intent and measured debit receipts.
 * An in-flight debit is intentionally ambiguous after interruption: never repeat it automatically.
 * Neither a journal nor a fully paid journal authorizes an independent output append.
 */
public record PaymentJournal(Plan plan, String fingerprint, String outputSlot,
                             List<Long> paid, int inFlight) {
    public PaymentJournal {
        Objects.requireNonNull(plan);
        if(plan.physicalDamage()!=0) throw new IllegalArgumentException("Physical wear is synchronous only");
        Objects.requireNonNull(fingerprint);
        Objects.requireNonNull(outputSlot);
        paid = List.copyOf(paid);
        if (fingerprint.isBlank() || fingerprint.length() > 4096
            || !outputSlot.matches("[a-z][a-z0-9_]{0,63}")
            || plan.allocations().size() > 64 || paid.size() != plan.allocations().size()
            || inFlight < -1 || inFlight >= paid.size())
            throw new IllegalArgumentException("Invalid payment snapshot");
        for (int i = 0; i < paid.size(); i++) {
            long amount = paid.get(i);
            if (amount < 0 || amount > plan.allocations().get(i).debit())
                throw new IllegalArgumentException("Invalid debit receipt");
        }
        if (inFlight >= 0 && paid.get(inFlight) == plan.allocations().get(inFlight).debit())
            throw new IllegalArgumentException("In-flight allocation already paid");
    }

    public static PaymentJournal start(Plan plan, String fingerprint, String outputSlot) {
        return new PaymentJournal(plan, fingerprint, outputSlot,
            Collections.nCopies(plan.allocations().size(), 0L), -1);
    }

    public long remaining(int index) { return plan.allocations().get(index).debit() - paid.get(index); }

    public boolean fullyPaid() {
        if (inFlight >= 0) return false;
        for (int i = 0; i < paid.size(); i++) if (remaining(i) != 0) return false;
        return true;
    }

    /** Outstanding presence includes nonconsumed requirements until final settlement. */
    public long outstandingPresence(int index) {
        var allocation = plan.allocations().get(index);
        return allocation.required() - paid.get(index);
    }

    public PaymentJournal begin(int index) {
        if (inFlight != -1 || remaining(index) <= 0)
            throw new IllegalStateException("Cannot begin debit");
        return new PaymentJournal(plan, fingerprint, outputSlot, paid, index);
    }

    /** Only an exact measured response from the bound provider may clear the in-flight marker. */
    public PaymentJournal record(long measured) {
        if (inFlight < 0 || measured < 0 || measured > remaining(inFlight))
            throw new IllegalArgumentException("Invalid external debit receipt");
        var next = new ArrayList<>(paid);
        next.set(inFlight, Math.addExact(next.get(inFlight), measured));
        return new PaymentJournal(plan, fingerprint, outputSlot, next, -1);
    }
}
