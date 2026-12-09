package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

class ProducerRuntimeTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }
    private static RegistryAccess access() { return RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY); }
    private static final ResourceKey FE=new ResourceKey("energy:fe");
    private static final Outcome COBBLE=new Outcome("minecraft:cobblestone",1,1);
    private static ProductionRecipe recipe(boolean paid) {
        return new ProductionRecipe(List.of(COBBLE),List.of(new PaymentGroup(paid?List.of(new Requirement(FE,6)):List.of())));
    }
    private static class World implements ProducerRuntime.Environment {
        boolean paid,authorized=true,checkpoint=true;
        long balance=100;
        long limit=Long.MAX_VALUE;
        int debits;
        String fingerprint="initial";
        @Override public Optional<ProducerRuntime.Job> job(Channel c) {
            if (!authorized) return Optional.empty();
            return Optional.of(new ProducerRuntime.Job(fingerprint,30,recipe(paid),
                Map.of(COBBLE.item(),c.outputs().getFirst()),Map.of(),VirtualWear.NONE));
        }
        @Override public List<Reservoir> reservoirs(Channel c,ProducerRuntime.Job j) {
            return List.of(new Reservoir("source",0,Map.of(FE,balance)));
        }
        @Override public PaymentExecutor.Resolver resolver(Channel c) {
            return a->Optional.of(new PaymentExecutor.Source() {
                public long available(long amount) { return Math.min(balance,amount); }
                public long debit(long amount) { debits++; long n=Math.min(limit,Math.min(amount,balance)); balance-=n; return n; }
            });
        }
        @Override public Optional<ProducerRuntime.Checkpoint> externalCheckpoint() {
            // Test double only: no claims of durability for actual external providers.
            return checkpoint?Optional.of(runtime->runtime.save(access())):Optional.empty();
        }
    }
    private static void ticks(ProducerRuntime runtime,World world,int count,int interval) {
        var rng=new Random(4);
        for (int i=0;i<count;i++) runtime.tick(interval,100,world,rng);
    }

    @Test void exactFreeRateAndIndependentChannelsAcrossSnapshot() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World();
        ticks(runtime,world,100,100);
        assertEquals(3,runtime.inventory().count("ns_primary"));
        assertEquals(3,runtime.inventory().count("ew_primary"));
        assertEquals(10,runtime.cycle().channels().getFirst().ticks());
        runtime=ProducerRuntime.restore(topology,()->{},access(),runtime.save(access()));
        ticks(runtime,world,200,100);
        assertEquals(10,runtime.inventory().count("ns_primary"));
        assertEquals(10,runtime.inventory().count("ew_primary"));
        assertEquals(0,world.debits);
    }

    @Test void invalidConfigurationResetsWorkWithoutOfflineAccrual() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World();
        ticks(runtime,world,29,30);
        world.authorized=false;
        ticks(runtime,world,1,30);
        assertEquals(0,runtime.inventory().count("ns_primary"));
        world.authorized=true;
        ticks(runtime,world,29,30);
        world.fingerprint="changed";
        ticks(runtime,world,1,30);
        assertEquals(0,runtime.inventory().count("ns_primary"));
        assertEquals(1,runtime.cycle().channels().getFirst().ticks());
    }

    @Test void partialPaymentResumesOnceWithoutReusingWork() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World();
        world.paid=true;
        world.limit=2;
        ticks(runtime,world,30,30);
        assertEquals(0,runtime.inventory().count("ns_primary"));
        assertEquals(4,runtime.pending("ns").orElseThrow().remaining(0));
        assertEquals(96,world.balance);
        runtime=ProducerRuntime.restore(topology,()->{},access(),runtime.save(access()));
        world.limit=100;
        ticks(runtime,world,30,30);
        assertEquals(1,runtime.inventory().count("ns_primary"));
        assertEquals(1,runtime.inventory().count("ew_primary"));
        assertEquals(88,world.balance);
        assertTrue(runtime.pending("ns").isEmpty());
        runtime=ProducerRuntime.restore(topology,()->{},access(),runtime.save(access()));
        ticks(runtime,world,1,30);
        assertEquals(1,runtime.inventory().count("ns_primary"));
        assertEquals(4,world.debits);
    }

    @Test void positiveExternalDebitRequiresExplicitCheckpoint() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World();
        world.paid=true;
        world.checkpoint=false;
        ticks(runtime,world,60,30);
        assertEquals(0,world.debits);
        assertEquals(0,runtime.inventory().count("ns_primary"));
        assertTrue(runtime.pending("ns").isPresent());
        world.fingerprint="different";
        world.checkpoint=true;
        ticks(runtime,world,30,30);
        assertEquals(0,world.debits);
        assertEquals("initial",runtime.pending("ns").orElseThrow().fingerprint());
    }

    @Test void publishedSnapshotsNeverContainBothCommittedProductAndItsJournal() {
        var topology=ProducerTopologyTest.font();
        var published=new ArrayList<net.minecraft.nbt.CompoundTag>();
        var ref=new java.util.concurrent.atomic.AtomicReference<ProducerRuntime>();
        var runtime=new ProducerRuntime(topology,()->{
            if (ref.get()!=null) published.add(ref.get().save(access()));
        });
        ref.set(runtime);
        var world=new World();
        world.paid=true;
        ticks(runtime,world,30,30);
        assertEquals(1,runtime.inventory().count("ns_primary"));
        assertFalse(runtime.hasUnsettledState());
        assertTrue(published.stream().anyMatch(t->t.getCompound("channels").getCompound("ns").contains("pending")));
        for (var tag:published) {
            var restored=ProducerRuntime.restore(topology,()->{},access(),tag);
            if (restored.inventory().count("ns_primary")>0) assertTrue(restored.pending("ns").isEmpty());
            if (restored.inventory().count("ew_primary")>0) assertTrue(restored.pending("ew").isEmpty());
        }
    }

    @Test void ceilingScalesWithActualCycleAndRotatesAcrossReload() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                return Optional.of(new ProducerRuntime.Job("fast",1,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),Map.of(),VirtualWear.NONE));
            }
        };
        ticks(runtime,world,5,5);
        assertEquals(5,runtime.inventory().count("ns_primary"));
        assertEquals(0,runtime.inventory().count("ew_primary"));
        runtime=ProducerRuntime.restore(topology,()->{},access(),runtime.save(access()));
        ticks(runtime,world,5,5);
        assertEquals(5,runtime.inventory().count("ns_primary"));
        assertEquals(5,runtime.inventory().count("ew_primary"));
        assertEquals(6000,ProducerRuntime.MAX_UNITS_PER_CYCLE);
    }

    @Test void malformedChannelMappingFailsClosedAndCongestionIsIndependent() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        runtime.inventory().appendPaidProduct("ns_primary",new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE),65);
        ticks(runtime,new World(),100,100);
        assertEquals(65,runtime.inventory().count("ns_primary"));
        assertEquals(3,runtime.inventory().count("ew_primary"));
        var corrupt=runtime.save(access());
        corrupt.getCompound("channels").getCompound("ns").putString("wiring","other");
        assertThrows(IllegalArgumentException.class,()->ProducerRuntime.restore(topology,()->{},access(),corrupt));
    }
}
