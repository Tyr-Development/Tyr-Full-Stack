package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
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
    private static final ProducerRecipeCatalog EMPTY=new ProducerRecipeCatalog(java.util.List.of());
    private static volatile ProducerRecipeCatalog active=EMPTY;
    public ProducerRecipeReload() { super(new Gson(),"tyr_full_stack/producer_recipes"); }
    public static ProducerRecipeCatalog active() { return active; }
    public static void register() {
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent e)->e.addListener(new ProducerRecipeReload()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e)->active=EMPTY);
    }
    @Override protected void apply(Map<ResourceLocation,JsonElement> data,ResourceManager manager,ProfilerFiller profiler) {
        // Entire candidate decoded before publish; malformed definitions fail reload.
        active=ProducerRecipeCatalog.decode(data);
    }
}
