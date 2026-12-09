package io.github.heatwaveqc.tyr.fullstack;

import net.neoforged.fml.common.Mod;

/** Deliberately minimal entrypoint. Product registration belongs in its own modules. */
@Mod(ModIdentity.ID)
public final class TyrMod {
    public TyrMod() { io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeReload.register(); }
}
