package io.github.heatwaveqc.tyr.fullstack.production;

import io.github.heatwaveqc.tyr.library.discovery.MachineDiscovery;
import io.github.heatwaveqc.tyr.library.discovery.MachineDisplay;
import io.github.heatwaveqc.tyr.library.discovery.MachineDisplay.Slot;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerRecipeDefinition.Kind;

/** Common-side adapter for Library 0.3.0. Only the active server guide determines which processes exist. */
final class FontViewer {
    private FontViewer() {}

    static void register() {
        MachineDiscovery.register(FontRegistration.ID, player -> pages(ProducerRecipeReload.definitions()));
    }

    static List<MachineDisplay> pages(ProducerDefinitions definitions) {
        var topology=definitions.topologies().get(FontRegistration.ID);
        if(definitions.font().isEmpty() || topology==null || !FontMenu.supports(topology)) return List.of();
        return FontGuide.examples(definitions).stream().map(FontViewer::page).toList();
    }

    private static Slot retained(ProducerRecipeDefinition.Input input, String position) {
        var notes=List.of(FontGuide.label(position),FontGuide.label("retained"));
        return input.kind()==Kind.FLUID
            ? new Slot(new FluidStack(BuiltInRegistries.FLUID.get(input.key()),input.amount()),notes)
            : new Slot(new ItemStack(BuiltInRegistries.ITEM.get(input.key()),input.amount()),notes);
    }

    static MachineDisplay page(GeologicalReaction reaction) {
        var recipe=reaction.project(FontRegistration.ID).getFirst();
        var retained=new ArrayList<Slot>();
        for(var socket:recipe.sockets()) retained.add(retained(socket,"viewer_socket"));
        if(recipe.modifier().kind()!=Kind.EMPTY) retained.add(retained(recipe.modifier(),"viewer_target"));

        // Alternative prices stay in the tooltip. Index only a single, mandatory external fluid.
        var consumed=new ArrayList<Slot>();
        var prices=recipe.production().paymentOptions();
        if(prices.size()==1 && prices.getFirst().requirements().size()==1) {
            var cost=prices.getFirst().requirements().getFirst();
            var id=cost.resource().id();
            if(id.startsWith("fluid:") && cost.amount()<=Integer.MAX_VALUE && recipe.production().outputs()
                    .stream().allMatch(output -> cost.chanceFor(output)==ProductionRecipe.CERTAIN)) {
                BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(id.substring(6))).ifPresent(fluid ->
                    consumed.add(new Slot(new FluidStack(fluid,(int)cost.amount()),List.of(FontGuide.label("external")))));
            }
        }

        var outputs=new ArrayList<Slot>();
        for(var outcome:recipe.production().outputs()) {
            var notes=FontGuide.notes(reaction,outcome);
            String normal=recipe.normalDrops().get(outcome.item());
            if(normal!=null && !normal.equals(outcome.item())) {
                outputs.add(result(normal,notes,"viewer_normal"));
                outputs.add(result(outcome.item(),notes,"viewer_silk"));
            } else outputs.add(result(outcome.item(),notes,null));
        }
        return new MachineDisplay(reaction.id(),retained,consumed,outputs);
    }

    private static Slot result(String id,List<Component> notes,String condition) {
        var lines=new ArrayList<Component>();
        if(condition!=null) lines.add(FontGuide.label(condition));
        lines.addAll(notes);
        if(lines.size()>16) {
            lines.subList(15,lines.size()).clear();
            lines.add(FontGuide.label("viewer_more"));
        }
        return new Slot(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id))),lines);
    }
}
