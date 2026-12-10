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

    @Test void localFluidUsesNativeDrainWithoutMixingOrPartialPayment() {
        var tank=new FluidTank(1000);
        var water=new FluidStack(Fluids.WATER,100);
        tank.fill(water,FluidAction.EXECUTE);
        var live=new AtomicBoolean(true);
        var source=NativePaymentSources.localFluid(tank,water,live::get);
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
        assertThrows(IllegalStateException.class,()->source.debit(1));
        assertEquals(50,tank.getFluidAmount());
    }

    @Test void localFluidRejectsFalseReceiptWithoutCreditingOutput() {
        var tank=new FluidTank(1000) {
            @Override public FluidStack drain(FluidStack resource,FluidAction action) {
                if(action.execute()) return resource.copy();
                return super.drain(resource,action);
            }
        };
        var water=new FluidStack(Fluids.WATER,100);
        tank.fill(water,FluidAction.EXECUTE);
        var source=NativePaymentSources.localFluid(tank,water,()->true);
        assertThrows(IllegalStateException.class,()->source.debit(10));
        assertEquals(100,tank.getFluidAmount());
    }

    @Test void localFluidChecksRevocationDuringSimulation() {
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
        var source=NativePaymentSources.localFluid(tank,water,live::get);
        assertEquals(0,source.debit(10));
        assertEquals(100,tank.getFluidAmount());
    }

    @Test void bloodFluidResourcesAreSeparateExactRegistryIdentities() {
        assertEquals("fluid:neovitae:essentia_vitae_source",StationaryFluidProvider.VITAE.id());
        assertEquals("fluid:evilcraft:blood",StationaryFluidProvider.BLOOD.id());
        assertNotEquals(StationaryFluidProvider.VITAE,StationaryFluidProvider.BLOOD);
    }

    @Test void genericWhitelistAcceptsExactFluidRegardlessOfTankBrand() {
        var tank=new FluidTank(1000);
        tank.fill(new FluidStack(Fluids.WATER,500),FluidAction.EXECUTE);
        var quotes=StationaryFluidProvider.quotes(tank,StationaryFluidProvider.DEFAULT_FLUIDS);
        assertEquals(1,quotes.size());
        assertEquals(StationaryFluidProvider.WATER,quotes.getFirst().resource());
        assertEquals(500,quotes.getFirst().fluid().getAmount());
        assertTrue(StationaryFluidProvider.quotes(tank,java.util.Set.of(StationaryFluidProvider.LAVA)).isEmpty());
        assertEquals("fluid:astralsorcery:liquid_starlight",StationaryFluidProvider.STARLIGHT.id());
        assertEquals("fluid:extrabotany:fluidedmana",StationaryFluidProvider.LIQUID_MANA.id());
        assertNotEquals(StationaryMagicProvider.MANA,StationaryFluidProvider.LIQUID_MANA);
    }

    private static final class TwoTanks implements net.neoforged.neoforge.fluids.capability.IFluidHandler {
        final FluidTank[] tanks={new FluidTank(1000),new FluidTank(1000)};
        public int getTanks() { return tanks.length; }
        public FluidStack getFluidInTank(int tank) { return tanks[tank].getFluid(); }
        public int getTankCapacity(int tank) { return tanks[tank].getCapacity(); }
        public boolean isFluidValid(int tank,FluidStack stack) { return tanks[tank].isFluidValid(stack); }
        public int fill(FluidStack stack,FluidAction action) {
            for(var tank:tanks) {
                int filled=tank.fill(stack,action);
                if(filled>0) return filled;
            }
            return 0;
        }
        public FluidStack drain(FluidStack stack,FluidAction action) {
            for(var tank:tanks) {
                var drained=tank.drain(stack,action);
                if(!drained.isEmpty()) return drained;
            }
            return FluidStack.EMPTY;
        }
        public FluidStack drain(int amount,FluidAction action) {
            for(var tank:tanks) {
                var drained=tank.drain(amount,action);
                if(!drained.isEmpty()) return drained;
            }
            return FluidStack.EMPTY;
        }
    }

    @Test void genericProviderKeepsMultiTankFluidsSeparateAndRejectsAmbiguousChambers() {
        var handler=new TwoTanks();
        var water=new FluidStack(Fluids.WATER,100);
        var lava=new FluidStack(Fluids.LAVA,200);
        handler.tanks[0].fill(water,FluidAction.EXECUTE);
        handler.tanks[1].fill(lava,FluidAction.EXECUTE);
        var quotes=StationaryFluidProvider.quotes(handler,StationaryFluidProvider.DEFAULT_FLUIDS);
        assertEquals(2,quotes.size());
        var target=quotes.stream().filter(q->q.resource().equals(StationaryFluidProvider.LAVA)).findFirst().orElseThrow();
        var source=NativePaymentSources.stationaryFluid(handler,target.fluid(),target.tank(),target.tanks(),()->true);
        assertEquals(50,source.debit(50));
        assertEquals(100,handler.tanks[0].getFluidAmount());
        assertEquals(150,handler.tanks[1].getFluidAmount());
        handler.tanks[0].drain(100,FluidAction.EXECUTE);
        handler.tanks[0].fill(lava,FluidAction.EXECUTE);
        assertTrue(StationaryFluidProvider.quotes(handler,StationaryFluidProvider.DEFAULT_FLUIDS).isEmpty());
        assertThrows(IllegalStateException.class,()->source.debit(20));
        assertEquals(200,handler.tanks[0].getFluidAmount());
        assertEquals(150,handler.tanks[1].getFluidAmount());
    }
}
