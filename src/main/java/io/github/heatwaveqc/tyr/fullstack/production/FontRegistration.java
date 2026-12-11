package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import io.github.heatwaveqc.tyr.fullstack.ModIdentity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;

/**
 * Technical Font registry shell for source/lifecycle review. No item, drops, ticker, menu or
 * external capability is exposed until removal/access/settlement policy is implemented.
 */
public final class FontRegistration {
    public static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath(ModIdentity.ID,"geomantic_font");
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(Registries.BLOCK,ModIdentity.ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,ModIdentity.ID);
    public static final DeferredHolder<Block,FontBlock> FONT=BLOCKS.register("geomantic_font",()->
        new FontBlock(BlockBehaviour.Properties.of().strength(-1,3600000).noLootTable().pushReaction(PushReaction.BLOCK)));
    public static final DeferredHolder<BlockEntityType<?>,BlockEntityType<FontTile>> TILE=TILES.register("geomantic_font",()->
        BlockEntityType.Builder.of(FontTile::new,FONT.get()).build(null));

    private FontRegistration() {}
    public static void register(IEventBus bus) { BLOCKS.register(bus);TILES.register(bus); }

    private static final class Bundled {
        private static final ProducerTopology TOPOLOGY=readBundledTopology();
    }
    static ProducerTopology bundledTopology() { return Bundled.TOPOLOGY; }
    private static ProducerTopology readBundledTopology() {
        try(var stream=FontRegistration.class.getResourceAsStream("/data/tyr_full_stack/producer_topologies/geomantic_font.json")) {
            if(stream==null) throw new IllegalStateException("Missing bundled Font topology");
            return ProducerTopologyJson.decode(JsonParser.parseReader(new InputStreamReader(stream,StandardCharsets.UTF_8)).getAsJsonObject());
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }

    public static final class FontBlock extends Block implements EntityBlock {
        FontBlock(Properties properties) { super(properties); }
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) { return new FontTile(pos,state); }
    }
    public static final class FontTile extends ProducerBlockEntity {
        FontTile(BlockPos pos,BlockState state) {
            super(TILE.get(),pos,state,ProducerRecipeReload.definitions().topologies().getOrDefault(ID,bundledTopology()));
        }
        @Override protected Object configurationIdentity() { return ProducerRecipeReload.definitions(); }

        /** Construct once for a loaded tile; the future native ticker supplies explicit access
         * and backing identity policy. No public ticker or capability activation here.
         */
        ProducerRuntime.Environment providerEnvironment(ProviderDiscovery.Range range,ForgeEnergyProvider.Access access,
                StationaryMagicProvider.Access magicAccess,StationaryFluidProvider.Access fluidAccess,
                Set<ResourceKey> fluidWhitelist,Map<ResourceKey,Long> wearCosts,Map<ResourceKey,Long> operatingCosts) {
            if(!live() || !(getLevel() instanceof ServerLevel server))
                throw new IllegalStateException("Provider environment requires loaded server tile");
            var wear=Map.copyOf(wearCosts);
            var operating=Map.copyOf(operatingCosts);
            java.util.function.BooleanSupplier attached=()->live() && getLevel()==server;
            var providers=new ArrayList<ProviderDiscovery.Provider>();
            providers.add(new ForgeEnergyProvider(server,attached,access));
            providers.addAll(StationaryMagicProvider.installed(server,attached,magicAccess));
            providers.addAll(AdditionalMagicProviders.installed(server,attached,magicAccess));
            providers.add(new StationaryFluidProvider(server,attached,fluidAccess,fluidWhitelist));
            var installed=List.copyOf(providers);
            return ProviderDiscovery.environment(channel->miningJob(channel,wear,operating),
                ()->ProviderDiscovery.discover(getBlockPos(),range,server::hasChunkAt,attached,installed),attached);
        }

        /** Internal single match, then native work quote per weighted outcome. */
        Optional<ProducerRuntime.Job> miningJob(ProducerTopology.Channel channel,
                Map<ResourceKey,Long> wearCosts,Map<ResourceKey,Long> operatingCosts) {
            if(!live() || !(getLevel() instanceof ServerLevel server) || channel.tool()==null
                || !topology().channels().contains(channel)) return Optional.empty();
            var definitions=ProducerRecipeReload.definitions();
            if(!topology().equals(definitions.topologies().get(ID))) return Optional.empty();
            var selected=definitions.recipes().match(ID,channel,inventory());
            if(selected.isEmpty()) return Optional.empty();
            var definition=selected.orElseThrow();
            var tool=inventory().itemIdentity(channel.tool());
            var baseline=new ArrayList<ItemStack>();
            for(var id:topology().baselineTools()) {
                var item=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id));
                if(item.isEmpty()) return Optional.empty();
                var stack=new ItemStack(item.orElseThrow());
                if(stack.get(net.minecraft.core.component.DataComponents.TOOL)==null) return Optional.empty();
                baseline.add(stack);
            }
            var quotes=new LinkedHashMap<String,NativeMiningQuote>();
            var harvested=new LinkedHashMap<String,String>();
            boolean silkTouch=!tool.isEmpty() && tool.getEnchantmentLevel(server.registryAccess()
                .registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH))>0;
            for(var outcome:definition.production().outputs()) {
                String reference=definition.miningTargets().get(outcome.item());
                Block block;
                if(reference!=null) {
                    var found=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(reference));
                    if(found.isEmpty()) return Optional.empty();
                    block=found.orElseThrow();
                } else {
                    var item=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(outcome.item()));
                    if(item.isEmpty() || !(item.orElseThrow() instanceof BlockItem blockItem)) return Optional.empty();
                    block=blockItem.getBlock();
                }
                var target=block.defaultBlockState();
                var quote=NativeMiningQuote.attempt(tool,baseline,target,target.getDestroySpeed(server,getBlockPos()),
                    server.registryAccess(),wearCosts);
                if(quote.isEmpty()) return Optional.empty();
                var work=quote.orElseThrow();
                // A missing shared repair rate is not free maintenance. Physical fallback is optional.
                if(work.wear().damagePoints()>0 && work.wear().costPerPoint().isEmpty()
                    && !inventory().supportsPhysicalWear(channel.tool())) return Optional.empty();
                quotes.put(outcome.item(),work);
                harvested.put(outcome.item(),work.harvestedItem(outcome.item(),
                    definition.normalDrops().getOrDefault(outcome.item(),outcome.item()),silkTouch));
            }
            return ProducerJobFactory.bindMatched(ID,topology(),channel,inventory(),definition,quotes,
                operatingCosts,server.registryAccess(),harvested);
        }
    }
}
