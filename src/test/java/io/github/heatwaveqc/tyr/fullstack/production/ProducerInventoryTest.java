package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

class ProducerInventoryTest {
    @BeforeAll static void initializeRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void productsOnlyAndSimulatedPullsShareOneBuffer() {
        var topology = ProducerTopology.geomancy();
        var dirty = new AtomicInteger();
        var inventory = new ProducerInventory(topology, dirty::incrementAndGet);
        var live = new AtomicBoolean(true);
        var up = inventory.view(Direction.UP, live::get, (slot, stack) -> true);
        var unsided = inventory.view(null, live::get, (slot, stack) -> true);
        int product = topology.index("ns_primary");
        int socket = topology.index("ns_a");
        var stone = new ItemStack(Items.STONE, 64);
        assertEquals(64, up.insertItem(socket, stone, false).getCount());
        assertEquals(64, up.insertItem(product, stone, false).getCount());
        assertTrue(up.extractItem(socket, 64, false).isEmpty());
        assertTrue(inventory.appendPaidProduct("ns_primary", stone, 256));
        assertTrue(inventory.congested(topology.channels().getFirst()));
        assertFalse(inventory.congested(topology.channels().getLast()));
        assertEquals(64, up.extractItem(product, 256, true).getCount());
        assertEquals(256, inventory.count("ns_primary"));
        assertEquals(1, dirty.get());
        up.getStackInSlot(product).setCount(1);
        assertEquals(256, inventory.count("ns_primary"));
        assertEquals(64, unsided.extractItem(product, 256, false).getCount());
        assertEquals(192, inventory.count("ns_primary"));
        live.set(false);
        assertTrue(up.extractItem(product, 64, false).isEmpty());
        assertEquals(192, inventory.count("ns_primary"));
    }

    @Test void configurableInputIsSidedAndValidated() {
        var layout = new ProducerTopology(List.of(
            new Slot("seed", Role.SOCKET, 8, Set.of(Face.NORTH), Set.of()),
            new Slot("crop", Role.PRODUCT, 2048, Set.of(), Set.of(Face.UP))),
            List.of(new Channel("farm", List.of("seed"), null, null, List.of("crop"))), Face.UP);
        var inventory = new ProducerInventory(layout, () -> {});
        var north = inventory.view(Direction.NORTH, () -> true, (slot, stack) -> stack.is(Items.WHEAT_SEEDS));
        var south = inventory.view(Direction.SOUTH, () -> true, (slot, stack) -> true);
        var seeds = new ItemStack(Items.WHEAT_SEEDS, 16);
        assertEquals(16, south.insertItem(0, seeds, false).getCount());
        assertEquals(16, north.insertItem(0, new ItemStack(Items.DIRT, 16), false).getCount());
        assertEquals(8, north.insertItem(0, seeds, true).getCount());
        assertEquals(0, inventory.count("seed"));
        assertEquals(8, north.insertItem(0, seeds, false).getCount());
        assertEquals(8, inventory.count("seed"));
        assertTrue(north.extractItem(0, 8, false).isEmpty());
    }

    @Test void registrySnapshotPreservesComponentsAndBulkCount() {
        var layout = ProducerTopology.geomancy();
        var inventory = new ProducerInventory(layout, () -> {});
        var named = new ItemStack(Items.STONE);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("one"));
        var other = named.copy();
        other.set(DataComponents.CUSTOM_NAME, Component.literal("two"));
        assertTrue(inventory.appendPaidProduct("ns_primary", named, 1200));
        assertFalse(inventory.appendPaidProduct("ns_primary", other, 1));
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var saved = inventory.save(access);
        var restored = ProducerInventory.restore(layout, () -> {}, access, saved);
        assertEquals(1200, restored.count("ns_primary"));
        var pulled = restored.view(Direction.UP, () -> true, (slot, stack) -> false)
            .extractItem(layout.index("ns_primary"), 64, false);
        assertTrue(ItemStack.isSameItemSameComponents(named, pulled));
        assertEquals(1136, restored.count("ns_primary"));
        saved.getCompound("slots").remove("ns_primary");
        assertThrows(IllegalArgumentException.class, () -> ProducerInventory.restore(layout, () -> {}, access, saved));
    }
}
