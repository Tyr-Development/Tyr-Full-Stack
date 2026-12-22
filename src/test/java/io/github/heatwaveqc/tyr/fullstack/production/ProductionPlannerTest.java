package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;
import static org.junit.jupiter.api.Assertions.*;

class ProductionPlannerTest {
    private static final ResourceKey LAVA = new ResourceKey("fluid:minecraft:lava");
    private static final ResourceKey STARLIGHT = new ResourceKey("fluid:astralsorcery:liquid_starlight");
    private static final ResourceKey MANA = new ResourceKey("botania:mana");
    private static final ResourceKey FE = new ResourceKey("neoforge:fe");
    private static final Outcome SAND = new Outcome("minecraft:sand", 1, 98);
    private static final Outcome SHALE = new Outcome("astralsorcery:aquamarine_shale", 1, 2);

    private static Reservoir storage(String id, long distance, ResourceKey resource, long amount) {
        return new Reservoir(id, distance, Map.of(resource, amount));
    }
    private static PaymentGroup group(Requirement... requirements) {
        return new PaymentGroup(List.of(requirements));
    }
    private static ProductionRecipe recipe(PaymentGroup... groups) {
        return new ProductionRecipe(List.of(SAND), List.of(groups));
    }
    private static Plan quote(ProductionRecipe recipe, Reservoir... reservoirs) {
        return plan(recipe, List.of(reservoirs), Map.of(), output -> true, new Random(1)).orElseThrow();
    }

    @Test void compoundGroupRequiresEveryResourceAndFallsBack() {
        var recipe = recipe(group(new Requirement(LAVA, 6), new Requirement(STARLIGHT, 6)),
            group(new Requirement(MANA, 1000)));
        var lava = storage("lava", 1, LAVA, 100);
        var fallback = quote(recipe, lava, storage("pool", 4, MANA, 1000));
        assertEquals(1, fallback.optionIndex());
        assertEquals(List.of(new Allocation("pool", MANA, 1000, 1000)), fallback.allocations());
        var preferred = quote(recipe, lava, storage("chalice", 4, STARLIGHT, 6),
            storage("pool", 1, MANA, 5000));
        assertEquals(0, preferred.optionIndex());
        assertEquals(2, preferred.allocations().size());
        assertTrue(plan(recipe, List.of(lava), Map.of(), output -> true, new Random(1)).isEmpty());
    }

    @Test void nearestWholeUnitAndStableTieBreakWithoutCombiningRemainders() {
        var recipe = recipe(group(new Requirement(MANA, 10)));
        var a = storage("a", 4, MANA, 10);
        var b = storage("b", 4, MANA, 30);
        var near = storage("near", 1, MANA, 9);
        assertEquals("a", quote(recipe, b, near, a).allocations().getFirst().reservoirId());
        assertTrue(plan(recipe, List.of(near, storage("other", 2, MANA, 9)), Map.of(),
            output -> true, new Random(1)).isEmpty());
    }

    @Test void zeroChanceRequiresPresenceAndChargesOnlyOperatingCost() {
        var recipe = recipe(group(new Requirement(MANA, 10, 0, Map.of())));
        var pool = storage("pool", 1, MANA, 12);
        var plan = plan(recipe, List.of(pool), Map.of(MANA, 2L), output -> true, new Random(1)).orElseThrow();
        assertEquals(new Allocation("pool", MANA, 12, 2), plan.allocations().getFirst());
        assertFalse(stillAvailable(plan, List.of(storage("pool", 1, MANA, 11)), output -> true));
        assertTrue(stillAvailable(plan, List.of(pool), output -> true));
        assertFalse(stillAvailable(plan, List.of(pool), output -> false));
        assertTrue(plan(recipe, List.of(), Map.of(), output -> true, new Random(1)).isEmpty());
    }

    @Test void freeBaseDoesNotSilentlyWaiveToolOperatingCost() {
        var recipe = recipe(group());
        assertTrue(quote(recipe).allocations().isEmpty());
        assertTrue(plan(recipe, List.of(), Map.of(FE, 50L), output -> true, new Random(1)).isEmpty());
        var paid = plan(recipe, List.of(storage("battery", 1, FE, 50)), Map.of(FE, 50L),
            output -> true, new Random(1)).orElseThrow();
        assertEquals(new Allocation("battery", FE, 50, 50), paid.allocations().getFirst());
    }

    @Test void independentRollsAndOutcomeOverrides() {
        var recipe = new ProductionRecipe(List.of(SAND, SHALE), List.of(group(
            new Requirement(LAVA, 6, 0, Map.of(SHALE.item(), CERTAIN)),
            new Requirement(STARLIGHT, 6, CERTAIN, Map.of(SHALE.item(), 0)))));
        var stores = List.of(storage("lava", 1, LAVA, 6), storage("light", 1, STARLIGHT, 6));
        int shale = 0;
        var random = new Random(123);
        for (int i = 0; i < 10000; i++) {
            var plan = plan(recipe, stores, Map.of(), output -> true, random).orElseThrow();
            boolean rare = plan.outcome().equals(SHALE);
            if (rare) shale++;
            assertEquals(rare ? 6 : 0, plan.allocations().get(0).debit());
            assertEquals(rare ? 0 : 6, plan.allocations().get(1).debit());
        }
        assertTrue(shale > 150 && shale < 250, "Weighted output count: " + shale);
        var probabilistic = recipe(group(new Requirement(LAVA, 6, 500000, Map.of()),
            new Requirement(STARLIGHT, 6, 500000, Map.of())));
        int[] combinations = new int[4];
        for (int i = 0; i < 10000; i++) {
            var p = plan(probabilistic, stores, Map.of(), output -> true, random).orElseThrow();
            combinations[(p.allocations().get(0).debit() > 0 ? 1 : 0)
                + (p.allocations().get(1).debit() > 0 ? 2 : 0)]++;
        }
        for (int count : combinations) assertTrue(count > 2200 && count < 2800);
    }

    @Test void noRandomRollWhenOutputBlockedOrUnfunded() {
        var recipe = new ProductionRecipe(List.of(SAND, SHALE), List.of(group(new Requirement(MANA, 10))));
        var random = new Random(321);
        assertTrue(plan(recipe, List.of(storage("pool", 1, MANA, 10)), Map.of(),
            outcome -> !outcome.equals(SHALE), random).isEmpty());
        assertTrue(plan(recipe, List.of(), Map.of(), output -> true, random).isEmpty());
        assertEquals(new Random(321).nextLong(), random.nextLong());
    }

    @Test void rejectDuplicateBackingIdentityAndOverflow() {
        var recipe = recipe(group(new Requirement(MANA, Long.MAX_VALUE)));
        var pool = storage("pool", 1, MANA, Long.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> quote(recipe, pool, pool));
        assertThrows(ArithmeticException.class, () -> plan(recipe, List.of(pool), Map.of(MANA, 1L),
            output -> true, new Random(1)));
        assertThrows(IllegalArgumentException.class, () -> group(new Requirement(MANA, 1), new Requirement(MANA, 1)));
    }

    @Test void decodeDataOnlyAlternativeRecipesAndRejectInvalidData() {
        var json = JsonParser.parseString("""
            {"outputs":[{"item":"minecraft:sand","weight":98},{"item":"astralsorcery:aquamarine_shale","weight":2}],
            "payment_options":[{"requirements":[
              {"resource":"fluid:minecraft:lava","amount":6,"consumption_chance":0.15,
               "outcome_chances":{"astralsorcery:aquamarine_shale":0.5}},
              {"resource":"fluid:astralsorcery:liquid_starlight","amount":6,"consumption_chance":0.15,
               "outcome_chances":{"astralsorcery:aquamarine_shale":0.5}}]},
              {"requirements":[{"resource":"botania:mana","amount":1000}]}]}
            """).getAsJsonObject();
        var recipe = ProductionRecipeJson.decode(json);
        assertEquals(150000, recipe.paymentOptions().getFirst().requirements().getFirst().chanceFor(SAND));
        assertEquals(500000, recipe.paymentOptions().getFirst().requirements().getFirst().chanceFor(SHALE));
        assertEquals(CERTAIN, recipe.paymentOptions().get(1).requirements().getFirst().chance());
        var alternate = ProductionRecipeJson.decode(JsonParser.parseString("""
            {"outputs":[{"item":"minecraft:iron_ingot","weight":1}],
            "payment_options":[{"requirements":[{"resource":"neoforge:fe","amount":200},
              {"resource":"fluid:minecraft:water","amount":50}]}]}
            """).getAsJsonObject());
        var produced = quote(alternate, storage("battery", 1, FE, 200),
            storage("water", 4, new ResourceKey("fluid:minecraft:water"), 50));
        assertEquals("minecraft:iron_ingot", produced.outcome().item());
        json.addProperty("typo", true);
        assertThrows(IllegalArgumentException.class, () -> ProductionRecipeJson.decode(json));
        assertThrows(IllegalArgumentException.class, () -> new Requirement(MANA, 1, CERTAIN + 1, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> recipe(group(new Requirement(MANA, 1, 0,
            Map.of("minecraft:dirt", 1)))));
        assertThrows(IllegalArgumentException.class, () -> new ProductionRecipe(List.of(SAND), List.of()));
    }
    @Test void weightedFailedHarvestDoesNotChangeDistributionOrChargeOtherOutcomes() {
        var reaction=new ProductionRecipe(List.of(SAND,SHALE),List.of(group()));
        var attempts=Map.of(SAND.item(),new AttemptCost(true,Map.of(),VirtualWear.NONE),
            SHALE.item(),new AttemptCost(false,Map.of(),new VirtualWear(1,0,Map.of(FE,3L))));
        var supply=List.of(storage("battery",1,FE,100));
        var rng=new Random(81);
        int failures=0;
        for(int n=0;n<10000;n++) {
            var plan=planAttempts(reaction,supply,attempts,o->true,rng).orElseThrow();
            if(plan.outcome().equals(SHALE)) {
                failures++;
                assertEquals(List.of(new Allocation("battery",FE,3,3)),plan.allocations());
            } else assertTrue(plan.allocations().isEmpty());
        }
        assertTrue(failures>150 && failures<250);
        assertTrue(planAttempts(reaction,List.of(),attempts,o->true,new Random(81)).isEmpty());
    }
    @Test void physicalFallbackReservesBaseAndBuysOnlyWholeWearPoints() {
        var recipe=recipe(group(new Requirement(MANA,6)));
        var attempts=Map.of(SAND.item(),new AttemptCost(true,Map.of(),new VirtualWear(3,0,Map.of(MANA,4L))));
        var supply=List.of(storage("pool",0,MANA,15));
        var plan=planAttempts(recipe,supply,attempts,o->true,new Random(1),true).orElseThrow();
        assertEquals(1,plan.physicalDamage());
        assertEquals(List.of(new Allocation("pool",MANA,14,14)),plan.allocations());
        assertTrue(planAttempts(recipe,supply,attempts,o->true,new Random(1)).isEmpty());
        assertTrue(planAttempts(recipe,List.of(),attempts,o->true,new Random(1),true).isEmpty());
    }

    @Test void physicalWearWorksWithoutRepairPriceButDoesNotWaiveBaseCost() {
        var attempts=Map.of(SAND.item(),new AttemptCost(true,Map.of(),new VirtualWear(2,0,Map.of())));
        assertEquals(2,planAttempts(recipe(group()),List.of(),attempts,o->true,new Random(1),true).orElseThrow().physicalDamage());
        assertTrue(planAttempts(recipe(group()),List.of(),attempts,o->true,new Random(1),false).isEmpty());
        assertTrue(planAttempts(recipe(group(new Requirement(FE,1))),List.of(),attempts,o->true,new Random(1),true).isEmpty());
    }
    @Test void repairPointsUseMultipleWholeSourcesWithoutCombiningRemainders() {
        var attempts=Map.of(SAND.item(),new AttemptCost(true,Map.of(),new VirtualWear(3,0,Map.of(MANA,4L))));
        var plan=planAttempts(recipe(group()),List.of(storage("near",1,MANA,5),
            storage("far",2,MANA,7),storage("remainder",3,MANA,3)),attempts,o->true,new Random(1),true).orElseThrow();
        assertEquals(1,plan.physicalDamage());
        assertEquals(List.of(new Allocation("near",MANA,4,4),new Allocation("far",MANA,4,4)),plan.allocations());
    }

    @Test void strictRepairChoosesNearestAffordableCurrencyAfterBaseReservation() {
        var wear=new VirtualWear(1,0,Map.of(FE,256L,MANA,120L));
        var recipe=recipe(group(new Requirement(MANA,6)));
        var stores=List.of(storage("far",3,FE,256),storage("near",1,MANA,125));
        assertTrue(canPlan(recipe,stores,Map.of(),wear,o->true));
        var p=plan(recipe,stores,Map.of(),wear,o->true,new Random(2)).orElseThrow();
        assertEquals(List.of(new Allocation("near",MANA,6,6),new Allocation("far",FE,256,256)),p.allocations());
        var near=List.of(storage("near",1,MANA,126),storage("far",3,FE,256));
        assertEquals(List.of(new Allocation("near",MANA,126,126)),
            plan(recipe,near,Map.of(),wear,o->true,new Random(2)).orElseThrow().allocations());
    }
    @Test void sharedRoundingUsesOnlyPaidPostUnbreakingDamageAndExpiresAtBoundary() {
        var liquid=StationaryFluidProvider.LIQUID_MANA;
        var batch=new RepairBatch(Map.of(liquid,25L));
        var costs=Map.of(SAND.item(),new AttemptCost(true,Map.of(),new VirtualWear(1,0,Map.of(liquid,3L))));
        var stores=List.of(storage("tank",1,liquid,1));
        var empty=List.<Reservoir>of();
        var rng=new Random(45);
        var recipe=recipe(group());
        // Abandoned quotes cannot pay future attempts.
        assertTrue(planAttempts(recipe,stores,costs,o->true,rng,false,batch).isPresent());
        assertTrue(planAttempts(recipe,empty,costs,o->true,rng,false,batch).isEmpty());
        long total=0;
        for(int point=1;point<=100;point++) {
            var plan=planAttempts(recipe,(point>1 && point<=8)?empty:stores,costs,o->true,rng,false,batch).orElseThrow();
            total+=plan.allocations().stream().mapToLong(Allocation::debit).sum();
            batch.paid();
            assertEquals(Math.ceilDiv(3*point,25),total);
        }
        var unbreaking=Map.of(SAND.item(),new AttemptCost(true,Map.of(),new VirtualWear(1,5,Map.of(liquid,3L))));
        var noLoss=new Random(4) { @Override public long nextLong(long bound) { return 1; } };
        var plan=planAttempts(recipe,stores,unbreaking,o->true,noLoss,false,batch).orElseThrow();
        assertEquals(0,plan.allocations().getFirst().debit());
        batch.paid();
        assertTrue(planAttempts(recipe,empty,costs,o->true,rng,false,batch).isEmpty());
        assertTrue(planAttempts(recipe,stores,costs,o->true,rng,false,batch).isPresent());
        batch.paid();
        assertTrue(planAttempts(recipe,empty,costs,o->true,rng,false,new RepairBatch(Map.of(liquid,25L))).isEmpty());
    }
}
