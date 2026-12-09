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

    public ProducerInventory(ProducerTopology topology, Runnable changed) {
        this.topology = Objects.requireNonNull(topology);
        this.changed = Objects.requireNonNull(changed);
        contents = new ArrayList<>(Collections.nCopies(topology.slots().size(), BulkOutput.empty()));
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

    public boolean congested(Channel channel) {
        return channel.outputs().stream().anyMatch(id -> contents.get(topology.index(id)).congested());
    }

    /** Internal production-side admission only, not a payment receipt. */
    boolean canAppendProduct(String id, ItemStack item, long amount) {
        int index = topology.index(id);
        var slot = topology.slots().get(index);
        return slot.role() == Role.PRODUCT && !item.isEmpty()
            && contents.get(index).canAppend(new Identity(item), item.getMaxStackSize(), amount, slot.capacity());
    }

    /** Caller must first prove exact payment; this method is not exposed through automation. */
    boolean appendPaidProduct(String id, ItemStack item, long amount) {
        if (!canAppendProduct(id, item, amount)) return false;
        int index = topology.index(id);
        contents.set(index, contents.get(index).append(new Identity(item), item.getMaxStackSize(), amount,
            topology.slots().get(index).capacity()).orElseThrow());
        changed.run();
        return true;
    }

    /** Owner-provided acceptance also checks hybrid fluid occupancy and current recipe/socket predicates. */
    public IItemHandler view(Direction side, BooleanSupplier authorized,
                             BiPredicate<Slot, ItemStack> accepts) {
        Objects.requireNonNull(authorized);
        Objects.requireNonNull(accepts);
        return new Handler(Face.of(side), authorized, accepts);
    }

    private final class Handler implements IItemHandler {
        private final Face face;
        private final BooleanSupplier authorized;
        private final BiPredicate<Slot, ItemStack> accepts;

        private Handler(Face face, BooleanSupplier authorized, BiPredicate<Slot, ItemStack> accepts) {
            this.face = face;
            this.authorized = authorized;
            this.accepts = accepts;
        }

        private boolean valid(int slot) { return slot >= 0 && slot < contents.size(); }
        private Slot spec(int slot) { return topology.slots().get(slot); }
        private boolean visible(int slot) {
            return valid(slot) && authorized.getAsBoolean()
                && (spec(slot).insert().contains(face) || spec(slot).extract().contains(face));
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
                changed.run();
            }
            return amount == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - amount);
        }

        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (amount <= 0 || !valid(slot) || !authorized.getAsBoolean() || !spec(slot).extract().contains(face))
                return ItemStack.EMPTY;
            var buffer = contents.get(slot);
            int offered = buffer.offer(amount);
            if (offered == 0) return ItemStack.EMPTY;
            ItemStack result = buffer.identity().stack(offered);
            if (!simulate) {
                contents.set(slot, buffer.removeAccepted(offered));
                changed.run();
            }
            return result;
        }

        @Override public int getSlotLimit(int slot) {
            return visible(slot) ? Math.min(spec(slot).capacity(), 99) : 0;
        }

        @Override public boolean isItemValid(int slot, ItemStack stack) {
            return valid(slot) && !stack.isEmpty() && authorized.getAsBoolean()
                && spec(slot).role() != Role.PRODUCT && spec(slot).insert().contains(face)
                && accepts.test(spec(slot), stack.copy());
        }
    }

    /** Native registry-aware snapshot. Store one legal representative and a separate count. */
    public CompoundTag save(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("schema", 1);
        var slots = new CompoundTag();
        for (int i = 0; i < contents.size(); i++) {
            var entry = new CompoundTag();
            var buffer = contents.get(i);
            entry.putString("role", topology.slots().get(i).role().name());
            entry.putLong("count", buffer.count());
            if (buffer.count() > 0) entry.put("item", buffer.identity().stack(1).save(registries));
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
        if (!tag.contains("schema", Tag.TAG_INT) || tag.getInt("schema") != 1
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
            if (count == 0) continue;
            if (!entry.contains("item", Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Missing item " + slot.id());
            ItemStack item = ItemStack.parseOptional(registries, entry.getCompound("item"));
            if (item.isEmpty() || item.getCount() != 1 || (slot.role() != Role.PRODUCT && count > item.getMaxStackSize()))
                throw new IllegalArgumentException("Invalid item in " + slot.id());
            inventory.contents.set(i, new BulkOutput<>(new Identity(item), item.getMaxStackSize(), count));
        }
        return inventory;
    }
}
