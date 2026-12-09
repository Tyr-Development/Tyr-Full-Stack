package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable, registry-keyed output and payment portion of a production recipe. */
public record ProductionRecipe(List<Outcome> outputs, List<PaymentGroup> paymentOptions) {
    public static final int CERTAIN = 1_000_000;

    public ProductionRecipe {
        outputs = List.copyOf(outputs);
        paymentOptions = List.copyOf(paymentOptions);
        if (outputs.isEmpty() || outputs.size() > 64 || paymentOptions.isEmpty() || paymentOptions.size() > 64)
            throw new IllegalArgumentException("A recipe needs 1–64 outcomes and payment options");
        Set<String> items = new HashSet<>();
        long total = 0;
        for (Outcome output : outputs) {
            if (!items.add(output.item())) throw new IllegalArgumentException("Duplicate outcome item");
            total = Math.addExact(total, output.weight());
        }
        for (PaymentGroup group : paymentOptions) {
            for (Requirement requirement : group.requirements()) {
                if (!items.containsAll(requirement.outcomeChances().keySet()))
                    throw new IllegalArgumentException("Unknown outcome in consumption override");
            }
        }
    }

    /** Resource identity includes its adapter and optional native variant; never an exchange rate. */
    public record ResourceKey(String id) {
        public ResourceKey {
            Objects.requireNonNull(id);
            if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+(?::[a-z0-9_./-]+)?"))
                throw new IllegalArgumentException("Invalid resource key: " + id);
        }
    }

    /** Mutually exclusive result, with a positive integral weight. */
    public record Outcome(String item, int count, long weight) {
        public Outcome {
            Objects.requireNonNull(item);
            if (!item.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || count < 1 || count > 64 || weight < 1)
                throw new IllegalArgumentException("Invalid production outcome");
        }
    }

    /** All requirements are necessary; an explicitly empty group is free. */
    public record PaymentGroup(List<Requirement> requirements) {
        public PaymentGroup {
            requirements = List.copyOf(requirements);
            if (requirements.size() > 32) throw new IllegalArgumentException("Too many requirements");
            Set<ResourceKey> keys = new HashSet<>();
            for (Requirement requirement : requirements)
                if (!keys.add(requirement.resource()))
                    throw new IllegalArgumentException("Duplicate resource in payment group");
        }
    }

    /** Native amount must be present even when its independent consumption roll is zero. */
    public record Requirement(ResourceKey resource, long amount, int chance,
                              Map<String, Integer> outcomeChances) {
        public Requirement {
            Objects.requireNonNull(resource);
            if (amount <= 0) throw new IllegalArgumentException("Required amount must be positive");
            validateChance(chance);
            outcomeChances = Map.copyOf(outcomeChances);
            outcomeChances.values().forEach(ProductionRecipe::validateChance);
        }

        public Requirement(ResourceKey resource, long amount) {
            this(resource, amount, CERTAIN, Map.of());
        }

        public int chanceFor(Outcome outcome) {
            return outcomeChances.getOrDefault(outcome.item(), chance);
        }
    }

    private static void validateChance(int chance) {
        if (chance < 0 || chance > CERTAIN) throw new IllegalArgumentException("Invalid consumption chance");
    }
}
