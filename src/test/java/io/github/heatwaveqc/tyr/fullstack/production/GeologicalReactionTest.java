package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.heatwaveqc.tyr.fullstack.production.GeologicalReaction.Geometry.*;

class GeologicalReactionTest {
    private static final ResourceLocation FONT=ResourceLocation.parse("tyr_full_stack:geomantic_font");
    private static ResourceLocation key(String value) { return ResourceLocation.parse("minecraft:"+value); }
    private static GeologicalReaction definition(String id, GeologicalReaction.Geometry geometry,String second,String substrate,String result) {
        return new GeologicalReaction(ResourceLocation.parse("test:"+id),geometry,key("lava"),key(second),
            substrate==null?null:key(substrate),key(result));
    }
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void nativeVariantsAreDistinctAndOnlySupportedGeometriesProject() {
        var cobble=definition("cobble",NATIVE_SIDE_FLOW,"water",null,"cobblestone");
        var obsidian=definition("obsidian",NATIVE_SIDE_SOURCE,"water",null,"obsidian");
        var stone=definition("stone",NATIVE_DOWN,"water",null,"stone");
        for(var reaction:List.of(cobble,obsidian,stone)) {
            assertTrue(reaction.matches(reaction.geometry(),key("lava"),key("water"),null));
            for(var other:List.of(cobble,obsidian,stone))
                if(other!=reaction) assertFalse(reaction.matches(other.geometry(),key("lava"),key("water"),null));
        }
        assertEquals(2,cobble.project(FONT).size());
        assertEquals(2,obsidian.project(FONT).size());
        assertEquals(key("obsidian"),obsidian.project(FONT).getFirst().modifier().key());
        assertTrue(stone.project(FONT).isEmpty());
        for(var recipe:cobble.project(FONT)) {
            assertEquals(cobble.result().toString(),recipe.production().outputs().getFirst().item());
            assertTrue(recipe.production().paymentOptions().getFirst().requirements().isEmpty());
        }
    }
    @Test void sameCustomDefinitionDrivesContactAndFontMatch() {
        var reaction=GeologicalReaction.decode(ResourceLocation.parse("test:netherrack"),JsonParser.parseString("""
            {"geometry":"custom_side_flow","first_fluid":"minecraft:lava",
             "second_fluid":"minecraft:lava","substrate":"minecraft:gravel","result":"minecraft:netherrack"}
            """).getAsJsonObject());
        assertTrue(reaction.matches(CUSTOM_SIDE_FLOW,key("lava"),key("lava"),key("gravel")));
        assertFalse(reaction.matches(CUSTOM_SIDE_FLOW,key("lava"),key("lava"),key("stone")));
        assertFalse(reaction.matches(CUSTOM_SIDE_FLOW,key("lava"),key("water"),key("gravel")));
        assertFalse(reaction.matches(NATIVE_SIDE_SOURCE,key("lava"),key("lava"),key("gravel")));
        var projected=reaction.project(FONT);
        assertEquals(1,projected.size());
        var topology=ProducerTopologyTest.font();
        var catalog=new ProducerRecipeCatalog(projected);
        var definitions=new ProducerDefinitions(Map.of(FONT,topology),catalog,List.of(reaction));
        var inv=new ProducerInventory(topology,()->{});
        var channel=topology.channels().getFirst();
        for(var slot:channel.sockets())
            inv.manualFluidView(slot,()->true,(s,f)->true).fill(new FluidStack(Fluids.LAVA,1000),FluidAction.EXECUTE);
        assertTrue(definitions.recipes().match(FONT,channel,inv).isEmpty());
        inv.manualView(()->true,(s,i)->true).insertItem(topology.index(channel.modifier()),new ItemStack(Items.GRAVEL),false);
        var matched=definitions.recipes().match(FONT,channel,inv).orElseThrow();
        assertEquals(reaction.result().toString(),matched.production().outputs().getFirst().item());
        assertEquals(reaction,definitions.geology().getFirst());
        assertTrue(matched.production().paymentOptions().getFirst().requirements().isEmpty());
    }
    @Test void sourceProjectionPricesExternalLavaInEitherOrientationWithDerivedProductIndicator() {
        var source=GeologicalReaction.decode(ResourceLocation.parse("test:obsidian"),JsonParser.parseString("""
            {"geometry":"native_side_source","first_fluid":"minecraft:lava",
             "second_fluid":"minecraft:water","result":"minecraft:obsidian"}
            """).getAsJsonObject());
        var recipes=source.project(FONT);
        assertEquals(2,recipes.size());
        var expected=new ProductionRecipe.Requirement(StationaryFluidProvider.LAVA,1000);
        for(var recipe:recipes)
            assertEquals(List.of(expected),recipe.production().paymentOptions().getFirst().requirements());
        assertEquals(recipes.getFirst().sockets().reversed(),recipes.getLast().sockets());
        assertEquals(key("obsidian"),recipes.getFirst().modifier().key());
        assertNull(source.substrate()); // machine selector is not a world condition
        assertTrue(source.matches(NATIVE_SIDE_SOURCE,key("lava"),key("water"),key("gravel")));
    }
    @Test void sourceIndicatorIsDerivedForAnyProductAndSelectsAgainstRetainedFlow() {
        var source=definition("source",NATIVE_SIDE_SOURCE,"water",null,"stone");
        assertEquals(key("stone"),source.project(FONT).getFirst().modifier().key());
        var obsidian=definition("obsidian",NATIVE_SIDE_SOURCE,"water",null,"obsidian");
        var cobble=definition("cobble",NATIVE_SIDE_FLOW,"water",null,"cobblestone");
        var recipes=new ArrayList<>(obsidian.project(FONT));
        recipes.addAll(cobble.project(FONT));
        var catalog=new ProducerRecipeCatalog(recipes);
        var topology=ProducerTopologyTest.font();
        var inv=new ProducerInventory(topology,()->{});
        var channel=topology.channels().getFirst();
        inv.manualFluidView(channel.sockets().getFirst(),()->true,(s,f)->true)
            .fill(new FluidStack(Fluids.LAVA,1000),FluidAction.EXECUTE);
        inv.manualFluidView(channel.sockets().getLast(),()->true,(s,f)->true)
            .fill(new FluidStack(Fluids.WATER,1000),FluidAction.EXECUTE);
        assertEquals(cobble.id(),catalog.match(FONT,channel,inv).orElseThrow().id());
        inv.manualView(()->true,(s,i)->true).insertItem(topology.index(channel.modifier()),new ItemStack(Items.OBSIDIAN),false);
        var selected=catalog.match(FONT,channel,inv).orElseThrow();
        assertEquals(obsidian.id(),selected.id());
        assertEquals(1,inv.count(channel.modifier()));
        assertEquals(1000,inv.socketFluid(channel.sockets().getFirst()).getAmount());
        assertEquals(1000,inv.socketFluid(channel.sockets().getLast()).getAmount());
        assertEquals(obsidian.id(),catalog.match(FONT,channel,inv).orElseThrow().id());
    }
    @Test void sourceAcceptsEitherExternalPaymentAndNeverUsesSocketContentsAsFunding() {
        var source=GeologicalReaction.decode(ResourceLocation.parse("test:priced"),JsonParser.parseString("""
            {"geometry":"native_side_source","first_fluid":"minecraft:lava",
             "second_fluid":"minecraft:water","result":"minecraft:obsidian",
             "payment_options":[{"requirements":[{"resource":"fluid:minecraft:lava","amount":1000}]},
                                {"requirements":[{"resource":"test:mana","amount":42}]}]}
            """).getAsJsonObject());
        var production=source.project(FONT).getFirst().production();
        var mana=new ProductionRecipe.ResourceKey("test:mana");
        var lava=StationaryFluidProvider.LAVA;
        assertTrue(ProductionPlanner.plan(production,List.of(),Map.of(),o->true,new Random(1)).isEmpty());
        for(var pair:Map.of(lava,1000L,mana,42L).entrySet()) {
            var reservoir=new ProductionPlanner.Reservoir("external",1,Map.of(pair.getKey(),pair.getValue()));
            var plan=ProductionPlanner.plan(production,List.of(reservoir),Map.of(),o->true,new Random(1)).orElseThrow();
            assertEquals(1,plan.allocations().size());
            assertEquals(pair.getKey(),plan.allocations().getFirst().resource());
            assertEquals(pair.getValue().longValue(),plan.allocations().getFirst().debit());
        }
        var free=JsonParser.parseString("""
            {"geometry":"native_side_source","first_fluid":"minecraft:lava",
             "second_fluid":"minecraft:water","result":"minecraft:obsidian",
             "payment_options":[{"requirements":[]}]}
            """).getAsJsonObject();
        assertThrows(IllegalArgumentException.class,()->GeologicalReaction.decode(ResourceLocation.parse("test:free"),free));
    }
    @Test void unsupportedCustomOverlapRejected() {
        assertThrows(IllegalArgumentException.class,()->definition("bad",CUSTOM_SIDE_FLOW,"water","gravel","netherrack"));
        assertThrows(IllegalArgumentException.class,()->definition("bad",CUSTOM_SIDE_FLOW,"lava",null,"netherrack"));
    }
}
