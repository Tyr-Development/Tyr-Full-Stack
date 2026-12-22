package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.*;
import net.minecraft.core.BlockPos;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;
import static io.github.heatwaveqc.tyr.fullstack.production.PaymentExecutor.*;

/** A bounded, server-thread, cycle-local discovery and measured balance ledger. */
public final class ProviderDiscovery {
    private ProviderDiscovery() {}
    public record Range(int horizontal,int vertical) {
        public static final Range DEFAULT=new Range(2,1);
        public Range {
            if(horizontal<0 || horizontal>4 || vertical<0 || vertical>4)
                throw new IllegalArgumentException("Provider radius outside 0..4");
        }
        public List<BlockPos> positions(BlockPos origin) {
            var positions=new ArrayList<BlockPos>();
            for(int x=-horizontal;x<=horizontal;x++) for(int y=-vertical;y<=vertical;y++)
                for(int z=-horizontal;z<=horizontal;z++)
                    if(x!=0 || y!=0 || z!=0) positions.add(origin.offset(x,y,z));
            positions.sort(Comparator.comparingLong((BlockPos pos)->distance(origin,pos))
                .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ));
            return List.copyOf(positions);
        }
    }
    private static long distance(BlockPos a,BlockPos b) {
        long x=(long)a.getX()-b.getX(), y=(long)a.getY()-b.getY(), z=(long)a.getZ()-b.getZ();
        return x*x+y*y+z*z;
    }

    /** Provider owns authorization, canonical backing identity, exact native units and fresh liveness.
     * Distinct wrappers for the same store MUST return the same backing ID. Unknown identity is not eligible.
     */
    public record Candidate(String backingId,ResourceKey resource,long balance,long transferLimit,Source source,
                            long refreshRequest) {
        public Candidate(String backingId,ResourceKey resource,long balance,long transferLimit,Source source) {
            this(backingId,resource,balance,transferLimit,source,0);
        }
        public Candidate {
            if(backingId==null || backingId.isBlank() || backingId.length()>512
                || balance<0 || transferLimit<0 || refreshRequest<0) throw new IllegalArgumentException("Invalid provider quote");
            Objects.requireNonNull(resource);
            Objects.requireNonNull(source);
        }
    }
    @FunctionalInterface public interface Provider {
        List<Candidate> at(BlockPos loadedPosition);
    }
    private record Key(String backing,ResourceKey resource) {}
    private static final class Entry {
        final Candidate candidate;
        final long distance;
        long remaining, limit;
        boolean failed, refresh;
        void refreshQuote() {
            if(!refresh || failed) return;
            refresh=false;
            try {
                long quoted=candidate.source().available(candidate.refreshRequest());
                if(quoted<0 || quoted>candidate.refreshRequest()) throw new IllegalStateException("Invalid refreshed quote");
                remaining=limit=quoted;
            } catch(RuntimeException unavailable) { failed=true; }
        }
        Entry(Candidate candidate,long distance) {
            this.candidate=candidate; this.distance=distance; remaining=candidate.balance(); limit=candidate.transferLimit();
        }
    }

    public static Cycle discover(BlockPos origin,Range range,Predicate<BlockPos> loaded,
                                 BooleanSupplier live,List<Provider> providers) {
        Objects.requireNonNull(origin); Objects.requireNonNull(range);
        providers=List.copyOf(providers);
        if(providers.size()>32) throw new IllegalArgumentException("Too many provider families");
        var entries=new LinkedHashMap<Key,Entry>();
        for(var pos:range.positions(origin)) {
            if(!live.getAsBoolean()) break;
            if(!loaded.test(pos)) continue;
            for(var provider:providers) {
                if(!live.getAsBoolean() || !loaded.test(pos)) break;
                List<Candidate> found;
                try { found=List.copyOf(provider.at(pos)); }
                catch(RuntimeException unavailable) { continue; }
                if(found.size()>64) continue;
                if(!live.getAsBoolean() || !loaded.test(pos)) break;
                for(var candidate:found) {
                    if(candidate.balance()==0 || candidate.transferLimit()==0) continue;
                    var key=new Key(candidate.backingId(),candidate.resource());
                    entries.putIfAbsent(key,new Entry(candidate,distance(origin,pos)));
                }
            }
        }
        return new Cycle(entries,live);
    }

    public static final class Cycle {
        private final Map<Key,Entry> entries;
        private final BooleanSupplier live;
        private boolean closed;
        private Cycle(Map<Key,Entry> entries,BooleanSupplier live) {
            this.entries=entries; this.live=live;
        }
        public void close() { closed=true; entries.clear(); }
        private boolean active() { return !closed && live.getAsBoolean(); }
        public List<Reservoir> reservoirs() {
            if(!active()) return List.of();
            var amounts=new LinkedHashMap<String,Map<ResourceKey,Long>>();
            var limits=new LinkedHashMap<String,Map<ResourceKey,Long>>();
            var distances=new LinkedHashMap<String,Long>();
            for(var entry:entries.values()) {
                entry.refreshQuote();
                if(!active()) return List.of();
                if(entry.failed || entry.remaining==0) continue;
                var c=entry.candidate;
                amounts.computeIfAbsent(c.backingId(),key->new LinkedHashMap<>()).put(c.resource(),entry.remaining);
                limits.computeIfAbsent(c.backingId(),key->new LinkedHashMap<>()).put(c.resource(),entry.limit);
                distances.merge(c.backingId(),entry.distance,Math::min);
            }
            return amounts.entrySet().stream().map(e->new Reservoir(e.getKey(),distances.get(e.getKey()),
                e.getValue(),limits.get(e.getKey()))).toList();
        }
        public Optional<Source> resolve(Allocation allocation) {
            if(!active()) return Optional.empty();
            var entry=entries.get(new Key(allocation.reservoirId(),allocation.resource()));
            if(entry==null || entry.failed) return Optional.empty();
            return Optional.of(new Source() {
                private boolean permitted(long n) {
                    return active() && !entry.failed && n>0 && n<=entry.remaining && n<=entry.limit;
                }
                public long available(long n) {
                    if(!permitted(n)) return 0;
                    try {
                        long measured=entry.candidate.source().available(n);
                        if(measured<0 || measured>n) throw new IllegalStateException("Invalid provider quote");
                        return active()?measured:0;
                    } catch(RuntimeException failure) { entry.failed=true; throw failure; }
                }
                public long debit(long n) {
                    if(!permitted(n)) return 0;
                    try {
                        long measured=entry.candidate.source().debit(n);
                        if(measured<0 || measured>n) throw new IllegalStateException("Invalid provider debit");
                        entry.remaining-=measured;
                        if(measured!=n) entry.failed=true;
                        else if(entry.candidate.refreshRequest()>0) entry.refresh=true;
                        return measured;
                    } catch(RuntimeException uncertain) { entry.failed=true; throw uncertain; }
                }
            });
        }
    }

    /** Reusable environment; discovery is lazy and shared, never performed for free-only or idle work. */
    public static ProducerRuntime.Environment environment(
            Function<ProducerTopology.Channel,Optional<ProducerRuntime.Job>> jobs,
            Supplier<Cycle> discover,BooleanSupplier live) {
        return environment(jobs,discover,live,Map.of());
    }
    static ProducerRuntime.Environment environment(
            Function<ProducerTopology.Channel,Optional<ProducerRuntime.Job>> jobs,
            Supplier<Cycle> discover,BooleanSupplier live,Map<ResourceKey,Long> divisors) {
        return new ProducerRuntime.Environment() {
            public Map<ResourceKey,Long> repairDivisors() { return divisors; }
            private Cycle cycle;
            private boolean boundary;
            public Optional<ProducerRuntime.Job> job(ProducerTopology.Channel channel) { return jobs.apply(channel); }
            public boolean live() { return live.getAsBoolean(); }
            public void beginBoundary() { endBoundary(); boundary=true; }
            public void endBoundary() {
                boundary=false;
                if(cycle!=null) cycle.close();
                cycle=null;
            }
            public List<Reservoir> reservoirs(ProducerTopology.Channel channel,ProducerRuntime.Job job) {
                if(!boundary || !live() || !requiresResources(job)) return List.of();
                if(cycle==null) cycle=Objects.requireNonNull(discover.get());
                return cycle.reservoirs();
            }
            public List<Reservoir> afterPayment(List<Reservoir> previous,Plan plan) {
                return cycle==null?ProducerRuntime.afterPayment(previous,plan):cycle.reservoirs();
            }
            public Resolver resolver(ProducerTopology.Channel channel) {
                return allocation->boundary && cycle!=null?cycle.resolve(allocation):Optional.empty();
            }
        };
    }

    private static boolean requiresResources(ProducerRuntime.Job job) {
        return job.recipe().paymentOptions().stream().anyMatch(g->!g.requirements().isEmpty())
            || job.attemptCosts().values().stream().anyMatch(a->!a.operatingCosts().isEmpty()
                || (a.wear().damagePoints()>0 && !a.wear().costPerPoint().isEmpty()));
    }
}
