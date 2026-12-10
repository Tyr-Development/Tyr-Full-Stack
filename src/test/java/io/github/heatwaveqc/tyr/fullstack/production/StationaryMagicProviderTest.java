package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StationaryMagicProviderTest {
    @Test void mahouRequiresBoundOwnerOrNativeSharing() {
        var owner=new UUID(0,1);
        var other=new UUID(0,2);
        assertTrue(StationaryMagicProvider.mahouAccess(owner,owner,false));
        assertTrue(StationaryMagicProvider.mahouAccess(other,owner,true));
        assertFalse(StationaryMagicProvider.mahouAccess(other,owner,false));
        assertFalse(StationaryMagicProvider.mahouAccess(null,owner,true));
        assertFalse(StationaryMagicProvider.mahouAccess(other,null,true));
    }
    @Test void nativeCurrenciesAreDistinct() {
        assertNotEquals(StationaryMagicProvider.SOURCE,StationaryMagicProvider.MANA);
        assertNotEquals(StationaryMagicProvider.SOURCE,StationaryMagicProvider.MAHOU);
        assertNotEquals(StationaryMagicProvider.MANA,StationaryMagicProvider.MAHOU);
        assertNotEquals(ForgeEnergyProvider.RESOURCE,StationaryMagicProvider.MANA);
    }
}
