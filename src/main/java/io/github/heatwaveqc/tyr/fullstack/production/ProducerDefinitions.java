package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.Kind;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/** One immutable topology/recipe snapshot; no dangling or structurally impossible definitions. */
public record ProducerDefinitions(Map<ResourceLocation,ProducerTopology> topologies,ProducerRecipeCatalog recipes, List<GeologicalReaction> geology,
        Optional<FontSettings> font,Map<GeologicalWorldInteractions.Contact,GeologicalReaction> contacts) {
    public ProducerDefinitions(Map<ResourceLocation,ProducerTopology> topologies,ProducerRecipeCatalog recipes,
            List<GeologicalReaction> geology,Optional<FontSettings> font) {
        this(topologies,recipes,geology,font,GeologicalWorldInteractions.index(geology));
    }
    public ProducerDefinitions(Map<ResourceLocation,ProducerTopology> topologies,ProducerRecipeCatalog recipes,List<GeologicalReaction> geology) {
        this(topologies,recipes,geology,Optional.empty());
    }
    public static final ProducerDefinitions EMPTY=new ProducerDefinitions(Map.of(),new ProducerRecipeCatalog(List.of()));
    public ProducerDefinitions(Map<ResourceLocation,ProducerTopology> topologies,ProducerRecipeCatalog recipes) {
        this(topologies,recipes,List.of());
    }
    public ProducerDefinitions {
        geology=List.copyOf(geology);
        contacts=Map.copyOf(contacts);
        Objects.requireNonNull(recipes);
        var layouts=new HashMap<>(topologies);
        var minimums=new HashMap<ResourceLocation,Map<String,Integer>>();
        for (var recipe:recipes.definitions()) {
            var topology=layouts.get(recipe.topology());
            if (topology==null || topology.channels().stream().noneMatch(c->compatible(topology,c,recipe)))
                throw new IllegalArgumentException("No compatible channel for "+recipe.id());
            if(topology.scaleProductCapacity()) {
                var required=minimums.computeIfAbsent(recipe.topology(),id->new HashMap<>());
                for(var channel:topology.channels()) if(compatible(topology,channel,recipe)) {
                    var outputSlots=recipe.outputSlots(channel);
                    for(var outcome:recipe.production().outputs())
                        required.merge(outputSlots.get(outcome.item()),
                            ProducerCycle.MAX_INTERVAL*outcome.count()+99,Math::max);
                }
            }
        }
        minimums.forEach((id,required)->layouts.computeIfPresent(id,(key,layout)->layout.withProductMinimums(required)));
        topologies=Map.copyOf(layouts);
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
