package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;
import static io.github.heatwaveqc.tyr.fullstack.production.PaymentExecutor.*;

class PaymentExecutorTest {
    private static final ResourceKey LAVA = new ResourceKey("fluid:minecraft:lava");
    private static final ResourceKey STAR = new ResourceKey("fluid:astralsorcery:liquid_starlight");
    private static final Outcome SAND = new Outcome("minecraft:sand",1,98);

    private static PaymentJournal journal() {
        return PaymentJournal.start(new Plan(0,SAND,List.of(
            new Allocation("lava",LAVA,6,6),new Allocation("star",STAR,6,6))),"bound-recipe","ns_primary");
    }

    private static final class Tank implements Source {
        long balance = 100;
        long limit = Long.MAX_VALUE;
        int debits;
        boolean uncertain;
        @Override public long available(long requested) { return Math.min(balance,requested); }
        @Override public long debit(long requested) {
            debits++;
            long value = Math.min(balance,Math.min(requested,limit));
            balance -= value;
            if (uncertain) throw new IllegalStateException("lost acknowledgement");
            return value;
        }
    }

    @Test void partialDebitsResumeExactBoundPlanAfterSnapshotReload() {
        var lava = new Tank();
        var star = new Tank();
        lava.limit = 2;
        Resolver resolver = a -> Optional.of(a.resource().equals(LAVA) ? lava : star);
        var saved = new ArrayList<PaymentJournal>();
        var first = advance(journal(),resolver,saved::add,j -> true);
        assertEquals(Status.PROGRESSED,first.status());
        assertEquals(0,saved.getFirst().inFlight());
        assertEquals(4,first.journal().remaining(0));
        var restored = PaymentJournalNbt.load(PaymentJournalNbt.save(first.journal()));
        assertEquals(first.journal(),restored);
        lava.limit = 10;
        var second = advance(restored,resolver,saved::add,j -> true);
        assertEquals(0,second.journal().remaining(0));
        var third = advance(second.journal(),resolver,saved::add,j -> true);
        assertEquals(Status.PROGRESSED,third.status());
        assertEquals(Status.PAID,advance(third.journal(),resolver,saved::add,j -> true).status());
        assertEquals(94,lava.balance);
        assertEquals(94,star.balance);
        assertEquals(2,lava.debits);
        assertEquals(1,star.debits);
        assertEquals(SAND,third.journal().plan().outcome());
    }

    @Test void missingSecondResourcePreventsAnyDebit() {
        var lava = new Tank();
        var star = new Tank();
        star.balance = 5;
        var result = advance(journal(),a -> Optional.of(a.resource().equals(LAVA) ? lava : star),
            j -> fail("Blocked preflight must not publish"),j -> true);
        assertEquals(Status.BLOCKED,result.status());
        assertEquals(0,lava.debits);
    }

    @Test void uncertainProviderCannotBeRetriedEvenAfterReload() {
        var tank = new Tank();
        tank.uncertain = true;
        var saved = new ArrayList<PaymentJournal>();
        var first = advance(journal(),a -> Optional.of(tank),saved::add,j -> true);
        assertEquals(Status.UNCERTAIN,first.status());
        assertEquals(1,saved.size());
        var restored = PaymentJournalNbt.load(PaymentJournalNbt.save(saved.getFirst()));
        assertEquals(Status.UNCERTAIN,advance(restored,a -> Optional.of(tank),saved::add,j -> true).status());
        assertEquals(1,tank.debits);
        assertFalse(restored.fullyPaid());
    }

    @Test void persistenceFailureBeforeDebitPreventsExternalMutation() {
        var tank = new Tank();
        assertThrows(IllegalStateException.class,() -> advance(journal(),a -> Optional.of(tank),
            j -> { throw new IllegalStateException("save failure"); },j -> true));
        assertEquals(0,tank.debits);
    }

    @Test void zeroDebitPresenceAndOutputEligibilityStillRequired() {
        var free = PaymentJournal.start(new Plan(0,SAND,List.of(new Allocation("lava",LAVA,6,0))),"key","output");
        var tank = new Tank();
        assertEquals(Status.BLOCKED,advance(free,a -> Optional.empty(),j -> fail(),j -> true).status());
        assertEquals(Status.BLOCKED,advance(free,a -> Optional.of(tank),j -> fail(),j -> false).status());
        assertEquals(Status.PAID,advance(free,a -> Optional.of(tank),j -> fail(),j -> true).status());
        assertEquals(0,tank.debits);
        var corrupt = PaymentJournalNbt.save(free);
        corrupt.remove("allocations");
        assertThrows(IllegalArgumentException.class,() -> PaymentJournalNbt.load(corrupt));
    }

    @Test void invalidReceiptQuarantinesPlan() {
        Source bad = new Source() {
            public long available(long requested) { return requested; }
            public long debit(long requested) { return requested + 1; }
        };
        var result = advance(journal(),a -> Optional.of(bad),j -> {},j -> true);
        assertEquals(Status.UNCERTAIN,result.status());
        assertEquals(0,result.journal().inFlight());
    }
    @Test void permissionRevokedDuringAvailabilityQuotePreventsDebit() {
        var allowed=new java.util.concurrent.atomic.AtomicBoolean(true);
        var queries=new java.util.concurrent.atomic.AtomicInteger();
        var debits=new java.util.concurrent.atomic.AtomicInteger();
        var plan=new Plan(0,SAND,List.of(new Allocation("lava",LAVA,6,6)));
        var result=payOnceResult(plan,a->Optional.of(new Source() {
            public long available(long requested) {
                if(queries.incrementAndGet()==2) allowed.set(false);
                return requested;
            }
            public long debit(long requested) { debits.incrementAndGet(); return requested; }
        }),allowed::get);
        assertEquals(AttemptResult.INTERRUPTED,result);
        assertEquals(0,debits.get());
    }
}
