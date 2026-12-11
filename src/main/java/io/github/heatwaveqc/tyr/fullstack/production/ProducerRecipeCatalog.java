package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.*;
import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/** Immutable decoded definitions. A tied best matching priority is ambiguous and never produces. */
public final class ProducerRecipeCatalog {
    private final List<ProducerRecipeDefinition> recipes;
    public ProducerRecipeCatalog(Collection<ProducerRecipeDefinition> recipes) {
        var ids=new HashSet<ResourceLocation>();
        var copy=new ArrayList<>(recipes);
        for (var recipe:copy)
            if (!ids.add(recipe.id())) throw new IllegalArgumentException("Duplicate recipe "+recipe.id());
        copy.sort(Comparator.comparingInt(ProducerRecipeDefinition::priority).reversed()
            .thenComparing(r->r.id().toString()));
        this.recipes=List.copyOf(copy);
    }
    public List<ProducerRecipeDefinition> definitions() { return recipes; }
    public Optional<ProducerRecipeDefinition> match(ResourceLocation topology,Channel channel,ProducerInventory inventory) {
        ProducerRecipeDefinition best=null;
        for (var recipe:recipes) {
            if (best!=null && recipe.priority()<best.priority()) break;
            if (!recipe.topology().equals(topology) || !recipe.matches(channel,inventory)) continue;
            if (best!=null) return Optional.empty();
            best=recipe;
        }
        return Optional.ofNullable(best);
    }

    public static ProducerRecipeCatalog decode(Map<ResourceLocation,JsonElement> data) {
        var recipes=new ArrayList<ProducerRecipeDefinition>();
        data.forEach((id,value)->recipes.add(decode(id,value.getAsJsonObject())));
        return new ProducerRecipeCatalog(recipes);
    }
    public static ProducerRecipeDefinition decode(ResourceLocation id,JsonObject data) {
        fields(data,"topology","sockets","modifier","tool","priority","production","mining_targets","normal_drops");
        var sockets=new ArrayList<Input>();
        var array=required(data,"sockets").getAsJsonArray();
        if(array.size()>512) throw new IllegalArgumentException("Too many sockets");
        for(var entry:array) sockets.add(input(entry.getAsJsonObject()));
        var targets=new LinkedHashMap<String,String>();
        if(data.has("mining_targets")) {
            var obj=required(data,"mining_targets").getAsJsonObject();
            for(var key:obj.keySet()) targets.put(key,string(obj,key));
        }
        var drops=new LinkedHashMap<String,String>();
        if(data.has("normal_drops")) {
            var obj=required(data,"normal_drops").getAsJsonObject();
            for(var key:obj.keySet()) drops.put(key,string(obj,key));
        }
        return new ProducerRecipeDefinition(id,ResourceLocation.parse(string(data,"topology")),sockets,
            input(required(data,"modifier").getAsJsonObject()),data.has("tool")?input(required(data,"tool").getAsJsonObject()):new Input(Kind.ANY,null,0),
            data.has("priority")?integer(data,"priority"):0,
            ProductionRecipeJson.decode(required(data,"production").getAsJsonObject()),targets,drops);
    }
    private static Input input(JsonObject obj) {
        fields(obj,"kind","id","amount");
        Kind kind=Kind.valueOf(string(obj,"kind").toUpperCase(Locale.ROOT));
        if(kind==Kind.EMPTY || kind==Kind.ANY) {
            if(obj.has("id")||obj.has("amount")) throw new IllegalArgumentException("Empty input cannot have identity or amount");
            return new Input(kind,null,0);
        }
        return new Input(kind,ResourceLocation.parse(string(obj,"id")),integer(obj,"amount"));
    }
    private static void fields(JsonObject obj,String... allowed) {
        if(!Set.of(allowed).containsAll(obj.keySet())) throw new IllegalArgumentException("Unknown producer definition field");
    }
    private static JsonElement required(JsonObject obj,String field) {
        if(!obj.has(field)||obj.get(field).isJsonNull()) throw new IllegalArgumentException("Missing "+field);
        return obj.get(field);
    }
    private static String string(JsonObject obj,String field) {
        var v=required(obj,field);
        if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Expected string "+field);
        return v.getAsString();
    }
    private static int integer(JsonObject obj,String field) {
        var v=required(obj,field);
        if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Expected number "+field);
        return v.getAsBigDecimal().intValueExact();
    }
}
