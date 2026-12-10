package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.random.RandomGenerator;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/** Loaded server-thread coordinator; internal quotes only at input/config events and boundaries. */
public final class ProducerRuntime {
    public static final int MAX_UNITS_PER_CYCLE = ProducerCycle.MAX_INTERVAL;
    private final ProducerTopology topology;
    private final Runnable changed;
    private ProducerInventory inventory;
    private ProducerCycle.State cycle;
    private final boolean[] invalidated;
    private final long[] revisions;
    private final ChannelDiagnostic[] diagnostics;
    private Object configurationIdentity;
    private boolean configurationSeen;
    private Environment previewEnvironment;
    private boolean previewNeeded=true, previewing, running;
    private int elapsed, interval, nextChannel;
    private boolean busy;

    public ProducerRuntime(ProducerTopology topology,Runnable changed) {
        this.topology=Objects.requireNonNull(topology);
        this.changed=Objects.requireNonNull(changed);
        invalidated=new boolean[topology.channels().size()];
        revisions=new long[invalidated.length];
        diagnostics=new ChannelDiagnostic[invalidated.length];
        Arrays.fill(diagnostics,ChannelDiagnostic.unknown());
        cycle=ProducerCycle.State.initial(invalidated.length);
        attach(new ProducerInventory(topology,changed));
    }

    private void attach(ProducerInventory value) {
        inventory=value;
        value.onInputChanged(this::inputChanged);
    }

    /** All production inputs share one clock. Actual input edits reset both paths. */
    private void inputChanged(String slot) {
        resetClock();
        refreshReadiness();
    }

    private void resetClock() {
        elapsed=0;
        running=false;
        previewNeeded=true;
        for (int i=0;i<invalidated.length;i++) invalidate(i);
    }

    private void invalidate(int i) {
        revisions[i]++;
        invalidated[i]=busy;
        diagnostics[i]=ChannelDiagnostic.unknown();
        setWork(i,ProducerCycle.Work.idle());
    }

    /** Reload/configuration event; recheck internal readiness without touching external resources. */
    public void configurationChanged() {
        resetClock();
        refreshReadiness();
        changed.run();
    }

    /** Bind the current loaded environment; only initialization or a dirty preview evaluates jobs. */
    public void prepare(Environment environment) {
        previewEnvironment=Objects.requireNonNull(environment);
        refreshReadiness();
    }

    public void prepare(Environment environment,Object definitionIdentity) {
        previewEnvironment=Objects.requireNonNull(environment);
        if(definitionIdentity!=null) observeConfiguration(definitionIdentity);
        refreshReadiness();
    }

    public boolean clockRunning() { return running && !inventory.sealedForRemoval(); }

    private void refreshReadiness() {
        if (!previewNeeded || busy || previewing || previewEnvironment==null) return;
        previewNeeded=false;
        previewing=true;
        running=false;
        try {
            for(int i=0;i<diagnostics.length;i++) {
                long revision=revisions[i];
                Optional<Job> job;
                try {
                    job=previewEnvironment.live()?previewEnvironment.job(topology.channels().get(i)):Optional.empty();
                } catch(RuntimeException invalidQuote) {
                    // A failed preview must not throw after an inventory mutation has committed.
                    diagnostics[i]=ChannelDiagnostic.unknown();
                    continue;
                }
                if(revisions[i]!=revision || previewNeeded) return;
                if(job.isEmpty()) {
                    diagnostics[i]=new ChannelDiagnostic(Readiness.INVALID_CONFIGURATION,CycleOutcome.NOT_RUN,Set.of(),0,0);
                    continue;
                }
                var j=job.orElseThrow();
                var blocked=blockedSlots(j);
                var readiness=blocked.size()==j.outputSlots().size()?Readiness.HARVEST_BLOCKED:Readiness.READY;
                diagnostics[i]=new ChannelDiagnostic(readiness,CycleOutcome.NOT_RUN,blocked,0,0);
                running|=j.attemptCosts().values().stream().anyMatch(AttemptCost::attemptable);
            }
        } finally {
            previewing=false;
            if(previewNeeded) running=false;
        }
    }

    private static Set<String> blockedSlots(Job job) {
        var blocked=new LinkedHashSet<String>();
        for(var entry:job.attemptCosts().entrySet())
            if(!entry.getValue().yields()) blocked.add(job.outputSlots().get(entry.getKey()));
        return blocked;
    }

    /** Cheap immutable-definition identity observation. First observation after load is conservative. */
    public void observeConfiguration(Object identity) {
        Objects.requireNonNull(identity);
        if (!configurationSeen || configurationIdentity!=identity) {
            configurationSeen=true;
            configurationIdentity=identity;
            configurationChanged();
        }
    }

    public enum Readiness { UNKNOWN, INVALID_CONFIGURATION, HARVEST_BLOCKED, READY }
    public enum CycleOutcome { NOT_RUN, PRODUCED, NO_HARVEST, NO_WORK, WORK_LIMITED,
        OUTPUT_BLOCKED, CAPACITY_INVALID, INSUFFICIENT_ENERGY, PAYMENT_FAILED, INTERRUPTED, INPUT_DEPLETED }

    /** Nonpersistent, read-only boundary snapshot. Slot IDs identify the exact blocked outputs. */
    public record ChannelDiagnostic(Readiness readiness,CycleOutcome outcome,Set<String> harvestBlockedSlots,
                                    int producedUnits,int paidAttempts) {
        public ChannelDiagnostic { harvestBlockedSlots=Set.copyOf(harvestBlockedSlots); }
        static ChannelDiagnostic unknown() {
            return new ChannelDiagnostic(Readiness.UNKNOWN,CycleOutcome.NOT_RUN,Set.of(),0,0);
        }
    }

    public record DiagnosticSnapshot(Map<String,ChannelDiagnostic> channels,int runningChannels,int warningTicksRemaining) {
        public DiagnosticSnapshot { channels=Map.copyOf(channels); }
    }

    /** Derived only when a consumer requests it; no per-tick status rebuild or packets. */
    public DiagnosticSnapshot diagnosticSnapshot() {
        var snapshot=new LinkedHashMap<String,ChannelDiagnostic>();
        int ready=0;
        boolean starved=false;
        for(int i=0;i<diagnostics.length;i++) {
            var state=diagnostics[i];
            snapshot.put(topology.channels().get(i).id(),state);
            if(state.readiness()==Readiness.READY) ready++;
            if(state.readiness()==Readiness.READY && state.outcome()==CycleOutcome.INSUFFICIENT_ENERGY && state.paidAttempts()==0) starved=true;
        }
        return new DiagnosticSnapshot(snapshot,ready,starved?Math.max(0,(interval+1)/2-elapsed):0);
    }

    public record Job(String fingerprint,long ticksPerUnit,ProductionRecipe recipe,
                      Map<String,String> outputSlots,Map<String,AttemptCost> attemptCosts,
                      Map<String,ProducerRecipeDefinition.Input> consumedSockets) {
        public Job(String fingerprint,long ticksPerUnit,ProductionRecipe recipe,
                   Map<String,String> outputSlots,Map<String,AttemptCost> attemptCosts) {
            this(fingerprint,ticksPerUnit,recipe,outputSlots,attemptCosts,Map.of());
        }
        public Job(String fingerprint,long ticksPerUnit,ProductionRecipe recipe,
                   Map<String,String> outputSlots,Map<ResourceKey,Long> operatingCosts,VirtualWear wear) {
            this(fingerprint,ticksPerUnit,recipe,outputSlots,uniformCosts(recipe,operatingCosts,wear));
        }
        public Job {
            Objects.requireNonNull(fingerprint);
            Objects.requireNonNull(recipe);
            outputSlots=Map.copyOf(outputSlots);
            attemptCosts=Map.copyOf(attemptCosts);
            consumedSockets=Map.copyOf(consumedSockets);
            if (fingerprint.isBlank() || fingerprint.length()>4096 || ticksPerUnit<1
                || !outputSlots.keySet().equals(recipe.outputs().stream().map(Outcome::item)
                    .collect(java.util.stream.Collectors.toSet()))
                || new HashSet<>(outputSlots.values()).size()!=outputSlots.size()
                || !attemptCosts.keySet().equals(outputSlots.keySet()))
                throw new IllegalArgumentException("Invalid production job");
        }
    }

    public interface Environment {
        Optional<Job> job(Channel channel);
        /** One authorized snapshot per serviced channel; resolver revalidates live sources. */
        List<Reservoir> reservoirs(Channel channel,Job job);
        PaymentExecutor.Resolver resolver(Channel channel);
        /** Refresh only a paid source when native discovery provides a live quote ledger. */
        default List<Reservoir> afterPayment(List<Reservoir> previous,Plan plan) {
            return ProducerRuntime.afterPayment(previous,plan);
        }
        default boolean live() { return true; }
        /** Optional lazy shared snapshot lifetime; never called during readiness preview. */
        default void beginBoundary() {}
        default void endBoundary() {}
    }

    public record TickResult(boolean boundary,int completedUnits) {}
    public ProducerInventory inventory() { return inventory; }
    public ProducerCycle.State cycle() { return new ProducerCycle.State(elapsed,cycle.channels()); }
    public boolean busy() { return busy || previewing; }
    public boolean faulted() { return false; }
    public boolean hasUnsettledState() {
        return busy() || inventory.sealedForRemoval() || topology.slots().stream().anyMatch(s->inventory.uncertainExport(s.id())>0);
    }

    public boolean boundaryNext(int requested) {
        if (requested<1 || requested>ProducerCycle.MAX_INTERVAL) throw new IllegalArgumentException("Invalid interval");
        return clockRunning() && (interval==0 || interval==requested ? elapsed : 0)+1>=requested;
    }

    public TickResult tick(int requested,int maxUnits,Environment environment,RandomGenerator random) {
        if (maxUnits<1 || maxUnits>MAX_UNITS_PER_CYCLE) throw new IllegalArgumentException("Invalid work budget");
        Objects.requireNonNull(environment);
        Objects.requireNonNull(random);
        boundaryNext(requested);
        if (busy() || inventory.sealedForRemoval()) return new TickResult(false,0);
        if(previewEnvironment==null) prepare(environment);
        else refreshReadiness();
        if (interval!=requested) {
            if (interval!=0) {
                elapsed=0;
                configurationChanged();
                Arrays.fill(invalidated,false);
            }
            interval=requested;
        }
        if (!running || ++elapsed<interval) return new TickResult(false,0);
        elapsed=0;
        busy=true;
        try {
            environment.beginBoundary();
            int completed=0, attempts=0;
            boolean anyAttemptable=false;
            int first=nextChannel;
            nextChannel=(first+1)%invalidated.length;
            for (int offset=0;offset<invalidated.length;offset++) {
                int i=(first+offset)%invalidated.length;
                Channel channel=topology.channels().get(i);
                // A mutation during a callback invalidates the rest of this machine's batch.
                if (invalidated[i] || !environment.live()) {
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                long revision=revisions[i];
                var selected=environment.job(channel);
                if (invalidated[i] || revisions[i]!=revision) continue;
                if (selected.isEmpty()) {
                    diagnostics[i]=new ChannelDiagnostic(Readiness.INVALID_CONFIGURATION,CycleOutcome.NOT_RUN,Set.of(),0,0);
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                Job j=selected.orElseThrow();
                var blocked=blockedSlots(j);
                var readiness=blocked.size()==j.outputSlots().size()?Readiness.HARVEST_BLOCKED:Readiness.READY;
                if (j.attemptCosts().values().stream().noneMatch(AttemptCost::attemptable)) {
                    diagnostics[i]=new ChannelDiagnostic(readiness,CycleOutcome.NOT_RUN,blocked,0,0);
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                anyAttemptable=true;
                if (!inventory.canConsumeSockets(channel,j.consumedSockets())) {
                    diagnostics[i]=new ChannelDiagnostic(Readiness.INVALID_CONFIGURATION,CycleOutcome.INPUT_DEPLETED,blocked,0,0);
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                if (inventory.congested(channel)) {
                    diagnostics[i]=new ChannelDiagnostic(readiness,CycleOutcome.OUTPUT_BLOCKED,blocked,0,0);
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                if (!capacitySupports(channel,j)) {
                    diagnostics[i]=new ChannelDiagnostic(readiness,CycleOutcome.CAPACITY_INVALID,blocked,0,0);
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                var prior=cycle.channels().get(i);
                long carry=Objects.equals(prior.fingerprint(),j.fingerprint())?prior.ticks():0;
                if (carry>=j.ticksPerUnit()) carry=0;
                if(carry>Long.MAX_VALUE-interval) {
                    diagnostics[i]=new ChannelDiagnostic(readiness,CycleOutcome.CAPACITY_INVALID,blocked,0,0);
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                var work=new ProducerCycle.Work(j.fingerprint(),carry+interval);
                long due=work.ticks()/j.ticksPerUnit();
                long budget=work.budget(j.ticksPerUnit(),Math.min(maxUnits,interval)-attempts);
                long done=0;
                int channelProduced=0;
                var outcomeState=budget==0 && due>0?CycleOutcome.WORK_LIMITED:CycleOutcome.NO_WORK;
                if (budget>0) {
                    var reservoirs=List.copyOf(environment.reservoirs(channel,j));
                    var resolver=environment.resolver(channel);
                    for (;done<budget;done++) {
                        if (invalidated[i] || revisions[i]!=revision || !environment.live()) {
                            outcomeState=CycleOutcome.INTERRUPTED; break;
                        }
                        if(!inventory.canConsumeSockets(channel,j.consumedSockets())) {
                            outcomeState=CycleOutcome.INPUT_DEPLETED; break;
                        }
                        if(!j.recipe().outputs().stream().allMatch(outcome->fits(channel,j,outcome))) {
                            outcomeState=CycleOutcome.OUTPUT_BLOCKED; break;
                        }
                        boolean physical=inventory.supportsPhysicalWear(channel.tool());
                        Optional<Plan> plan;
                        try {
                            plan=planAttempts(j.recipe(),reservoirs,j.attemptCosts(),outcome->true,random,physical);
                        } catch(ArithmeticException invalidPrice) {
                            outcomeState=CycleOutcome.CAPACITY_INVALID; break;
                        }
                        if (plan.isEmpty()) { outcomeState=CycleOutcome.INSUFFICIENT_ENERGY; break; }
                        var bound=plan.orElseThrow();
                        attempts++;
                        var payment=PaymentExecutor.payOnceResult(bound,resolver,
                            ()->!invalidated[i] && revisions[i]==revision && environment.live() && fits(channel,j,bound.outcome())
                                && inventory.canConsumeSockets(channel,j.consumedSockets()));
                        if (payment!=PaymentExecutor.AttemptResult.PAID) {
                            outcomeState=switch(payment) {
                                case UNFUNDED -> CycleOutcome.INSUFFICIENT_ENERGY;
                                case INTERRUPTED -> CycleOutcome.INTERRUPTED;
                                default -> CycleOutcome.PAYMENT_FAILED;
                            };
                            break;
                        }
                        var wearResult=inventory.applyPhysicalWear(channel.tool(),bound.physicalDamage());
                        if(wearResult==ProducerInventory.WearResult.REJECTED) {
                            outcomeState=CycleOutcome.PAYMENT_FAILED; break;
                        }
                        if (!inventory.consumeSockets(channel,j.consumedSockets())) {
                            outcomeState=CycleOutcome.PAYMENT_FAILED; break;
                        }
                        if (!j.consumedSockets().isEmpty()) previewNeeded=true;
                        if (j.attemptCosts().get(bound.outcome().item()).yields()) {
                            if (!inventory.appendForSettlement(j.outputSlots().get(bound.outcome().item()),
                                resolve(bound.outcome()),bound.outcome().count())) {
                                if(wearResult==ProducerInventory.WearResult.BROKEN) resetClock();
                                outcomeState=CycleOutcome.OUTPUT_BLOCKED; break;
                            }
                            completed++;
                            channelProduced++;
                        }
                        outcomeState=channelProduced>0?CycleOutcome.PRODUCED:CycleOutcome.NO_HARVEST;
                        reservoirs=environment.afterPayment(reservoirs,bound);
                        if(wearResult==ProducerInventory.WearResult.BROKEN) {
                            // The final paid attempt completed. Both paths must start a fresh interval.
                            resetClock();
                            break;
                        }
                    }
                }
                if(!invalidated[i] && revisions[i]==revision) {
                    if(done==budget && budget<due) outcomeState=CycleOutcome.WORK_LIMITED;
                    diagnostics[i]=new ChannelDiagnostic(readiness,outcomeState,blocked,channelProduced,(int)done);
                    setWork(i, !inventory.canConsumeSockets(channel,j.consumedSockets())
                        ? ProducerCycle.Work.idle() : work.settled(j.ticksPerUnit(),done));
                }
            }
            if(!previewNeeded) running=anyAttemptable;
            return new TickResult(true,completed);
        } finally {
            // Never carry unfinished work or a payment intent into another cycle.
            try { environment.endBoundary(); }
            finally {
                Arrays.fill(invalidated,false);
                busy=false;
                refreshReadiness();
                changed.run();
            }
        }
    }

    static List<Reservoir> afterPayment(List<Reservoir> reservoirs,Plan plan) {
        var next=new ArrayList<Reservoir>(reservoirs.size());
        for (var reservoir:reservoirs) {
            var amounts=new LinkedHashMap<>(reservoir.available());
            for (var allocation:plan.allocations())
                if (allocation.reservoirId().equals(reservoir.id()))
                    amounts.compute(allocation.resource(),(key,old)->Math.subtractExact(old,allocation.debit()));
            next.add(new Reservoir(reservoir.id(),reservoir.distanceSquared(),amounts,reservoir.transferLimits()));
        }
        return List.copyOf(next);
    }

    private void setWork(int index,ProducerCycle.Work work) {
        var next=new ArrayList<>(cycle.channels());
        next.set(index,work);
        cycle=cycle.withSettledWork(next);
    }

    private boolean fits(Channel channel,Job job,Outcome outcome) {
        String slot=job.outputSlots().get(outcome.item());
        if (!job.attemptCosts().get(outcome.item()).yields())
            return slot!=null && channel.outputs().contains(slot);
        var stack=resolve(outcome);
        return slot!=null && channel.outputs().contains(slot) && !stack.isEmpty()
            && inventory.canAppendProduct(slot,stack,outcome.count());
    }

    private boolean capacitySupports(Channel channel,Job job) {
        for (Outcome outcome:job.recipe().outputs()) {
            String id=job.outputSlots().get(outcome.item());
            if (!job.attemptCosts().get(outcome.item()).yields()) {
                if (!channel.outputs().contains(id)) return false;
                continue;
            }
            var stack=resolve(outcome);
            if (!channel.outputs().contains(id) || stack.isEmpty()
                || topology.slots().get(topology.index(id)).capacity()<outcome.count()) return false;
        }
        return true;
    }

    private static ItemStack resolve(Outcome outcome) {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(outcome.item()))
            .map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        var tag=new CompoundTag();
        tag.putInt("schema",2);
        tag.put("inventory",inventory.save(registries));
        tag.putInt("elapsed",elapsed);
        tag.putInt("interval",interval);
        tag.putInt("next_channel",nextChannel);
        var channels=new CompoundTag();
        for (int i=0;i<invalidated.length;i++) {
            var entry=new CompoundTag();
            entry.putString("wiring",topology.channels().get(i).toString());
            var work=busy?ProducerCycle.Work.idle():cycle.channels().get(i);
            if (work.fingerprint()!=null) entry.putString("fingerprint",work.fingerprint());
            entry.putLong("ticks",work.ticks());
            entry.putBoolean("invalidated",invalidated[i] || busy);
            channels.put(topology.channels().get(i).id(),entry);
        }
        tag.put("channels",channels);
        return tag;
    }

    /** Old technical snapshots retain inventory but abandon obsolete unfinished production. */
    public static ProducerRuntime restore(ProducerTopology topology,Runnable changed,
                                          HolderLookup.Provider registries,CompoundTag tag) {
        int schema=tag.getInt("schema");
        if ((schema!=1 && schema!=2) || !tag.contains("inventory",Tag.TAG_COMPOUND)
            || !tag.contains("channels",Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Invalid producer runtime snapshot");
        var runtime=new ProducerRuntime(topology,changed);
        runtime.attach(ProducerInventory.restore(topology,changed,registries,tag.getCompound("inventory")));
        var saved=tag.getCompound("channels");
        if (saved.getAllKeys().size()!=topology.channels().size()) throw new IllegalArgumentException("Channel migration required");
        for (int i=0;i<topology.channels().size();i++) {
            Channel channel=topology.channels().get(i);
            if (!saved.contains(channel.id(),Tag.TAG_COMPOUND)
                || !channel.toString().equals(saved.getCompound(channel.id()).getString("wiring")))
                throw new IllegalArgumentException("Channel migration required");
        }
        if (schema==1) return runtime;
        int interval=tag.getInt("interval"),elapsed=tag.getInt("elapsed"),cursor=tag.getInt("next_channel");
        if (!tag.contains("interval",Tag.TAG_INT) || !tag.contains("elapsed",Tag.TAG_INT)
            || !tag.contains("next_channel",Tag.TAG_INT) || interval<0 || interval>ProducerCycle.MAX_INTERVAL
            || elapsed<0 || (interval==0?elapsed!=0:elapsed>=interval)
            || cursor<0 || cursor>=topology.channels().size())
            throw new IllegalArgumentException("Invalid cycle snapshot");
        runtime.interval=interval; runtime.elapsed=elapsed; runtime.nextChannel=cursor;
        for (int i=0;i<topology.channels().size();i++) {
            var entry=saved.getCompound(topology.channels().get(i).id());
            if (!entry.contains("ticks",Tag.TAG_LONG) || !entry.contains("invalidated",Tag.TAG_BYTE)
                || (entry.contains("fingerprint")&&!entry.contains("fingerprint",Tag.TAG_STRING)))
                throw new IllegalArgumentException("Invalid channel work");
            var fingerprint=entry.contains("fingerprint")?entry.getString("fingerprint"):null;
            if (fingerprint!=null&&fingerprint.length()>4096) throw new IllegalArgumentException("Invalid fingerprint");
            runtime.invalidated[i]=entry.getBoolean("invalidated");
            runtime.setWork(i,new ProducerCycle.Work(fingerprint,entry.getLong("ticks")));
        }
        for(boolean invalidated:runtime.invalidated) if(invalidated) { runtime.resetClock(); break; }
        return runtime;
    }

    /** Explicit migration from a validated previous topology; all accrued work is discarded. */
    ProducerRuntime migrate(ProducerTopology target,Runnable targetChanged,HolderLookup.Provider registries) {
        if(hasUnsettledState()) throw new IllegalStateException("Producer is not safe to migrate");
        var replacement=new ProducerRuntime(target,targetChanged);
        replacement.attach(inventory.migrate(target,targetChanged,registries));
        return replacement;
    }

    /** Load the block's exact payload or preserve it verbatim for explicit recovery. */
    record BlockLoad(ProducerRuntime runtime,CompoundTag quarantine) {
        boolean quarantined() { return quarantine!=null; }
        /** Explicit recovery requires a known original layout, not an inferred slot mapping. */
        BlockLoad recover(ProducerTopology original,ProducerTopology target,Runnable changed,HolderLookup.Provider registries) {
            if(!quarantined()) throw new IllegalStateException("No quarantined data");
            var loaded=loadBlock(original,()->{},registries,quarantine);
            if(loaded.quarantined()) throw new IllegalArgumentException("Original layout does not validate payload");
            return new BlockLoad(loaded.runtime().migrate(target,changed,registries),null);
        }
        void write(CompoundTag destination,HolderLookup.Provider registries) {
            if (quarantined()) {
                for(String key:quarantine.getAllKeys())
                    destination.put(key,Objects.requireNonNull(quarantine.get(key)).copy());
            } else destination.put("producer_runtime",runtime.save(registries));
        }
    }

    static BlockLoad loadBlock(ProducerTopology topology,Runnable changed,HolderLookup.Provider registries,CompoundTag tag) {
        try {
            if(tag.contains("producer_runtime")) {
                if(!tag.contains("producer_runtime",Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid producer runtime");
                return new BlockLoad(restore(topology,changed,registries,tag.getCompound("producer_runtime")),null);
            }
            if(tag.contains("producer_inventory")) {
                if(!tag.contains("producer_inventory",Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid producer inventory");
                return new BlockLoad(fromInventory(topology,changed,registries,tag.getCompound("producer_inventory")),null);
            }
            return new BlockLoad(new ProducerRuntime(topology,changed),null);
        } catch(RuntimeException incompatible) {
            var original=new CompoundTag();
            for(String key:List.of("producer_runtime","producer_inventory"))
                if(tag.contains(key)) original.put(key,Objects.requireNonNull(tag.get(key)).copy());
            return new BlockLoad(new ProducerRuntime(topology,changed),original);
        }
    }

    public static ProducerRuntime fromInventory(ProducerTopology topology,Runnable changed,
                                                HolderLookup.Provider registries,CompoundTag tag) {
        var runtime=new ProducerRuntime(topology,changed);
        runtime.attach(ProducerInventory.restore(topology,changed,registries,tag));
        return runtime;
    }
}
