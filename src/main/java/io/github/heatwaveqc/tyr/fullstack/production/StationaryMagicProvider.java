package io.github.heatwaveqc.tyr.fullstack.production;

import java.lang.reflect.Method;
import java.util.*;
import java.util.function.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.ResourceKey;
import static io.github.heatwaveqc.tyr.fullstack.production.PaymentExecutor.Source;

/** Exact-version optional stationary magic adapters, using only audited public native methods.
 * Unknown versions, classes, reservoir IDs and permissions fail closed.
 */
public final class StationaryMagicProvider {
    private StationaryMagicProvider() {}
    public static final ResourceKey SOURCE=new ResourceKey("ars_nouveau:source");
    public static final ResourceKey MANA=new ResourceKey("botania:mana");
    public static final ResourceKey MAHOU=new ResourceKey("mahoutsukai:mahou");

    /** The future native owner/claim integration supplies this; no permissive default. */
    public interface Access {
        UUID owner();
        boolean allowed(BlockPos pos,ResourceKey resource);
    }

    private record Family(String mod,String version,ResourceKey resource,Map<String,String> types,
                          BiFunction<BlockEntity,Access,Binding> bind) {
        boolean installed() {
            return ModList.get().getModContainerById(mod)
                .map(c->version.equals(c.getModInfo().getVersion().toString())).orElse(false);
        }
    }
    private record Binding(IntSupplier balance,BooleanSupplier nativeAllowed,
                           Function<BooleanSupplier,Source> source) {}

    private static final Family ARS=new Family("ars_nouveau","5.14.0",SOURCE,
        Map.of("ars_nouveau:source_jar","com.hollingsworth.arsnouveau.common.block.tile.SourceJarTile"),
        StationaryMagicProvider::ars);
    private static final String POOL="velrondevs.botania.common.block.block_entity.mana.ManaPoolBlockEntity";
    private static final Family BOTANIA=new Family("botania","3.0.1",MANA,
        Map.of("botania:mana_pool",POOL,"botania:diluted_pool",POOL,"botania:fabulous_pool",POOL),
        StationaryMagicProvider::botania);
    private static final Family MAHOU_FAMILY=new Family("mahoutsukai","1.21.1-v1.36.31",MAHOU,
        Map.of("mahoutsukai:mana_circuit","stepsword.mahoutsukai.tile.circuits.ManaCircuitTileEntity",
               "mahoutsukai:mana_circuit_magitech","stepsword.mahoutsukai.tile.circuits.ManaCircuitMagitechTileEntity"),
        StationaryMagicProvider::mahou);

    public static List<ProviderDiscovery.Provider> installed(ServerLevel level,BooleanSupplier ownerLive,Access access) {
        Objects.requireNonNull(level); Objects.requireNonNull(ownerLive); Objects.requireNonNull(access);
        return List.of(ARS,BOTANIA,MAHOU_FAMILY).stream().filter(Family::installed)
            .<ProviderDiscovery.Provider>map(family->pos->at(level,ownerLive,access,family,pos)).toList();
    }

    private static List<ProviderDiscovery.Candidate> at(ServerLevel level,BooleanSupplier ownerLive,
            Access access,Family family,BlockPos pos) {
        if(!ownerLive.getAsBoolean() || !level.hasChunkAt(pos)) return List.of();
        var block=level.getBlockState(pos).getBlock();
        var expected=family.types().get(BuiltInRegistries.BLOCK.getKey(block).toString());
        if(expected==null) return List.of();
        var tile=level.getBlockEntity(pos);
        if(tile==null || !tile.getClass().getName().equals(expected)) return List.of();
        BooleanSupplier attached=()->ownerLive.getAsBoolean() && level.hasChunkAt(pos)
            && level.getBlockState(pos).getBlock()==block && level.getBlockEntity(pos)==tile && !tile.isRemoved();
        if(!attached.getAsBoolean() || !access.allowed(pos,family.resource()) || !attached.getAsBoolean()) return List.of();
        var binding=family.bind().apply(tile,access);
        BooleanSupplier permitted=()->attached.getAsBoolean() && access.allowed(pos,family.resource())
            && attached.getAsBoolean() && (family!=MAHOU_FAMILY || signalNeighborhoodLoaded(level,pos))
            && binding.nativeAllowed().getAsBoolean() && attached.getAsBoolean();
        if(!permitted.getAsBoolean()) return List.of();
        int balance=binding.balance().getAsInt();
        if(balance<=0 || !permitted.getAsBoolean()) return List.of();
        var source=binding.source().apply(permitted);
        long limit=source.available(balance);
        if(limit<=0 || !permitted.getAsBoolean()) return List.of();
        // Each whitelisted exact native tile owns its finite store; no network/wrapper aliases.
        String backing=level.dimension().location()+"/"+pos.asLong();
        return List.of(new ProviderDiscovery.Candidate(backing,family.resource(),balance,limit,source));
    }

    // Native Mahou redstone checks read neighbors. Do not invoke them at unloaded chunk edges.
    private static boolean signalNeighborhoodLoaded(ServerLevel level,BlockPos pos) {
        for(var direction:net.minecraft.core.Direction.values())
            if(!level.hasChunkAt(pos.relative(direction))) return false;
        return true;
    }

    private static Binding ars(BlockEntity tile,Access access) {
        var read=method(tile,"getSource");
        var storage=method(tile,"getSourceStorage");
        Object backing=call(storage,tile);
        var remove=method(tile,"removeSource",int.class,boolean.class);
        IntSupplier balance=()->integer(read,tile);
        BooleanSupplier same=()->call(storage,tile)==backing;
        return new Binding(balance,same,live->new Source() {
            public long available(long requested) {
                int n=amount(requested);
                if(!live.getAsBoolean()) return 0;
                int measured=integer(remove,tile,n,true);
                if(measured<0 || measured>n) throw new IllegalStateException("Invalid Ars simulation");
                return live.getAsBoolean()?measured:0;
            }
            public long debit(long requested) {
                int n=amount(requested);
                if(available(n)!=n || !live.getAsBoolean()) return 0;
                int before=balance.getAsInt();
                if(before<n || !live.getAsBoolean()) return 0;
                int receipt=integer(remove,tile,n,false);
                int after=balance.getAsInt();
                if(after<0 || receipt<0 || receipt>n || (long)before-after!=receipt)
                    throw new IllegalStateException("Invalid Ars debit receipt");
                return receipt;
            }
        });
    }

    private static Binding botania(BlockEntity tile,Access access) {
        var read=method(tile,"getCurrentMana");
        var output=method(tile,"isOutputtingPower");
        var key=method(tile,"getOutputKey");
        var receive=method(tile,"receiveMana",int.class);
        IntSupplier balance=()->integer(read,tile);
        BooleanSupplier enabled=()->Boolean.TRUE.equals(call(output,tile)) && "".equals(call(key,tile));
        return new Binding(balance,enabled,live->NativePaymentSources.measuredInteger(balance,
            (before,n)->call(receive,tile,-n),live));
    }

    private static Binding mahou(BlockEntity tile,Access access) {
        var read=method(tile,"getMana");
        var enabled=method(tile,"isRedstoneOn");
        var write=method(tile,"setMana",int.class);
        var sync=method(tile,"sendUpdates");
        var owner=method(tile,"getOwnerUUID");
        var shared=method(tile,"getFae");
        IntSupplier balance=()->integer(read,tile);
        return new Binding(balance,()->Boolean.TRUE.equals(call(enabled,tile))
            && mahouAccess(access.owner(),(UUID)call(owner,tile),Boolean.TRUE.equals(call(shared,tile))),
            live->NativePaymentSources.measuredInteger(balance,(before,n)->{
                call(write,tile,before-n);
                call(sync,tile);
            },live));
    }

    static boolean mahouAccess(UUID requester,UUID circuitOwner,boolean shared) {
        return requester!=null && circuitOwner!=null && (requester.equals(circuitOwner) || shared);
    }

    private static int amount(long n) {
        if(n<=0 || n>Integer.MAX_VALUE) throw new IllegalArgumentException("Unsupported native amount");
        return (int)n;
    }

    private static Method method(Object target,String name,Class<?>... types) {
        try { return target.getClass().getMethod(name,types); }
        catch(ReflectiveOperationException | LinkageError e) { throw new IllegalStateException("Unsupported native provider ABI",e); }
    }
    private static Object call(Method method,Object target,Object... args) {
        try { return method.invoke(target,args); }
        catch(ReflectiveOperationException | LinkageError e) { throw new IllegalStateException("Native provider call failed",e); }
    }
    private static int integer(Method method,Object target,Object... args) {
        return (Integer)call(method,target,args);
    }
}
