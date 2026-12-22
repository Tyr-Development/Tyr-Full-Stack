package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Automatic local discovery. Placement is the claim boundary. Native providers retain their own restrictions. */
record FontAccess(UUID owner,BlockPos origin,ProviderDiscovery.Range range)
        implements ForgeEnergyProvider.Access,StationaryMagicProvider.Access,StationaryFluidProvider.Access {
    private boolean nearby(BlockPos pos) {
        return !pos.equals(origin) && Math.abs(pos.getX()-origin.getX())<=range.horizontal()
            && Math.abs(pos.getZ()-origin.getZ())<=range.horizontal()
            && Math.abs(pos.getY()-origin.getY())<=range.vertical();
    }
    public boolean allowed(BlockPos pos,Direction side) { return nearby(pos); }
    public boolean allowed(BlockPos pos,ResourceKey resource) { return nearby(pos); }
    public boolean allowed(BlockPos pos,Direction side,ResourceKey resource) { return nearby(pos); }

    // One local endpoint per position, regardless of side or wrapper. No pooling of
    // separate endpoints to satisfy a cost. Each debit rechecks actual native supply.
    public Optional<String> backingId(BlockPos pos,Direction side,IEnergyStorage storage) {
        return Optional.of(Long.toString(pos.asLong()));
    }
    public Optional<String> backingId(BlockPos pos,Direction side,IFluidHandler handler,ResourceKey resource) {
        return Optional.of(Long.toString(pos.asLong()));
    }
}
