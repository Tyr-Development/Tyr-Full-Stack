package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/** Server datapack catalog; no active world producer is registered by this listener. */
public final class ProducerRecipeReload extends SimpleJsonResourceReloadListener {
    private static volatile ProducerDefinitions active=ProducerDefinitions.EMPTY;
    public ProducerRecipeReload() { super(new Gson(),"tyr_full_stack/producer_recipes"); }
    public static ProducerRecipeCatalog active() { return active.recipes(); }
    public static ProducerDefinitions definitions() { return active; }
    public static void register() {
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent e)->e.addListener(new ProducerRecipeReload()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e)->active=ProducerDefinitions.EMPTY);
    }
    @Override protected void apply(Map<ResourceLocation,JsonElement> data,ResourceManager manager,ProfilerFiller profiler) {
        // Read both catalogs in the same reload listener; publish only a complete valid candidate.
        var layouts=new HashMap<ResourceLocation,ProducerTopology>();
        String prefix="producer_topologies/";
        for(var entry:manager.listResources("producer_topologies",id->id.getPath().endsWith(".json")).entrySet()) {
            var key=entry.getKey();
            var id=ResourceLocation.fromNamespaceAndPath(key.getNamespace(),
                key.getPath().substring(prefix.length(),key.getPath().length()-5));
            try(var reader=entry.getValue().openAsReader()) {
                layouts.put(id,ProducerTopologyJson.decode(JsonParser.parseReader(reader).getAsJsonObject()));
            } catch(IOException failure) { throw new UncheckedIOException(failure); }
        }
        var geology=new java.util.ArrayList<GeologicalReaction>();
        String geologicalPrefix="tyr_full_stack/geological_reactions/";
        for(var entry:manager.listResources("tyr_full_stack/geological_reactions",id->id.getPath().endsWith(".json")).entrySet()) {
            var key=entry.getKey();
            var id=ResourceLocation.fromNamespaceAndPath(key.getNamespace(),
                key.getPath().substring(geologicalPrefix.length(),key.getPath().length()-5));
            try(var reader=entry.getValue().openAsReader()) {
                var reaction=GeologicalReaction.decode(id,JsonParser.parseReader(reader).getAsJsonObject());
                if(reaction.available()) geology.add(reaction);
            } catch(IOException failure) { throw new UncheckedIOException(failure); }
        }
        var recipes=new java.util.ArrayList<>(ProducerRecipeCatalog.decode(data).definitions());
        for(var reaction:geology) recipes.addAll(reaction.project(FontRegistration.ID));
        var settings=manager.getResource(ResourceLocation.parse("tyr_full_stack:tyr_full_stack/font.json")).map(resource->{
            try(var reader=resource.openAsReader()) {
                return FontSettings.decode(JsonParser.parseReader(reader).getAsJsonObject(),recipes);
            } catch(IOException failure) { throw new UncheckedIOException(failure); }
        });
        var next=new ProducerDefinitions(layouts,new ProducerRecipeCatalog(recipes),geology,settings);
        GeologicalWorldInteractions.install(geology);
        active=next;
    }
}
