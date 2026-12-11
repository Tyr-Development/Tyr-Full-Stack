package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonObject;
import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;

/** A geological block-forming interaction, independent of world placement and producer scheduling. */
public record GeologicalReaction(ResourceLocation id, Geometry geometry, ResourceLocation firstFluid,
        ResourceLocation secondFluid, ResourceLocation substrate, ResourceLocation result,
        List<PaymentGroup> paymentOptions) {
    public GeologicalReaction(ResourceLocation id, Geometry geometry, ResourceLocation firstFluid,
            ResourceLocation secondFluid, ResourceLocation substrate, ResourceLocation result) {
        this(id,geometry,firstFluid,secondFluid,substrate,result,defaultPrice(geometry,firstFluid));
    }
    private static List<PaymentGroup> defaultPrice(Geometry geometry,ResourceLocation firstFluid) {
        return List.of(new PaymentGroup(geometry==Geometry.NATIVE_SIDE_SOURCE
            ? List.of(new Requirement(new ResourceKey("fluid:"+firstFluid),1000)) : List.of()));
    }
    public enum Geometry { NATIVE_SIDE_FLOW, NATIVE_SIDE_SOURCE, NATIVE_DOWN, CUSTOM_SIDE_FLOW }
    private static final ResourceLocation LAVA=ResourceLocation.parse("minecraft:lava");
    public GeologicalReaction {
        Objects.requireNonNull(id);
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(firstFluid);
        Objects.requireNonNull(secondFluid);
        Objects.requireNonNull(result);
        paymentOptions=List.copyOf(paymentOptions);
        var outcome=new Outcome(result.toString(),1,1);
        new ProductionRecipe(List.of(outcome),paymentOptions);
        if(geometry==Geometry.NATIVE_SIDE_SOURCE && paymentOptions.stream().anyMatch(group->
                group.requirements().stream().noneMatch(req->req.chanceFor(outcome)==CERTAIN)))
            throw new IllegalArgumentException("Source solidification requires a positive production payment in every alternative");
        // The first native registration pilot handles lava only, on a retained substrate.
        if(geometry==Geometry.CUSTOM_SIDE_FLOW && (!firstFluid.equals(LAVA) || !secondFluid.equals(LAVA) || substrate==null))
            throw new IllegalArgumentException("Custom flowing reaction requires two lava inputs and a substrate");
    }

    public static GeologicalReaction decode(ResourceLocation id, JsonObject json) {
        if(!Set.of("geometry","first_fluid","second_fluid","substrate","result","payment_options").containsAll(json.keySet()))
            throw new IllegalArgumentException("Unknown geological reaction field: "+id);
        var geometry=Geometry.valueOf(json.get("geometry").getAsString().toUpperCase(Locale.ROOT));
        var first=key(json,"first_fluid");
        return new GeologicalReaction(id,geometry,first,key(json,"second_fluid"),
            json.has("substrate")?key(json,"substrate"):null,key(json,"result"),
            json.has("payment_options")?ProductionRecipeJson.paymentOptions(json):defaultPrice(geometry,first));
    }
    private static ResourceLocation key(JsonObject json,String field) {
        return ResourceLocation.parse(json.get(field).getAsString());
    }

    /** Compare the actual world contact; the source and downward variants are distinct. */
    public boolean matches(Geometry contact,ResourceLocation first,ResourceLocation second,ResourceLocation below) {
        return geometry==contact && firstFluid.equals(first) && secondFluid.equals(second)
            && (substrate==null || substrate.equals(below));
    }

    /** Source solidification prices the replaced source externally and derives its
     * retained Font target indicator from the product. The indicator is not a world substrate.
     * Directional stone still needs native harvesting-result selection.
     */
    public List<ProducerRecipeDefinition> project(ResourceLocation topology) {
        if(geometry==Geometry.NATIVE_DOWN) return List.of();
        var first=new Input(Kind.FLUID,firstFluid,1000);
        var second=new Input(Kind.FLUID,secondFluid,1000);
        var selector=geometry==Geometry.NATIVE_SIDE_SOURCE?result:substrate;
        var modifier=selector==null?Input.empty():new Input(Kind.ITEM,selector,1);
        var production=new ProductionRecipe(List.of(new Outcome(result.toString(),1,1)),
            paymentOptions);
        var forward=new ProducerRecipeDefinition(id,topology,List.of(first,second),modifier,
            new Input(Kind.ANY,null,0),0,production);
        if(firstFluid.equals(secondFluid)) return List.of(forward);
        var reversed=ResourceLocation.fromNamespaceAndPath(id.getNamespace(),id.getPath()+"/reversed");
        return List.of(forward,new ProducerRecipeDefinition(reversed,topology,List.of(second,first),modifier,
            new Input(Kind.ANY,null,0),0,production));
    }
}
