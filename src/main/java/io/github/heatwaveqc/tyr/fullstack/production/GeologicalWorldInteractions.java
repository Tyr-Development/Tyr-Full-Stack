package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.fluids.FluidInteractionRegistry;
import net.neoforged.neoforge.fluids.FluidType;
import static io.github.heatwaveqc.tyr.fullstack.production.GeologicalReaction.Geometry.*;

/** Loaded flowing contacts only. Vanilla's earlier cobble callback has a dedicated placement event. */
public final class GeologicalWorldInteractions {
    private static final Set<FluidType> installed=new HashSet<>();
    private static final ResourceLocation LAVA=ResourceLocation.parse("minecraft:lava");
    private static final ResourceLocation WATER=ResourceLocation.parse("minecraft:water");

    private GeologicalWorldInteractions() {}
    public static void register() {
        NeoForge.EVENT_BUS.addListener(GeologicalWorldInteractions::onCobble);
    }

    // Register once per actual fluid type on the server reload apply thread. Callbacks retain
    // no world or datapack state and become inert if the pack is disabled or the server stops.
    static void install(Collection<GeologicalReaction> reactions) {
        for(var reaction:reactions) {
            if(!reaction.custom() || reaction.geometry()==SEEDED_COBBLE) continue;
            var type=BuiltInRegistries.FLUID.get(reaction.firstFluid()).getFluidType();
            if(!installed.add(type)) continue;
            FluidInteractionRegistry.addInteraction(type,new FluidInteractionRegistry.InteractionInformation(
                (level,pos,neighbor,fluid)->resolve(level,pos,neighbor,fluid)!=null,
                (level,pos,neighbor,fluid)->{
                    var selected=resolve(level,pos,neighbor,fluid);
                    if(selected==null) return;
                    var result=EventHooks.fireFluidPlaceBlockEvent(level,pos,pos,roll(level,selected));
                    if(level.getFluidState(pos)==fluid && level.setBlockAndUpdate(pos,result)) level.levelEvent(1501,pos,0);
                }));
        }
    }

    record Contact(GeologicalReaction.Geometry geometry,ResourceLocation first,ResourceLocation second,ResourceLocation below) {}

    static Map<Contact,GeologicalReaction> index(List<GeologicalReaction> reactions) {
        var contacts=new HashMap<Contact,GeologicalReaction>();
        for(var r:reactions) if(r.custom()) {
            var key=new Contact(r.geometry(),r.firstFluid(),r.secondFluid(),r.substrate());
            if(contacts.putIfAbsent(key,r)!=null) throw new IllegalArgumentException("Duplicate geological contact "+key);
        }
        return Map.copyOf(contacts);
    }

    private static BlockState roll(Level level,GeologicalReaction reaction) {
        int n=reaction.totalWeight();
        return BuiltInRegistries.BLOCK.get(reaction.blockAt(n==1?0:level.getRandom().nextInt(n))).defaultBlockState();
    }

    private static void onCobble(BlockEvent.FluidPlaceBlockEvent event) {
        var contacts=ProducerRecipeReload.definitions().contacts();
        if(contacts.isEmpty() || !(event.getLevel() instanceof Level level) || level.isClientSide
                || !event.getPos().equals(event.getLiquidPos()) || !event.getNewState().is(Blocks.COBBLESTONE)
                || !event.getOriginalState().is(Blocks.LAVA) || event.getOriginalState().getFluidState().isSource()) return;
        var below=BuiltInRegistries.BLOCK.getKey(level.getBlockState(event.getPos().below()).getBlock());
        var reaction=contacts.get(new Contact(SEEDED_COBBLE,LAVA,WATER,below));
        if(reaction!=null) event.setNewState(roll(level,reaction));
    }

    private static ResourceLocation source(FluidState state) {
        Fluid fluid=state.getType();
        return BuiltInRegistries.FLUID.getKey(fluid instanceof FlowingFluid flowing?flowing.getSource():fluid);
    }

    private static GeologicalReaction resolve(Level level,BlockPos pos,BlockPos neighbor,FluidState fluid) {
        var contacts=ProducerRecipeReload.definitions().contacts();
        if(contacts.isEmpty() || level.isClientSide || fluid.isSource() || !level.hasChunkAt(neighbor)) return null;
        var other=level.getBlockState(neighbor);
        var first=source(fluid);
        var below=BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos.below()).getBlock());
        if(other.getFluidState().isEmpty())
            return contacts.get(new Contact(CUSTOM_SIDE_BLOCK,first,BuiltInRegistries.BLOCK.getKey(other.getBlock()),below));
        var second=source(other.getFluidState());
        var seeded=contacts.get(new Contact(CUSTOM_SIDE_FLOW,first,second,below));
        return seeded!=null?seeded:contacts.get(new Contact(CUSTOM_SIDE_FLOW,first,second,null));
    }
}
