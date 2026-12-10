package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;
import static io.github.heatwaveqc.tyr.fullstack.production.PaymentExecutor.*;

class ProviderDiscoveryTest {
    private static final ResourceKey FE=ForgeEnergyProvider.RESOURCE;
    private static final Outcome STONE=new Outcome("minecraft:stone",1,1);
    private static final class Store implements Source {
        long balance,limit;
        int debits;
        boolean fail;
        Store(long balance,long limit) { this.balance=balance; this.limit=limit; }
        public long available(long n) { return Math.min(n,Math.min(balance,limit)); }
        public long debit(long n) {
            debits++;
            long actual=available(n);
            balance-=actual;
            if(fail) throw new IllegalStateException("uncertain");
            return actual;
        }
        ProviderDiscovery.Candidate quote(String id) {
            return new ProviderDiscovery.Candidate(id,FE,balance,limit,this);
        }
    }

    @Test void rangeIsBoundedNearestFirstAndSkipsUnloadedPositions() {
        var origin=BlockPos.ZERO;
        var range=ProviderDiscovery.Range.DEFAULT;
        var positions=range.positions(origin);
        assertEquals(74,positions.size());
        assertEquals(74,new HashSet<>(positions).size());
        assertFalse(positions.contains(origin));
        assertEquals(new BlockPos(-1,0,0),positions.getFirst());
        assertTrue(positions.stream().allMatch(p->Math.abs(p.getX())<=2 && Math.abs(p.getY())<=1 && Math.abs(p.getZ())<=2));
        assertThrows(IllegalArgumentException.class,()->new ProviderDiscovery.Range(5,1));
        var seen=new ArrayList<BlockPos>();
        var cycle=ProviderDiscovery.discover(origin,range,p->p.getX()<0,()->true,
            List.of(p->{seen.add(p);return List.of();}));
        assertEquals(30,seen.size());
        assertTrue(seen.stream().allMatch(p->p.getX()<0));
        assertTrue(cycle.reservoirs().isEmpty());
    }

    @Test void aliasesDeduplicateAndBothChannelsSeeMeasuredRemainingBalance() {
        var near=new Store(100,10);
        var far=new Store(50,50);
        var cycle=ProviderDiscovery.discover(BlockPos.ZERO,ProviderDiscovery.Range.DEFAULT,p->true,()->true,
            List.of(p->p.equals(new BlockPos(-1,0,0)) || p.equals(new BlockPos(1,0,0))
                ?List.of(near.quote("shared")):p.equals(new BlockPos(2,0,0))?List.of(far.quote("far")):List.of()));
        assertEquals(2,cycle.reservoirs().size());
        var recipe=new ProductionRecipe(List.of(STONE),List.of(new PaymentGroup(List.of(new Requirement(FE,8)))));
        for(int i=0;i<12;i++) {
            var plan=ProductionPlanner.plan(recipe,cycle.reservoirs(),Map.of(),o->true,new Random(i)).orElseThrow();
            assertEquals("shared",plan.allocations().getFirst().reservoirId());
            assertEquals(AttemptResult.PAID,payOnceResult(plan,cycle::resolve,()->true));
        }
        assertEquals(4,near.balance);
        var next=ProductionPlanner.plan(recipe,cycle.reservoirs(),Map.of(),o->true,new Random(3)).orElseThrow();
        assertEquals("far",next.allocations().getFirst().reservoirId());
        var held=cycle.resolve(next.allocations().getFirst()).orElseThrow();
        cycle.close();
        assertEquals(0,held.debit(8));
        assertEquals(50,far.balance);
    }

    @Test void oversizedNativeTransferSkipsNearStorageAndNeverCombinesRemainders() {
        var near=new Store(100,5);
        var far=new Store(7,7);
        var recipe=new ProductionRecipe(List.of(STONE),List.of(new PaymentGroup(List.of(new Requirement(FE,8)))));
        var cycle=ProviderDiscovery.discover(BlockPos.ZERO,new ProviderDiscovery.Range(1,0),p->true,()->true,
            List.of(p->p.equals(new BlockPos(-1,0,0))?List.of(near.quote("near")):
                p.equals(new BlockPos(1,0,0))?List.of(far.quote("far")):List.of()));
        assertTrue(ProductionPlanner.plan(recipe,cycle.reservoirs(),Map.of(),o->true,new Random(1)).isEmpty());
        assertEquals(0,near.debits+far.debits);
    }

    @Test void uncertainDebitDisablesBackingForRestOfBoundary() {
        var store=new Store(100,100);
        store.fail=true;
        var cycle=ProviderDiscovery.discover(BlockPos.ZERO,new ProviderDiscovery.Range(1,0),p->true,()->true,
            List.of(p->List.of(store.quote("same"))));
        var allocation=new Allocation("same",FE,8,8);
        var plan=new Plan(0,STONE,List.of(allocation));
        assertEquals(AttemptResult.FAILED,payOnceResult(plan,cycle::resolve,()->true));
        assertEquals(1,store.debits);
        assertTrue(cycle.reservoirs().isEmpty());
        assertTrue(cycle.resolve(allocation).isEmpty());
    }
    @Test void quoteOnlyProviderRefreshesUsedSourceWithoutAnotherDiscovery() {
        var near=new Store(26,10);
        var far=new Store(50,50);
        var scans=new AtomicInteger();
        var key=StationaryFluidProvider.WATER;
        var cycle=ProviderDiscovery.discover(BlockPos.ZERO,new ProviderDiscovery.Range(2,0),p->true,()->true,
            List.of(p->{
                scans.incrementAndGet();
                if(p.equals(new BlockPos(-1,0,0))) return List.of(new ProviderDiscovery.Candidate("near",key,10,10,near,Integer.MAX_VALUE));
                if(p.equals(new BlockPos(2,0,0))) return List.of(new ProviderDiscovery.Candidate("far",key,50,50,far,Integer.MAX_VALUE));
                return List.of();
            }));
        var recipe=new ProductionRecipe(List.of(STONE),List.of(new PaymentGroup(List.of(new Requirement(key,8)))));
        for(int i=0;i<3;i++) {
            var plan=ProductionPlanner.plan(recipe,cycle.reservoirs(),Map.of(),o->true,new Random(i)).orElseThrow();
            assertEquals("near",plan.allocations().getFirst().reservoirId());
            assertEquals(AttemptResult.PAID,payOnceResult(plan,cycle::resolve,()->true));
        }
        assertEquals(2,near.balance);
        var plan=ProductionPlanner.plan(recipe,cycle.reservoirs(),Map.of(),o->true,new Random(7)).orElseThrow();
        assertEquals("far",plan.allocations().getFirst().reservoirId());
        assertEquals(AttemptResult.PAID,payOnceResult(plan,cycle::resolve,()->true));
        assertEquals(42,far.balance);
        assertEquals(24,scans.get());
    }
}
