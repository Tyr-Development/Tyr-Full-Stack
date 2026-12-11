package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/** Ordinary intrinsic stack mining only; no fake players, player events, loot or physical wear. */
public record NativeMiningQuote(long ticksPerUnit,VirtualWear wear,boolean yields,boolean installed) {
    public NativeMiningQuote(long ticksPerUnit,VirtualWear wear) { this(ticksPerUnit,wear,true,true); }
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
    /** Pick a useful eligible installed tool, otherwise the best eligible virtual tool.
     * An inadequate real tool can still attempt a break at native wrong-tier timing and waste wear.
     * Virtual tools never inherit enchantments, physical damage or operating costs.
     */
    public static Optional<NativeMiningQuote> attempt(ItemStack actual,List<ItemStack> baseline,BlockState target,
            double hardness,RegistryAccess registries,Map<ResourceKey,Long> costPerPoint) {
        if (target.isAir() || hardness<0 || !Double.isFinite(hardness)) return Optional.empty();
        var enchants=registries.registryOrThrow(Registries.ENCHANTMENT);
        var real=candidate(actual,target,hardness,
            actual.isEmpty()?0:actual.getEnchantmentLevel(enchants.getHolderOrThrow(Enchantments.EFFICIENCY)),
            actual.isEmpty()?0:actual.getEnchantmentLevel(enchants.getHolderOrThrow(Enchantments.UNBREAKING)),
            true,costPerPoint);
        var virtual=new ArrayList<Candidate>();
        for (var tool:baseline) candidate(tool,target,hardness,0,0,false,Map.of()).ifPresent(virtual::add);
        return choose(real,virtual);
    }

    /** Only the selected, eligible installed tool may preserve a generated block. */
    String harvestedItem(String generated,String normalDrop,boolean silkTouch) {
        return installed && yields && silkTouch ? generated : normalDrop;
    }

    record Candidate(NativeMiningQuote quote,boolean useful) {}
    static Optional<NativeMiningQuote> choose(Optional<Candidate> installed,List<Candidate> baseline) {
        if (installed.filter(c->c.useful() && c.quote().yields()).isPresent())
            return installed.map(Candidate::quote);
        var fallback=baseline.stream().filter(c->c.quote().yields())
            .min(Comparator.comparingLong(c->c.quote().ticksPerUnit()));
        if (fallback.isPresent()) return fallback.map(Candidate::quote);
        if (installed.isPresent()) return installed.map(Candidate::quote);
        return baseline.stream().min(Comparator.comparingLong(c->c.quote().ticksPerUnit())).map(Candidate::quote);
    }

    private static Optional<Candidate> candidate(ItemStack stack,BlockState target,double hardness,
            int efficiency,int unbreaking,boolean installed,Map<ResourceKey,Long> prices) {
        var tool=stack.get(DataComponents.TOOL);
        if (stack.isEmpty() || tool==null) return Optional.empty();
        double speed=stack.getDestroySpeed(target);
        boolean correct=stack.isCorrectToolForDrops(target);
        boolean yields=!target.requiresCorrectToolForDrops() || correct;
        var duration=MiningWork.ticks(hardness,speed,efficiency,yields?30:100);
        if (duration.isEmpty()) return Optional.empty();
        var wear=installed?VirtualWear.mining(tool.damagePerBlock(),unbreaking,stack.isDamageableItem(),hardness,prices):VirtualWear.NONE;
        return Optional.of(new Candidate(new NativeMiningQuote(duration.getAsLong(),wear,yields,installed),correct || speed>1));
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
