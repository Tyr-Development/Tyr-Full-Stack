package io.github.heatwaveqc.tyr.fullstack;

import io.github.heatwaveqc.tyr.fullstack.production.FontRegistration;
import io.github.heatwaveqc.tyr.fullstack.production.GeologicalWorldInteractions;
import io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeReload;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod(ModIdentity.ID)
public final class TyrMod {
    public TyrMod(IEventBus bus) {
        ProducerRecipeReload.register();
        FontRegistration.register(bus);
        GeologicalWorldInteractions.register(bus);
    }
}
