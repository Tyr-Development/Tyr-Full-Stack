package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.Objects;
import java.util.function.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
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
    private ProducerRuntime.BlockLoad blockLoad;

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
    protected final boolean quarantined() { return blockLoad!=null && blockLoad.quarantined(); }

    /** Native, authorized recovery removal, not a player-facing break/drop registration.
     * A successful caller receives one compact payload only after the original block is gone.
     * Construction appearance and eventual block-item/drop delivery remain content wiring.
     */
    protected final java.util.Optional<CompoundTag> removeForRecovery(BooleanSupplier authorized) {
        if(!live() || hasUnsettledState() || !authorized.getAsBoolean() || !live() || hasUnsettledState())
            return java.util.Optional.empty();
        var current=getLevel();
        var pos=getBlockPos();
        var state=current.getBlockState(pos);
        var captured=runtime;
        BooleanSupplier present=()->current==getLevel() && current.hasChunkAt(pos)
            && current.getBlockEntity(pos)==this && current.getBlockState(pos)==state && !isRemoved();
        BooleanSupplier absent=()->current.hasChunkAt(pos) && current.getBlockEntity(pos)!=this
            && current.getBlockState(pos).getBlock()!=state.getBlock() && isRemoved();
        return captured.inventory().removeForRecovery(current.registryAccess(),
            ()->present.getAsBoolean() && runtime==captured && authorized.getAsBoolean()
                && runtime==captured && present.getAsBoolean() && current.removeBlock(pos,false),present,absent);
    }

    /** Explicit admin/owner recovery of quarantined data using the known original layout.
     * No automatic inference from corrupt snapshots. A failed recovery leaves raw NBT untouched.
     */
    protected final boolean recoverLayout(ProducerTopology original,BooleanSupplier authorized) {
        if(!quarantined() || ticking || runtime.busy() || !attachedOnServer() || !authorized.getAsBoolean()
            || !attachedOnServer() || !quarantined()) return false;
        try {
            var recovered=blockLoad.recover(original,topology,this::setChanged,getLevel().registryAccess());
            runtime=recovered.runtime();
            blockLoad=recovered;
            setChanged();
            return true;
        } catch(RuntimeException incompatible) {
            return false;
        }
    }

    private boolean attachedOnServer() {
        Level current=getLevel();
        return current!=null && !current.isClientSide && !isRemoved()
            && current.hasChunkAt(getBlockPos()) && current.getBlockEntity(getBlockPos())==this;
    }
    protected final boolean live() {
        return !quarantined() && !runtime.inventory().sealedForRemoval() && attachedOnServer();
    }

    private boolean accessible(ProducerInventory captured) {
        return live() && !ticking && !runtime.busy() && !runtime.faulted() && runtime.inventory()==captured;
    }

    protected final IItemHandler itemCapability(Direction side, BooleanSupplier access, BiPredicate<Slot,ItemStack> accepts) {
        var captured=runtime.inventory();
        return captured.view(side,() -> accessible(captured) && access.getAsBoolean() && accessible(captured),(slot,stack)->accepts.test(slot,stack) && accessible(captured));
    }

    protected final IFluidHandler fluidCapability(Direction side, BooleanSupplier access, BiPredicate<Slot,FluidStack> accepts) {
        var captured=runtime.inventory();
        return captured.fluidView(side,() -> accessible(captured) && access.getAsBoolean() && accessible(captured),(slot,stack)->accepts.test(slot,stack) && accessible(captured));
    }

    /** Never look up a neighbor in an unloaded chunk or bypass owner-provided target authorization. */
    protected final int exportProducts(BiPredicate<BlockPos,Direction> authorizedTarget) {
        if (!live() || runtime.busy() || runtime.faulted() || topology.exportFace()==null) return 0;
        var side=Direction.valueOf(topology.exportFace().name());
        var target=getBlockPos().relative(side);
        var current=getLevel();
        var captured=runtime.inventory();
        BooleanSupplier allowed=() -> live() && runtime.inventory()==captured && current==getLevel()
            && current.hasChunkAt(target) && authorizedTarget.test(target,side.getOpposite())
            && live() && runtime.inventory()==captured && current==getLevel() && current.hasChunkAt(target);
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
            captured.prepare(environment,identity);
            if (!captured.boundaryNext(interval)) return captured.tick(interval,maxUnits,environment,random);
            exportProducts(authorizedTarget);
            if (!live() || runtime!=captured) return new ProducerRuntime.TickResult(false,0);
            var result=captured.tick(interval,maxUnits,new ProducerRuntime.Environment() {
                public java.util.Optional<ProducerRuntime.Job> job(ProducerTopology.Channel channel) { return environment.job(channel); }
                public java.util.List<ProductionPlanner.Reservoir> reservoirs(ProducerTopology.Channel channel,ProducerRuntime.Job job) {
                    return environment.reservoirs(channel,job);
                }
                public PaymentExecutor.Resolver resolver(ProducerTopology.Channel channel) { return environment.resolver(channel); }
                public java.util.List<ProductionPlanner.Reservoir> afterPayment(
                        java.util.List<ProductionPlanner.Reservoir> previous,ProductionPlanner.Plan plan) {
                    return environment.afterPayment(previous,plan);
                }
                public java.util.Map<ProductionRecipe.ResourceKey,Long> repairDivisors() { return environment.repairDivisors(); }
                public void beginBoundary() { environment.beginBoundary(); }
                public void endBoundary() { environment.endBoundary(); }
                public boolean live() { return ProducerBlockEntity.this.live() && runtime==captured
                    && (identity==null || identity==configurationIdentity()) && environment.live(); }
            },random);
            if (result.completedUnits()>0 && runtime==captured) exportProducts(authorizedTarget);
            return result;
        } finally { ticking=false; }
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag,registries);
        if(blockLoad!=null && blockLoad.quarantined()) blockLoad.write(tag,registries);
        else tag.put("producer_runtime",runtime.save(registries));
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag,registries);
        blockLoad=ProducerRuntime.loadBlock(topology,this::setChanged,registries,tag);
        runtime=blockLoad.runtime();
    }
}
