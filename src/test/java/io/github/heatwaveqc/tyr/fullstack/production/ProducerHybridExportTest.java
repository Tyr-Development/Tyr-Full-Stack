package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

class ProducerHybridExportTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static ProducerTopology layout() {
        return new ProducerTopology(List.of(
            new Slot("socket",Role.SOCKET,1,Set.of(Face.NORTH),Set.of(Face.NORTH),
                new FluidPort(1000,Set.of(Face.SOUTH),Set.of())),
            new Slot("product",Role.PRODUCT,2048,Set.of(),Set.of(Face.UP))),
            List.of(new Channel("channel",List.of("socket"),null,null,List.of("product"))),Face.UP);
    }
    private static RegistryAccess access() { return RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY); }

    @Test void itemFluidExclusivityAndIndependentAccess() {
        var dirty=new AtomicInteger();
        var inv=new ProducerInventory(layout(),dirty::incrementAndGet);
        var north=inv.view(Direction.NORTH,()->true,(s,i)->true);
        var south=inv.fluidView(Direction.SOUTH,()->true,(s,f)->true);
        var manual=inv.manualFluidView("socket",()->true,(s,f)->true);
        var water=new FluidStack(Fluids.WATER,1000);
        assertTrue(north.insertItem(0,new ItemStack(Items.STONE),false).isEmpty());
        assertEquals(0,south.fill(water,FluidAction.EXECUTE));
        assertFalse(north.extractItem(0,1,false).isEmpty());
        assertEquals(1000,south.fill(water,FluidAction.SIMULATE));
        assertTrue(inv.socketFluid("socket").isEmpty());
        assertEquals(1000,south.fill(water,FluidAction.EXECUTE));
        assertFalse(north.insertItem(0,new ItemStack(Items.STONE),false).isEmpty());
        assertTrue(south.drain(1000,FluidAction.EXECUTE).isEmpty());
        assertEquals(1000,manual.drain(water,FluidAction.EXECUTE).getAmount());
        assertTrue(inv.socketFluid("socket").isEmpty());
        assertEquals(4,dirty.get());
    }

    @Test void fluidSnapshotAndDefaultDeny() {
        var layout=ProducerTopologyTest.font();
        var inv=new ProducerInventory(layout,()->{});
        var water=new FluidStack(Fluids.WATER,1000);
        assertEquals(0,inv.fluidView(null,()->true,(s,f)->true).fill(water,FluidAction.EXECUTE));
        assertEquals(1000,inv.manualFluidView("ns_a",()->true,(s,f)->true).fill(water,FluidAction.EXECUTE));
        var restored=ProducerInventory.restore(layout,()->{},access(),inv.save(access()));
        assertEquals(1000,restored.socketFluid("ns_a").getAmount());
        assertTrue(FluidStack.isSameFluidSameComponents(water,restored.socketFluid("ns_a")));
        assertFalse(restored.manualView(()->true,(s,i)->true).insertItem(layout.index("ns_a"),new ItemStack(Items.STONE),false).isEmpty());
        var corrupt=inv.save(access());
        var entry=corrupt.getCompound("slots").getCompound("ns_a");
        entry.putLong("count",1);
        entry.put("item",new ItemStack(Items.STONE).save(access()));
        assertThrows(IllegalArgumentException.class,()->ProducerInventory.restore(layout,()->{},access(),corrupt));
    }

    @Test void exportActualRemainderAndLiveGuard() {
        var inv=new ProducerInventory(layout(),()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),150);
        var receiver=new ItemStackHandler(1);
        receiver.setStackInSlot(0,new ItemStack(Items.STONE,60));
        assertEquals(4,inv.exportTo(receiver,()->true));
        assertEquals(146,inv.count("product"));
        assertEquals(64,receiver.getStackInSlot(0).getCount());
        assertEquals(0,inv.exportTo(receiver,()->true));
        receiver.setStackInSlot(0,ItemStack.EMPTY);
        assertEquals(0,inv.exportTo(receiver,()->false));
        assertEquals(64,inv.exportTo(receiver,()->true));
        assertEquals(82,inv.count("product"));
    }

    @Test void revocationDuringSimulationPreventsExecution() {
        var inv=new ProducerInventory(layout(),()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),64);
        var live=new AtomicBoolean(true);
        var receiver=new ItemStackHandler(1) {
            @Override public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
                if (!simulate) fail("Access revoked before execute");
                live.set(false);
                return ItemStack.EMPTY;
            }
        };
        assertEquals(0,inv.exportTo(receiver,live::get));
        assertEquals(64,inv.count("product"));
        assertEquals(0,inv.uncertainExport("product"));
    }

    @Test void uncertainExportAbandonsOnlyOfferedStackAndCannotReenter() {
        var inv=new ProducerInventory(layout(),()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),100);
        var source=inv.view(Direction.UP,()->true,(s,i)->true);
        var receiver=new ItemStackHandler(1) {
            @Override public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
                assertTrue(source.extractItem(1,1,false).isEmpty());
                if (!simulate) throw new IllegalStateException("unknown external side effect");
                return ItemStack.EMPTY;
            }
        };
        assertEquals(0,inv.exportTo(receiver,()->true));
        assertEquals(0,inv.uncertainExport("product"));
        assertEquals(36,inv.count("product"));
        var restored=ProducerInventory.restore(layout(),()->{},access(),inv.save(access()));
        assertEquals(36,restored.count("product"));
        assertEquals(0,restored.uncertainExport("product"));
        assertEquals(36,restored.exportTo(new ItemStackHandler(1),()->true));
        assertEquals(0,restored.count("product"));
    }
    @Test void removalHandoffPreservesBulkAndFluidAndSealsOldViews() {
        var layout=layout();
        var inv=new ProducerInventory(layout,()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),2048);
        var fluid=inv.manualFluidView("socket",()->true,(s,f)->true);
        assertEquals(1000,fluid.fill(new FluidStack(Fluids.WATER,1000),FluidAction.EXECUTE));
        var output=inv.view(Direction.UP,()->true,(s,i)->true);
        var snapshot=inv.sealForRemoval(access()).orElseThrow();
        assertTrue(inv.sealForRemoval(access()).isEmpty());
        assertTrue(output.extractItem(1,64,false).isEmpty());
        assertTrue(fluid.drain(1000,FluidAction.EXECUTE).isEmpty());
        assertEquals(0,inv.exportTo(new ItemStackHandler(1),()->true));
        assertFalse(inv.appendPaidProduct("product",new ItemStack(Items.STONE),1));
        var restored=ProducerInventory.restore(layout,()->{},access(),snapshot);
        assertEquals(2048,restored.count("product"));
        assertEquals(1000,restored.socketFluid("socket").getAmount());
        // Abort before any payload delivery restores access without losing the original state.
        inv.cancelRemoval();
        assertEquals(64,output.extractItem(1,64,false).getCount());
        assertEquals(1984,inv.count("product"));
    }
    @Test void removalOnlyReleasesPayloadAfterVerifiedSourceAbsence() {
        var inv=new ProducerInventory(layout(),()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),100);
        var present=new AtomicBoolean(true);
        var output=inv.view(Direction.UP,()->true,(s,i)->true);
        assertTrue(inv.removeForRecovery(access(),()->false,present::get,()->!present.get()).isEmpty());
        assertEquals(100,inv.count("product"));
        assertFalse(inv.sealedForRemoval());
        assertTrue(inv.removeForRecovery(access(),()->true,present::get,()->!present.get()).isEmpty());
        assertFalse(inv.sealedForRemoval());
        var payload=inv.removeForRecovery(access(),()->{
            assertTrue(output.extractItem(1,64,false).isEmpty());
            present.set(false);
            return true;
        },present::get,()->!present.get()).orElseThrow();
        assertTrue(inv.sealedForRemoval());
        assertEquals(100,ProducerInventory.restore(layout(),()->{},access(),payload).count("product"));
        assertTrue(inv.removeForRecovery(access(),()->true,present::get,()->!present.get()).isEmpty());
    }

    @Test void uncertainRemovalNeverReleasesPayloadOrReopensMissingSource() {
        var inv=new ProducerInventory(layout(),()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),64);
        var present=new AtomicBoolean(true);
        assertTrue(inv.removeForRecovery(access(),()->{
            present.set(false);
            throw new IllegalStateException("unknown removal effect");
        },present::get,()->!present.get()).isEmpty());
        assertTrue(inv.sealedForRemoval());
        assertEquals(64,inv.count("product"));
    }

    @Test void migrationPreservesStableSlotsAndRefusesOccupiedRemoval() {
        var source=layout();
        var inv=new ProducerInventory(source,()->{});
        inv.appendPaidProduct("product",new ItemStack(Items.STONE),150);
        inv.manualFluidView("socket",()->true,(s,f)->true).fill(new FluidStack(Fluids.WATER,1000),FluidAction.EXECUTE);
        var reduced=new ProducerTopology(List.of(
            new Slot("socket",Role.SOCKET,1,Set.of(),Set.of(),new FluidPort(250,Set.of(),Set.of())),
            new Slot("product",Role.PRODUCT,64,Set.of(),Set.of(Face.UP)),
            new Slot("extra",Role.PRODUCT,2048,Set.of(),Set.of(Face.UP))),
            List.of(new Channel("channel",List.of("socket"),null,null,List.of("product","extra"))),Face.UP);
        var mapped=inv.migrate(reduced,()->{},access());
        assertEquals(150,mapped.count("product"));
        assertEquals(1000,mapped.socketFluid("socket").getAmount());
        assertEquals(0,mapped.count("extra"));
        var renamed=new ProducerTopology(List.of(
            new Slot("socket",Role.SOCKET,1,Set.of(),Set.of(),new FluidPort(1000,Set.of(),Set.of())),
            new Slot("other",Role.PRODUCT,2048,Set.of(),Set.of(Face.UP))),
            List.of(new Channel("channel",List.of("socket"),null,null,List.of("other"))),Face.UP);
        assertThrows(IllegalArgumentException.class,()->inv.migrate(renamed,()->{},access()));
        assertEquals(150,inv.count("product"));
        assertEquals(1000,inv.socketFluid("socket").getAmount());
    }
}
