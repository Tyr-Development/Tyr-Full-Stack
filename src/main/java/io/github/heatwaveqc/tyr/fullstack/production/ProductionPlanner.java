package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;

/**
 * Pure one-production-unit planner. Snapshots are authorized, extractable amounts, not live handles.
 * A plan is a pending outcome and debit intent, never evidence of payment or permission to emit output.
 */
public final class ProductionPlanner {
    private ProductionPlanner() {}

    /** Stable backing identity (aliases must be collapsed by the caller), distance and native balances. */
    public record Reservoir(String id, long distanceSquared, Map<ResourceKey, Long> available,
                            Map<ResourceKey,Long> transferLimits) {
        public Reservoir(String id,long distanceSquared,Map<ResourceKey,Long> available) {
            this(id,distanceSquared,available,Map.of());
        }
        public long usable(ResourceKey key) {
            return Math.min(available.getOrDefault(key,0L),transferLimits.getOrDefault(key,Long.MAX_VALUE));
        }
        public Reservoir {
            Objects.requireNonNull(id);
            if (id.isBlank() || distanceSquared < 0) throw new IllegalArgumentException("Invalid reservoir");
            available = Map.copyOf(available);
            transferLimits=Map.copyOf(transferLimits);
            if (!available.keySet().containsAll(transferLimits.keySet())
                || transferLimits.values().stream().anyMatch(value->value<0)
                || available.values().stream().anyMatch(value -> value < 0))
                throw new IllegalArgumentException("Negative available balance");
        }
    }

    /** Required presence and actual debit for one distinct resource at one reservoir. */
    public record Allocation(String reservoirId, ResourceKey resource, long required, long debit) {
        public Allocation {
            Objects.requireNonNull(reservoirId);
            Objects.requireNonNull(resource);
            if (reservoirId.isBlank() || required <= 0 || debit < 0 || debit > required)
                throw new IllegalArgumentException("Invalid allocation");
        }
    }

    /** Bound outcome and independent rolls for a synchronous attempt; never reroll it. */
    public record Plan(int optionIndex, Outcome outcome, List<Allocation> allocations,int physicalDamage) {
        public Plan(int optionIndex,Outcome outcome,List<Allocation> allocations) {
            this(optionIndex,outcome,allocations,0);
        }
        public Plan {
            if(physicalDamage<0 || physicalDamage>64) throw new IllegalArgumentException("Invalid physical wear");
            if (optionIndex < 0) throw new IllegalArgumentException("Invalid payment option");
            Objects.requireNonNull(outcome);
            allocations = List.copyOf(allocations);
            var unique = new LinkedHashMap<String,Set<ResourceKey>>();
            for (Allocation allocation : allocations)
                if (!unique.computeIfAbsent(allocation.reservoirId(),id->new HashSet<>()).add(allocation.resource()))
                    throw new IllegalArgumentException("Duplicate backing resource allocation");
        }
    }

    /** Per-outcome operating quote. A failed harvest consumes the selected wear but yields no item. */
    public record AttemptCost(boolean yields,boolean attemptable,Map<ResourceKey,Long> operatingCosts,VirtualWear wear) {
        public AttemptCost(boolean yields,Map<ResourceKey,Long> operatingCosts,VirtualWear wear) {
            this(yields,true,operatingCosts,wear);
        }
        public AttemptCost {
            if (yields && !attemptable) throw new IllegalArgumentException("Successful harvest must be attemptable");
            operatingCosts=Map.copyOf(operatingCosts);
            Objects.requireNonNull(wear);
            if (operatingCosts.values().stream().anyMatch(v->v<=0))
                throw new IllegalArgumentException("Invalid operating costs");
        }
    }

    static Map<String,AttemptCost> uniformCosts(ProductionRecipe recipe,Map<ResourceKey,Long> operatingCosts,VirtualWear wear) {
        var result=new LinkedHashMap<String,AttemptCost>();
        for (var output:recipe.outputs()) result.put(output.item(),new AttemptCost(true,operatingCosts,wear));
        return Map.copyOf(result);
    }

    private record Need(ResourceKey resource, long baseAmount, long operatingAmount, Requirement requirement) {
        long total() { return Math.addExact(baseAmount, operatingAmount); }
    }

    /**
     * Select the first feasible configured option, then nearest authorized reservoir for each resource.
     * Each resource must be fully available in one reservoir; no partial debits or currency conversion.
     * Operating costs are already quoted in exact native units by a separate tool policy.
     * All possible outputs must fit before random selection, avoiding capacity-biased rare outcomes.
     */
    public static Optional<Plan> plan(ProductionRecipe recipe, List<Reservoir> reservoirs,
                                      Map<ResourceKey, Long> operatingCosts,
                                      Predicate<Outcome> outputFits, RandomGenerator random) {
        return plan(recipe, reservoirs, operatingCosts, VirtualWear.NONE, outputFits, random);
    }

    /** Full potential wear is preflighted before binding any random result. */
    public static Optional<Plan> plan(ProductionRecipe recipe, List<Reservoir> reservoirs,
                                      Map<ResourceKey, Long> operatingCosts, VirtualWear wear,
                                      Predicate<Outcome> outputFits, RandomGenerator random) {
        return planAttempts(recipe,reservoirs,uniformCosts(recipe,operatingCosts,wear),outputFits,random);
    }

    public static Optional<Plan> planAttempts(ProductionRecipe recipe,List<Reservoir> reservoirs,
                                      Map<String,AttemptCost> attempts,Predicate<Outcome> outputFits,RandomGenerator random) {
        return planAttempts(recipe,reservoirs,attempts,outputFits,random,false);
    }

    public static Optional<Plan> planAttempts(ProductionRecipe recipe,List<Reservoir> reservoirs,
            Map<String,AttemptCost> attempts,Predicate<Outcome> outputFits,RandomGenerator random,boolean physicalFallback) {
        Objects.requireNonNull(recipe);
        Objects.requireNonNull(outputFits);
        Objects.requireNonNull(random);
        if (!attempts.keySet().equals(recipe.outputs().stream().map(Outcome::item)
                .collect(java.util.stream.Collectors.toSet())))
            throw new IllegalArgumentException("Missing outcome attempt costs");
        if(!physicalFallback && attempts.values().stream().anyMatch(a->a.wear().damagePoints()>0 && a.wear().costPerPoint().isEmpty()))
            return Optional.empty();
        var sorted=ordered(reservoirs);
        var costs=new LinkedHashMap<ResourceKey,Long>();
        for(var attempt:attempts.values())
            maximumCosts(attempt.operatingCosts(),physicalFallback?VirtualWear.NONE:attempt.wear()).forEach((key,value)->costs.merge(key,value,Math::max));
        if (!recipe.outputs().stream().allMatch(outputFits)) return Optional.empty();

        for (int i = 0; i < recipe.paymentOptions().size(); i++) {
            var needs = needs(recipe.paymentOptions().get(i), costs);
            var selected = select(needs,sorted);
            if (selected.size() != needs.size()) continue;

            Outcome outcome = chooseOutcome(recipe.outputs(), random);
            var attempt=attempts.get(outcome.item());
            // Preflight all possible costs before random selection; pay only the selected attempt.
            needs=needs(recipe.paymentOptions().get(i),maximumCosts(attempt.operatingCosts(),physicalFallback?VirtualWear.NONE:attempt.wear()));
            selected=select(needs,sorted);
            var actualOperating = new LinkedHashMap<>(attempt.operatingCosts());
            if(!physicalFallback) attempt.wear().rollCosts(random).forEach((key, value) -> actualOperating.merge(key, value, Math::addExact));
            var allocations = new ArrayList<Allocation>();
            for (int j = 0; j < needs.size(); j++) {
                Need need = needs.get(j);
                int chance = need.requirement() == null ? 0 : need.requirement().chanceFor(outcome);
                boolean consume = chance == CERTAIN || (chance > 0 && random.nextInt(CERTAIN) < chance);
                long debit = Math.addExact(actualOperating.getOrDefault(need.resource(), 0L), consume ? need.baseAmount() : 0);
                allocations.add(new Allocation(selected.get(j).id(), need.resource(), need.total(), debit));
            }
            int damage=physicalFallback?attempt.wear().rollDamage(random):0;
            if(damage>0) damage=coverWear(allocations,sorted,attempt.wear().costPerPoint(),damage);
            return Optional.of(new Plan(i, outcome, allocations,damage));
        }
        return Optional.empty();
    }

    /** Repair rates are alternatives. Reserve mandatory presence first; buy whole wear points
     * from nearest eligible sources, without combining fractional remainders.
     * Unfunded points become physical damage, never a second random roll.
     */
    private static int coverWear(List<Allocation> allocations,List<Reservoir> sorted,Map<ResourceKey,Long> rates,int damage) {
        var keys=rates.keySet().stream().sorted(Comparator.comparing(ResourceKey::id)).toList();
        for(var source:sorted) for(var key:keys) {
            int existing=-1;
            for(int i=0;i<allocations.size();i++)
                if(allocations.get(i).resource().equals(key) && allocations.get(i).reservoirId().equals(source.id())) { existing=i; break; }
            var prior=existing<0?null:allocations.get(existing);
            long reserved=prior==null?0:prior.required();
            long available=source.usable(key);
            long rate=rates.get(key);
            int points=(int)Math.min(damage,Math.max(0,available-reserved)/rate);
            if(points==0) continue;
            long repair=Math.multiplyExact(rate,points);
            var combined=new Allocation(source.id(),key,Math.addExact(reserved,repair),
                Math.addExact(prior==null?0:prior.debit(),repair));
            if(existing<0) allocations.add(combined); else allocations.set(existing,combined);
            damage-=points;
            if(damage==0) return 0;
        }
        return damage;
    }

    /** Exact same deterministic funding/output preflight as plan(), without drawing randomness. */
    public static boolean canPlan(ProductionRecipe recipe, List<Reservoir> reservoirs,
                                  Map<ResourceKey,Long> operatingCosts, VirtualWear wear,
                                  Predicate<Outcome> outputFits) {
        if(wear.damagePoints()>0 && wear.costPerPoint().isEmpty()) return false;
        var sorted=ordered(reservoirs);
        var costs=maximumCosts(Map.copyOf(operatingCosts),wear);
        if (!recipe.outputs().stream().allMatch(outputFits)) return false;
        for (var group:recipe.paymentOptions()) {
            var needs=needs(group,costs);
            if (select(needs,sorted).size()==needs.size()) return true;
        }
        return false;
    }

    private static Map<ResourceKey,Long> maximumCosts(Map<ResourceKey,Long> fixedCosts, VirtualWear wear) {
        if (fixedCosts.values().stream().anyMatch(value -> value <= 0))
            throw new IllegalArgumentException("Operating costs must be positive or absent");
        var costs=new LinkedHashMap<>(fixedCosts);
        wear.maximumCosts().forEach((key,value)->costs.merge(key,value,Math::addExact));
        return costs;
    }

    private static List<Reservoir> select(List<Need> needs,List<Reservoir> sorted) {
        var selected=new ArrayList<Reservoir>();
        for (Need need:needs) {
            var source=sorted.stream()
                .filter(reservoir->reservoir.usable(need.resource())>=need.total()).findFirst();
            if (source.isEmpty()) break;
            selected.add(source.orElseThrow());
        }
        return selected;
    }

    /** Revalidate a pending plan against fresh availability and output space without drawing randomness. */
    public static boolean stillAvailable(Plan plan, List<Reservoir> reservoirs, Predicate<Outcome> outputFits) {
        var byId = new LinkedHashMap<String, Reservoir>();
        ordered(reservoirs).forEach(reservoir -> byId.put(reservoir.id(), reservoir));
        if (!outputFits.test(plan.outcome())) return false;
        for (Allocation allocation : plan.allocations()) {
            Reservoir reservoir = byId.get(allocation.reservoirId());
            if (reservoir == null || reservoir.usable(allocation.resource()) < allocation.required())
                return false;
        }
        return true;
    }

    private static List<Reservoir> ordered(List<Reservoir> reservoirs) {
        var snapshot = List.copyOf(reservoirs);
        var ids = new HashSet<String>();
        for (Reservoir reservoir : snapshot)
            if (!ids.add(reservoir.id())) throw new IllegalArgumentException("Duplicate backing reservoir");
        return snapshot.stream().sorted(Comparator.comparingLong(Reservoir::distanceSquared)
            .thenComparing(Reservoir::id)).toList();
    }

    private static List<Need> needs(PaymentGroup group, Map<ResourceKey, Long> operatingCosts) {
        var needs = new LinkedHashMap<ResourceKey, Need>();
        for (Requirement requirement : group.requirements()) {
            needs.put(requirement.resource(), new Need(requirement.resource(), requirement.amount(),
                operatingCosts.getOrDefault(requirement.resource(), 0L), requirement));
        }
        operatingCosts.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceKey::id)))
            .forEach(entry -> needs.putIfAbsent(entry.getKey(), new Need(entry.getKey(), 0, entry.getValue(), null)));
        return List.copyOf(needs.values());
    }

    private static Outcome chooseOutcome(List<Outcome> outputs, RandomGenerator random) {
        if (outputs.size() == 1) return outputs.getFirst();
        long total = 0;
        for (Outcome outcome : outputs) total = Math.addExact(total, outcome.weight());
        return outcomeAt(outputs,random.nextLong(total));
    }

    /** Resolve one already-bounded uniform roll, shared with native world reactions. */
    static Outcome outcomeAt(List<Outcome> outputs,long roll) {
        if(roll<0) throw new IllegalArgumentException("Negative weighted roll");
        for (Outcome outcome : outputs) {
            if (roll < outcome.weight()) return outcome;
            roll -= outcome.weight();
        }
        throw new IllegalStateException("Weighted roll outside validated range");
    }
}
