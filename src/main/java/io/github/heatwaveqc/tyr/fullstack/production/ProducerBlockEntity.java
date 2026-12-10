package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.Objects;
import java.util.function.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.Slot;

/**
 * Native persistence/liveness bridge for a future registered producer type.
 * Concrete owner must supply claims, recipe acceptance, ticking, drops and payment commitment.
 * No public block, ticker or capability registration is enabled by this class alone.
 */
public abstract class ProducerBlockEntity extends BlockEntity {
    private final ProducerTopology topology;
    private ProducerRuntime runtime;
    private boolean ticking;
    // Preserve incompatible data verbatim. Never run or expose a replacement empty inventory.
    private CompoundTag quarantinedRuntime, quarantinedInventory;

    protected ProducerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, ProducerTopology topology) {
        super(type,pos,state);
        this.topology=Objects.requireNonNull(topology);
        this.runtime=new ProducerRuntime(topology,this::setChanged);
    }

    protected final ProducerTopology topology() { return topology; }
    protected final ProducerInventory inventory() { return runtime.inventory(); }
    protected Object configurationIdentity() { return null; }
    protected final ProducerRuntime.DiagnosticSnapshot diagnosticSnapshot() { return runtime.diagnosticSnapshot(); }
    /** Removal/drop handling must not interrupt an active cycle or ambiguous export. */
    protected final boolean hasUnsettledState() { return ticking || quarantined() || runtime.hasUnsettledState(); }
    protected final boolean quarantined() { return quarantinedRuntime!=null || quarantinedInventory!=null; }
    protected final boolean live() {
        Level current=getLevel();
        return !quarantined() && current!=null && !current.isClientSide && !isRemoved()
            && current.hasChunkAt(getBlockPos()) && current.getBlockEntity(getBlockPos())==this;
    }

    protected final IItemHandler itemCapability(Direction side, BooleanSupplier access, BiPredicate<Slot,ItemStack> accepts) {
        var captured=runtime.inventory();
        return captured.view(side,() -> live() && !ticking && !runtime.busy() && !runtime.faulted() && runtime.inventory()==captured && access.getAsBoolean(),accepts);
    }

    protected final IFluidHandler fluidCapability(Direction side, BooleanSupplier access, BiPredicate<Slot,FluidStack> accepts) {
        var captured=runtime.inventory();
        return captured.fluidView(side,() -> live() && !ticking && !runtime.busy() && !runtime.faulted() && runtime.inventory()==captured && access.getAsBoolean(),accepts);
    }

    /** Never look up a neighbor in an unloaded chunk or bypass owner-provided target authorization. */
    protected final int exportProducts(BiPredicate<BlockPos,Direction> authorizedTarget) {
        if (!live() || runtime.busy() || runtime.faulted() || topology.exportFace()==null) return 0;
        var side=Direction.valueOf(topology.exportFace().name());
        var target=getBlockPos().relative(side);
        var current=getLevel();
        var captured=runtime.inventory();
        BooleanSupplier allowed=() -> live() && runtime.inventory()==captured && current==getLevel()
            && current.hasChunkAt(target) && authorizedTarget.test(target,side.getOpposite());
        if (!allowed.getAsBoolean()) return 0;
        var targetState=current.getBlockState(target);
        var targetEntity=current.getBlockEntity(target);
        var receiver=current.getCapability(Capabilities.ItemHandler.BLOCK,target,side.getOpposite());
        if (receiver==null) return 0;
        return captured.exportTo(receiver,() -> allowed.getAsBoolean()
            && current.getBlockState(target)==targetState && current.getBlockEntity(target)==targetEntity
            && (targetEntity==null || !targetEntity.isRemoved()));
    }

    /** Concrete ticker invokes only on loaded server ticks. Export before boundary and after settlement. */
    protected final ProducerRuntime.TickResult tickProduction(int interval,int maxUnits,
            ProducerRuntime.Environment environment,java.util.random.RandomGenerator random,
            BiPredicate<BlockPos,Direction> authorizedTarget) {
        if (!live() || ticking || runtime.busy() || runtime.faulted()) return new ProducerRuntime.TickResult(false,0);
        ticking=true;
        var captured=runtime;
        try {
            var identity=configurationIdentity();
            if(identity!=null) captured.observeConfiguration(identity);
            captured.prepare(environment);
            if (!captured.boundaryNext(interval)) return captured.tick(interval,maxUnits,environment,random);
            exportProducts(authorizedTarget);
            if (!live() || runtime!=captured) return new ProducerRuntime.TickResult(false,0);
            var result=captured.tick(interval,maxUnits,new ProducerRuntime.Environment() {
                public java.util.Optional<ProducerRuntime.Job> job(ProducerTopology.Channel channel) { return environment.job(channel); }
                public java.util.List<ProductionPlanner.Reservoir> reservoirs(ProducerTopology.Channel channel,ProducerRuntime.Job job) {
                    return environment.reservoirs(channel,job);
                }
                public PaymentExecutor.Resolver resolver(ProducerTopology.Channel channel) { return environment.resolver(channel); }
                public boolean live() { return ProducerBlockEntity.this.live() && runtime==captured
                    && (identity==null || identity==configurationIdentity()) && environment.live(); }
            },random);
            if (result.completedUnits()>0 && runtime==captured) exportProducts(authorizedTarget);
            return result;
        } finally { ticking=false; }
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag,registries);
        if(quarantined()) {
            if(quarantinedRuntime!=null) tag.put("producer_runtime",Objects.requireNonNull(quarantinedRuntime.get("original")).copy());
            if(quarantinedInventory!=null) tag.put("producer_inventory",Objects.requireNonNull(quarantinedInventory.get("original")).copy());
        } else tag.put("producer_runtime",runtime.save(registries));
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag,registries);
        quarantinedRuntime=null;
        quarantinedInventory=null;
        try {
            if (tag.contains("producer_runtime")) {
                if (!tag.contains("producer_runtime",Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid producer runtime");
                runtime=ProducerRuntime.restore(topology,this::setChanged,registries,tag.getCompound("producer_runtime"));
            } else if (tag.contains("producer_inventory")) {
                if (!tag.contains("producer_inventory",Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid producer inventory");
                runtime=ProducerRuntime.fromInventory(topology,this::setChanged,registries,tag.getCompound("producer_inventory"));
            } else runtime=new ProducerRuntime(topology,this::setChanged);
        } catch (RuntimeException incompatible) {
            // Keep the original tags, including malformed types, for an explicit migration/recovery.
            if(tag.contains("producer_runtime")) {
                quarantinedRuntime=new CompoundTag();
                quarantinedRuntime.put("original",Objects.requireNonNull(tag.get("producer_runtime")).copy());
            }
            if(tag.contains("producer_inventory")) {
                quarantinedInventory=new CompoundTag();
                quarantinedInventory.put("original",Objects.requireNonNull(tag.get("producer_inventory")).copy());
            }
            runtime=new ProducerRuntime(topology,this::setChanged);
        }
    }
}
