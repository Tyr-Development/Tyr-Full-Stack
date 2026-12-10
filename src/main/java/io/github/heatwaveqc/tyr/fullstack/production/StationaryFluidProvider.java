package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Audited, finite, single-tank native fluid reservoirs, not arbitrary pipes or networks. */
public final class StationaryFluidProvider {
    private StationaryFluidProvider() {}
    public static final ResourceKey VITAE=new ResourceKey("fluid:neovitae:essentia_vitae_source");
    public static final ResourceKey BLOOD=new ResourceKey("fluid:evilcraft:blood");

    private record Family(Map<String,String> versions,String block,String tile,String fluid,ResourceKey resource) {
        boolean installed() {
            return versions.entrySet().stream().allMatch(e->ModList.get().getModContainerById(e.getKey())
                .map(c->e.getValue().equals(c.getModInfo().getVersion().toString())).orElse(false));
        }
    }
    private static final Family NEO_VITAE=new Family(Map.of("neovitae","1.1.55"),
        "neovitae:blood_tank","com.breakinblocks.neovitae.common.blockentity.BloodTankBlockEntity",
        "neovitae:essentia_vitae_source",VITAE);
    private static final Family EVIL_CRAFT=new Family(Map.of("evilcraft","1.2.103","cyclopscore","1.30.2"),
        "evilcraft:dark_tank","org.cyclops.evilcraft.blockentity.BlockEntityDarkTank",
        "evilcraft:blood",BLOOD);

    public static List<ProviderDiscovery.Provider> installed(ServerLevel level,BooleanSupplier ownerLive,
            StationaryMagicProvider.Access access) {
        Objects.requireNonNull(level); Objects.requireNonNull(ownerLive); Objects.requireNonNull(access);
        return List.of(NEO_VITAE,EVIL_CRAFT).stream().filter(Family::installed)
            .<ProviderDiscovery.Provider>map(family->pos->at(level,ownerLive,access,family,pos)).toList();
    }

    private static List<ProviderDiscovery.Candidate> at(ServerLevel level,BooleanSupplier ownerLive,
            StationaryMagicProvider.Access access,Family family,BlockPos pos) {
        if(!ownerLive.getAsBoolean() || !level.hasChunkAt(pos)) return List.of();
        var block=level.getBlockState(pos).getBlock();
        if(!BuiltInRegistries.BLOCK.getKey(block).toString().equals(family.block())) return List.of();
        var tile=level.getBlockEntity(pos);
        if(tile==null || !tile.getClass().getName().equals(family.tile())) return List.of();
        BooleanSupplier attached=()->ownerLive.getAsBoolean() && level.hasChunkAt(pos)
            && level.getBlockState(pos).getBlock()==block && level.getBlockEntity(pos)==tile && !tile.isRemoved();
        BooleanSupplier permitted=()->attached.getAsBoolean() && access.allowed(pos,family.resource())
            && attached.getAsBoolean();
        if(!permitted.getAsBoolean()) return List.of();
        // These exact tank implementations expose the same local backing on every side.
        // Select one usable face; never treat six capabilities as six reservoirs.
        for(var side:Direction.values()) {
            if(!permitted.getAsBoolean()) return List.of();
            var handler=level.getCapability(Capabilities.FluidHandler.BLOCK,pos,side);
            if(handler==null || !permitted.getAsBoolean()) continue;
            if(handler.getTanks()!=1) continue;
            var fluid=handler.getFluidInTank(0).copy();
            if(fluid.isEmpty() || !BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString().equals(family.fluid())
                || !permitted.getAsBoolean()) continue;
            BooleanSupplier live=()->permitted.getAsBoolean()
                && level.getCapability(Capabilities.FluidHandler.BLOCK,pos,side)==handler
                && permitted.getAsBoolean();
            var source=NativePaymentSources.localFluid(handler,fluid,live);
            int balance=fluid.getAmount();
            long limit=source.available(balance);
            if(limit<=0 || !live.getAsBoolean()) continue;
            return List.of(new ProviderDiscovery.Candidate(level.dimension().location()+"/"+pos.asLong(),
                family.resource(),balance,limit,source));
        }
        return List.of();
    }
}
