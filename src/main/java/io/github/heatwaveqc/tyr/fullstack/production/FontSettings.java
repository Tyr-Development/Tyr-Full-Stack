package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonObject;
import java.util.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Server datapack settings. Decimal prices are represented by exact integer ratios. */
public record FontSettings(int interval,Map<ResourceKey,Long> prices,Map<ResourceKey,Long> divisors) {
    public FontSettings {
        prices=Map.copyOf(prices);
        divisors=Map.copyOf(divisors);
        if(interval<1 || interval>ProducerCycle.MAX_INTERVAL || prices.isEmpty() || prices.size()>64
                || !prices.keySet().containsAll(divisors.keySet())
                || prices.values().stream().anyMatch(n->n<1 || n>Integer.MAX_VALUE)
                || divisors.values().stream().anyMatch(n->n<1 || n>1_000_000))
            throw new IllegalArgumentException("Invalid Font interval or repair price");
    }

    static FontSettings decode(JsonObject data) {
        if(!data.keySet().equals(Set.of("interval_ticks","repair")))
            throw new IllegalArgumentException("Expected interval_ticks and repair");
        var prices=new LinkedHashMap<ResourceKey,Long>();
        var divisors=new LinkedHashMap<ResourceKey,Long>();
        for(var entry:data.getAsJsonObject("repair").entrySet()) {
            var key=new ResourceKey(entry.getKey());
            var number=entry.getValue().getAsJsonPrimitive();
            if(!number.isNumber()) throw new IllegalArgumentException("Expected numeric repair price");
            var decimal=number.getAsBigDecimal().stripTrailingZeros();
            int scale=Math.max(0,decimal.scale());
            if(scale>6 || decimal.scale() < -10) throw new IllegalArgumentException("Repair price out of range");
            prices.put(key,decimal.movePointRight(scale).longValueExact());
            if(scale>0) divisors.put(key,java.math.BigInteger.TEN.pow(scale).longValueExact());
        }
        return new FontSettings(data.get("interval_ticks").getAsBigDecimal().intValueExact(),prices,divisors);
    }
}
