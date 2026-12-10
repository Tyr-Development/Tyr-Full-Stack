package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.StationaryMagicProvider.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;
import static io.github.heatwaveqc.tyr.fullstack.production.PaymentExecutor.Source;

/** Native stationary providers without a shared platform energy capability. */
final class AdditionalMagicProviders {
    private AdditionalMagicProviders() {}
    private record Family(String mod,String version,String tile) {
        boolean installed() {
            return ModList.get().getModContainerById(mod)
                .map(c->version.equals(c.getModInfo().getVersion().toString())).orElse(false);
        }
    }
    private static final Family GOETY=new Family("goety","3.2.3","com.Polarice3.Goety.common.blocks.entities.CursedCageBlockEntity");
    private static final Family PRIMAL=new Family("primalmagick","6.0.7","com.verdantartifice.primalmagick.common.tiles.mana.ManaBatteryTileEntityNeoforge");
    private static final Family PASTEL=new Family("pastel","1.1.5.5","earth.terrarium.pastel.blocks.energy.ColorPickerBlockEntity");
    private static final Family MALUM=new Family("malum","1.8.2","com.sammy.malum.common.block.storage.jar.SpiritJarBlockEntity");
    private static final Family UTREM=new Family("forbidden_arcanus","2.6.1","com.stal111.forbidden_arcanus.common.block.entity.EssenceUtremJarBlockEntity");
    private static final ResourceKey SOULS=new ResourceKey("goety:soul_energy");

    static List<ProviderDiscovery.Provider> installed(ServerLevel level,BooleanSupplier live,Access access) {
        var families=List.of(GOETY,PRIMAL,PASTEL,MALUM,UTREM).stream().filter(Family::installed).toList();
        if(families.isEmpty()) return List.of();
        return List.of(pos->{
            if(!live.getAsBoolean() || !level.hasChunkAt(pos)) return List.of();
            var tile=level.getBlockEntity(pos);
            if(tile==null) return List.of();
            var family=families.stream().filter(f->f.tile().equals(tile.getClass().getName())).findFirst();
            if(family.isEmpty()) return List.of();
            var block=level.getBlockState(pos).getBlock();
            BooleanSupplier attached=()->live.getAsBoolean() && level.hasChunkAt(pos)
                && level.getBlockState(pos).getBlock()==block && level.getBlockEntity(pos)==tile && !tile.isRemoved();
            var context=new Context(tile,level.dimension().location()+"/"+pos.asLong(),attached,access);
            var found=new ArrayList<ProviderDiscovery.Candidate>();
            if(family.get()==GOETY) goety(context,found);
            else if(family.get()==PRIMAL) primal(context,found);
            else if(family.get()==PASTEL) pastel(context,found);
            else if(family.get()==MALUM) malum(context,found);
            else if(family.get()==UTREM) utrem(context,found);
            return List.copyOf(found);
        });
    }

    private record Context(BlockEntity tile,String backing,BooleanSupplier attached,Access access) {
        BooleanSupplier allowed(ResourceKey key,BooleanSupplier nativeAllowed) {
            return ()->attached.getAsBoolean() && access.allowed(tile.getBlockPos(),key)
                && attached.getAsBoolean() && nativeAllowed.getAsBoolean() && attached.getAsBoolean();
        }
        void add(List<ProviderDiscovery.Candidate> out,ResourceKey key,long balance,Source source,BooleanSupplier live) {
            if(balance<=0 || !live.getAsBoolean()) return;
            long limit=source.available(balance);
            if(limit>0 && live.getAsBoolean()) out.add(new ProviderDiscovery.Candidate(backing,key,balance,limit,source));
        }
    }

    static ResourceKey typed(String prefix,ResourceLocation id) {
        // Preserve namespace for addon variants; compact native names for the provider's own namespace.
        return new ResourceKey(prefix+":"+(prefix.startsWith(id.getNamespace()+":")?id.getPath():id.getNamespace()+"/"+id.getPath()));
    }

    private static void goety(Context c,List<ProviderDiscovery.Candidate> out) {
        var tile=c.tile();
        var getItem=method(tile,"getItem");
        var read=method(tile,"getSouls");
        var spend=method(tile,"decreaseSouls",int.class);
        // The transfer gem delegates to personal Arca energy. Only a local Totem of Souls is eligible.
        BooleanSupplier local=()->{
            var stack=(ItemStack)call(getItem,tile);
            return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("goety:totem_of_souls");
        };
        var live=c.allowed(SOULS,local);
        if(!live.getAsBoolean()) return;
        IntSupplier balance=()->integer(read,tile);
        c.add(out,SOULS,balance.getAsInt(),NativePaymentSources.measuredInteger(balance,(before,n)->call(spend,tile,n),live),live);
    }

    /** A native integer extraction API already supplies a receipt. No balance setter or introspection. */
    static Source nativeInt(BooleanSupplier live,BiFunction<Integer,Boolean,Integer> extract) {
        return new Source() {
            private long transfer(long requested,boolean simulate) {
                if(requested<=0 || requested>Integer.MAX_VALUE) throw new IllegalArgumentException("Native amount out of range");
                if(!live.getAsBoolean()) return 0;
                int n=extract.apply((int)requested,simulate);
                if(n<0 || n>requested) throw new IllegalStateException("Invalid native extraction receipt");
                return n;
            }
            public long available(long requested) {
                long n=transfer(requested,true);
                return live.getAsBoolean()?n:0;
            }
            public long debit(long requested) {
                return available(requested)==requested && live.getAsBoolean()?transfer(requested,false):0;
            }
        };
    }

    private static void primal(Context c,List<ProviderDiscovery.Candidate> out) {
        var tile=c.tile();
        if(integer(method(tile,"getMaxMana"),tile)<=0) return; // creative capacity is -1
        var list=call(method(tile,"getAllMana"),tile);
        var types=(List<?>)call(method(list,"getSourcesSorted"),list);
        for(var type:types) {
            var key=typed("primalmagick:mana",(ResourceLocation)call(method(type,"getId"),type));
            // Native battery extraction is not owner-dependent. Claims policy applies to its block.
            var live=c.allowed(key,()->true);
            if(!live.getAsBoolean()) continue;
            var read=method(tile,"getMana",type.getClass());
            var extract=method(tile,"extractMana",type.getClass(),int.class,boolean.class);
            c.add(out,key,integer(read,tile,type),nativeInt(live,(n,simulate)->{
                int receipt=integer(extract,tile,type,n,simulate);
                if(!simulate && receipt>0) tile.setChanged();
                return receipt;
            }),live);
        }
    }

    private static void pastel(Context c,List<ProviderDiscovery.Candidate> out) {
        var tile=c.tile();
        var storage=call(method(tile,"getEnergyStorage"),tile);
        var colors=(Map<?,?>)call(method(storage,"getEnergy"),storage);
        var owner=method(tile,"getOwnerUUID");
        var dirty=method(tile,"setInkDirty");
        for(var color:List.copyOf(colors.keySet())) {
            var key=typed("pastel:ink",(ResourceLocation)call(method(color,"getID"),color));
            var live=c.allowed(key,()->{
                var id=(UUID)call(owner,tile);
                return id==null || id.equals(c.access().owner());
            });
            if(!live.getAsBoolean()) continue;
            var read=method(storage,"getEnergy",color.getClass());
            var request=method(storage,"requestEnergy",color.getClass(),long.class);
            LongSupplier balance=()->((Number)call(read,storage,color)).longValue();
            var source=new Source() {
                public long available(long n) {
                    if(n<=0 || !live.getAsBoolean()) return 0;
                    return Math.min(n,balance.getAsLong());
                }
                public long debit(long n) {
                    if(available(n)!=n || !live.getAsBoolean()) return 0;
                    if(!Boolean.TRUE.equals(call(request,storage,color,n))) return 0;
                    call(dirty,tile);
                    tile.setChanged();
                    return n;
                }
            };
            c.add(out,key,balance.getAsLong(),source,live);
        }
    }

    private static String essence(BlockEntity tile) {
        for(var entry:tile.getBlockState().getValues().entrySet())
            if(entry.getKey().getName().equals("essence_type") && entry.getValue() instanceof StringRepresentable type)
                return type.getSerializedName();
        return "";
    }

    private static void utrem(Context c,List<ProviderDiscovery.Candidate> out) {
        var tile=c.tile();
        String type=essence(tile);
        if(!Set.of("aureal","souls","blood","experience").contains(type)) return;
        var key=new ResourceKey("forbidden_arcanus:essence:"+type);
        var live=c.allowed(key,()->type.equals(essence(tile)));
        if(!live.getAsBoolean()) return;
        var read=method(tile,"getAmount");
        var add=method(tile,"addEssence",int.class);
        IntSupplier balance=()->integer(read,tile);
        c.add(out,key,balance.getAsInt(),NativePaymentSources.measuredInteger(balance,(before,n)->{
            call(add,tile,-n);
            var level=tile.getLevel();
            if(level!=null) level.sendBlockUpdated(tile.getBlockPos(),tile.getBlockState(),tile.getBlockState(),2);
        },live),live);
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> SPIRITS=
        TagKey.create(Registries.ITEM,ResourceLocation.fromNamespaceAndPath("malum","spirits"));

    private static void malum(Context c,List<ProviderDiscovery.Candidate> out) {
        var tile=c.tile();
        var inventory=method(tile,"getInventory",Direction.class);
        // Native jar exposes an ordinary IItemHandler. Only spirit jars, not arbitrary item inventories.
        var handler=(IItemHandler)call(inventory,tile,Direction.UP);
        if(handler==null) return;
        var stack=handler.extractItem(0,64,true);
        if(stack.isEmpty() || !stack.is(SPIRITS)) return;
        var key=typed("malum:spirit",BuiltInRegistries.ITEM.getKey(stack.getItem()));
        var live=c.allowed(key,()->true);
        if(!live.getAsBoolean()) return;
        var identity=stack.copyWithCount(1);
        var source=nativeInt(live,(n,simulate)->{
            var current=(IItemHandler)call(inventory,tile,Direction.UP);
            if(current==null || !live.getAsBoolean()) return 0;
            // Confirm the typed item before executing the slot-based native extraction.
            var quote=current.extractItem(0,n,true);
            if(quote.isEmpty() || !ItemStack.isSameItemSameComponents(identity,quote)) return 0;
            if(simulate) return quote.getCount();
            if(quote.getCount()!=n || !live.getAsBoolean()) return 0;
            var receipt=current.extractItem(0,n,false);
            if(receipt.isEmpty()) return 0;
            if(!ItemStack.isSameItemSameComponents(identity,receipt))
                throw new IllegalStateException("Wrong spirit receipt");
            return receipt.getCount();
        });
        c.add(out,key,stack.getCount(),source,live);
    }
}
