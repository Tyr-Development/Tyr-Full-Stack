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

/**
 * Server-thread, loaded-tick producer coordinator. One inventory, one cycle and at most one
 * bound journal per channel. No external positive payment without an explicitly supplied
 * provider-durability contract. This is not itself a world/chunk transaction implementation.
 */
public final class ProducerRuntime {
    public static final int MAX_UNITS_PER_CYCLE = ProducerCycle.MAX_INTERVAL;
    private final ProducerTopology topology;
    private final Runnable changed;
    private ProducerInventory inventory;
    private ProducerCycle.State cycle;
    private final Map<String,PaymentJournal> pending = new LinkedHashMap<>();
    private boolean busy;
    private boolean faulted;
    private int nextChannel;

    public ProducerRuntime(ProducerTopology topology,Runnable changed) {
        this.topology=Objects.requireNonNull(topology);
        this.changed=Objects.requireNonNull(changed);
        inventory=new ProducerInventory(topology,changed);
        cycle=ProducerCycle.State.initial(topology.channels().size());
    }

    /** A current configuration quote, not a funding receipt. Fingerprint must cover all
     * inputs, tool, recipe revision, timing and costs; caller owns current matching/gating. */
    public record Job(String fingerprint,long ticksPerUnit,ProductionRecipe recipe,
                      Map<String,String> outputSlots,Map<ResourceKey,Long> operatingCosts,VirtualWear wear) {
        public Job {
            Objects.requireNonNull(fingerprint);
            Objects.requireNonNull(recipe);
            Objects.requireNonNull(wear);
            outputSlots=Map.copyOf(outputSlots);
            operatingCosts=Map.copyOf(operatingCosts);
            if (fingerprint.isBlank() || fingerprint.length()>4096 || ticksPerUnit<1
                || !outputSlots.keySet().equals(recipe.outputs().stream().map(Outcome::item)
                    .collect(java.util.stream.Collectors.toSet()))
                || new HashSet<>(outputSlots.values()).size()!=outputSlots.size()
                || operatingCosts.values().stream().anyMatch(v->v<=0))
                throw new IllegalArgumentException("Invalid production job");
        }
    }

    @FunctionalInterface public interface Checkpoint {
        /**
         * Publish a consistent durable machine snapshot and guarantee reconciliation of
         * provider effects across restart, including independent provider/chunk saves.
         * A dirty flag, ordinary NBT serialization or simulated debit is NOT sufficient.
         * Throw if the guarantee cannot be met. No native provider currently implements this.
         */
        void persist(ProducerRuntime runtime);
    }

    public interface Environment {
        Optional<Job> job(Channel channel);
        List<Reservoir> reservoirs(Channel channel,Job job);
        PaymentExecutor.Resolver resolver(Channel channel);
        default Optional<Checkpoint> externalCheckpoint() { return Optional.empty(); }
    }

    public record TickResult(boolean boundary,int completedUnits) {}
    public ProducerInventory inventory() { return inventory; }
    public ProducerCycle.State cycle() { return cycle; }
    public Optional<PaymentJournal> pending(String channel) { return Optional.ofNullable(pending.get(channel)); }
    public boolean busy() { return busy; }
    public boolean faulted() { return faulted; }
    public boolean hasUnsettledState() {
        return busy || faulted || !pending.isEmpty()
            || topology.slots().stream().anyMatch(s->inventory.uncertainExport(s.id())>0);
    }
    public boolean boundaryNext(int interval) {
        if (interval<1 || interval>ProducerCycle.MAX_INTERVAL) throw new IllegalArgumentException("Invalid interval");
        return cycle.elapsed()+1>=interval;
    }

    public TickResult tick(int interval,int maxUnits,Environment environment,RandomGenerator random) {
        if (maxUnits<1 || maxUnits>MAX_UNITS_PER_CYCLE) throw new IllegalArgumentException("Invalid work budget");
        Objects.requireNonNull(environment);
        Objects.requireNonNull(random);
        boundaryNext(interval);
        if (busy || faulted) return new TickResult(false,0);
        busy=true;
        try {
            var inputs=new ArrayList<ProducerCycle.Input>();
            var jobs=new ArrayList<Optional<Job>>();
            for (Channel channel:topology.channels()) {
                var job=environment.job(channel);
                jobs.add(job);
                boolean eligible=!pending.containsKey(channel.id()) && !inventory.congested(channel)
                    && job.filter(j->capacitySupports(channel,j,interval,maxUnits)
                        && canPlan(j.recipe(),environment.reservoirs(channel,j),j.operatingCosts(),j.wear(),
                            outcome->fits(channel,j,outcome))).isPresent();
                inputs.add(new ProducerCycle.Input(job.map(Job::fingerprint).orElse(null),eligible));
            }
            int limit=Math.min(interval,cycle.elapsed()+1);
            var step=cycle.tick(interval,inputs);
            cycle=step.state();
            if (!step.due()) {
                changed.run();
                return new TickResult(false,0);
            }
            int completed=0;
            int attempts=0;
            int first=nextChannel;
            nextChannel=(first+1)%topology.channels().size();
            // Rotate first service each boundary so a saturated machine cannot permanently
            // prioritize one channel. Pending attempts also consume the machine-wide budget.
            for (int offset=0;offset<topology.channels().size();offset++) {
                int i=(first+offset)%topology.channels().size();
                Channel channel=topology.channels().get(i);
                if (pending.containsKey(channel.id())) {
                    if (attempts<limit) {
                        attempts++;
                        if (settle(channel,environment)) completed++;
                    }
                    setWork(i,ProducerCycle.Work.idle());
                    continue;
                }
                var job=jobs.get(i);
                var work=cycle.channels().get(i);
                if (job.isEmpty() || work.fingerprint()==null) continue;
                Job initial=job.orElseThrow();
                long due=work.ticks()/initial.ticksPerUnit();
                long budget=Math.min(due,Math.min(maxUnits,limit-attempts));
                long done=0;
                for (;done<budget;done++) {
                    var current=environment.job(channel);
                    if (current.isEmpty() || !initial.equals(current.orElseThrow())) break;
                    Job j=current.orElseThrow();
                    var plan=plan(j.recipe(),environment.reservoirs(channel,j),j.operatingCosts(),j.wear(),
                        outcome->fits(channel,j,outcome),random);
                    if (plan.isEmpty()) break;
                    Plan bound=plan.orElseThrow();
                    attempts++;
                    // Reserve exactly one earned unit before any journal checkpoint. A restored
                    // pending plan can finish once, but never reuse this unit of work.
                    var remaining=cycle.channels().get(i);
                    setWork(i,new ProducerCycle.Work(remaining.fingerprint(),remaining.ticks()-j.ticksPerUnit()));
                    pending.put(channel.id(),PaymentJournal.start(bound,j.fingerprint(),j.outputSlots().get(bound.outcome().item())));
                    changed.run();
                    if (!settle(channel,environment)) break;
                    completed++;
                }
                setWork(i,work.settled(initial.ticksPerUnit(),done));
            }
            changed.run();
            return new TickResult(true,completed);
        } catch (RuntimeException failure) {
            // A callback/persistence failure may leave a journal in flight. Stop until reviewed.
            faulted=true;
            changed.run();
            throw failure;
        } finally {
            busy=false;
        }
    }

    private void setWork(int index,ProducerCycle.Work work) {
        var next=new ArrayList<>(cycle.channels());
        next.set(index,work);
        cycle=cycle.withSettledWork(next);
    }

    private boolean fits(Channel channel,Job job,Outcome outcome) {
        String slot=job.outputSlots().get(outcome.item());
        var stack=resolve(outcome);
        return slot!=null && channel.outputs().contains(slot) && !stack.isEmpty()
            && inventory.canAppendProduct(slot,stack,outcome.count());
    }

    private boolean capacitySupports(Channel channel,Job job,int interval,int maxUnits) {
        long units=Math.min(maxUnits,1L+(interval-1L)/job.ticksPerUnit());
        for (Outcome outcome:job.recipe().outputs()) {
            String id=job.outputSlots().get(outcome.item());
            var stack=resolve(outcome);
            if (!channel.outputs().contains(id) || stack.isEmpty()
                || !BulkOutput.supportsCycle(topology.slots().get(topology.index(id)).capacity(),
                    stack.getMaxStackSize(),units*outcome.count())) return false;
        }
        return true;
    }

    private static ItemStack resolve(Outcome outcome) {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(outcome.item()))
            .map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    private boolean stillEligible(Channel channel,PaymentJournal journal,Environment environment) {
        return environment.job(channel).filter(j->j.fingerprint().equals(journal.fingerprint())
            && j.recipe().outputs().contains(journal.plan().outcome())
            && Objects.equals(j.outputSlots().get(journal.plan().outcome().item()),journal.outputSlot())
            && fits(channel,j,journal.plan().outcome())).isPresent();
    }

    private boolean settle(Channel channel,Environment environment) {
        var journal=pending.get(channel.id());
        if (journal==null || journal.inFlight()>=0) return false;
        boolean external=journal.plan().allocations().stream().anyMatch(a->a.debit()>0);
        var checkpoint=external?environment.externalCheckpoint():Optional.<Checkpoint>empty();
        if (external && checkpoint.isEmpty()) return false;

        // At most one attempt per fully settled allocation plus final presence check.
        // Partial/zero/uncertain results stop this cycle, preserving the bound result.
        for (int attempt=0;attempt<=journal.paid().size();attempt++) {
            var before=journal;
            var result=PaymentExecutor.advance(before,environment.resolver(channel),next->{
                pending.put(channel.id(),next);
                changed.run();
                checkpoint.ifPresent(c->c.persist(this));
            },next->stillEligible(channel,next,environment));
            journal=result.journal();
            if (result.status()==PaymentExecutor.Status.PAID) {
                if (!journal.fullyPaid() || !stillEligible(channel,journal,environment)) return false;
                var stack=resolve(journal.plan().outcome());
                if (!inventory.appendForSettlement(journal.outputSlot(),stack,journal.plan().outcome().count()))
                    return false;
                // No callbacks between append and journal removal; one authoritative save view.
                pending.remove(channel.id());
                changed.run();
                checkpoint.ifPresent(c->c.persist(this));
                return true;
            }
            if (result.status()!=PaymentExecutor.Status.PROGRESSED) return false;
            boolean completedAllocation=false;
            for (int i=0;i<journal.paid().size();i++)
                if (before.remaining(i)>0 && journal.remaining(i)==0) completedAllocation=true;
            if (!completedAllocation) return false;
        }
        return false;
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        var tag=new CompoundTag();
        tag.putInt("schema",1);
        tag.put("inventory",inventory.save(registries));
        tag.putInt("elapsed",cycle.elapsed());
        tag.putBoolean("faulted",faulted);
        tag.putInt("next_channel",nextChannel);
        var channels=new CompoundTag();
        for (int i=0;i<topology.channels().size();i++) {
            Channel channel=topology.channels().get(i);
            var entry=new CompoundTag();
            entry.putString("wiring",channel.toString());
            var work=cycle.channels().get(i);
            if (work.fingerprint()!=null) entry.putString("fingerprint",work.fingerprint());
            entry.putLong("ticks",work.ticks());
            var journal=pending.get(channel.id());
            if (journal!=null) entry.put("pending",PaymentJournalNbt.save(journal));
            channels.put(channel.id(),entry);
        }
        tag.put("channels",channels);
        return tag;
    }

    /** Read and validate the complete state before publishing; no offline ticks. */
    public static ProducerRuntime restore(ProducerTopology topology,Runnable changed,
                                          HolderLookup.Provider registries,CompoundTag tag) {
        if (!tag.contains("schema",Tag.TAG_INT) || tag.getInt("schema")!=1
            || !tag.contains("inventory",Tag.TAG_COMPOUND) || !tag.contains("elapsed",Tag.TAG_INT)
            || !tag.contains("channels",Tag.TAG_COMPOUND) || !tag.contains("faulted",Tag.TAG_BYTE))
            throw new IllegalArgumentException("Invalid producer runtime snapshot");
        var runtime=new ProducerRuntime(topology,changed);
        runtime.inventory=ProducerInventory.restore(topology,changed,registries,tag.getCompound("inventory"));
        runtime.faulted=tag.getBoolean("faulted");
        if (tag.contains("next_channel")) {
            if (!tag.contains("next_channel",Tag.TAG_INT) || tag.getInt("next_channel")<0
                || tag.getInt("next_channel")>=topology.channels().size())
                throw new IllegalArgumentException("Invalid channel service cursor");
            runtime.nextChannel=tag.getInt("next_channel");
        }
        var saved=tag.getCompound("channels");
        if (saved.getAllKeys().size()!=topology.channels().size()) throw new IllegalArgumentException("Channel migration required");
        var work=new ArrayList<ProducerCycle.Work>();
        for (Channel channel:topology.channels()) {
            if (!saved.contains(channel.id(),Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Missing channel");
            var entry=saved.getCompound(channel.id());
            if (!channel.toString().equals(entry.getString("wiring")) || !entry.contains("ticks",Tag.TAG_LONG)
                || (entry.contains("fingerprint")&&!entry.contains("fingerprint",Tag.TAG_STRING)))
                throw new IllegalArgumentException("Channel migration required");
            var fingerprint=entry.contains("fingerprint")?entry.getString("fingerprint"):null;
            if (fingerprint!=null&&fingerprint.length()>4096) throw new IllegalArgumentException("Invalid fingerprint");
            var state=new ProducerCycle.Work(fingerprint,entry.getLong("ticks"));
            if (entry.contains("pending")) {
                if (!entry.contains("pending",Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid pending journal");
                var journal=PaymentJournalNbt.load(entry.getCompound("pending"));
                if (!channel.outputs().contains(journal.outputSlot())) throw new IllegalArgumentException("Misrouted pending journal");
                runtime.pending.put(channel.id(),journal);
                state=ProducerCycle.Work.idle();
            }
            work.add(state);
        }
        runtime.cycle=new ProducerCycle.State(tag.getInt("elapsed"),work);
        return runtime;
    }

    /** Migrate the previous inventory-only snapshot without inventing work or payment. */
    public static ProducerRuntime fromInventory(ProducerTopology topology,Runnable changed,
                                                HolderLookup.Provider registries,CompoundTag tag) {
        var runtime=new ProducerRuntime(topology,changed);
        runtime.inventory=ProducerInventory.restore(topology,changed,registries,tag);
        return runtime;
    }
}
