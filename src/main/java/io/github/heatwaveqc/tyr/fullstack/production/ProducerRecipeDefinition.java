package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/**
 * Declarative retained-input matching and output wiring, separate from work/tool/provider quotes.
 * Positional sockets are explicit; reverse arrangements require a separate definition.
 */
public record ProducerRecipeDefinition(ResourceLocation id, ResourceLocation topology,
        List<Input> sockets, Input modifier, Input tool, int priority, ProductionRecipe production) {
    public enum Kind { EMPTY, ITEM, ITEM_TAG, FLUID }
    public record Input(Kind kind,ResourceLocation key,int amount) {
        public Input {
            Objects.requireNonNull(kind);
            if (kind==Kind.EMPTY ? key!=null || amount!=0 : key==null || amount<1)
                throw new IllegalArgumentException("Invalid retained input");
        }
        public static Input empty() { return new Input(Kind.EMPTY,null,0); }
        public boolean matches(ProducerInventory inventory,String slot) {
            if (slot==null) return kind==Kind.EMPTY;
            var item=inventory.itemIdentity(slot);
            var fluid=inventory.socketFluid(slot);
            return switch(kind) {
                case EMPTY -> item.isEmpty() && fluid.isEmpty();
                case ITEM -> fluid.isEmpty() && inventory.count(slot)>=amount && !item.isEmpty()
                    && BuiltInRegistries.ITEM.getKey(item.getItem()).equals(key);
                case ITEM_TAG -> fluid.isEmpty() && inventory.count(slot)>=amount && !item.isEmpty()
                    && item.is(TagKey.create(Registries.ITEM,key));
                case FLUID -> item.isEmpty() && fluid.getAmount()>=amount && !fluid.isEmpty()
                    && BuiltInRegistries.FLUID.getKey(fluid.getFluid()).equals(key);
            };
        }
    }
    public ProducerRecipeDefinition {
        Objects.requireNonNull(id);
        Objects.requireNonNull(topology);
        sockets=List.copyOf(sockets);
        Objects.requireNonNull(modifier);
        Objects.requireNonNull(tool);
        Objects.requireNonNull(production);
        if (sockets.isEmpty() || sockets.size()>512 || modifier.kind()==Kind.FLUID || tool.kind()==Kind.FLUID)
            throw new IllegalArgumentException("Invalid recipe input roles");
    }
    public boolean matches(Channel channel,ProducerInventory inventory) {
        if (sockets.size()!=channel.sockets().size() || production.outputs().size()>channel.outputs().size())
            return false;
        for(int i=0;i<sockets.size();i++)
            if (!sockets.get(i).matches(inventory,channel.sockets().get(i))) return false;
        return modifier.matches(inventory,channel.modifier()) && tool.matches(inventory,channel.tool());
    }
    public Map<String,String> outputSlots(Channel channel) {
        if (production.outputs().size()>channel.outputs().size())
            throw new IllegalArgumentException("Insufficient product slots");
        var result=new LinkedHashMap<String,String>();
        for(int i=0;i<production.outputs().size();i++)
            result.put(production.outputs().get(i).item(),channel.outputs().get(i));
        return Map.copyOf(result);
    }
}
