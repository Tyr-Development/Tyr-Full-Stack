package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.concurrent.atomic.AtomicBoolean;
import net.neoforged.neoforge.energy.EnergyStorage;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativePaymentSourcesTest {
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
}
