package io.github.heatwaveqc.tyr.fullstack.production;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.Channel;

/**
 * Bind a validated current match and independently authorized work quote into a runtime job.
 * Fingerprint is deterministic across save/restart, includes exact native input components and
 * all recipe/payment/work semantics, not object identity, hashCode or a reload counter.
 */
public final class ProducerJobFactory {
    private ProducerJobFactory() {}

    public static Optional<ProducerRuntime.Job> bind(ProducerDefinitions definitions,ResourceLocation topologyId,
            ProducerTopology layout,Channel channel,ProducerInventory inventory,ProducerRecipeDefinition expected,
            NativeMiningQuote work,Map<ResourceKey,Long> operatingCosts,HolderLookup.Provider registries) {
        if (!layout.equals(definitions.topologies().get(topologyId)) || !layout.channels().contains(channel))
            return Optional.empty();
        var match=definitions.recipes().match(topologyId,channel,inventory);
        if(match.isEmpty() || !match.orElseThrow().equals(expected)) return Optional.empty();
        var quotes=new LinkedHashMap<String,NativeMiningQuote>();
        for(var outcome:expected.production().outputs()) quotes.put(outcome.item(),work);
        return bindMatched(topologyId,layout,channel,inventory,expected,quotes,operatingCosts,registries);
    }

    /** Only a caller holding the single current catalog match may invoke this seam. */
    static Optional<ProducerRuntime.Job> bindMatched(ResourceLocation topologyId,ProducerTopology layout,
            Channel channel,ProducerInventory inventory,ProducerRecipeDefinition expected,
            Map<String,NativeMiningQuote> quotes,Map<ResourceKey,Long> operatingCosts,HolderLookup.Provider registries) {
        return bindMatched(topologyId,layout,channel,inventory,expected,quotes,operatingCosts,registries,expected.normalDrops());
    }

    static Optional<ProducerRuntime.Job> bindMatched(ResourceLocation topologyId,ProducerTopology layout,
            Channel channel,ProducerInventory inventory,ProducerRecipeDefinition expected,
            Map<String,NativeMiningQuote> quotes,Map<ResourceKey,Long> operatingCosts,HolderLookup.Provider registries,
            Map<String,String> harvestedItems) {
        var digest=new Fingerprint();
        digest.add(topologyId.toString());
        digest.add(channel.toString());
        digest.add(Boolean.toString(layout.physicalWearFallback()));
        digest.add(expected.id().toString());
        digest.add(Integer.toString(expected.priority()));
        for(var input:expected.sockets()) digest.add(input.toString());
        digest.add(expected.modifier().toString());
        digest.add(expected.tool().toString());
        var production=expected.production();
        digest.add(Integer.toString(production.outputs().size()));
        for(var outcome:production.outputs()) digest.add(outcome.toString());
        digest.add(Integer.toString(production.paymentOptions().size()));
        for(var group:production.paymentOptions()) {
            digest.add(Integer.toString(group.requirements().size()));
            for(var need:group.requirements()) {
                digest.add(need.resource().id()); digest.add(Long.toString(need.amount()));
                digest.add(Integer.toString(need.chance()));
                digest.add(Integer.toString(need.outcomeChances().size()));
                new TreeMap<>(need.outcomeChances()).forEach((id,chance)->{digest.add(id);digest.add(chance.toString());});
            }
        }
        var slots=new ArrayList<>(channel.sockets());
        if(channel.modifier()!=null) slots.add(channel.modifier());
        if(channel.tool()!=null) slots.add(channel.tool());
        for(String slot:slots) {
            digest.add(slot); digest.add(Long.toString(inventory.count(slot)));
            var item=inventory.itemIdentity(slot);
            digest.add(item.isEmpty()?"empty_item":"item");
            if(!item.isEmpty()) {
                // Ordinary machine-owned damage is not a player input swap or changed mining quote.
                if(Objects.equals(slot,channel.tool()) && inventory.supportsPhysicalWear(slot)) item.setDamageValue(0);
                digest.tag(item.save(registries));
            }
            var fluid=inventory.socketFluid(slot);
            digest.add(fluid.isEmpty()?"empty_fluid":"fluid");
            if(!fluid.isEmpty()) digest.tag(fluid.save(registries));
        }
        var attempts=new LinkedHashMap<String,ProductionPlanner.AttemptCost>();
        var weighted=java.math.BigInteger.ZERO;
        var weights=java.math.BigInteger.ZERO;
        for (var outcome:production.outputs()) {
            var quote=quotes.get(outcome.item());
            if(quote==null) return Optional.empty();
            digest.add(expected.miningTargets().getOrDefault(outcome.item(),outcome.item()));
            digest.add(harvestedItems.getOrDefault(outcome.item(),outcome.item()));
            digest.add(Long.toString(quote.ticksPerUnit()));
            digest.add(Boolean.toString(quote.yields()));
            digest.add(Boolean.toString(quote.installed()));
            digest.add(Integer.toString(quote.wear().damagePoints()));
            digest.add(Integer.toString(quote.wear().unbreaking()));
            digest.costs(quote.wear().costPerPoint());
            var cost=quote.installed()?operatingCosts:Map.<ResourceKey,Long>of();
            digest.costs(cost);
            attempts.put(outcome.item(),new ProductionPlanner.AttemptCost(quote.yields(),quote.yields() || quote.installed(),cost,quote.wear()));
            var weight=java.math.BigInteger.valueOf(outcome.weight());
            weights=weights.add(weight);
            weighted=weighted.add(weight.multiply(java.math.BigInteger.valueOf(quote.ticksPerUnit())));
        }
        // A cycle uses weighted mean attempt duration; no slow-result rejection or pending random work.
        long duration=weighted.add(weights).subtract(java.math.BigInteger.ONE).divide(weights).longValueExact();
        return Optional.of(new ProducerRuntime.Job(digest.finish(),duration,production,
            expected.outputSlots(channel),attempts,harvestedItems));
    }

    private static final class Fingerprint {
        private final MessageDigest digest;
        Fingerprint() {
            try { digest=MessageDigest.getInstance("SHA-256"); }
            catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        }
        void add(String value) {
            byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
            int n=bytes.length;
            for(int shift=24;shift>=0;shift-=8) digest.update((byte)(n>>>shift));
            digest.update(bytes);
        }
        void costs(Map<ResourceKey,Long> map) {
            add(Integer.toString(map.size()));
            map.entrySet().stream().sorted(Comparator.comparing(e->e.getKey().id()))
                .forEach(e->{add(e.getKey().id());add(e.getValue().toString());});
        }
        void tag(Tag tag) {
            add(Byte.toString(tag.getId()));
            if(tag instanceof CompoundTag compound) {
                var keys=new TreeSet<>(compound.getAllKeys());
                add(Integer.toString(keys.size()));
                for(String key:keys) { add(key);tag(Objects.requireNonNull(compound.get(key))); }
            } else if(tag instanceof ListTag list) {
                add(Integer.toString(list.size()));
                for(Tag value:list) tag(value);
            } else add(tag.toString());
        }
        String finish() { return HexFormat.of().formatHex(digest.digest()); }
    }
}
