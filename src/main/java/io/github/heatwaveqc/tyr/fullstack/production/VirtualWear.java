package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.random.RandomGenerator;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Standard non-armor Unbreaking rolls, independent of how actual wear is settled. */
public record VirtualWear(int damagePoints, int unbreaking, Map<ResourceKey, Long> costPerPoint) {
    public static final VirtualWear NONE = new VirtualWear(0, 0, Map.of());

    public VirtualWear {
        if (damagePoints < 0 || damagePoints > 64 || unbreaking < 0)
            throw new IllegalArgumentException("Invalid wear");
        costPerPoint = Map.copyOf(costPerPoint);
        if (costPerPoint.values().stream().anyMatch(value -> value <= 0))
            throw new IllegalArgumentException("Wear prices must be positive or absent");
        for (long price : costPerPoint.values()) Math.multiplyExact(price, damagePoints);
    }

    public static VirtualWear mining(int damagePoints, int unbreaking, boolean damageable,
                                     double hardness, Map<ResourceKey, Long> costPerPoint) {
        var expected = MiningWork.expectedWear(damagePoints, unbreaking, damageable, hardness);
        return new VirtualWear(expected.numerator(), unbreaking, costPerPoint);
    }

    public Map<ResourceKey, Long> maximumCosts() {
        return costs(damagePoints);
    }

    public Map<ResourceKey, Long> rollCosts(RandomGenerator random) {
        Objects.requireNonNull(random);
        if (damagePoints == 0 || costPerPoint.isEmpty()) return Map.of();
        return costs(rollDamage(random));
    }

    public int rollDamage(RandomGenerator random) {
        Objects.requireNonNull(random);
        if (unbreaking == 0) return damagePoints;
        int loss = 0;
        for (int point = 0; point < damagePoints; point++)
            if (random.nextLong((long) unbreaking + 1) == 0) loss++;
        return loss;
    }

    private Map<ResourceKey, Long> costs(int loss) {
        if (loss == 0) return Map.of();
        var result = new LinkedHashMap<ResourceKey, Long>();
        costPerPoint.forEach((resource, price) -> result.put(resource, Math.multiplyExact(price, loss)));
        return Map.copyOf(result);
    }
}
