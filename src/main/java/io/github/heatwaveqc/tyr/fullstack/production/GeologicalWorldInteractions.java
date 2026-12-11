package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.fluids.FluidInteractionRegistry;
import static io.github.heatwaveqc.tyr.fullstack.production.GeologicalReaction.Geometry.CUSTOM_SIDE_FLOW;

/** Native lava contact adapter for explicitly configured retained-flow reactions; no world tick scan. */
public final class GeologicalWorldInteractions {
    private static final ResourceLocation LAVA=ResourceLocation.parse("minecraft:lava");
    private GeologicalWorldInteractions() {}
    public static void register(IEventBus bus) {
        bus.addListener((FMLCommonSetupEvent event)->event.enqueueWork(()->{
            FluidInteractionRegistry.addInteraction(NeoForgeMod.LAVA_TYPE.value(),
                new FluidInteractionRegistry.InteractionInformation(
                    (level,pos,neighbor,fluid)->resolve(level,pos,neighbor,fluid).isPresent(),
                    (level,pos,neighbor,fluid)->resolve(level,pos,neighbor,fluid).ifPresent(reaction->{
                        int roll=reaction.totalWeight()==1?0:level.getRandom().nextInt(reaction.totalWeight());
                        var result=BuiltInRegistries.BLOCK.getOptional(reaction.blockAt(roll)).orElseThrow().defaultBlockState();
                        level.setBlockAndUpdate(pos,EventHooks.fireFluidPlaceBlockEvent(level,pos,pos,result));
                        level.levelEvent(1501,pos,0);
                    })));
        }));
    }

    private static Optional<GeologicalReaction> resolve(Level level,BlockPos pos,BlockPos neighbor,FluidState fluid) {
        var geology=ProducerRecipeReload.definitions().geology();
        if(geology.isEmpty() || level.isClientSide || fluid.isSource()) return Optional.empty();
        if(level.getFluidState(neighbor).getFluidType()!=NeoForgeMod.LAVA_TYPE.value()) return Optional.empty();
        var below=BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos.below()).getBlock());
        GeologicalReaction selected=null;
        for(var reaction:geology) {
            if(!reaction.matches(CUSTOM_SIDE_FLOW,LAVA,LAVA,below)) continue;
            // A conflicting pair has no unambiguous result.
            if(selected!=null) return Optional.empty();
            selected=reaction;
        }
        if(selected==null || selected.production().outputs().stream().anyMatch(outcome->
            BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(outcome.item())).isEmpty())) return Optional.empty();
        return Optional.of(selected);
    }
}
