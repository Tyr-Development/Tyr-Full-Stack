package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.ArrayList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionPlanner.*;

/** Strict versioned snapshot of the bound result, source identities and receipts. */
public final class PaymentJournalNbt {
    private PaymentJournalNbt() {}

    public static CompoundTag save(PaymentJournal journal) {
        var root = new CompoundTag();
        root.putInt("schema", 1);
        root.putString("fingerprint", journal.fingerprint());
        root.putString("output_slot", journal.outputSlot());
        root.putInt("option", journal.plan().optionIndex());
        root.putInt("in_flight", journal.inFlight());
        var outcome = journal.plan().outcome();
        root.putString("item", outcome.item());
        root.putInt("count", outcome.count());
        root.putLong("weight", outcome.weight());
        var entries = new ListTag();
        for (int i = 0; i < journal.paid().size(); i++) {
            var allocation = journal.plan().allocations().get(i);
            var entry = new CompoundTag();
            entry.putString("source", allocation.reservoirId());
            entry.putString("resource", allocation.resource().id());
            entry.putLong("required", allocation.required());
            entry.putLong("debit", allocation.debit());
            entry.putLong("paid", journal.paid().get(i));
            entries.add(entry);
        }
        root.put("allocations", entries);
        return root;
    }

    public static PaymentJournal load(CompoundTag root) {
        require(root, "schema", Tag.TAG_INT);
        if (root.getInt("schema") != 1) throw new IllegalArgumentException("Unknown payment schema");
        for (String field : new String[]{"fingerprint","output_slot","item"}) require(root, field, Tag.TAG_STRING);
        for (String field : new String[]{"option","in_flight","count"}) require(root, field, Tag.TAG_INT);
        require(root, "weight", Tag.TAG_LONG);
        require(root, "allocations", Tag.TAG_LIST);
        var entries = (ListTag) root.get("allocations");
        if (entries.size() > 64 || (!entries.isEmpty() && entries.getElementType() != Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Invalid allocation list");
        var allocations = new ArrayList<Allocation>();
        var paid = new ArrayList<Long>();
        for (var value : entries) {
            var entry = (CompoundTag) value;
            require(entry,"source",Tag.TAG_STRING);
            require(entry,"resource",Tag.TAG_STRING);
            for (String field : new String[]{"required","debit","paid"}) require(entry,field,Tag.TAG_LONG);
            allocations.add(new Allocation(entry.getString("source"), new ResourceKey(entry.getString("resource")),
                entry.getLong("required"), entry.getLong("debit")));
            paid.add(entry.getLong("paid"));
        }
        var plan = new Plan(root.getInt("option"),
            new Outcome(root.getString("item"),root.getInt("count"),root.getLong("weight")), allocations);
        return new PaymentJournal(plan,root.getString("fingerprint"),root.getString("output_slot"),
            paid,root.getInt("in_flight"));
    }

    private static void require(CompoundTag tag, String name, int type) {
        if (!tag.contains(name,type)) throw new IllegalArgumentException("Missing or invalid payment field: " + name);
    }
}
