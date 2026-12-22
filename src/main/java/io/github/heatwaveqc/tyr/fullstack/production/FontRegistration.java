package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import io.github.heatwaveqc.tyr.fullstack.ModIdentity;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.*;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;
import net.neoforged.neoforge.capabilities.*;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.fluids.FluidUtil;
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

/** Geomantic Font block, gated by a server opt-in datapack during gameplay acceptance. */
public final class FontRegistration {
    public static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath(ModIdentity.ID,"geomantic_font");
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(Registries.BLOCK,ModIdentity.ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,ModIdentity.ID);
    public static final DeferredHolder<Block,FontBlock> FONT=BLOCKS.register("geomantic_font",()->
        new FontBlock(BlockBehaviour.Properties.of().strength(3,3600000).noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredHolder<BlockEntityType<?>,BlockEntityType<FontTile>> TILE=TILES.register("geomantic_font",()->
        BlockEntityType.Builder.of(FontTile::new,FONT.get()).build(null));

    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,ModIdentity.ID);
    private static final DeferredRegister<MenuType<?>> MENUS=DeferredRegister.create(Registries.MENU,ModIdentity.ID);
    public static final DeferredHolder<Item,BlockItem> ITEM=ITEMS.register("geomantic_font",()->
        new BlockItem(FONT.get(),new Item.Properties()) {
            @Override public void appendHoverText(ItemStack stack,Item.TooltipContext context,List<Component> lines,
                    net.minecraft.world.item.TooltipFlag flag) {
                super.appendHoverText(stack,context,lines,flag);
                var appearance=FontAppearance.fromItem(stack);
                if(!appearance.equals(FontAppearance.DEFAULT))
                    lines.add(BuiltInRegistries.BLOCK.get(appearance.stone()).getName().copy().append(" • ")
                        .append(BuiltInRegistries.ITEM.get(appearance.inlay()).getDescription()));
            }
        });
    public static final DeferredHolder<MenuType<?>,MenuType<FontMenu>> MENU=MENUS.register("geomantic_font",()->
        new MenuType<>(FontMenu::new,FeatureFlags.DEFAULT_FLAGS));

    private FontRegistration() {}
    public static void register(IEventBus bus) {
        BLOCKS.register(bus); TILES.register(bus); ITEMS.register(bus); MENUS.register(bus);
        bus.addListener((AddPackFindersEvent event)->event.addPackFinders(
            ResourceLocation.fromNamespaceAndPath(ModIdentity.ID,"font_test"),PackType.SERVER_DATA,
            Component.literal("Geomantic Font • test"),PackSource.FEATURE,false,Pack.Position.TOP));
        bus.addListener((RegisterCapabilitiesEvent event)->{
            event.registerBlockEntity(Capabilities.ItemHandler.BLOCK,TILE.get(),
                (tile,side)->tile.itemCapability(side,tile::enabled,FontTile::accepts));
            event.registerBlockEntity(Capabilities.FluidHandler.BLOCK,TILE.get(),
                (tile,side)->tile.fluidCapability(side,tile::enabled,(slot,fluid)->true));
        });
    }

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
        private static final VoxelShape SHAPE=Shapes.or(box(0,0,0,16,5,16),box(1,5,1,15,9,15),
            box(5,9,5,11,16,11),box(0,5,4,16,9,12),box(4,5,0,12,9,16));
        FontBlock(Properties properties) { super(properties); }
        @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
            return SHAPE;
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) { return new FontTile(pos,state); }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type) {
            return level.isClientSide || type!=TILE.get()?null:(world,pos,block,entity)->{
                if(entity instanceof FontTile tile) tile.tickServer();
            };
        }
        @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack) {
            if(!level.isClientSide && level.getBlockEntity(pos) instanceof FontTile tile) {
                tile.owner=placer instanceof Player?placer.getUUID():null;
                tile.appearance=FontAppearance.fromItem(stack);
                tile.setChanged();
            }
        }
        @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params) {
            if(!(params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof FontTile tile)
                    || !tile.emptyForRemoval()) return List.of();
            return List.of(tile.appearance.item());
        }
        @Override public boolean onDestroyedByPlayer(BlockState state,Level level,BlockPos pos,Player player,
                boolean harvest,net.minecraft.world.level.material.FluidState fluid) {
            if(!level.isClientSide && (!(level.getBlockEntity(pos) instanceof FontTile tile) || !tile.emptyForRemoval())) {
                player.displayClientMessage(Component.translatable("font.tyr_full_stack.empty_first"),true);
                return false;
            }
            return super.onDestroyedByPlayer(state,level,pos,player,harvest,fluid);
        }
        @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                Player player,InteractionHand hand,BlockHitResult hit) {
            if(stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if(!level.isClientSide && level.getBlockEntity(pos) instanceof FontTile tile && tile.usable(player)) {
                var target=FontMenu.target(hit.getDirection(),hit.getLocation().y-pos.getY());
                if(target!=null && tile.inventory().count(target)==0) {
                    var rest=tile.insertOrTransfer(player,target,stack,true);
                    if(rest!=stack) player.setItemInHand(hand,rest);
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
            if(!level.isClientSide && level.getBlockEntity(pos) instanceof FontTile tile && tile.usable(player))
                player.openMenu(new SimpleMenuProvider((id,inv,p)->new FontMenu(id,inv,tile),getName()));
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    public static final class FontTile extends ProducerBlockEntity {
        private UUID owner;
        private ProducerRuntime.Environment environment;
        private ProducerDefinitions current;
        private final java.util.Random random=new java.util.Random();
        private FontAppearance appearance=FontAppearance.DEFAULT;
        private boolean visualDirty=true;
        private CompoundTag lastVisual;
        private FontDisplay display=FontDisplay.EMPTY;

        FontTile(BlockPos pos,BlockState state) {
            super(TILE.get(),pos,state,ProducerRecipeReload.definitions().topologies().getOrDefault(ID,bundledTopology()));
        }
        @Override protected Object configurationIdentity() { return ProducerRecipeReload.definitions(); }
        @Override public void setChanged() { visualDirty=true; super.setChanged(); }
        @Override protected void saveAdditional(CompoundTag data,HolderLookup.Provider lookup) {
            super.saveAdditional(data,lookup);
            if(owner!=null) data.putUUID("owner",owner);
            data.put("appearance",appearance.save());
        }
        @Override protected void loadAdditional(CompoundTag data,HolderLookup.Provider lookup) {
            super.loadAdditional(data,lookup);
            owner=data.hasUUID("owner")?data.getUUID("owner"):null;
            appearance=FontAppearance.read(data.getCompound("appearance"));
            current=null;
            visualDirty=true;
        }

        private void tickServer() {
            var definitions=ProducerRecipeReload.definitions();
            if(current!=definitions) {
                current=definitions;
                environment=null;
                visualDirty=true;
                if(enabled()) {
                    var settings=current.font().orElseThrow();
                    var access=new FontAccess(owner,getBlockPos(),ProviderDiscovery.Range.DEFAULT);
                    var fluids=new HashSet<>(StationaryFluidProvider.DEFAULT_FLUIDS);
                    for(var recipe:current.recipes().definitions()) if(recipe.topology().equals(ID))
                        for(var option:recipe.production().paymentOptions()) for(var req:option.requirements())
                            if(req.resource().id().startsWith("fluid:")) fluids.add(req.resource());
                    for(var key:settings.prices().keySet()) if(key.id().startsWith("fluid:")) fluids.add(key);
                    environment=providerEnvironment(access,fluids,settings);
                }
            }
            if(environment!=null) {
                int interval=current.font().orElseThrow().interval();
                tickProduction(interval,interval,environment,random,(pos,side)->true);
            }
            if(visualDirty) {
                visualDirty=false;
                var tag=getUpdateTag(getLevel().registryAccess());
                if(!tag.equals(lastVisual)) {
                    lastVisual=tag;
                    getLevel().sendBlockUpdated(getBlockPos(),getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
                }
            }
        }
        boolean enabled() {
            var defs=ProducerRecipeReload.definitions();
            return defs.font().isPresent() && topology().equals(defs.topologies().get(ID))
                && FontMenu.supports(topology()) && live();
        }
        boolean usable(Player player) {
            return live() && !hasUnsettledState() && !player.isSpectator() && player.mayBuild()
                && player.level()==getLevel() && player.canInteractWithBlock(getBlockPos(),4)
                && getLevel().mayInteract(player,getBlockPos()) && FontMenu.supports(topology());
        }
        private boolean emptyForRemoval() {
            if(hasUnsettledState()) return false;
            for(var s:topology().slots())
                if(inventory().count(s.id())!=0 || !inventory().socketFluid(s.id()).isEmpty()) return false;
            return true;
        }
        private static boolean accepts(ProducerTopology.Slot slot,ItemStack stack) {
            return slot.role()!=ProducerTopology.Role.TOOL || stack.has(DataComponents.TOOL);
        }
        ItemStack take(Player player,String id,int amount) {
            return inventory().manualView(()->usable(player),FontTile::accepts)
                .extractItem(topology().index(id),amount,false);
        }
        ItemStack insertOrTransfer(Player player,String id,ItemStack stack,boolean direct) {
            if(stack.isEmpty() || !usable(player)) return stack;
            int index=topology().index(id);
            var spec=topology().slots().get(index);
            if(spec.role()==ProducerTopology.Role.SOCKET && inventory().count(id)==0) {
                var tank=inventory().manualFluidView(id,()->usable(player),(slot,fluid)->true);
                boolean occupied=!inventory().socketFluid(id).isEmpty();
                var items=player.getCapability(Capabilities.ItemHandler.ENTITY);
                if(items==null || !occupied && !enabled()) return stack;
                var result=occupied?FluidUtil.tryFillContainerAndStow(stack,tank,items,1000,player,true)
                    :FluidUtil.tryEmptyContainerAndStow(stack,tank,items,1000,player,true);
                if(occupied && !direct && !result.isSuccess() && enabled())
                    result=FluidUtil.tryEmptyContainerAndStow(stack,tank,items,1000,player,true);
                if(result.isSuccess()) return result.getResult();
                if(occupied || FluidUtil.getFluidHandler(stack).isPresent()) return stack;
            }
            if(direct && (spec.role()==ProducerTopology.Role.TOOL || !(stack.getItem() instanceof BlockItem))) return stack;
            return inventory().manualView(()->usable(player) && enabled(),FontTile::accepts).insertItem(index,stack,false);
        }
        public FontDisplay display() { return display; }
        @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
            return FontDisplay.capture(this,appearance,enabled(),registries);
        }
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
            return ClientboundBlockEntityDataPacket.create(this);
        }
        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider lookup) {
            display=FontDisplay.read(tag,lookup);
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                ClientboundBlockEntityDataPacket packet,HolderLookup.Provider lookup) {
            handleUpdateTag(packet.getTag(),lookup);
        }

        private ProducerRuntime.Environment providerEnvironment(FontAccess access,Set<ResourceKey> fluidWhitelist,FontSettings settings) {
            if(!live() || !(getLevel() instanceof ServerLevel server))
                throw new IllegalStateException("Provider environment requires loaded server tile");
            java.util.function.BooleanSupplier attached=()->live() && getLevel()==server;
            var providers=new ArrayList<ProviderDiscovery.Provider>();
            providers.add(new ForgeEnergyProvider(server,attached,access));
            providers.addAll(StationaryMagicProvider.installed(server,attached,access));
            providers.addAll(AdditionalMagicProviders.installed(server,attached,access));
            providers.add(new StationaryFluidProvider(server,attached,access,fluidWhitelist));
            var installed=List.copyOf(providers);
            return ProviderDiscovery.environment(channel->miningJob(channel,settings.prices(),Map.of()),
                ()->ProviderDiscovery.discover(getBlockPos(),access.range(),server::hasChunkAt,attached,installed),attached,settings.divisors());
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
