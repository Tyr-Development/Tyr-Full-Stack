package io.github.heatwaveqc.tyr.fullstack.production;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** Only cosmetic registry IDs pass from a crafting result to a placed Font and back. */
public record FontAppearance(ResourceLocation stone,ResourceLocation inlay) {
    public static final FontAppearance DEFAULT=new FontAppearance(ResourceLocation.parse("minecraft:smooth_stone"),
        ResourceLocation.parse("minecraft:air"));

    static FontAppearance read(CompoundTag tag) {
        var stone=ResourceLocation.tryParse(tag.getString("stone"));
        var inlay=ResourceLocation.tryParse(tag.getString("inlay"));
        if(stone==null || inlay==null || !BuiltInRegistries.BLOCK.containsKey(stone)
                || !BuiltInRegistries.ITEM.containsKey(inlay) || stone.getPath().equals("air")) return DEFAULT;
        return new FontAppearance(stone,inlay);
    }
    static FontAppearance fromItem(ItemStack stack) {
        return read(stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound("font"));
    }
    CompoundTag save() {
        var tag=new CompoundTag();
        tag.putString("stone",stone.toString());
        tag.putString("inlay",inlay.toString());
        return tag;
    }
    ItemStack item() {
        var result=new ItemStack(FontRegistration.ITEM.get());
        if(!equals(DEFAULT)) {
            var tag=new CompoundTag();
            tag.put("font",save());
            result.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
        }
        return result;
    }
}
