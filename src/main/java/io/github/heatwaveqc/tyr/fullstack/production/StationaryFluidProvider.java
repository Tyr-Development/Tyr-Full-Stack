package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Standard stationary native fluid capability; whitelist the fluid, not the tank brand. */
public final class StationaryFluidProvider implements ProviderDiscovery.Provider {
    public static final ResourceKey VITAE=new ResourceKey("fluid:neovitae:essentia_vitae_source");
    public static final ResourceKey BLOOD=new ResourceKey("fluid:evilcraft:blood");
    public static final ResourceKey STARLIGHT=new ResourceKey("fluid:astralsorcery:liquid_starlight");
    public static final ResourceKey LIQUID_MANA=new ResourceKey("fluid:extrabotany:fluidedmana");
    public static final ResourceKey WATER=new ResourceKey("fluid:minecraft:water");
    public static final ResourceKey LAVA=new ResourceKey("fluid:minecraft:lava");
    public static final Set<ResourceKey> DEFAULT_FLUIDS=Set.of(VITAE,BLOOD,STARLIGHT,LIQUID_MANA,WATER,LAVA);

    /** Caller proves authorization and finite stationary backing identity. Unknown or remote
     * backing is ineligible; aliases must have the same canonical ID.
     */
    public interface Access {
        boolean allowed(BlockPos pos,Direction side);
        boolean allowed(BlockPos pos,Direction side,ResourceKey resource);
        Optional<String> backingId(BlockPos pos,Direction side,IFluidHandler handler,ResourceKey resource);
    }
    private final ServerLevel level;
    private final BooleanSupplier ownerLive;
    private final Access access;
    private final Set<ResourceKey> whitelist;

    public StationaryFluidProvider(ServerLevel level,BooleanSupplier ownerLive,Access access,Set<ResourceKey> whitelist) {
        this.level=Objects.requireNonNull(level);
        this.ownerLive=Objects.requireNonNull(ownerLive);
        this.access=Objects.requireNonNull(access);
        this.whitelist=Set.copyOf(whitelist);
        if(this.whitelist.size()>64 || this.whitelist.stream().anyMatch(k->!k.id().matches("fluid:[a-z0-9_.-]+:[a-z0-9_./-]+")))
            throw new IllegalArgumentException("Invalid fluid whitelist");
    }

    record FluidQuote(ResourceKey resource,int tank,int tanks,FluidStack fluid) {}
    static ResourceKey key(FluidStack stack) {
        return new ResourceKey("fluid:"+BuiltInRegistries.FLUID.getKey(stack.getFluid()));
    }

    /** Native typed drain cannot target an index; exclude ambiguous same-fluid compartments. */
    static List<FluidQuote> quotes(IFluidHandler handler,Set<ResourceKey> whitelist) {
        int count=handler.getTanks();
        if(count<1 || count>64) return List.of();
        var found=new LinkedHashMap<ResourceKey,FluidQuote>();
        var ambiguous=new HashSet<ResourceKey>();
        for(int i=0;i<count;i++) {
            var fluid=handler.getFluidInTank(i).copy();
            if(fluid.isEmpty()) continue;
            var key=key(fluid);
            if(!whitelist.contains(key)) continue;
            if(found.putIfAbsent(key,new FluidQuote(key,i,count,fluid))!=null) ambiguous.add(key);
        }
        ambiguous.forEach(found::remove);
        return List.copyOf(found.values());
    }

    @Override public List<ProviderDiscovery.Candidate> at(BlockPos pos) {
        if(!ownerLive.getAsBoolean() || !level.hasChunkAt(pos)) return List.of();
        var block=level.getBlockState(pos).getBlock();
        var tile=level.getBlockEntity(pos);
        if(tile==null) return List.of();
        BooleanSupplier attached=()->ownerLive.getAsBoolean() && level.hasChunkAt(pos)
            && level.getBlockState(pos).getBlock()==block && level.getBlockEntity(pos)==tile && !tile.isRemoved();
        var candidates=new ArrayList<ProviderDiscovery.Candidate>();
        var seen=new HashSet<List<String>>();
        for(var side:Direction.values()) {
            BooleanSupplier sideAllowed=()->attached.getAsBoolean() && access.allowed(pos,side) && attached.getAsBoolean();
            if(!sideAllowed.getAsBoolean()) continue;
            var handler=level.getCapability(Capabilities.FluidHandler.BLOCK,pos,side);
            if(handler==null || !sideAllowed.getAsBoolean()) continue;
            for(var quote:quotes(handler,whitelist)) {
                var resource=quote.resource();
                BooleanSupplier permitted=()->sideAllowed.getAsBoolean() && access.allowed(pos,side,resource)
                    && sideAllowed.getAsBoolean();
                if(!permitted.getAsBoolean()) continue;
                var id=access.backingId(pos,side,handler,resource);
                if(id.isEmpty() || !permitted.getAsBoolean()) continue;
                var alias=List.of(id.orElseThrow(),resource.id());
                if(seen.contains(alias)) continue;
                BooleanSupplier live=()->permitted.getAsBoolean()
                    && level.getCapability(Capabilities.FluidHandler.BLOCK,pos,side)==handler
                    && permitted.getAsBoolean()
                    && access.backingId(pos,side,handler,resource).equals(id) && permitted.getAsBoolean();
                var source=NativePaymentSources.stationaryFluid(handler,quote.fluid(),quote.tank(),quote.tanks(),live);
                int balance=quote.fluid().getAmount();
                long limit=source.available(balance);
                if(limit<=0 || !live.getAsBoolean()) continue;
                candidates.add(new ProviderDiscovery.Candidate(id.orElseThrow(),resource,balance,limit,source));
                seen.add(alias);
                if(candidates.size()>64) return List.of();
            }
        }
        return List.copyOf(candidates);
    }
}
