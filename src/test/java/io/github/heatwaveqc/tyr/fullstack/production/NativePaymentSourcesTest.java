package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.concurrent.atomic.AtomicBoolean;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativePaymentSourcesTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }
    @Test void energySimulationAndMeasuredExtractionRespectNativeLimits() {
        var store = new EnergyStorage(100,100,10,100);
        var live = new AtomicBoolean(true);
        var adapter = NativePaymentSources.energy(store,live::get);
        assertEquals(10,adapter.available(30));
        assertEquals(100,store.getEnergyStored());
        assertEquals(10,adapter.debit(30));
        assertEquals(90,store.getEnergyStored());
        live.set(false);
        assertEquals(0,adapter.debit(10));
        assertEquals(90,store.getEnergyStored());
        assertThrows(IllegalArgumentException.class,() -> adapter.available((long)Integer.MAX_VALUE+1));
    }
    @Test void revocationDuringNativeCanExtractPreventsDebit() {
        var live=new AtomicBoolean(true);
        var store=new EnergyStorage(100,100,100,100) {
            @Override public boolean canExtract() {
                live.set(false);
                return true;
            }
        };
        var adapter=NativePaymentSources.energy(store,live::get);
        assertEquals(0,adapter.debit(10));
        assertEquals(100,store.getEnergyStored());
    }
    @Test void measuredIntegerStoreSimulatesWithoutMutationAndRequiresFullDebit() {
        var balance=new java.util.concurrent.atomic.AtomicInteger(15);
        var writes=new java.util.concurrent.atomic.AtomicInteger();
        var live=new AtomicBoolean(true);
        var source=NativePaymentSources.measuredInteger(balance::get,(before,n)->{
            writes.incrementAndGet(); balance.set(before-n);
        },live::get);
        assertEquals(10,source.available(10));
        assertEquals(15,source.available(20));
        assertEquals(0,writes.get());
        assertEquals(0,source.debit(20));
        assertEquals(0,writes.get());
        assertEquals(10,source.debit(10));
        assertEquals(5,balance.get());
        live.set(false);
        assertEquals(0,source.debit(5));
        assertEquals(5,balance.get());
        assertEquals(1,writes.get());
    }

    @Test void measuredIntegerStoreRejectsInvalidNativeReceipts() {
        var balance=new java.util.concurrent.atomic.AtomicInteger(20);
        var shortSource=NativePaymentSources.measuredInteger(balance::get,(before,n)->balance.set(before-1),()->true);
        assertEquals(1,shortSource.debit(8));
        assertEquals(19,balance.get());
        var invalid=NativePaymentSources.measuredInteger(balance::get,(before,n)->balance.set(before-n-1),()->true);
        assertThrows(IllegalStateException.class,()->invalid.debit(8));
    }

    @Test void measuredIntegerStoreRechecksPermissionAfterRead() {
        var live=new AtomicBoolean(true);
        var writes=new java.util.concurrent.atomic.AtomicInteger();
        var source=NativePaymentSources.measuredInteger(()->{live.set(false);return 100;},
            (before,n)->writes.incrementAndGet(),live::get);
        assertEquals(0,source.debit(10));
        assertEquals(0,writes.get());
    }

    @Test void nativeFluidUsesTypedDrainWithoutPartialKnownPayment() {
        var tank=new FluidTank(1000);
        var water=new FluidStack(Fluids.WATER,100);
        tank.fill(water,FluidAction.EXECUTE);
        var live=new AtomicBoolean(true);
        var source=NativePaymentSources.fluid(tank,water,live::get);
        assertEquals(100,source.available(150));
        assertEquals(100,tank.getFluidAmount());
        assertEquals(0,source.debit(150));
        assertEquals(100,tank.getFluidAmount());
        assertEquals(60,source.debit(60));
        assertEquals(40,tank.getFluidAmount());
        live.set(false);
        assertEquals(0,source.debit(40));
        assertEquals(40,tank.getFluidAmount());
        live.set(true);
        assertEquals(40,source.debit(40));
        assertTrue(tank.getFluid().isEmpty());
        assertEquals(0,source.available(1));
        tank.fill(new FluidStack(Fluids.LAVA,50),FluidAction.EXECUTE);
        assertEquals(0,source.debit(1));
        assertEquals(50,tank.getFluidAmount());
    }

    @Test void nativeFluidRejectsWrongIdentityAndOversizedReceipts() {
        var water=new FluidStack(Fluids.WATER,100);
        var tank=new FluidTank(1000) {
            @Override public FluidStack drain(FluidStack resource,FluidAction action) {
                if(action.execute()) return new FluidStack(Fluids.LAVA,resource.getAmount());
                return super.drain(resource,action);
            }
        };
        tank.fill(water,FluidAction.EXECUTE);
        var source=NativePaymentSources.fluid(tank,water,()->true);
        assertThrows(IllegalStateException.class,()->source.debit(10));
        var oversized=new FluidTank(1000) {
            @Override public FluidStack drain(FluidStack resource,FluidAction action) {
                return resource.copyWithAmount(resource.getAmount()+1);
            }
        };
        assertThrows(IllegalStateException.class,()->NativePaymentSources.fluid(oversized,water,()->true).available(10));
    }

    @Test void nativeFluidChecksRevocationDuringSimulation() {
        var live=new AtomicBoolean(true);
        var tank=new FluidTank(1000) {
            @Override public FluidStack drain(FluidStack resource,FluidAction action) {
                var result=super.drain(resource,action);
                if(!action.execute()) live.set(false);
                return result;
            }
        };
        var water=new FluidStack(Fluids.WATER,100);
        tank.fill(water,FluidAction.EXECUTE);
        var source=NativePaymentSources.fluid(tank,water,live::get);
        assertEquals(0,source.debit(10));
        assertEquals(100,tank.getFluidAmount());
    }

    @Test void bloodFluidResourcesAreSeparateExactRegistryIdentities() {
        assertEquals("fluid:neovitae:essentia_vitae_source",StationaryFluidProvider.VITAE.id());
        assertEquals("fluid:evilcraft:blood",StationaryFluidProvider.BLOOD.id());
        assertNotEquals(StationaryFluidProvider.VITAE,StationaryFluidProvider.BLOOD);
    }

    @Test void genericWhitelistResolvesExactRegisteredIdentity() {
        var identity=StationaryFluidProvider.fluidIdentity(StationaryFluidProvider.WATER).orElseThrow();
        assertSame(Fluids.WATER,identity.getFluid());
        assertTrue(StationaryFluidProvider.fluidIdentity(new ProductionRecipe.ResourceKey("fluid:missing:unknown")).isEmpty());
        assertEquals("fluid:astralsorcery:liquid_starlight",StationaryFluidProvider.STARLIGHT.id());
        assertEquals("fluid:extrabotany:fluidedmana",StationaryFluidProvider.LIQUID_MANA.id());
        assertNotEquals(StationaryMagicProvider.MANA,StationaryFluidProvider.LIQUID_MANA);
    }

    /** A valid typed drain endpoint need not expose any useful compartment metadata. */
    private static final class OpaqueTanks implements net.neoforged.neoforge.fluids.capability.IFluidHandler {
        final FluidTank[] tanks={new FluidTank(1000),new FluidTank(1000)};
        public int getTanks() { throw new AssertionError("Producer must not inspect tank shape"); }
        public FluidStack getFluidInTank(int tank) { throw new AssertionError("Producer must not inspect compartments"); }
        public int getTankCapacity(int tank) { throw new AssertionError("Producer must not inspect capacity"); }
        public boolean isFluidValid(int tank,FluidStack stack) { throw new AssertionError("Producer must not inspect insertion"); }
        public int fill(FluidStack stack,FluidAction action) { throw new AssertionError("No insertion"); }
        public FluidStack drain(FluidStack stack,FluidAction action) {
            int remaining=stack.getAmount();
            for(var tank:tanks) {
                if(remaining==0) break;
                var drained=tank.drain(stack.copyWithAmount(remaining),action);
                remaining-=drained.getAmount();
            }
            int drained=stack.getAmount()-remaining;
            return drained==0?FluidStack.EMPTY:stack.copyWithAmount(drained);
        }
        public FluidStack drain(int amount,FluidAction action) { throw new AssertionError("Must request exact fluid"); }
    }

    @Test void nativeHandlerOwnsSameFluidCompartmentsAndCanAggregateThem() {
        var handler=new OpaqueTanks();
        var water=new FluidStack(Fluids.WATER,100);
        handler.tanks[0].fill(water,FluidAction.EXECUTE);
        handler.tanks[1].fill(water,FluidAction.EXECUTE);
        var source=NativePaymentSources.fluid(handler,water,()->true);
        assertEquals(200,source.available(250));
        assertEquals(150,source.debit(150));
        assertEquals(0,handler.tanks[0].getFluidAmount());
        assertEquals(50,handler.tanks[1].getFluidAmount());
        assertEquals(0,source.debit(51));
        assertEquals(50,handler.tanks[1].getFluidAmount());
    }

    @Test void nativeHandlerCanReturnShortExecutionButItIsNotFullPayment() {
        var water=new FluidStack(Fluids.WATER,100);
        var tank=new FluidTank(1000) {
            @Override public FluidStack drain(FluidStack stack,FluidAction action) {
                return super.drain(action.execute()?stack.copyWithAmount(1):stack,action);
            }
        };
        tank.fill(water,FluidAction.EXECUTE);
        var source=NativePaymentSources.fluid(tank,water,()->true);
        var allocation=new ProductionPlanner.Allocation("tank",StationaryFluidProvider.WATER,10,10);
        var plan=new ProductionPlanner.Plan(0,new ProductionRecipe.Outcome("minecraft:stone",1,1),java.util.List.of(allocation));
        assertEquals(PaymentExecutor.AttemptResult.FAILED,PaymentExecutor.payOnceResult(plan,a->java.util.Optional.of(source),()->true));
        assertEquals(99,tank.getFluidAmount());
    }
}
