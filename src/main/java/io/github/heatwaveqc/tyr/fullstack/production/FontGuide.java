package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemLore;
import net.neoforged.neoforge.fluids.FluidStack;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.Kind;

/** Server-built, read-only guide for active geological configurations. No client registry of recipes. */
final class FontGuide {
    private FontGuide() {}
    static List<GeologicalReaction> examples(ProducerDefinitions definitions) {
        var chosen=new LinkedHashMap<List<?>,GeologicalReaction>();
        var byId=new HashMap<ResourceLocation,GeologicalReaction>();
        for(var reaction:definitions.geology()) byId.put(reaction.id(),reaction);
        for(var recipe:definitions.recipes().definitions()) {
            // The catalog is in descending priority. Only canonical orientations have geology IDs.
            var reaction=byId.get(recipe.id());
            if(reaction!=null) chosen.putIfAbsent(List.of(recipe.sockets(),recipe.modifier()),reaction);
        }
        return chosen.values().stream().sorted(Comparator.comparing(r->r.production().outputs().getFirst().item())).toList();
    }
    static Component label(String name,Object... args) {
        return Component.translatable("font.tyr_full_stack."+name,args);
    }
    private static ItemStack input(ProducerRecipeDefinition.Input in) {
        if(in.kind()==Kind.EMPTY) return ItemStack.EMPTY;
        ItemStack icon;
        if(in.kind()==Kind.FLUID) {
            var fluid=new FluidStack(BuiltInRegistries.FLUID.get(in.key()),in.amount());
            var bucket=fluid.getFluid().getBucket();
            icon=new ItemStack(bucket==Items.AIR?Items.GLASS_BOTTLE:bucket);
            icon.set(DataComponents.CUSTOM_NAME,fluid.getHoverName().copy().append(" • "+in.amount()+" mB"));
        } else icon=new ItemStack(BuiltInRegistries.ITEM.get(in.key()));
        icon.set(DataComponents.LORE,new ItemLore(List.of(label("retained"))));
        return icon;
    }
    static List<ItemStack> row(GeologicalReaction reaction) {
        var recipe=reaction.project(FontRegistration.ID).getFirst();
        var cells=new ArrayList<ItemStack>();
        for(var socket:recipe.sockets()) cells.add(input(socket));
        cells.add(input(recipe.modifier()));
        for(var output:recipe.production().outputs()) {
            var icon=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(output.item())));
            var lore=notes(reaction,output);
            icon.set(DataComponents.LORE,new ItemLore(lore));
            cells.add(icon);
        }
        return cells;
    }
    static List<Component> notes(GeologicalReaction reaction,ProductionRecipe.Outcome output) {
        var lore=new ArrayList<Component>();
        if(reaction.totalWeight()>1) lore.add(label("chance",output.weight(),reaction.totalWeight()));
        String drop=reaction.normalDrops().get(output.item());
        if(drop!=null) {
            var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse(drop));
            lore.add(label("normal",item.getDescription()));
            lore.add(label("silk",BuiltInRegistries.ITEM.get(ResourceLocation.parse(output.item())).getDescription()));
        }
        if(reaction.production().paymentOptions().stream().noneMatch(group->group.requirements().isEmpty()))
            lore.add(label("external"));
        for(var group:reaction.production().paymentOptions()) {
            if(group!=reaction.production().paymentOptions().getFirst()) lore.add(label("either"));
            for(var req:group.requirements()) {
                var id=req.resource().id();
                lore.add(Component.literal(req.amount()+(id.startsWith("fluid:")?" mB ":" ")+id.replaceFirst("^fluid:","")));
            }
        }
        lore.add(label("wear"));
        return List.copyOf(lore);
    }
}
