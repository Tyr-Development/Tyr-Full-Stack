package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonObject;
import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;

/** A geological block-forming interaction, independent of world placement and producer scheduling. */
public record GeologicalReaction(ResourceLocation id, Geometry geometry, ResourceLocation firstFluid,
        ResourceLocation secondFluid, ResourceLocation substrate, ResourceLocation result,
        ResourceLocation fontModifier) {
    public GeologicalReaction(ResourceLocation id, Geometry geometry, ResourceLocation firstFluid,
            ResourceLocation secondFluid, ResourceLocation substrate, ResourceLocation result) {
        this(id,geometry,firstFluid,secondFluid,substrate,result,null);
    }
    public enum Geometry { NATIVE_SIDE_FLOW, NATIVE_SIDE_SOURCE, NATIVE_DOWN, CUSTOM_SIDE_FLOW }
    private static final ResourceLocation LAVA=ResourceLocation.parse("minecraft:lava");
    public GeologicalReaction {
        Objects.requireNonNull(id);
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(firstFluid);
        Objects.requireNonNull(secondFluid);
        Objects.requireNonNull(result);
        if(fontModifier!=null && geometry==Geometry.CUSTOM_SIDE_FLOW)
            throw new IllegalArgumentException("Custom reaction must use its world substrate as Font modifier");
        // The first native registration pilot handles lava only, on a retained substrate.
        if(geometry==Geometry.CUSTOM_SIDE_FLOW && (!firstFluid.equals(LAVA) || !secondFluid.equals(LAVA) || substrate==null))
            throw new IllegalArgumentException("Custom flowing reaction requires two lava inputs and a substrate");
    }

    public static GeologicalReaction decode(ResourceLocation id, JsonObject json) {
        if(!Set.of("geometry","first_fluid","second_fluid","substrate","result","font_modifier").containsAll(json.keySet()))
            throw new IllegalArgumentException("Unknown geological reaction field: "+id);
        return new GeologicalReaction(id,Geometry.valueOf(json.get("geometry").getAsString().toUpperCase(Locale.ROOT)),
            key(json,"first_fluid"),key(json,"second_fluid"),
            json.has("substrate")?key(json,"substrate"):null,key(json,"result"),
            json.has("font_modifier")?key(json,"font_modifier"):null);
    }
    private static ResourceLocation key(JsonObject json,String field) {
        return ResourceLocation.parse(json.get(field).getAsString());
    }

    /** Compare the actual world contact; the source and downward variants are distinct. */
    public boolean matches(Geometry contact,ResourceLocation first,ResourceLocation second,ResourceLocation below) {
        return geometry==contact && firstFluid.equals(first) && secondFluid.equals(second)
            && (substrate==null || substrate.equals(below));
    }

    /** The source pilot consumes the first fluid; an explicit Font selector distinguishes
     * it from the retained-flow reaction without pretending a world substrate is necessary.
     * Directional stone still needs native harvesting-result selection.
     */
    public List<ProducerRecipeDefinition> project(ResourceLocation topology) {
        if(geometry==Geometry.NATIVE_DOWN || (geometry==Geometry.NATIVE_SIDE_SOURCE && fontModifier==null)) return List.of();
        var first=new Input(Kind.FLUID,firstFluid,1000,geometry==Geometry.NATIVE_SIDE_SOURCE?1000:0);
        var second=new Input(Kind.FLUID,secondFluid,1000);
        var selector=fontModifier!=null?fontModifier:substrate;
        var modifier=selector==null?Input.empty():new Input(Kind.ITEM,selector,1);
        var production=new ProductionRecipe(List.of(new Outcome(result.toString(),1,1)),
            List.of(new PaymentGroup(List.of())));
        var forward=new ProducerRecipeDefinition(id,topology,List.of(first,second),modifier,
            new Input(Kind.ANY,null,0),0,production);
        if(firstFluid.equals(secondFluid)) return List.of(forward);
        var reversed=ResourceLocation.fromNamespaceAndPath(id.getNamespace(),id.getPath()+"/reversed");
        return List.of(forward,new ProducerRecipeDefinition(reversed,topology,List.of(second,first),modifier,
            new Input(Kind.ANY,null,0),0,production));
    }
}
