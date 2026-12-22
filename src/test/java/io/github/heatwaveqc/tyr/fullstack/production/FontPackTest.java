package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FontPackTest {
    private static Path root;
    @BeforeAll static void setup() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        root=Path.of(Objects.requireNonNull(FontPackTest.class.getResource("/font_test/pack.mcmeta")).toURI())
            .resolveSibling("data/tyr_full_stack");
    }
    private static JsonObject read(Path file) throws IOException { return JsonParser.parseString(Files.readString(file)).getAsJsonObject(); }

    @Test void fullCatalogHasUniqueSelectionsAndNoMissingRareOutcome() throws Exception {
        var reactions=new ArrayList<GeologicalReaction>();
        var folder=root.resolve("tyr_full_stack/geological_reactions");
        var font=ResourceLocation.parse("tyr_full_stack:geomantic_font");
        var recipes=new ArrayList<ProducerRecipeDefinition>();
        var signatures=new HashSet<List<?>>();
        try(var files=Files.walk(folder)) {
            for(var path:files.filter(Files::isRegularFile).toList()) {
                String name=folder.relativize(path).toString().replace('\\','/').replace(".json","");
                var r=GeologicalReaction.decode(ResourceLocation.fromNamespaceAndPath("tyr_full_stack",name),read(path));
                reactions.add(r);
                for(var recipe:r.project(font)) {
                    assertTrue(signatures.add(List.of(recipe.sockets(),recipe.modifier(),recipe.priority())),name);
                    recipes.add(recipe);
                }
                if(r.geometry()==GeologicalReaction.Geometry.NATIVE_SIDE_SOURCE) {
                    assertEquals(new ProductionRecipe.Requirement(new ProductionRecipe.ResourceKey("fluid:"+r.firstFluid()),1000),
                        r.production().paymentOptions().getFirst().requirements().getFirst());
                    assertEquals(r.result(),r.project(font).getFirst().modifier().key());
                }
                if(name.startsWith("seeded/")) assertEquals(r.result(),r.substrate());
            }
        }
        var layout=FontRegistration.bundledTopology();
        var defs=new ProducerDefinitions(Map.of(font,layout),new ProducerRecipeCatalog(recipes),reactions);
        assertTrue(FontMenu.supports(layout));
        assertFalse(defs.contacts().isEmpty());
        var guide=FontGuide.examples(defs);
        assertTrue(guide.stream().anyMatch(r->r.id().getPath().equals("vanilla/stone")));
        assertFalse(guide.stream().anyMatch(r->r.id().getPath().equals("vanilla/cobblestone")));
        var stone=guide.stream().filter(r->r.id().getPath().equals("vanilla/stone")).findFirst().orElseThrow();
        var example=FontGuide.row(stone);
        assertTrue(example.getFirst().is(net.minecraft.world.item.Items.LAVA_BUCKET));
        assertTrue(example.get(1).is(net.minecraft.world.item.Items.WATER_BUCKET));
        assertTrue(example.get(2).isEmpty());
        assertTrue(example.get(3).is(net.minecraft.world.item.Items.STONE));
        var hot=reactions.stream().filter(r->r.id().getPath().equals("astral/hot")).findFirst().orElseThrow();
        assertEquals(800,hot.totalWeight());
        assertEquals("minecraft:sand",hot.blockAt(798).toString());
        assertEquals("astralsorcery:aquamarine_shale",hot.blockAt(799).toString());
        assertFalse(hot.available());
        var basalt=reactions.stream().filter(r->r.id().getPath().equals("vanilla/basalt")).findFirst().orElseThrow();
        assertTrue(basalt.available());
        assertEquals(ProducerRecipeDefinition.Kind.ITEM,basalt.project(font).getFirst().sockets().getLast().kind());
        assertEquals(basalt.project(font).getFirst().sockets().reversed(),basalt.project(font).getLast().sockets());
        var duplicate=defs.contacts().values().iterator().next();
        assertThrows(IllegalArgumentException.class,()->GeologicalWorldInteractions.index(List.of(duplicate,duplicate)));
    }

    @Test void viewerUsesEnabledGuideDeduplicatesStoneAndSeparatesExternalLava() throws Exception {
        var reactions=new ArrayList<GeologicalReaction>();
        var recipes=new ArrayList<ProducerRecipeDefinition>();
        var id=FontRegistration.ID;
        for(var name:List.of("cobblestone","stone","obsidian","basalt")) {
            var reaction=GeologicalReaction.decode(ResourceLocation.parse("example:"+name),
                read(root.resolve("tyr_full_stack/geological_reactions/vanilla/"+name+".json")));
            reactions.add(reaction);
            recipes.addAll(reaction.project(id));
        }
        var topology=Map.of(id,FontRegistration.bundledTopology());
        var catalog=new ProducerRecipeCatalog(recipes);
        var disabled=new ProducerDefinitions(topology,catalog,reactions);
        assertTrue(FontViewer.pages(disabled).isEmpty());
        var settings=FontSettings.decode(read(root.resolve("tyr_full_stack/font.json")),recipes);
        var enabled=new ProducerDefinitions(topology,catalog,reactions,Optional.of(settings));
        var pages=FontViewer.pages(enabled);
        assertEquals(FontGuide.examples(enabled).stream().map(GeologicalReaction::id).toList(),
            pages.stream().map(page->page.source()).toList());
        assertEquals(3,pages.size());
        var stone=pages.stream().filter(r->r.source().getPath().equals("stone")).findFirst().orElseThrow();
        assertTrue(stone.consumed().isEmpty());
        assertEquals(2,stone.retained().size());
        assertEquals(List.of(Items.COBBLESTONE,Items.STONE),stone.outputs().stream().map(s->s.item().getItem()).toList());
        assertFalse(stone.outputs().getLast().notes().equals(stone.outputs().getFirst().notes()));
        assertTrue(stone.outputs().getLast().item().getComponentsPatch().isEmpty());
        var paid=pages.stream().filter(r->r.source().getPath().equals("obsidian")).findFirst().orElseThrow();
        assertEquals(3,paid.retained().size());
        assertTrue(paid.retained().getLast().item().is(Items.OBSIDIAN));
        assertEquals(1000,paid.retained().getFirst().fluid().getAmount());
        assertEquals(1000,paid.consumed().getFirst().fluid().getAmount());
        assertEquals(net.minecraft.world.level.material.Fluids.LAVA,paid.consumed().getFirst().fluid().getFluid());
        var basalt=pages.stream().filter(r->r.source().getPath().equals("basalt")).findFirst().orElseThrow();
        assertTrue(basalt.retained().get(1).item().is(Items.BLUE_ICE));
        assertTrue(basalt.retained().getLast().item().is(Items.SOUL_SOIL));
        assertTrue(FontViewer.pages(ProducerDefinitions.EMPTY).isEmpty());
    }

    @Test void weightedNotesAreSharedWithGuideAndAlternateCostsAreNotMandatory() {
        var production=new ProductionRecipe(List.of(new ProductionRecipe.Outcome("minecraft:sand",1,799),
            new ProductionRecipe.Outcome("minecraft:clay",1,1)),List.of(
                new ProductionRecipe.PaymentGroup(List.of(new ProductionRecipe.Requirement(
                    new ProductionRecipe.ResourceKey("fluid:minecraft:water"),1000))),
                new ProductionRecipe.PaymentGroup(List.of(new ProductionRecipe.Requirement(
                    new ProductionRecipe.ResourceKey("neoforge:fe"),1024)))));
        var weighted=new GeologicalReaction(ResourceLocation.parse("test:weighted"),GeologicalReaction.Geometry.NATIVE_SIDE_FLOW,
            ResourceLocation.parse("minecraft:lava"),ResourceLocation.parse("minecraft:water"),null,production,Map.of());
        var page=FontViewer.page(weighted);
        assertEquals(2,page.outputs().size());
        assertTrue(page.consumed().isEmpty());
        assertEquals(FontGuide.notes(weighted,production.outputs().getLast()),page.outputs().getLast().notes());
        assertEquals(FontGuide.label("chance",1L,800),page.outputs().getLast().notes().getFirst());
    }

    @Test void recipeInputsAndPersistentAppearanceAgree() throws Exception {
        var names=new TreeSet<String>();
        try(var files=Files.list(root.resolve("recipe/geomantic_font"))) {
            for(var file:files.toList()) {
                var json=read(file);
                var keys=json.getAsJsonObject("key");
                var data=json.getAsJsonObject("result").getAsJsonObject("components")
                    .getAsJsonObject("minecraft:custom_data").getAsJsonObject("font");
                assertEquals(keys.getAsJsonObject("C").get("item"),data.get("inlay"));
                assertEquals(keys.getAsJsonObject("S").get("item"),data.get("stone"));
                assertEquals("minecraft:hopper",keys.getAsJsonObject("H").get("item").getAsString());
                assertEquals(JsonParser.parseString("[\"SGS\",\"GCG\",\"SHS\"]"),json.get("pattern"));
                var guarded=new HashSet<String>();
                for(var condition:json.getAsJsonArray("neoforge:conditions"))
                    guarded.add(condition.getAsJsonObject().get("item").getAsString());
                for(var ingredient:keys.entrySet()) {
                    String id=ingredient.getValue().getAsJsonObject().get("item").getAsString();
                    assertTrue(id.startsWith("minecraft:") || guarded.contains(id),id);
                }
                names.add(file.getFileName().toString().replace(".json",""));
            }
        }
        assertEquals(Set.of("ars","botania","primal","malum","astral","theurgy","forbidden","roots",
                "witchery","aura","psi","occultism","goety","vitae","pastel","archives"),names);
    }
    @Test void appearanceRoundTripAndAutomaticRange() {
        var stone=ResourceLocation.parse("minecraft:stone_bricks");
        var inlay=ResourceLocation.parse("minecraft:emerald");
        var style=new FontAppearance(stone,inlay);
        assertEquals(style,FontAppearance.read(style.save()));
        var data=style.save();
        data.putString("stone","unknown:material");
        assertEquals(FontAppearance.DEFAULT,FontAppearance.read(data));
        var origin=new net.minecraft.core.BlockPos(15,64,15);
        var access=new FontAccess(UUID.randomUUID(),origin,ProviderDiscovery.Range.DEFAULT);
        assertTrue(access.allowed(origin.offset(2,-1,-2),Direction.NORTH));
        assertFalse(access.allowed(origin,Direction.NORTH));
        assertFalse(access.allowed(origin.above(2),Direction.NORTH));
        assertFalse(access.allowed(origin.east(3),Direction.NORTH));
    }
    @Test void priceTableAndHitRegions() throws Exception {
        var json=read(root.resolve("tyr_full_stack/font.json"));
        var settings=FontSettings.decode(json,List.of());
        assertEquals(100,settings.interval());
        assertTrue(settings.fluids().containsAll(Set.of(StationaryFluidProvider.BLOOD,StationaryFluidProvider.VITAE,StationaryFluidProvider.LIQUID_MANA)));
        assertEquals(256L,settings.prices().get(ForgeEnergyProvider.RESOURCE));
        assertEquals(5L,settings.prices().get(StationaryFluidProvider.VITAE));
        assertEquals(5L,settings.prices().get(StationaryFluidProvider.BLOOD));
        assertEquals(12L,settings.prices().get(StationaryFluidProvider.LIQUID_MANA));
        assertEquals(Map.of(StationaryFluidProvider.LIQUID_MANA,100L),settings.divisors());
        json.getAsJsonObject("repair").addProperty("neoforge:fe",-1);
        assertThrows(IllegalArgumentException.class,()->FontSettings.decode(json,List.of()));
        assertEquals("ns_a",FontMenu.target(Direction.NORTH,0.4));
        assertEquals("ns_b",FontMenu.target(Direction.SOUTH,0.4));
        assertEquals("ew_a",FontMenu.target(Direction.EAST,0.4));
        assertEquals("ew_b",FontMenu.target(Direction.WEST,0.4));
        assertEquals("ns_modifier",FontMenu.target(Direction.SOUTH,0.12));
        assertEquals("ew_modifier",FontMenu.target(Direction.EAST,0.12));
        assertNull(FontMenu.target(Direction.UP,0.95));
    }
}
