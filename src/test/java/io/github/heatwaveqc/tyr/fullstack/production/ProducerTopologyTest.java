package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

class ProducerTopologyTest {
    @Test void geomancyHasApprovedDefaults() {
        var font = ProducerTopology.geomancy();
        assertEquals(11, font.slots().size());
        assertEquals(2, font.channels().size());
        assertEquals(Face.UP, font.exportFace());
        for (var slot : font.slots()) {
            assertTrue(slot.insert().isEmpty());
            assertEquals(slot.role() == Role.PRODUCT, slot.extract().contains(Face.UNSIDED));
            if (slot.role() == Role.PRODUCT) assertEquals(2048, slot.capacity());
        }
        assertEquals("core", font.channels().getFirst().tool());
        assertEquals("core", font.channels().getLast().tool());
    }

    @Test void alternativeProducerUsesFourOutputsAndDifferentAccessFromData() {
        var farm = ProducerTopologyJson.decode(JsonParser.parseString("""
            {"slots":[
              {"id":"water","role":"socket","capacity":1},
              {"id":"dirt","role":"socket","capacity":1},
              {"id":"seed","role":"modifier","capacity":1,"insert":["north"]},
              {"id":"hoe","role":"tool","capacity":1},
              {"id":"crop","role":"product","capacity":4096,"extract":["up"]},
              {"id":"seeds","role":"product","capacity":4096,"extract":["up"]},
              {"id":"bonus","role":"product","capacity":1024,"extract":["down"]},
              {"id":"rare","role":"product","capacity":1024,"extract":["unsided"]}
            ],"channels":[{"id":"farm","sockets":["water","dirt"],"modifier":"seed",
              "tool":"hoe","outputs":["crop","seeds","bonus","rare"]}],"export":"off"}
            """).getAsJsonObject());
        assertEquals(1, farm.channels().size());
        assertEquals(4, farm.channels().getFirst().outputs().size());
        assertEquals(Set.of(Face.NORTH), farm.slots().get(farm.index("seed")).insert());
        assertNull(farm.exportFace());
    }

    @Test void rejectsAliasedOutputsAndUnwiredSlots() {
        var font = ProducerTopology.geomancy();
        var a = font.channels().getFirst();
        var b = font.channels().getLast();
        var bad = new Channel(b.id(), b.sockets(), b.modifier(), b.tool(), a.outputs());
        assertThrows(IllegalArgumentException.class, () -> new ProducerTopology(font.slots(), List.of(a, bad), Face.UP));
        assertThrows(IllegalArgumentException.class, () -> new ProducerTopology(font.slots(), List.of(a), Face.UP));
        assertThrows(IllegalArgumentException.class, () -> new Slot("product", Role.PRODUCT, 2048, Set.of(Face.UP), Set.of()));
    }
}
