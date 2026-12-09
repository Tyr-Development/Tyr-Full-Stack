package io.github.heatwaveqc.tyr.fullstack.production;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MiningWorkTest {
    @Test void singleBlockNativeTiming() {
        assertEquals(30, MiningWork.ticks(2, 2, 0, true).orElseThrow());
        assertEquals(8, MiningWork.ticks(2, 8, 0, true).orElseThrow());
        assertEquals(2, MiningWork.ticks(2, 8, 5, true).orElseThrow());
        assertEquals(188, MiningWork.ticks(50, 8, 0, true).orElseThrow());
        assertEquals(1, MiningWork.ticks(0, 1, 0, true).orElseThrow());
        assertEquals(30, MiningWork.ticks(1, 1, 5, true).orElseThrow());
        assertTrue(MiningWork.ticks(50, 8, 0, false).isEmpty());
        assertTrue(MiningWork.ticks(-1, 8, 0, true).isEmpty());
        assertTrue(MiningWork.ticks(1, 0, 0, true).isEmpty());
    }

    @Test void exactExpectedWearNotActualDamage() {
        assertEquals(new MiningWork.Wear(1, 4), MiningWork.expectedWear(1, 3, true, 2));
        assertEquals(new MiningWork.Wear(0, 1), MiningWork.expectedWear(1, 0, false, 2));
        assertEquals(new MiningWork.Wear(0, 1), MiningWork.expectedWear(1, 0, true, 0));
        assertThrows(IllegalArgumentException.class, () -> MiningWork.expectedWear(1, -1, true, 2));
        assertThrows(IllegalArgumentException.class, () -> MiningWork.ticks(Double.NaN, 8, 0, true));
    }
}
