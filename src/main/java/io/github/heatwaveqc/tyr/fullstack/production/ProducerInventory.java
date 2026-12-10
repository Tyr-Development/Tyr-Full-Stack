package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.BiPredicate;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/**
 * Server-thread inventory for one topology. Products are bulk counts with component-exact
 * identities; public automation views never expose mutable authoritative stacks.
 * The block owner supplies live/access checks, hybrid-socket predicates and dirty callback.
 */
public final class ProducerInventory {
    private final ProducerTopology topology;
    private final List<BulkOutput<Identity>> contents;
    private final Runnable changed;
    private java.util.function.Consumer<String> inputChanged=id->{};

    void onInputChanged(java.util.function.Consumer<String> listener) { inputChanged=Objects.requireNonNull(listener); }
    private void slotChanged(int index) {
        var slot=topology.slots().get(index);
        if (slot.role()!=Role.PRODUCT) inputChanged.accept(slot.id());
        changed.run();
    }
    private final List<FluidStack> fluids;
    // A positive pending offer quarantines that buffer until explicitly reconciled.
    private final int[] exportPending;
    private boolean exporting, sealed;

    boolean sealedForRemoval() { return sealed; }

    /** One-shot native removal handoff. Caller must verify authorization and actual block removal
     * before delivering this payload. Counts and fluids remain exact; no oversized item stacks.
     * Retain the authoritative snapshot until the native removal succeeds; no replay or auto-drop.
     */
    Optional<CompoundTag> sealForRemoval(HolderLookup.Provider registries) {
        if(sealed || exporting || Arrays.stream(exportPending).anyMatch(n->n>0)) return Optional.empty();
        var snapshot=save(registries);
        sealed=true;
        return Optional.of(snapshot);
    }

    /** Only an unsuccessful native removal, before delivering any payload, may cancel. */
    void cancelRemoval() { sealed=false; }

    /** Seal before native removal. Return the payload only after confirmed source absence.
     * A failed or throwing removal never hands out a second copy; reopen only if the
     * original source is demonstrably still present. The native caller owns authorization.
     */
    Optional<CompoundTag> removeForRecovery(HolderLookup.Provider registries,BooleanSupplier remove,
                                           BooleanSupplier sourcePresent,BooleanSupplier sourceAbsent) {
        if(!sourcePresent.getAsBoolean()) return Optional.empty();
        var payload=sealForRemoval(registries);
        if(payload.isEmpty()) return Optional.empty();
        boolean delivered=false;
        try {
            if(sourcePresent.getAsBoolean() && remove.getAsBoolean()
                && sourceAbsent.getAsBoolean() && !sourcePresent.getAsBoolean()) {
                delivered=true;
                return payload;
            }
        } catch(RuntimeException uncertain) {
            // No payload on uncertain world effects.
        } finally {
            // If absence is uncertain, remain sealed rather than make another delivery possible.
            if(!delivered) {
                try { if(sourcePresent.getAsBoolean()) cancelRemoval(); }
                catch(RuntimeException uncertainPresence) { /* remain sealed */ }
            }
        }
        return Optional.empty();
    }

    /** Explicit stable-ID migration, using a validated original layout. No guessed rename or truncation. */
    ProducerInventory migrate(ProducerTopology target,Runnable targetChanged,HolderLookup.Provider registries) {
        if(sealed || exporting || Arrays.stream(exportPending).anyMatch(n->n>0))
            throw new IllegalStateException("Inventory is not safe to migrate");
        var old=save(registries).getCompound("slots");
        var mapped=new CompoundTag();
        for(var slot:target.slots()) {
            if(old.contains(slot.id(),Tag.TAG_COMPOUND)) {
                var entry=old.getCompound(slot.id());
                if(!slot.role().name().equals(entry.getString("role")))
                    throw new IllegalArgumentException("Slot role changed: "+slot.id());
                if(entry.contains("fluid") && slot.fluid()==null)
                    throw new IllegalArgumentException("Occupied fluid port removed: "+slot.id());
                mapped.put(slot.id(),entry.copy());
            } else {
                var entry=new CompoundTag();
                entry.putString("role",slot.role().name());
                entry.putLong("count",0);
                mapped.put(slot.id(),entry);
            }
        }
        for(String id:old.getAllKeys()) {
            var entry=old.getCompound(id);
            if(!mapped.contains(id) && (entry.getLong("count")!=0 || entry.contains("fluid") || entry.contains("export_pending")))
                throw new IllegalArgumentException("Occupied slot removed: "+id);
        }
        var snapshot=new CompoundTag();
        snapshot.putInt("schema",2);
        snapshot.put("slots",mapped);
        return restore(target,targetChanged,registries,snapshot);
    }

    public ProducerInventory(ProducerTopology topology, Runnable changed) {
        this.topology = Objects.requireNonNull(topology);
        this.changed = Objects.requireNonNull(changed);
        contents = new ArrayList<>(Collections.nCopies(topology.slots().size(), BulkOutput.empty()));
        fluids = new ArrayList<>(Collections.nCopies(topology.slots().size(), FluidStack.EMPTY));
        exportPending = new int[topology.slots().size()];
    }

    private static final class Identity {
        private final ItemStack item;
        private Identity(ItemStack item) { this.item = item.copyWithCount(1); }
        private ItemStack stack(int count) { return item.copyWithCount(count); }
        @Override public boolean equals(Object other) {
            return other instanceof Identity identity && ItemStack.isSameItemSameComponents(item, identity.item);
        }
        @Override public int hashCode() { return item.getItem().hashCode(); }
    }

    public long count(String id) { return contents.get(topology.index(id)).count(); }

    /** Copy of one legal representative of the authoritative slot identity, independent of sided access.
     * Internal read-only recipe matching and visual projection; not an extraction API.
     */
    public ItemStack itemIdentity(String id) {
        var buffer=contents.get(topology.index(id));
        return buffer.count()==0?ItemStack.EMPTY:buffer.identity().stack(1);
    }

    /** Initial native fallback scope: ordinary vanilla damage-component tools.
     * Mod-specific damage behavior requires a verified adapter before enabling physical wear.
     */
    boolean supportsPhysicalWear(String id) {
        if(!topology.physicalWearFallback() || id==null) return false;
        var slot=topology.slots().get(topology.index(id));
        var stack=itemIdentity(id);
        return !sealed && !exporting && slot.role()==Role.TOOL && count(id)==1 && stack.isDamageableItem()
            && stack.getDamageValue()<stack.getMaxDamage()
            && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minecraft");
    }

    enum WearResult { APPLIED, BROKEN, REJECTED }

    /** Already-rolled damage; no fake player or second Unbreaking roll. No callback until
     * the runtime has committed the local paid attempt. Only ordinary damage changes here.
     */
    WearResult applyPhysicalWear(String id,int damage) {
        if(damage==0) return WearResult.APPLIED;
        if(damage<0 || damage>64 || !supportsPhysicalWear(id)) return WearResult.REJECTED;
        int index=topology.index(id);
        var stack=itemIdentity(id);
        if(damage>=stack.getMaxDamage()-stack.getDamageValue()) {
            contents.set(index,BulkOutput.empty());
            return WearResult.BROKEN;
        }
        stack.setDamageValue(stack.getDamageValue()+damage);
        contents.set(index,new BulkOutput<>(new Identity(stack),stack.getMaxStackSize(),1));
        return WearResult.APPLIED;
    }

    public boolean congested(Channel channel) {
        return channel.outputs().stream().anyMatch(id -> exportPending[topology.index(id)] > 0 || contents.get(topology.index(id)).congested());
    }

    /** Internal production-side admission only, not a payment receipt. */
    boolean canAppendProduct(String id, ItemStack item, long amount) {
        int index = topology.index(id);
        var slot = topology.slots().get(index);
        return !sealed && !exporting && exportPending[index] == 0 && slot.role() == Role.PRODUCT && !item.isEmpty()
            && contents.get(index).canAppend(new Identity(item), item.getMaxStackSize(), amount, slot.capacity());
    }

    /** Caller must first prove exact payment; this method is not exposed through automation. */
    boolean appendPaidProduct(String id, ItemStack item, long amount) {
        if (!appendForSettlement(id,item,amount)) return false;
        changed.run();
        return true;
    }

    /** No external callbacks between capacity validation and local output append. */
    boolean appendForSettlement(String id, ItemStack item, long amount) {
        if (!canAppendProduct(id, item, amount)) return false;
        int index = topology.index(id);
        contents.set(index, contents.get(index).append(new Identity(item), item.getMaxStackSize(), amount,
            topology.slots().get(index).capacity()).orElseThrow());
        return true;
    }

    /** Owner-provided acceptance also checks hybrid fluid occupancy and current recipe/socket predicates. */
    public IItemHandler view(Direction side, BooleanSupplier authorized,
                             BiPredicate<Slot, ItemStack> accepts) {
        Objects.requireNonNull(authorized);
        Objects.requireNonNull(accepts);
        return new Handler(Face.of(side), false, authorized, accepts);
    }

    /** Separate authorized menu access; product insertion remains forbidden. */
    public IItemHandler manualView(BooleanSupplier authorized, BiPredicate<Slot,ItemStack> accepts) {
        return new Handler(Face.UNSIDED,true,Objects.requireNonNull(authorized),Objects.requireNonNull(accepts));
    }

    private final class Handler implements IItemHandler {
        private final Face face;
        private final boolean manual;
        private final BooleanSupplier authorized;
        private final BiPredicate<Slot, ItemStack> accepts;

        private Handler(Face face, boolean manual, BooleanSupplier authorized, BiPredicate<Slot, ItemStack> accepts) {
            this.face = face;
            this.manual = manual;
            this.authorized = authorized;
            this.accepts = accepts;
        }

        private boolean valid(int slot) { return slot >= 0 && slot < contents.size(); }
        private Slot spec(int slot) { return topology.slots().get(slot); }
        private boolean visible(int slot) {
            return valid(slot) && !sealed && !exporting && exportPending[slot] == 0 && authorized.getAsBoolean()
                && !sealed && !exporting && exportPending[slot] == 0 && (manual || spec(slot).insert().contains(face) || spec(slot).extract().contains(face));
        }

        @Override public int getSlots() { return contents.size(); }

        @Override public ItemStack getStackInSlot(int slot) {
            if (!visible(slot)) return ItemStack.EMPTY;
            var buffer = contents.get(slot);
            return buffer.count() == 0 ? ItemStack.EMPTY : buffer.identity().stack(buffer.offer(Integer.MAX_VALUE));
        }

        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (stack.isEmpty()) return ItemStack.EMPTY;
            if (!isItemValid(slot, stack)) return stack;
            var buffer = contents.get(slot);
            var identity = new Identity(stack);
            int limit = Math.min(spec(slot).capacity(), stack.getMaxStackSize());
            long space = Math.max(0L, limit - buffer.count());
            int amount = (int) Math.min(space, stack.getCount());
            if (amount == 0 || !buffer.canAppend(identity, stack.getMaxStackSize(), amount, limit)) return stack;
            if (!simulate) {
                contents.set(slot, buffer.append(identity, stack.getMaxStackSize(), amount, limit).orElseThrow());
                slotChanged(slot);
            }
            return amount == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - amount);
        }

        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (amount <= 0 || !visible(slot) || (!manual && !spec(slot).extract().contains(face)))
                return ItemStack.EMPTY;
            var buffer = contents.get(slot);
            int offered = buffer.offer(amount);
            if (offered == 0) return ItemStack.EMPTY;
            ItemStack result = buffer.identity().stack(offered);
            if (!simulate) {
                contents.set(slot, buffer.removeAccepted(offered));
                slotChanged(slot);
            }
            return result;
        }

        @Override public int getSlotLimit(int slot) {
            return visible(slot) ? Math.min(spec(slot).capacity(), 99) : 0;
        }

        @Override public boolean isItemValid(int slot, ItemStack stack) {
            return visible(slot) && !stack.isEmpty() && fluids.get(slot).isEmpty()
                && spec(slot).role() != Role.PRODUCT && (manual || spec(slot).insert().contains(face))
                && accepts.test(spec(slot), stack.copy())
                && !sealed && !exporting && fluids.get(slot).isEmpty();
        }
    }

    /** Exact machine-owned fluid consumption, without external inventory callbacks.
     * All sockets are checked before any local mutation; caller commits output in the same attempt.
     */
    boolean canConsumeSockets(Channel channel,Map<String,ProducerRecipeDefinition.Input> inputs) {
        if(sealed || exporting) return false;
        return inputs.entrySet().stream().allMatch(entry->channel.sockets().contains(entry.getKey())
            && entry.getValue().consume()>0 && entry.getValue().matches(this,entry.getKey()));
    }

    boolean consumeSockets(Channel channel,Map<String,ProducerRecipeDefinition.Input> inputs) {
        if(!canConsumeSockets(channel,inputs)) return false;
        for(var entry:inputs.entrySet()) {
            int index=topology.index(entry.getKey());
            var remaining=fluids.get(index).copy();
            remaining.shrink(entry.getValue().consume());
            fluids.set(index,remaining.isEmpty()?FluidStack.EMPTY:remaining);
        }
        return true;
    }

    /** Defensive snapshot for recipe matching/appearance, not an external reservoir. */
    public FluidStack socketFluid(String id) { return fluids.get(topology.index(id)).copy(); }

    public IFluidHandler fluidView(Direction side, BooleanSupplier authorized,
                                   BiPredicate<Slot,FluidStack> accepts) {
        return new FluidView(Face.of(side),false,null,authorized,accepts);
    }

    /** A menu/bucket operation targets exactly one logical socket. */
    public IFluidHandler manualFluidView(String id, BooleanSupplier authorized,
                                         BiPredicate<Slot,FluidStack> accepts) {
        int index = topology.index(id);
        if (topology.slots().get(index).fluid() == null) throw new IllegalArgumentException("Not a fluid socket");
        return new FluidView(Face.UNSIDED,true,index,authorized,accepts);
    }

    private final class FluidView implements IFluidHandler {
        private final Face face;
        private final boolean manual;
        private final List<Integer> tanks;
        private final BooleanSupplier authorized;
        private final BiPredicate<Slot,FluidStack> accepts;
        FluidView(Face face, boolean manual, Integer selected, BooleanSupplier authorized,
                  BiPredicate<Slot,FluidStack> accepts) {
            this.face = face;
            this.manual = manual;
            this.authorized = Objects.requireNonNull(authorized);
            this.accepts = Objects.requireNonNull(accepts);
            var ids = new ArrayList<Integer>();
            for (int i=0;i<topology.slots().size();i++)
                if (topology.slots().get(i).fluid()!=null && (selected==null || selected==i)) ids.add(i);
            tanks = List.copyOf(ids);
        }
        private boolean valid(int tank) { return tank >= 0 && tank < tanks.size(); }
        private Slot slot(int tank) { return topology.slots().get(tanks.get(tank)); }
        private boolean permitted(int tank, boolean fill) {
            return valid(tank) && !sealed && !exporting && authorized.getAsBoolean()
                && !sealed && !exporting && (manual || (fill ? slot(tank).fluid().fill() : slot(tank).fluid().drain()).contains(face));
        }
        @Override public int getTanks() { return tanks.size(); }
        @Override public FluidStack getFluidInTank(int tank) {
            return permitted(tank,true) || permitted(tank,false) ? fluids.get(tanks.get(tank)).copy() : FluidStack.EMPTY;
        }
        @Override public int getTankCapacity(int tank) {
            return permitted(tank,true) || permitted(tank,false) ? slot(tank).fluid().capacity() : 0;
        }
        @Override public boolean isFluidValid(int tank, FluidStack stack) {
            return permitted(tank,true) && !stack.isEmpty() && contents.get(tanks.get(tank)).count()==0
                && accepts.test(slot(tank),stack.copy())
                && !sealed && !exporting && contents.get(tanks.get(tank)).count()==0;
        }
        @Override public int fill(FluidStack resource, FluidAction action) {
            if (resource.isEmpty()) return 0;
            // Prefer an existing matching identity, then an empty eligible socket. One tank per call.
            for (int pass=0;pass<2;pass++) {
                for (int t=0;t<tanks.size();t++) {
                    if (!isFluidValid(t,resource)) continue;
                    int i=tanks.get(t);
                    var current=fluids.get(i);
                    if (pass==0 ? current.isEmpty() || !FluidStack.isSameFluidSameComponents(current,resource)
                                : !current.isEmpty()) continue;
                    int amount=Math.min(resource.getAmount(),Math.max(0,slot(t).fluid().capacity()-current.getAmount()));
                    if (amount<=0) continue;
                    if (action.execute()) {
                        fluids.set(i,resource.copyWithAmount(current.getAmount()+amount));
                        slotChanged(i);
                    }
                    return amount;
                }
            }
            return 0;
        }
        @Override public FluidStack drain(FluidStack resource, FluidAction action) {
            if (resource.isEmpty()) return FluidStack.EMPTY;
            return drainMatching(resource,resource.getAmount(),action);
        }
        @Override public FluidStack drain(int amount, FluidAction action) {
            return drainMatching(null,amount,action);
        }
        private FluidStack drainMatching(FluidStack expected, int requested, FluidAction action) {
            if (requested<=0) return FluidStack.EMPTY;
            for (int t=0;t<tanks.size();t++) {
                if (!permitted(t,false)) continue;
                int i=tanks.get(t);
                var current=fluids.get(i);
                if (current.isEmpty() || (expected!=null && !FluidStack.isSameFluidSameComponents(current,expected))) continue;
                int amount=Math.min(requested,current.getAmount());
                var result=current.copyWithAmount(amount);
                if (action.execute()) {
                    fluids.set(i,amount==current.getAmount()?FluidStack.EMPTY:current.copyWithAmount(current.getAmount()-amount));
                    slotChanged(i);
                }
                return result;
            }
            return FluidStack.EMPTY;
        }
    }

    /** Bounded automatic export to an already-resolved authorized adjacent receiver.
     * One legal stack per product per invocation, one receiver slot per offer.
     * Reserve the offer by removing it before executing the external insert. A known remainder
     * returns to the buffer; an ambiguous receiver result abandons the offer rather than replaying it.
     * Native save ordering still applies; this is not a cross-chunk transaction.
     */
    public int exportTo(IItemHandler receiver, BooleanSupplier live) {
        Objects.requireNonNull(receiver);
        Objects.requireNonNull(live);
        if (sealed || exporting || topology.exportFace()==null || !live.getAsBoolean()) return 0;
        int moved=0;
        exporting=true;
        try {
            for (int i=0;i<contents.size();i++) {
                var spec=topology.slots().get(i);
                if (spec.role()!=Role.PRODUCT || !spec.extract().contains(topology.exportFace()) || exportPending[i]>0) continue;
                var buffer=contents.get(i);
                int amount=buffer.offer(Integer.MAX_VALUE);
                if (amount==0) continue;
                // Bound calls even if a custom receiver reports a nonsensical slot count.
                int slots=Math.max(0,Math.min(512,receiver.getSlots()));
                for (int dest=0;dest<slots;dest++) {
                    if (!live.getAsBoolean()) return moved;
                    var offered=buffer.identity().stack(amount);
                    try {
                        ItemStack simulated=receiver.insertItem(dest,offered.copy(),true);
                        if (accepted(offered,simulated)==0) continue;
                    } catch (RuntimeException invalidQuote) {
                        // A quote is required to be side-effect-free by the native contract.
                        return moved;
                    }
                    if (!live.getAsBoolean()) return moved;
                    // Remove the offered stack before an external callback can save or reenter.
                    contents.set(i,buffer.removeAccepted(amount));
                    changed.run();
                    if (!live.getAsBoolean()) {
                        contents.set(i,buffer);
                        changed.run();
                        return moved;
                    }
                    int accepted;
                    try {
                        accepted=accepted(offered,receiver.insertItem(dest,offered.copy(),false));
                    } catch (RuntimeException uncertain) {
                        // No trustworthy remainder. Prefer loss of the bounded offer to duplication.
                        return moved;
                    }
                    contents.set(i,buffer.removeAccepted(accepted));
                    changed.run();
                    moved+=accepted;
                    break;
                }
            }
        } finally { exporting=false; }
        return moved;
    }

    public int uncertainExport(String id) { return exportPending[topology.index(id)]; }

    private static int accepted(ItemStack offer, ItemStack remainder) {
        Objects.requireNonNull(remainder);
        if (remainder.isEmpty()) return offer.getCount();
        if (!ItemStack.isSameItemSameComponents(offer,remainder) || remainder.getCount()>offer.getCount())
            throw new IllegalStateException("Invalid item receiver remainder");
        return offer.getCount()-remainder.getCount();
    }

    /** Native registry-aware snapshot. Store one legal representative and a separate count. */
    public CompoundTag save(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("schema", 2);
        var slots = new CompoundTag();
        for (int i = 0; i < contents.size(); i++) {
            var entry = new CompoundTag();
            var buffer = contents.get(i);
            entry.putString("role", topology.slots().get(i).role().name());
            entry.putLong("count", buffer.count());
            if (buffer.count() > 0) entry.put("item", buffer.identity().stack(1).save(registries));
            if (!fluids.get(i).isEmpty()) entry.put("fluid",fluids.get(i).save(registries));
            if (exportPending[i]>0) entry.putInt("export_pending",exportPending[i]);
            slots.put(topology.slots().get(i).id(), entry);
        }
        tag.put("slots", slots);
        return tag;
    }

    /**
     * Validate the entire snapshot before publishing any state. Layout changes require explicit
     * migration; reduced capacities retain old contents rather than truncating them.
     */
    public static ProducerInventory restore(ProducerTopology topology, Runnable changed,
                                            HolderLookup.Provider registries, CompoundTag tag) {
        if (!tag.contains("schema", Tag.TAG_INT) || (tag.getInt("schema") != 1 && tag.getInt("schema") != 2)
            || !tag.contains("slots", Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid inventory schema");
        var saved = tag.getCompound("slots");
        if (saved.getAllKeys().size() != topology.slots().size())
            throw new IllegalArgumentException("Inventory topology changed; migration required");
        var inventory = new ProducerInventory(topology, changed);
        for (int i = 0; i < topology.slots().size(); i++) {
            Slot slot = topology.slots().get(i);
            if (!saved.contains(slot.id(), Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Missing slot " + slot.id());
            var entry = saved.getCompound(slot.id());
            if (!slot.role().name().equals(entry.getString("role")) || !entry.contains("count", Tag.TAG_LONG))
                throw new IllegalArgumentException("Invalid slot " + slot.id());
            long count = entry.getLong("count");
            if (count < 0 || (count == 0 && entry.contains("item")))
                throw new IllegalArgumentException("Invalid count in " + slot.id());
            if (entry.contains("fluid")) {
                if (tag.getInt("schema")!=2 || slot.fluid()==null || count!=0)
                    throw new IllegalArgumentException("Conflicting fluid socket " + slot.id());
                var fluid=FluidStack.parse(registries,entry.get("fluid")).orElseThrow(
                    () -> new IllegalArgumentException("Invalid fluid in " + slot.id()));
                if (fluid.isEmpty()) throw new IllegalArgumentException("Empty saved fluid");
                inventory.fluids.set(i,fluid); // A reduced capacity never destroys retained fluid.
            }
            if (entry.contains("export_pending")) {
                if (tag.getInt("schema")!=2 || slot.role()!=Role.PRODUCT
                    || !entry.contains("export_pending",Tag.TAG_INT) || entry.getInt("export_pending")<=0
                    || entry.getInt("export_pending")>count)
                    throw new IllegalArgumentException("Invalid pending export " + slot.id());
                inventory.exportPending[i]=entry.getInt("export_pending");
            }
            if (count == 0) continue;
            if (!entry.contains("item", Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Missing item " + slot.id());
            ItemStack item = ItemStack.parseOptional(registries, entry.getCompound("item"));
            if (item.isEmpty() || item.getCount() != 1 || (slot.role() != Role.PRODUCT && count > item.getMaxStackSize()))
                throw new IllegalArgumentException("Invalid item in " + slot.id());
            if (inventory.exportPending[i]>item.getMaxStackSize()) throw new IllegalArgumentException("Oversized pending export");
            inventory.contents.set(i, new BulkOutput<>(new Identity(item), item.getMaxStackSize(), count));
        }
        return inventory;
    }
}
