package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProducerDefinitionsTest {
    private static final ResourceLocation FONT=ResourceLocation.parse("tyr_full_stack:geomantic_font");
    private static final String RECIPE="""
        {"topology":"tyr_full_stack:geomantic_font",
         "sockets":[{"kind":"fluid","id":"minecraft:lava","amount":1000},{"kind":"fluid","id":"minecraft:water","amount":1000}],
         "modifier":{"kind":"empty"},"tool":{"kind":"item","id":"minecraft:wooden_pickaxe","amount":1},
         "production":{"outputs":[{"item":"minecraft:cobblestone","weight":1}],"payment_options":[{"requirements":[]}]}}
        """;
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion();Bootstrap.bootStrap(); }
    private static RegistryAccess access() { return RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY); }
    private static ProducerRecipeDefinition recipe(String json) {
        return ProducerRecipeCatalog.decode(ResourceLocation.parse("test:cobble"),JsonParser.parseString(json).getAsJsonObject());
    }
    @Test void validatesLayoutsBeforePublishingDefinitions() {
        var layout=FontRegistration.bundledTopology();
        assertEquals(ProducerTopologyTest.font(),layout);
        var valid=new ProducerRecipeCatalog(List.of(recipe(RECIPE)));
        assertThrows(IllegalArgumentException.class,()->new ProducerDefinitions(Map.of(),valid));
        assertDoesNotThrow(()->new ProducerDefinitions(Map.of(FONT,layout),valid));
        var tooLarge=new ProducerRecipeCatalog(List.of(recipe(RECIPE.replace("1000","1001"))));
        assertThrows(IllegalArgumentException.class,()->new ProducerDefinitions(Map.of(FONT,layout),tooLarge));
    }
    @Test void nativeStackSpeedAndWearWithoutPhysicalDamage() {
        var tool=new ItemStack(Items.WOODEN_PICKAXE);
        var target=Blocks.STONE.defaultBlockState();
        var cost=new ProductionRecipe.ResourceKey("energy:fe");
        var quote=NativeMiningQuote.intrinsic(tool,target,2,0,0,true,1,Map.of(cost,3L)).orElseThrow();
        // Isolated registry bootstrap may not load vanilla block tags; use the actual stack speed.
        assertEquals((long)Math.ceil(60.0/tool.getDestroySpeed(target)),quote.ticksPerUnit());
        assertEquals(3L,quote.wear().maximumCosts().get(cost));
        assertEquals(0,tool.getDamageValue());
        assertTrue(NativeMiningQuote.intrinsic(tool,target,2,0,0,false,1,Map.of()).isEmpty());
    }
    @Test void baselineFallbackAndFailedAttemptSelection() {
        var real=new NativeMiningQuote(25,new VirtualWear(1,0,Map.of()),true,true);
        var fallback=new NativeMiningQuote(15,VirtualWear.NONE,true,false);
        var failure=new NativeMiningQuote(100,new VirtualWear(1,0,Map.of()),false,true);
        var installed=Optional.of(new NativeMiningQuote.Candidate(real,true));
        var virtual=List.of(new NativeMiningQuote.Candidate(fallback,true));
        assertEquals(real,NativeMiningQuote.choose(installed,virtual).orElseThrow());
        assertEquals(fallback,NativeMiningQuote.choose(Optional.of(new NativeMiningQuote.Candidate(real,false)),virtual).orElseThrow());
        assertEquals(fallback,NativeMiningQuote.choose(Optional.empty(),virtual).orElseThrow());
        assertEquals(failure,NativeMiningQuote.choose(Optional.of(new NativeMiningQuote.Candidate(failure,true)),List.of()).orElseThrow());
        assertEquals(100,MiningWork.ticks(2,2,0,100).orElseThrow());
        assertEquals(4,FontRegistration.bundledTopology().baselineTools().size());
    }

    @Test void omittedToolAllowsEmptyAndInstalledCore() {
        var json=JsonParser.parseString(RECIPE).getAsJsonObject();
        json.remove("tool");
        var def=ProducerRecipeCatalog.decode(ResourceLocation.parse("test:baseline"),json);
        var layout=ProducerTopologyTest.font();
        var channel=layout.channels().getFirst();
        var inv=new ProducerInventory(layout,()->{});
        inv.manualFluidView("ns_a",()->true,(s,f)->true).fill(new FluidStack(Fluids.LAVA,1000),FluidAction.EXECUTE);
        inv.manualFluidView("ns_b",()->true,(s,f)->true).fill(new FluidStack(Fluids.WATER,1000),FluidAction.EXECUTE);
        assertTrue(def.matches(channel,inv));
        inv.manualView(()->true,(s,i)->true).insertItem(layout.index("core"),new ItemStack(Items.WOODEN_PICKAXE),false);
        assertTrue(def.matches(channel,inv));
    }

    @Test void exactFingerprintSurvivesReloadAndChangesWithToolOrRecipe() {
        var layout=ProducerTopologyTest.font();
        var channel=layout.channels().getFirst();
        var inv=new ProducerInventory(layout,()->{});
        var items=inv.manualView(()->true,(s,i)->true);
        items.insertItem(layout.index("core"),new ItemStack(Items.WOODEN_PICKAXE),false);
        inv.manualFluidView("ns_a",()->true,(s,f)->true).fill(new FluidStack(Fluids.LAVA,1000),FluidAction.EXECUTE);
        inv.manualFluidView("ns_b",()->true,(s,f)->true).fill(new FluidStack(Fluids.WATER,1000),FluidAction.EXECUTE);
        var def=recipe(RECIPE);
        var definitions=new ProducerDefinitions(Map.of(FONT,layout),new ProducerRecipeCatalog(List.of(def)));
        var quote=new NativeMiningQuote(30,VirtualWear.NONE);
        var first=ProducerJobFactory.bind(definitions,FONT,layout,channel,inv,def,quote,Map.of(),access()).orElseThrow();
        var restored=ProducerInventory.restore(layout,()->{},access(),inv.save(access()));
        assertEquals(first,ProducerJobFactory.bind(definitions,FONT,layout,channel,restored,def,quote,Map.of(),access()).orElseThrow());
        var restoredItems=restored.manualView(()->true,(s,i)->true);
        var named=restoredItems.extractItem(layout.index("core"),1,false);
        named.set(DataComponents.CUSTOM_NAME,Component.literal("changed"));
        restoredItems.insertItem(layout.index("core"),named,false);
        assertNotEquals(first.fingerprint(),ProducerJobFactory.bind(definitions,FONT,layout,channel,restored,def,quote,Map.of(),access()).orElseThrow().fingerprint());
        var changed=recipe(RECIPE.replace("\"weight\":1","\"weight\":2"));
        var next=new ProducerDefinitions(Map.of(FONT,layout),new ProducerRecipeCatalog(List.of(changed)));
        assertNotEquals(first.fingerprint(),ProducerJobFactory.bind(next,FONT,layout,channel,inv,changed,quote,Map.of(),access()).orElseThrow().fingerprint());
        assertTrue(ProducerJobFactory.bind(next,FONT,layout,channel,inv,def,quote,Map.of(),access()).isEmpty());
    }
    @Test void buffersScaleToConfiguredMaximumOutputCount() {
        var layout=FontRegistration.bundledTopology();
        var large=recipe(RECIPE.replace("\"weight\":1","\"weight\":1,\"count\":64"));
        var definitions=new ProducerDefinitions(Map.of(FONT,layout),new ProducerRecipeCatalog(List.of(large)));
        var sized=definitions.topologies().get(FONT);
        assertEquals(384099,sized.slots().get(sized.index("ns_primary")).capacity());
        assertEquals(384099,sized.slots().get(sized.index("ew_primary")).capacity());
        assertEquals(10000,sized.slots().get(sized.index("ns_secondary")).capacity());
        assertFalse(sized.physicalWearFallback());
    }
}
