package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.Map;
import java.util.Optional;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Ordinary intrinsic stack mining only; no fake players, player events, loot or physical wear. */
public record NativeMiningQuote(long ticksPerUnit,VirtualWear wear) {
    public NativeMiningQuote {
        if(ticksPerUnit<1) throw new IllegalArgumentException("Invalid mining duration");
        java.util.Objects.requireNonNull(wear);
    }
    public static Optional<NativeMiningQuote> quote(ItemStack tool,BlockState target,double hardness,
            RegistryAccess registries,int damagePoints,Map<ResourceKey,Long> costPerPoint) {
        if(tool.isEmpty() || target.isAir() || hardness<0 || !Double.isFinite(hardness)) return Optional.empty();
        var enchants=registries.registryOrThrow(Registries.ENCHANTMENT);
        int efficiency=tool.getEnchantmentLevel(enchants.getHolderOrThrow(Enchantments.EFFICIENCY));
        int unbreaking=tool.getEnchantmentLevel(enchants.getHolderOrThrow(Enchantments.UNBREAKING));
        boolean eligible=!target.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(target);
        return intrinsic(tool,target,hardness,efficiency,unbreaking,eligible,damagePoints,costPerPoint);
    }
    // Pure native-stack seam also permits isolated tests without a world enchantment registry.
    static Optional<NativeMiningQuote> intrinsic(ItemStack tool,BlockState target,double hardness,
            int efficiency,int unbreaking,boolean eligible,int damagePoints,Map<ResourceKey,Long> costPerPoint) {
        if(tool.isEmpty() || target.isAir() || hardness<0 || !Double.isFinite(hardness)) return Optional.empty();
        var ticks=MiningWork.ticks(hardness,tool.getDestroySpeed(target),efficiency,eligible);
        if(ticks.isEmpty()) return Optional.empty();
        var wear=VirtualWear.mining(damagePoints,unbreaking,tool.isDamageableItem(),hardness,costPerPoint);
        return Optional.of(new NativeMiningQuote(ticks.getAsLong(),wear));
    }
}
