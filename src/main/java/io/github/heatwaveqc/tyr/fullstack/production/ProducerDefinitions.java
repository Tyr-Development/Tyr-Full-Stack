package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.Kind;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/** One immutable topology/recipe snapshot; no dangling or structurally impossible definitions. */
public record ProducerDefinitions(Map<ResourceLocation,ProducerTopology> topologies,ProducerRecipeCatalog recipes) {
    public static final ProducerDefinitions EMPTY=new ProducerDefinitions(Map.of(),new ProducerRecipeCatalog(List.of()));
    public ProducerDefinitions {
        topologies=Map.copyOf(topologies);
        Objects.requireNonNull(recipes);
        for (var recipe:recipes.definitions()) {
            var topology=topologies.get(recipe.topology());
            if (topology==null || topology.channels().stream().noneMatch(c->compatible(topology,c,recipe)))
                throw new IllegalArgumentException("No compatible channel for "+recipe.id());
        }
    }
    private static boolean compatible(ProducerTopology topology,Channel channel,ProducerRecipeDefinition recipe) {
        if (channel.sockets().size()!=recipe.sockets().size() || channel.outputs().size()<recipe.production().outputs().size())
            return false;
        for(int i=0;i<channel.sockets().size();i++)
            if(!fits(topology,channel.sockets().get(i),recipe.sockets().get(i))) return false;
        return fits(topology,channel.modifier(),recipe.modifier()) && fits(topology,channel.tool(),recipe.tool());
    }
    private static boolean fits(ProducerTopology topology,String id,ProducerRecipeDefinition.Input input) {
        if(input.kind()==Kind.EMPTY || input.kind()==Kind.ANY) return true;
        if(id==null) return false;
        var slot=topology.slots().get(topology.index(id));
        return input.kind()==Kind.FLUID ? slot.fluid()!=null && input.amount()<=slot.fluid().capacity()
            : input.amount()<=slot.capacity();
    }
}
