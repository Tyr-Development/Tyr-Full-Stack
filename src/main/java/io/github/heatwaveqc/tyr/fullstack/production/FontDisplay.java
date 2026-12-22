package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/** Tracking projection. Identities have unit counts. Warnings expire on the client clock. */
public record FontDisplay(FontAppearance appearance,Map<String,ItemStack> items,Map<String,FluidStack> fluids,
                          int running,long warningUntil) {
    static final FontDisplay EMPTY=new FontDisplay(FontAppearance.DEFAULT,Map.of(),Map.of(),0,0);
    public ItemStack item(String slot) { return items.getOrDefault(slot,ItemStack.EMPTY); }

    static CompoundTag capture(FontRegistration.FontTile tile,FontAppearance appearance,boolean enabled,HolderLookup.Provider lookup) {
        var tag=new CompoundTag();
        tag.put("appearance",appearance.save());
        var visual=new CompoundTag();
        var liquids=new CompoundTag();
        if(FontMenu.supports(tile.topology())) for(String id:FontMenu.IDS) {
            var stack=tile.inventory().itemIdentity(id);
            if(!stack.isEmpty()) visual.put(id,stack.save(lookup));
            var fluid=tile.inventory().socketFluid(id);
            if(!fluid.isEmpty()) {
                fluid.setAmount(1);
                liquids.put(id,fluid.save(lookup));
            }
        }
        tag.put("visual",visual);
        tag.put("liquids",liquids);
        if(enabled) {
            var status=tile.diagnosticSnapshot();
            tag.putInt("running",status.runningChannels());
            if(status.warningTicksRemaining()>0)
                tag.putLong("until",tile.getLevel().getGameTime()+status.warningTicksRemaining());
        }
        return tag;
    }
    static FontDisplay read(CompoundTag tag,HolderLookup.Provider lookup) {
        var items=new HashMap<String,ItemStack>();
        var fluids=new HashMap<String,FluidStack>();
        var visual=tag.getCompound("visual");
        var liquids=tag.getCompound("liquids");
        for(var id:FontMenu.IDS) {
            if(visual.contains(id)) ItemStack.parse(lookup,visual.getCompound(id)).ifPresent(stack->items.put(id,stack));
            if(liquids.contains(id)) FluidStack.parse(lookup,liquids.getCompound(id)).ifPresent(stack->fluids.put(id,stack));
        }
        return new FontDisplay(FontAppearance.read(tag.getCompound("appearance")),Map.copyOf(items),Map.copyOf(fluids),
                tag.getInt("running"),tag.getLong("until"));
    }
}
