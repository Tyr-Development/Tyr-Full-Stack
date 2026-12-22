package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonObject;
import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;

/** Geological block-forming interaction; weighted generated blocks are independent of harvesting. */
public record GeologicalReaction(ResourceLocation id, Geometry geometry, ResourceLocation firstFluid,
        ResourceLocation secondFluid, ResourceLocation substrate, ProductionRecipe production,
        Map<String,String> normalDrops) {
    public enum Geometry { NATIVE_SIDE_FLOW, NATIVE_SIDE_SOURCE, NATIVE_DOWN, NATIVE_SIDE_BLOCK, CUSTOM_SIDE_FLOW, CUSTOM_SIDE_BLOCK, SEEDED_COBBLE }
    private static final ResourceLocation LAVA=ResourceLocation.parse("minecraft:lava");
    public GeologicalReaction(ResourceLocation id, Geometry geometry, ResourceLocation firstFluid,
            ResourceLocation secondFluid, ResourceLocation substrate, ResourceLocation result) {
        this(id,geometry,firstFluid,secondFluid,substrate,
            new ProductionRecipe(List.of(new Outcome(result.toString(),1,1)),defaultPrice(geometry,firstFluid)),
            defaultDrops(List.of(new Outcome(result.toString(),1,1))));
    }
    private static List<PaymentGroup> defaultPrice(Geometry geometry,ResourceLocation firstFluid) {
        return List.of(new PaymentGroup(geometry==Geometry.NATIVE_SIDE_SOURCE
            ? List.of(new Requirement(new ResourceKey("fluid:"+firstFluid),1000)) : List.of()));
    }
    private static Map<String,String> defaultDrops(List<Outcome> outcomes) {
        var drops=new LinkedHashMap<String,String>();
        for(var outcome:outcomes) switch(outcome.item()) {
            case "minecraft:stone" -> drops.put(outcome.item(),"minecraft:cobblestone");
            case "minecraft:deepslate" -> drops.put(outcome.item(),"minecraft:cobbled_deepslate");
            default -> {}
        }
        return drops;
    }
    public GeologicalReaction {
        Objects.requireNonNull(id);
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(firstFluid);
        Objects.requireNonNull(secondFluid);
        Objects.requireNonNull(production);
        normalDrops=Map.copyOf(normalDrops);
        if(production.outputs().size()>3 || production.outputs().stream().anyMatch(o->o.count()!=1)
            || production.outputs().stream().mapToLong(Outcome::weight).sum()>Integer.MAX_VALUE)
            throw new IllegalArgumentException("Geology requires 1–3 single block outcomes and integer total weight");
        if(!production.outputs().stream().map(Outcome::item).collect(java.util.stream.Collectors.toSet()).containsAll(normalDrops.keySet())
            || normalDrops.values().stream().anyMatch(value->!value.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")))
            throw new IllegalArgumentException("Unknown geological normal drop");
        if(geometry==Geometry.NATIVE_SIDE_SOURCE && (production.outputs().size()!=1 ||
                production.paymentOptions().stream().anyMatch(group->group.requirements().stream()
                    .noneMatch(req->req.chanceFor(production.outputs().getFirst())==CERTAIN))))
            throw new IllegalArgumentException("Source solidification requires one product indicator and positive payment in every alternative");
        if(geometry==Geometry.SEEDED_COBBLE && (!firstFluid.equals(LAVA)
                || !secondFluid.equals(ResourceLocation.parse("minecraft:water")) || substrate==null))
            throw new IllegalArgumentException("Seeded cobble requires lava, water and a substrate");
        if(geometry==Geometry.CUSTOM_SIDE_FLOW && firstFluid.equals(LAVA) && secondFluid.equals(ResourceLocation.parse("minecraft:water")))
            throw new IllegalArgumentException("Use seeded_cobble for vanilla lava/water");
        if((geometry==Geometry.CUSTOM_SIDE_BLOCK || geometry==Geometry.CUSTOM_SIDE_FLOW && firstFluid.equals(secondFluid))
                && substrate==null) throw new IllegalArgumentException("Missing substrate");
    }

    public static GeologicalReaction decode(ResourceLocation id, JsonObject json) {
        if(!Set.of("geometry","first_fluid","second_fluid","second_block","substrate","result","outputs","normal_drops","payment_options").containsAll(json.keySet())
            || json.has("result")==json.has("outputs"))
            throw new IllegalArgumentException("Specify exactly one geological result or weighted outputs: "+id);
        var geometry=Geometry.valueOf(json.get("geometry").getAsString().toUpperCase(Locale.ROOT));
        boolean block=geometry==Geometry.NATIVE_SIDE_BLOCK || geometry==Geometry.CUSTOM_SIDE_BLOCK;
        if(block!=json.has("second_block") || block==json.has("second_fluid"))
            throw new IllegalArgumentException("Wrong second contact type: "+id);
        var first=key(json,"first_fluid");
        var outputs=json.has("result")?List.of(new Outcome(key(json,"result").toString(),1,1)):ProductionRecipeJson.outputs(json);
        var drops=defaultDrops(outputs);
        if(json.has("normal_drops")) {
            var values=json.getAsJsonObject("normal_drops");
            for(var generated:values.keySet()) drops.put(generated,key(values,generated).toString());
        }
        return new GeologicalReaction(id,geometry,first,key(json,block?"second_block":"second_fluid"),
            json.has("substrate")?key(json,"substrate"):null,
            new ProductionRecipe(outputs,json.has("payment_options")?ProductionRecipeJson.paymentOptions(json):defaultPrice(geometry,first)),drops);
    }
    private static ResourceLocation key(JsonObject json,String field) {
        return ResourceLocation.parse(json.get(field).getAsString());
    }
    /** Deterministic result, including the source product indicator. */
    public ResourceLocation result() {
        if(production.outputs().size()!=1) throw new IllegalStateException("Weighted reaction has no single result");
        return ResourceLocation.parse(production.outputs().getFirst().item());
    }
    public int totalWeight() { return Math.toIntExact(production.outputs().stream().mapToLong(Outcome::weight).sum()); }
    public ResourceLocation blockAt(int roll) {
        return ResourceLocation.parse(ProductionPlanner.outcomeAt(production.outputs(),roll).item());
    }

    boolean blockContact() { return geometry==Geometry.NATIVE_SIDE_BLOCK || geometry==Geometry.CUSTOM_SIDE_BLOCK; }
    boolean custom() { return geometry==Geometry.CUSTOM_SIDE_FLOW || geometry==Geometry.CUSTOM_SIDE_BLOCK || geometry==Geometry.SEEDED_COBBLE; }

    /** Optional integrations are indivisible. Never drop a missing rare outcome and change the odds. */
    boolean available() {
        var fluids=net.minecraft.core.registries.BuiltInRegistries.FLUID;
        var items=net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var blocks=net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        return fluids.containsKey(firstFluid) && (blockContact()?blocks.containsKey(secondFluid)
            && items.containsKey(secondFluid):fluids.containsKey(secondFluid))
            && (substrate==null || blocks.containsKey(substrate) && items.containsKey(substrate))
            && production.outputs().stream().allMatch(o->blocks.containsKey(ResourceLocation.parse(o.item()))
                && items.containsKey(ResourceLocation.parse(o.item())))
            && normalDrops.values().stream().allMatch(item->items.containsKey(ResourceLocation.parse(item)));
    }

    /** Compare the actual world contact; the source and downward variants are distinct. */
    public boolean matches(Geometry contact,ResourceLocation first,ResourceLocation second,ResourceLocation below) {
        return geometry==contact && firstFluid.equals(first) && secondFluid.equals(second)
            && (substrate==null || substrate.equals(below));
    }

    /** Retained configuration, external prices, and the same weighted generated outcomes. */
    public List<ProducerRecipeDefinition> project(ResourceLocation topology) {
        var first=new Input(Kind.FLUID,firstFluid,1000);
        var second=blockContact()?new Input(Kind.ITEM,secondFluid,1):new Input(Kind.FLUID,secondFluid,1000);
        var selector=geometry==Geometry.NATIVE_SIDE_SOURCE?result():substrate;
        var modifier=selector==null?Input.empty():new Input(Kind.ITEM,selector,1);
        // The approved vanilla water/lava Font recipe uses the downward stone reference:
        // cobble without Silk Touch, stone with it. Do not change native world precedence.
        int priority=geometry==Geometry.NATIVE_DOWN && firstFluid.equals(LAVA)
            && secondFluid.toString().equals("minecraft:water") && substrate==null
            && production.outputs().size()==1 && result().toString().equals("minecraft:stone")?1:0;
        var forward=new ProducerRecipeDefinition(id,topology,List.of(first,second),modifier,
            new Input(Kind.ANY,null,0),priority,production,Map.of(),normalDrops);
        if(!blockContact() && firstFluid.equals(secondFluid)) return List.of(forward);
        var reversed=ResourceLocation.fromNamespaceAndPath(id.getNamespace(),id.getPath()+"/reversed");
        return List.of(forward,new ProducerRecipeDefinition(reversed,topology,List.of(second,first),modifier,
            new Input(Kind.ANY,null,0),priority,production,Map.of(),normalDrops));
    }
}
