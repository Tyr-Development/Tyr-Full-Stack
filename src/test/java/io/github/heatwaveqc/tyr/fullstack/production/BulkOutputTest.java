package io.github.heatwaveqc.tyr.fullstack.production;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BulkOutputTest {
    @Test void oneStackIsPermittedAndBulkCycleUsesLegalTransfers() {
        var buffer = BulkOutput.<String>empty().append("stone", 64, 64, 2048).orElseThrow();
        assertFalse(buffer.congested());
        buffer = buffer.append("stone", 64, 1984, 2048).orElseThrow();
        assertEquals(2048, buffer.count());
        assertTrue(buffer.congested());
        assertEquals(64, buffer.offer(2048));
        var simulation = buffer.removeAccepted(32);
        assertEquals(2016, simulation.count());
        assertEquals(2048, buffer.count());
        assertThrows(IllegalArgumentException.class, () -> simulation.removeAccepted(65));
        assertTrue(BulkOutput.supportsCycle(2048, 64, 1984));
        assertFalse(BulkOutput.supportsCycle(2048, 64, 1985));
    }

    @Test void thresholdUsesNativeLimitAndIncompatibleContentsArePreserved() {
        var buffer = new BulkOutput<>("same_item:component_a", 16, 16);
        assertFalse(buffer.congested());
        assertTrue(buffer.append("same_item:component_a", 16, 1, 2048).orElseThrow().congested());
        assertTrue(buffer.append("same_item:component_b", 16, 1, 2048).isEmpty());
        assertTrue(buffer.append("same_item:component_a", 64, 1, 2048).isEmpty());
        assertEquals(BulkOutput.<String>empty(), buffer.removeAccepted(16));
    }

    @Test void capacityReductionAndRejectedTransferDoNotLoseContents() {
        var buffer = new BulkOutput<>("stone", 64, 1000);
        assertTrue(buffer.append("stone", 64, 1, 100).isEmpty());
        assertEquals(buffer, buffer.removeAccepted(0));
        assertEquals(936, buffer.removeAccepted(64).count());
        assertFalse(buffer.canAppend("stone", 64, Long.MAX_VALUE, 2048));
        assertThrows(IllegalArgumentException.class, () -> new BulkOutput<>("stone", 64, -1));
    }
}
