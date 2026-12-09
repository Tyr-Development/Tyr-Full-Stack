package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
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
        /** Internal match-to-job bridge; caller still owns authorization, target/hardness and resource quotes. */
        Optional<ProducerRuntime.Job> miningJob(ProducerTopology.Channel channel,BlockState target,double hardness,
                int damagePoints,Map<ResourceKey,Long> wearCosts,Map<ResourceKey,Long> operatingCosts) {
            if(!live() || !(getLevel() instanceof ServerLevel server) || channel.tool()==null
                || !topology().channels().contains(channel)) return Optional.empty();
            var definitions=ProducerRecipeReload.definitions();
            if(!topology().equals(definitions.topologies().get(ID))) return Optional.empty();
            var selected=definitions.recipes().match(ID,channel,inventory());
            if(selected.isEmpty()) return Optional.empty();
            var tool=inventory().itemIdentity(channel.tool());
            return NativeMiningQuote.quote(tool,target,hardness,server.registryAccess(),damagePoints,wearCosts)
                .flatMap(work->ProducerJobFactory.bind(definitions,ID,topology(),channel,inventory(),
                    selected.orElseThrow(),work,operatingCosts,server.registryAccess()));
        }
    }
}
