package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerCycle.*;

class ProducerCycleTest {
    @Test void bothChannelsShareBoundaryButEligibilityIsIndependent() {
        var state = State.initial(2);
        var inputs = List.of(new Input("sand", true), new Input("stone", false));
        for (int i = 0; i < 100; i++) {
            var step = state.tick(DEFAULT_INTERVAL, inputs);
            assertEquals(i == 99, step.due());
            state = step.state();
        }
        assertEquals(100, state.channels().get(0).ticks());
        assertEquals(0, state.channels().get(1).ticks());
        var a = state.channels().get(0);
        assertEquals(3, a.budget(30, 100));
        state = state.withSettledWork(List.of(a.settled(30, 3), Work.idle()));
        assertEquals(10, state.channels().get(0).ticks());
        assertEquals(0, state.elapsed());
    }

    @Test void blockedAndChangedInputsCannotBankWork() {
        var work = new Work("old", 90);
        assertEquals(Work.idle(), work.tick("old", false));
        assertEquals(new Work("new", 1), work.tick("new", true));
        assertEquals(Work.idle(), work.settled(30, 2));
        assertEquals(Work.idle(), work.settled(30, 0));
        assertThrows(IllegalArgumentException.class, () -> work.settled(30, 4));
        assertEquals(1, work.budget(30, 1));
    }

    @Test void cadenceBoundsAndSnapshotResumeWithoutOfflineCatchup() {
        var inputs = List.of(new Input("stone", true));
        var state = State.initial(1);
        assertTrue(state.tick(1, inputs).due());
        assertThrows(IllegalArgumentException.class, () -> state.tick(0, inputs));
        assertThrows(IllegalArgumentException.class, () -> state.tick(6001, inputs));
        var restored = new State(5999, List.of(new Work("stone", 5999)));
        var step = restored.tick(6000, inputs);
        assertTrue(step.due());
        assertEquals(6000, step.state().channels().getFirst().ticks());
    }
}
