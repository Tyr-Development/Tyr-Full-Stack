package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdditionalMagicProvidersTest {
    @Test void simulatedNativeDebitUsesFullQuoteAndActualReceipt() {
        var balance=new AtomicInteger(30);
        var live=new AtomicBoolean(true);
        var source=AdditionalMagicProviders.nativeInt(live::get,(n,simulate)->{
            int amount=Math.min(n,Math.min(balance.get(),10));
            if(!simulate) balance.addAndGet(-amount);
            return amount;
        });
        assertEquals(10,source.available(20));
        assertEquals(0,source.debit(20));
        assertEquals(30,balance.get());
        assertEquals(10,source.debit(10));
        assertEquals(20,balance.get());
        live.set(false);
        assertEquals(0,source.debit(10));
        assertEquals(20,balance.get());
    }
    @Test void nativeShortReceiptIsNotFullPayment() {
        var source=AdditionalMagicProviders.nativeInt(()->true,(n,simulate)->simulate?n:1);
        var key=new ProductionRecipe.ResourceKey("primalmagick:mana:earth");
        var plan=new ProductionPlanner.Plan(0,new ProductionRecipe.Outcome("minecraft:stone",1,1),
            java.util.List.of(new ProductionPlanner.Allocation("source",key,10,10)));
        assertEquals(PaymentExecutor.AttemptResult.FAILED,PaymentExecutor.payOnceResult(plan,a->java.util.Optional.of(source),()->true));
    }
    @Test void typedResourcesDoNotConvertOrLoseAddonNamespace() {
        assertEquals("primalmagick:mana:earth",AdditionalMagicProviders.typed("primalmagick:mana",ResourceLocation.parse("primalmagick:earth")).id());
        assertEquals("primalmagick:mana:addon/earth",AdditionalMagicProviders.typed("primalmagick:mana",ResourceLocation.parse("addon:earth")).id());
        assertNotEquals(AdditionalMagicProviders.typed("primalmagick:mana",ResourceLocation.parse("primalmagick:blood")),StationaryFluidProvider.BLOOD);
    }
}
