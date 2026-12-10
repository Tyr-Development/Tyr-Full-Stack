package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Native FE reference provider. Capability presence is not permission or backing identity proof. */
public final class ForgeEnergyProvider implements ProviderDiscovery.Provider {
    public static final ResourceKey RESOURCE=new ResourceKey("neoforge:fe");
    public interface Access {
        boolean allowed(BlockPos pos,Direction side);
        /** Return a canonical ID only for a verified extractable backing store. */
        Optional<String> backingId(BlockPos pos,Direction side,IEnergyStorage storage);
    }
    private final ServerLevel level;
    private final BooleanSupplier ownerLive;
    private final Access access;
    public ForgeEnergyProvider(ServerLevel level,BooleanSupplier ownerLive,Access access) {
        this.level=Objects.requireNonNull(level);
        this.ownerLive=Objects.requireNonNull(ownerLive);
        this.access=Objects.requireNonNull(access);
    }
    private boolean loaded(BlockPos pos) { return ownerLive.getAsBoolean() && level.hasChunkAt(pos); }
    private boolean allowed(BlockPos pos,Direction side) {
        return loaded(pos) && access.allowed(pos,side) && loaded(pos);
    }
    @Override public List<ProviderDiscovery.Candidate> at(BlockPos pos) {
        if(!loaded(pos)) return List.of();
        // Use at most one known backing store per block position; never sum sided aliases.
        var state=level.getBlockState(pos);
        var entity=level.getBlockEntity(pos);
        for(var side:Direction.values()) {
            if(!allowed(pos,side)) continue;
            var storage=level.getCapability(Capabilities.EnergyStorage.BLOCK,pos,side);
            if(storage==null || !allowed(pos,side)) continue;
            var id=access.backingId(pos,side,storage);
            if(id.isEmpty()) continue;
            BooleanSupplier live=()->allowed(pos,side) && level.getBlockState(pos)==state
                && level.getBlockEntity(pos)==entity && (entity==null || !entity.isRemoved())
                && level.getCapability(Capabilities.EnergyStorage.BLOCK,pos,side)==storage
                && allowed(pos,side) && access.backingId(pos,side,storage).equals(id)
                && loaded(pos) && level.getBlockState(pos)==state && level.getBlockEntity(pos)==entity;
            var source=NativePaymentSources.energy(storage,live);
            if(!live.getAsBoolean()) continue;
            long balance=storage.getEnergyStored();
            if(balance<=0 || !live.getAsBoolean()) continue;
            long limit=source.available(balance);
            if(limit<=0 || !live.getAsBoolean()) continue;
            return List.of(new ProviderDiscovery.Candidate(id.orElseThrow(),RESOURCE,balance,limit,source));
        }
        return List.of();
    }
}
