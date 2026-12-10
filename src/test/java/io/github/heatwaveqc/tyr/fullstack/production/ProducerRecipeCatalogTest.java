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

class ProducerRecipeCatalogTest {
    private static final ResourceLocation FONT=ResourceLocation.parse("tyr_full_stack:geomantic_font");
    private static final String EXAMPLE="""
        {"topology":"tyr_full_stack:geomantic_font",
         "sockets":[{"kind":"fluid","id":"minecraft:lava","amount":1000},
                    {"kind":"fluid","id":"minecraft:water","amount":1000}],
         "modifier":{"kind":"empty"},
         "tool":{"kind":"item","id":"minecraft:wooden_pickaxe","amount":1},
         "production":{"outputs":[{"item":"minecraft:cobblestone","weight":1}],
                       "payment_options":[{"requirements":[]}]}}
        """;
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }
    private static ProducerRecipeDefinition definition(String id) {
        return ProducerRecipeCatalog.decode(ResourceLocation.parse(id),JsonParser.parseString(EXAMPLE).getAsJsonObject());
    }
    @Test void directionalHybridAndModifierMatching() {
        var t=ProducerTopologyTest.font();
        var inv=new ProducerInventory(t,()->{});
        var ns=t.channels().getFirst();
        var catalog=new ProducerRecipeCatalog(List.of(definition("test:free")));
        var items=inv.manualView(()->true,(s,i)->true);
        items.insertItem(t.index("core"),new ItemStack(Items.WOODEN_PICKAXE),false);
        inv.manualFluidView("ns_a",()->true,(s,f)->true).fill(new FluidStack(Fluids.LAVA,1000),FluidAction.EXECUTE);
        var south=inv.manualFluidView("ns_b",()->true,(s,f)->true);
        south.fill(new FluidStack(Fluids.WATER,999),FluidAction.EXECUTE);
        assertTrue(catalog.match(FONT,ns,inv).isEmpty());
        south.fill(new FluidStack(Fluids.WATER,1),FluidAction.EXECUTE);
        var selected=catalog.match(FONT,ns,inv).orElseThrow();
        assertEquals(Map.of("minecraft:cobblestone","ns_primary"),selected.outputSlots(ns));
        assertTrue(catalog.match(FONT,t.channels().getLast(),inv).isEmpty());
        items.insertItem(t.index("ns_modifier"),new ItemStack(Items.STONE),false);
        assertTrue(catalog.match(FONT,ns,inv).isEmpty());
    }
    @Test void tiedMatchesNeverChooseArbitrarilyAndHigherPriorityWins() {
        var t=ProducerTopologyTest.font();
        var inv=new ProducerInventory(t,()->{});
        var items=inv.manualView(()->true,(s,i)->true);
        items.insertItem(t.index("core"),new ItemStack(Items.WOODEN_PICKAXE),false);
        inv.manualFluidView("ns_a",()->true,(s,f)->true).fill(new FluidStack(Fluids.LAVA,1000),FluidAction.EXECUTE);
        inv.manualFluidView("ns_b",()->true,(s,f)->true).fill(new FluidStack(Fluids.WATER,1000),FluidAction.EXECUTE);
        var a=definition("test:a");
        var b=definition("test:b");
        assertTrue(new ProducerRecipeCatalog(List.of(a,b)).match(FONT,t.channels().getFirst(),inv).isEmpty());
        var high=new ProducerRecipeDefinition(b.id(),b.topology(),b.sockets(),b.modifier(),b.tool(),1,b.production());
        assertEquals(high,new ProducerRecipeCatalog(List.of(a,high)).match(FONT,t.channels().getFirst(),inv).orElseThrow());
    }
    @Test void socketConsumptionIsExplicitAndCannotExceedRequiredFluid() {
        var data=JsonParser.parseString(EXAMPLE).getAsJsonObject();
        var socket=data.getAsJsonArray("sockets").get(0).getAsJsonObject();
        socket.addProperty("consume",1000);
        var definition=ProducerRecipeCatalog.decode(ResourceLocation.parse("test:consumed"),data);
        assertEquals(1000,definition.sockets().getFirst().consume());
        assertEquals(0,definition.sockets().getLast().consume());
        socket.addProperty("consume",1001);
        assertThrows(IllegalArgumentException.class,()->ProducerRecipeCatalog.decode(ResourceLocation.parse("test:bad"),data));
        socket.addProperty("consume",1);
        socket.addProperty("kind","item");
        assertThrows(IllegalArgumentException.class,()->ProducerRecipeCatalog.decode(ResourceLocation.parse("test:bad"),data));
    }

    @Test void strictDecoderRejectsUnsupportedInputs() {
        var data=JsonParser.parseString(EXAMPLE).getAsJsonObject();
        data.getAsJsonObject("modifier").addProperty("amount",1);
        assertThrows(IllegalArgumentException.class,()->ProducerRecipeCatalog.decode(ResourceLocation.parse("test:bad"),data));
    }
}
