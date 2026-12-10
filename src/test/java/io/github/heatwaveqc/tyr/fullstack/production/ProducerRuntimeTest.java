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
        boolean paid,authorized=true;
        int jobs, discoveries;
        long balance=100;
        long limit=Long.MAX_VALUE;
        int debits;
        String fingerprint="initial";
        @Override public Optional<ProducerRuntime.Job> job(Channel c) {
            jobs++;
            if (!authorized) return Optional.empty();
            return Optional.of(new ProducerRuntime.Job(fingerprint,30,recipe(paid),
                Map.of(COBBLE.item(),c.outputs().getFirst()),Map.of(),VirtualWear.NONE));
        }
        @Override public List<Reservoir> reservoirs(Channel c,ProducerRuntime.Job j) {
            discoveries++;
            return List.of(new Reservoir("source",0,Map.of(FE,balance)));
        }
        @Override public PaymentExecutor.Resolver resolver(Channel c) {
            return a->Optional.of(new PaymentExecutor.Source() {
                public long available(long amount) { return Math.min(balance,amount); }
                public long debit(long amount) { debits++; long n=Math.min(limit,Math.min(amount,balance)); balance-=n; return n; }
            });
        }

    }
    private static void ticks(ProducerRuntime runtime,World world,int count,int interval) {
        var rng=new Random(4);
        for (int i=0;i<count;i++) runtime.tick(interval,100,world,rng);
    }

    private static final ProducerRecipeDefinition.Input LAVA_BUCKET=new ProducerRecipeDefinition.Input(
        ProducerRecipeDefinition.Kind.FLUID,net.minecraft.resources.ResourceLocation.parse("minecraft:lava"),1000,1000);

    private static void fillSocket(ProducerRuntime runtime,String socket,net.minecraft.world.level.material.Fluid fluid) {
        assertEquals(1000,runtime.inventory().manualFluidView(socket,()->true,(s,f)->true).fill(
            new net.neoforged.neoforge.fluids.FluidStack(fluid,1000),
            net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE));
    }

    private static World consumptiveWorld(ProducerRuntime runtime) {
        return new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel channel) {
                if(!channel.id().equals("ns")) return super.job(channel);
                if(!LAVA_BUCKET.matches(runtime.inventory(),"ns_a")) return Optional.empty();
                return Optional.of(new ProducerRuntime.Job("source",30,recipe(paid),
                    Map.of(COBBLE.item(),"ns_primary"),uniformCosts(recipe(paid),Map.of(),VirtualWear.NONE),
                    Map.of("ns_a",LAVA_BUCKET)));
            }
        };
    }

    @Test void socketDebitProducesOnlyOneUnitAndRetainsOtherFluidAndIndependentChannel() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        fillSocket(runtime,"ns_a",net.minecraft.world.level.material.Fluids.LAVA);
        fillSocket(runtime,"ns_b",net.minecraft.world.level.material.Fluids.WATER);
        var world=consumptiveWorld(runtime);
        ticks(runtime,world,100,100);
        assertEquals(1,runtime.inventory().count("ns_primary"));
        assertTrue(runtime.inventory().socketFluid("ns_a").isEmpty());
        assertEquals(1000,runtime.inventory().socketFluid("ns_b").getAmount());
        assertEquals(3,runtime.inventory().count("ew_primary"));
        assertEquals(0,world.debits);
        ticks(runtime,world,100,100);
        assertEquals(1,runtime.inventory().count("ns_primary"));
        assertEquals(6,runtime.inventory().count("ew_primary"));
    }

    @Test void blockedOutputOrFailedExternalPaymentDoesNotConsumeSocket() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        fillSocket(runtime,"ns_a",net.minecraft.world.level.material.Fluids.LAVA);
        runtime.inventory().appendPaidProduct("ns_primary",new net.minecraft.world.item.ItemStack(
            net.minecraft.world.item.Items.COBBLESTONE),65);
        var world=consumptiveWorld(runtime);
        world.paid=true;
        ticks(runtime,world,30,30);
        assertEquals(1000,runtime.inventory().socketFluid("ns_a").getAmount());
        runtime.inventory().manualView(()->true,(s,i)->true).extractItem(ProducerTopologyTest.font().index("ns_primary"),64,false);
        world.balance=0;
        ticks(runtime,world,30,30);
        assertEquals(1000,runtime.inventory().socketFluid("ns_a").getAmount());
        assertEquals(1,runtime.inventory().count("ns_primary"));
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

    @Test void noExpensiveCallsBetweenBoundariesAndNoPerUnitRematching() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World();
        ticks(runtime,world,99,100);
        assertEquals(2,world.jobs); // initial internal readiness only
        assertEquals(0,world.discoveries);
        assertEquals(0,world.debits);
        ticks(runtime,world,1,100);
        assertEquals(4,world.jobs);
        assertEquals(2,world.discoveries);
        assertEquals(3,runtime.inventory().count("ns_primary"));
    }

    @Test void anyInputMutationResetsBothChannelsAndSimulationDoesNot() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World();
        var menu=runtime.inventory().manualView(()->true,(slot,stack)->true);
        var stack=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE);
        ticks(runtime,world,99,100);
        assertTrue(menu.insertItem(topology.index("ns_a"),stack,false).isEmpty());
        assertEquals(0,runtime.cycle().elapsed());
        ticks(runtime,world,99,100);
        assertTrue(menu.insertItem(topology.index("ew_a"),stack,true).isEmpty());
        assertEquals(99,runtime.cycle().elapsed());
        assertEquals(4,world.jobs); // initialization + actual input change; simulation is inert
        ticks(runtime,world,1,100);
        assertEquals(3,runtime.inventory().count("ns_primary"));
        assertEquals(3,runtime.inventory().count("ew_primary"));
    }

    @Test void sharedToolMutationResetsBothAndOutputExtractionDoesNot() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World();
        var menu=runtime.inventory().manualView(()->true,(slot,stack)->true);
        ticks(runtime,world,100,100);
        ticks(runtime,world,99,100);
        menu.extractItem(topology.index("ns_primary"),1,false);
        assertEquals(99,runtime.cycle().elapsed());
        menu.insertItem(topology.index("core"),new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WOODEN_PICKAXE),false);
        assertEquals(0,runtime.cycle().elapsed());
        ticks(runtime,world,99,100);
        assertEquals(2,runtime.inventory().count("ns_primary"));
        assertEquals(3,runtime.inventory().count("ew_primary"));
        menu.extractItem(topology.index("ew_primary"),1,false);
        ticks(runtime,world,1,100);
        assertEquals(5,runtime.inventory().count("ns_primary"));
        assertEquals(5,runtime.inventory().count("ew_primary"));
    }

    @Test void insufficientHarvestConsumesWearAndWorkWithoutOutput() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                return Optional.of(new ProducerRuntime.Job("failed_harvest",30,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),
                    Map.of(COBBLE.item(),new AttemptCost(false,Map.of(),new VirtualWear(1,0,Map.of(FE,3L))))));
            }
        };
        ticks(runtime,world,30,30);
        assertEquals(94,world.balance);
        assertEquals(2,world.debits);
        assertEquals(0,runtime.inventory().count("ns_primary"));
        assertEquals(0,runtime.inventory().count("ew_primary"));
        assertEquals(0,runtime.cycle().channels().getFirst().ticks());
        ticks(runtime,world,30,30);
        assertEquals(88,world.balance);
        assertEquals(4,world.debits);
    }

    @Test void partialPaymentAbandonedRatherThanResumed() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World();
        world.paid=true;
        world.limit=2;
        ticks(runtime,world,30,30);
        assertEquals(0,runtime.inventory().count("ns_primary"));
        assertEquals(96,world.balance);
        assertFalse(runtime.hasUnsettledState());
        runtime=ProducerRuntime.restore(topology,()->{},access(),runtime.save(access()));
        world.limit=100;
        ticks(runtime,world,30,30);
        assertEquals(1,runtime.inventory().count("ns_primary"));
        assertEquals(1,runtime.inventory().count("ew_primary"));
        assertEquals(84,world.balance);
        assertEquals(4,world.debits);
    }

    @Test void lateFundingIsValidAndSharedBalanceIsNotDoubleSpent() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World();
        world.paid=true;
        world.balance=0;
        ticks(runtime,world,29,30);
        world.balance=6;
        ticks(runtime,world,1,30);
        assertEquals(0,world.balance);
        assertEquals(1,runtime.inventory().count("ns_primary")+runtime.inventory().count("ew_primary"));
        assertEquals(1,world.debits);
        assertFalse(runtime.hasUnsettledState());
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
    @Test void diagnosticSnapshotUsesBoundaryResultsAndHalfCycleWarning() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel channel) {
                return channel.id().equals("ns")?super.job(channel):Optional.empty();
            }
        };
        world.paid=true;
        world.balance=0;
        runtime.prepare(world);
        var before=runtime.diagnosticSnapshot();
        assertEquals(1,before.runningChannels());
        assertTrue(runtime.clockRunning());
        ticks(runtime,world,99,100);
        assertEquals(before,runtime.diagnosticSnapshot());
        assertEquals(1,world.jobs);
        ticks(runtime,world,1,100);
        var starved=runtime.diagnosticSnapshot();
        assertEquals(1,starved.runningChannels());
        assertEquals(50,starved.warningTicksRemaining());
        assertEquals(ProducerRuntime.CycleOutcome.INSUFFICIENT_ENERGY,starved.channels().get("ns").outcome());
        assertEquals(ProducerRuntime.Readiness.INVALID_CONFIGURATION,starved.channels().get("ew").readiness());
        ticks(runtime,world,49,100);
        assertEquals(1,runtime.diagnosticSnapshot().warningTicksRemaining());
        ticks(runtime,world,1,100);
        assertEquals(0,runtime.diagnosticSnapshot().warningTicksRemaining());
        assertEquals(2,world.jobs);
        runtime.configurationChanged();
        assertEquals(before,runtime.diagnosticSnapshot());
        assertEquals(3,world.jobs);
    }

    @Test void noHarvestableOutputIsDiagnosedWithoutSpendingForVirtualOnlyTool() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                return Optional.of(new ProducerRuntime.Job("blocked",30,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),
                    Map.of(COBBLE.item(),new AttemptCost(false,false,Map.of(),VirtualWear.NONE))));
            }
        };
        ticks(runtime,world,100,100);
        var diagnostic=runtime.diagnosticSnapshot();
        assertEquals(0,diagnostic.runningChannels());
        assertEquals(0,world.debits);
        assertFalse(runtime.clockRunning());
        assertEquals(0,runtime.cycle().elapsed());
        assertEquals(ProducerRuntime.Readiness.HARVEST_BLOCKED,diagnostic.channels().get("ns").readiness());
        assertEquals(Set.of("ns_primary"),diagnostic.channels().get("ns").harvestBlockedSlots());
        assertEquals(ProducerRuntime.CycleOutcome.NOT_RUN,diagnostic.channels().get("ns").outcome());
    }

    @Test void changedDefinitionIdentityResetsSharedClockWithoutMatching() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World();
        var first=new Object();
        runtime.observeConfiguration(first);
        ticks(runtime,world,99,100);
        runtime.observeConfiguration(first);
        assertEquals(99,runtime.cycle().elapsed());
        runtime.observeConfiguration(new Object());
        assertEquals(0,runtime.cycle().elapsed());
        assertEquals(4,world.jobs);
        ticks(runtime,world,99,100);
        assertEquals(4,world.jobs);
        ticks(runtime,world,1,100);
        assertEquals(6,world.jobs);
    }
    @Test void outputCongestionAndShortPaymentAreNotEnergyWarnings() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        runtime.inventory().appendPaidProduct("ns_primary",new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE),65);
        var world=new World();
        world.paid=true;
        world.limit=2;
        ticks(runtime,world,100,100);
        var diagnostic=runtime.diagnosticSnapshot();
        assertEquals(ProducerRuntime.CycleOutcome.OUTPUT_BLOCKED,diagnostic.channels().get("ns").outcome());
        assertEquals(ProducerRuntime.CycleOutcome.PAYMENT_FAILED,diagnostic.channels().get("ew").outcome());
        assertEquals(0,diagnostic.warningTicksRemaining());
        assertEquals(1,world.debits);
        assertEquals(0,runtime.inventory().count("ew_primary"));
    }
    @Test void inputEventsWakeAndStopClockWithoutWaitingForBoundary() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel channel) {
                jobs++;
                return runtime.inventory().count("ns_a")>0
                    ? Optional.of(new ProducerRuntime.Job("input",30,recipe(true),
                        Map.of(COBBLE.item(),channel.outputs().getFirst()),Map.of(),VirtualWear.NONE))
                    : Optional.empty();
            }
        };
        world.balance=0;
        var menu=runtime.inventory().manualView(()->true,(s,i)->true);
        ticks(runtime,world,200,100);
        assertFalse(runtime.clockRunning());
        assertEquals(2,world.jobs);
        assertEquals(0,runtime.cycle().elapsed());
        var stone=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE);
        int slot=topology.index("ns_a");
        menu.insertItem(slot,stone,true);
        assertFalse(runtime.clockRunning());
        assertEquals(2,world.jobs);
        menu.insertItem(slot,stone,false);
        assertTrue(runtime.clockRunning());
        assertEquals(2,runtime.diagnosticSnapshot().runningChannels());
        assertEquals(4,world.jobs);
        assertEquals(0,world.discoveries);
        ticks(runtime,world,99,100);
        assertEquals(4,world.jobs);
        assertEquals(0,world.discoveries);
        menu.extractItem(slot,1,false);
        assertFalse(runtime.clockRunning());
        assertEquals(0,runtime.cycle().elapsed());
        assertEquals(6,world.jobs);
        ticks(runtime,world,100,100);
        assertEquals(6,world.jobs);
        assertEquals(0,world.discoveries);
    }
    @Test void incompatibleBlockPayloadSurvivesQuarantineSaveAndRecovery() {
        var topology=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(topology,()->{});
        runtime.inventory().appendPaidProduct("ns_primary",new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE),2048);
        var good=runtime.save(access());
        var damaged=good.copy();
        damaged.getCompound("channels").getCompound("ns").putString("wiring","different");
        var outer=new net.minecraft.nbt.CompoundTag();
        outer.put("producer_runtime",damaged);
        var load=ProducerRuntime.loadBlock(topology,()->{},access(),outer);
        assertTrue(load.quarantined());
        var saved=new net.minecraft.nbt.CompoundTag();
        load.write(saved,access());
        assertEquals(outer,saved);
        assertEquals(2048,saved.getCompound("producer_runtime").getCompound("inventory")
            .getCompound("slots").getCompound("ns_primary").getLong("count"));
        outer.putString("producer_runtime","invalid payload");
        var malformed=ProducerRuntime.loadBlock(topology,()->{},access(),outer);
        assertTrue(malformed.quarantined());
        var copied=new net.minecraft.nbt.CompoundTag();
        malformed.write(copied,access());
        assertEquals(outer,copied);
        outer.put("producer_runtime",good);
        var recovered=ProducerRuntime.loadBlock(topology,()->{},access(),outer);
        assertFalse(recovered.quarantined());
        assertEquals(2048,recovered.runtime().inventory().count("ns_primary"));
    }
    @Test void knownOriginalLayoutRecoversQuarantinedRewiredChannelsWithoutBankedWork() {
        var original=ProducerTopologyTest.font();
        var runtime=new ProducerRuntime(original,()->{});
        ticks(runtime,new World(),100,100);
        var channels=new ArrayList<>(original.channels());
        var ns=channels.getFirst();
        channels.set(0,new Channel("ns",ns.sockets().reversed(),ns.modifier(),ns.tool(),ns.outputs()));
        var target=new ProducerTopology(original.slots(),channels,original.exportFace(),original.baselineTools());
        var outer=new net.minecraft.nbt.CompoundTag();
        outer.put("producer_runtime",runtime.save(access()));
        var quarantined=ProducerRuntime.loadBlock(target,()->{},access(),outer);
        assertTrue(quarantined.quarantined());
        assertThrows(IllegalArgumentException.class,()->quarantined.recover(target,target,()->{},access()));
        var recovered=quarantined.recover(original,target,()->{},access());
        assertFalse(recovered.quarantined());
        assertEquals(3,recovered.runtime().inventory().count("ns_primary"));
        assertEquals(3,recovered.runtime().inventory().count("ew_primary"));
        assertEquals(0,recovered.runtime().cycle().elapsed());
        assertEquals(0,recovered.runtime().cycle().channels().getFirst().ticks());
        ticks(recovered.runtime(),new World(),99,100);
        assertEquals(3,recovered.runtime().inventory().count("ns_primary"));
        ticks(recovered.runtime(),new World(),1,100);
        assertEquals(6,recovered.runtime().inventory().count("ns_primary"));
    }
    @Test void physicalWearUsesSharedToolAndFinalPaidAttemptBeforeBreak() {
        var base=ProducerTopologyTest.font();
        var topology=new ProducerTopology(base.slots(),base.channels(),base.exportFace(),base.baselineTools(),true,true);
        var runtime=new ProducerRuntime(topology,()->{});
        var tool=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SHOVEL);
        tool.setDamageValue(tool.getMaxDamage()-2);
        var menu=runtime.inventory().manualView(()->true,(s,item)->true);
        assertTrue(menu.insertItem(topology.index("core"),tool,false).isEmpty());
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                jobs++;
                if(runtime.inventory().itemIdentity("core").isEmpty()) return Optional.empty();
                return Optional.of(new ProducerRuntime.Job("wear",30,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),Map.of(),new VirtualWear(1,0,Map.of())));
            }
        };
        ticks(runtime,world,30,30);
        assertEquals(2,runtime.inventory().count("ns_primary")+runtime.inventory().count("ew_primary"));
        assertTrue(runtime.inventory().itemIdentity("core").isEmpty());
        assertFalse(runtime.clockRunning());
        assertEquals(0,runtime.cycle().elapsed());
        assertEquals(0,world.debits);
        ticks(runtime,world,100,30);
        assertEquals(2,runtime.inventory().count("ns_primary")+runtime.inventory().count("ew_primary"));
    }

    @Test void ordinaryPhysicalDamageDoesNotResetTheClockOrEraseFractionalCarry() {
        var base=ProducerTopologyTest.font();
        var topology=new ProducerTopology(base.slots(),base.channels(),base.exportFace(),base.baselineTools(),true,true);
        var runtime=new ProducerRuntime(topology,()->{});
        var tool=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SHOVEL);
        runtime.inventory().manualView(()->true,(s,item)->true).insertItem(topology.index("core"),tool,false);
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                jobs++;
                return Optional.of(new ProducerRuntime.Job("wear",30,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),Map.of(),new VirtualWear(1,0,Map.of())));
            }
        };
        ticks(runtime,world,100,100);
        assertEquals(6,runtime.inventory().itemIdentity("core").getDamageValue());
        assertEquals(10,runtime.cycle().channels().getFirst().ticks());
        ticks(runtime,world,200,100);
        assertEquals(20,runtime.inventory().itemIdentity("core").getDamageValue());
        assertEquals(10,runtime.inventory().count("ns_primary"));
        assertEquals(10,runtime.inventory().count("ew_primary"));
        assertEquals(8,world.jobs);
    }

    @Test void extremeCycleRunsSafeSubsetInFiniteFixedBuffer() {
        var base=ProducerTopologyTest.font();
        var slots=base.slots().stream().map(s->s.role()==Role.PRODUCT
            ?new Slot(s.id(),s.role(),64,s.insert(),s.extract(),s.fluid()):s).toList();
        var topology=new ProducerTopology(slots,base.channels(),base.exportFace());
        var runtime=new ProducerRuntime(topology,()->{});
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                jobs++;
                return Optional.of(new ProducerRuntime.Job("fast",1,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),Map.of(),VirtualWear.NONE));
            }
        };
        var rng=new Random(9);
        for(int n=0;n<6000;n++) runtime.tick(6000,6000,world,rng);
        assertEquals(64,runtime.inventory().count("ns_primary"));
        assertEquals(64,runtime.inventory().count("ew_primary"));
        assertEquals(0,runtime.cycle().channels().getFirst().ticks());
        assertEquals(0,world.debits);
    }
    @Test void failedHarvestBurnsPhysicalWearWithoutProducing() {
        var base=ProducerTopologyTest.font();
        var topology=new ProducerTopology(base.slots(),base.channels(),base.exportFace(),base.baselineTools(),true,true);
        var runtime=new ProducerRuntime(topology,()->{});
        runtime.inventory().manualView(()->true,(s,item)->true).insertItem(topology.index("core"),
            new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SHOVEL),false);
        var world=new World() {
            @Override public Optional<ProducerRuntime.Job> job(Channel c) {
                jobs++;
                return Optional.of(new ProducerRuntime.Job("failed",30,recipe(false),
                    Map.of(COBBLE.item(),c.outputs().getFirst()),
                    Map.of(COBBLE.item(),new AttemptCost(false,Map.of(),new VirtualWear(1,0,Map.of())))));
            }
        };
        ticks(runtime,world,30,30);
        assertEquals(2,runtime.inventory().itemIdentity("core").getDamageValue());
        assertEquals(0,runtime.inventory().count("ns_primary")+runtime.inventory().count("ew_primary"));
        assertEquals(0,world.debits);
    }
    @Test void providerSnapshotIsLazySharedAndExpiredAtBoundary() {
        var runtime=new ProducerRuntime(ProducerTopologyTest.font(),()->{});
        var world=new World();
        world.paid=true;
        var scans=new java.util.concurrent.atomic.AtomicInteger();
        var live=new java.util.concurrent.atomic.AtomicBoolean(true);
        var environment=ProviderDiscovery.environment(world::job,()->{
            scans.incrementAndGet();
            return ProviderDiscovery.discover(net.minecraft.core.BlockPos.ZERO,ProviderDiscovery.Range.DEFAULT,
                pos->true,live::get,List.of(pos->List.of(new ProviderDiscovery.Candidate("source",FE,world.balance,100,
                    world.resolver(null).resolve(new Allocation("source",FE,1,1)).orElseThrow()))));
        },live::get);
        var rng=new Random(7);
        for(int n=0;n<99;n++) runtime.tick(100,100,environment,rng);
        assertEquals(0,scans.get());
        runtime.tick(100,100,environment,rng);
        assertEquals(1,scans.get());
        assertEquals(64,world.balance);
        assertEquals(3,runtime.inventory().count("ns_primary"));
        assertEquals(3,runtime.inventory().count("ew_primary"));
        assertTrue(environment.resolver(null).resolve(new Allocation("source",FE,1,1)).isEmpty());
        world.paid=false;
        runtime.configurationChanged();
        for(int n=0;n<100;n++) runtime.tick(100,100,environment,rng);
        assertEquals(1,scans.get());
        assertEquals(64,world.balance);
    }
}
