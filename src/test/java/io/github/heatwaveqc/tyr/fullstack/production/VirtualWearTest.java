package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;

class VirtualWearTest {
    private static final ResourceKey MANA = new ResourceKey("botania:mana");
    private static final Outcome STONE = new Outcome("minecraft:stone", 1, 1);
    private static final ProductionRecipe RECIPE = new ProductionRecipe(List.of(STONE),
        List.of(new PaymentGroup(List.of(new Requirement(MANA, 10)))));

    @Test void integerChargesMatchNativeUnbreakingDistribution() {
        var wear = new VirtualWear(1, 6, Map.of(MANA, 120L));
        var random = new Random(77);
        long total = 0;
        for (int i = 0; i < 70000; i++) {
            long cost = wear.rollCosts(random).getOrDefault(MANA, 0L);
            assertTrue(cost == 0 || cost == 120);
            total += cost;
        }
        assertTrue(total > 1_150_000 && total < 1_250_000, "total: " + total);
        assertEquals(Map.of(MANA, 240L), new VirtualWear(2, 0, Map.of(MANA, 120L)).rollCosts(random));
        assertEquals(Map.of(), VirtualWear.mining(1, 0, false, 2, Map.of(MANA, 120L)).rollCosts(random));
        assertEquals(Map.of(), VirtualWear.mining(1, 0, true, 0, Map.of(MANA, 120L)).rollCosts(random));
    }

    @Test void wearIsBoundToPlanAndCombinedWithFixedCosts() {
        var wear = new VirtualWear(1, 3, Map.of(MANA, 120L));
        var stores = List.of(new Reservoir("pool", 1, Map.of(MANA, 150L)));
        var random = new Random(8);
        for (int i = 0; i < 100; i++) {
            var p = plan(RECIPE, stores, Map.of(MANA, 20L), wear, output -> true, random).orElseThrow();
            var allocation = p.allocations().getFirst();
            assertEquals(150, allocation.required());
            assertTrue(allocation.debit() == 30 || allocation.debit() == 150);
            assertTrue(stillAvailable(p, stores, output -> true));
            assertEquals(allocation, p.allocations().getFirst());
        }
    }

    @Test void insufficientWorstCaseFundsDoNotRollOrProduce() {
        var random = new Random(9);
        var wear = new VirtualWear(1, 3, Map.of(MANA, 120L));
        var stores = List.of(new Reservoir("pool", 1, Map.of(MANA, 129L)));
        assertTrue(plan(RECIPE, stores, Map.of(), wear, output -> true, random).isEmpty());
        assertEquals(new Random(9).nextLong(), random.nextLong());
        assertThrows(ArithmeticException.class, () -> new VirtualWear(2, 0, Map.of(MANA, Long.MAX_VALUE)));
    }
}
