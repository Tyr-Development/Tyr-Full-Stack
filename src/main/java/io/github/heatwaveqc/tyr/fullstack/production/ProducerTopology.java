package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.Direction;

/** Stable logical machine slots and channel wiring; presentation is independent. */
public record ProducerTopology(List<Slot> slots, List<Channel> channels, Face exportFace) {
    public enum Role { SOCKET, MODIFIER, TOOL, PRODUCT }
    public enum Face {
        DOWN, UP, NORTH, SOUTH, WEST, EAST, UNSIDED;
        public static Face of(Direction direction) {
            return direction == null ? UNSIDED : valueOf(direction.name());
        }
    }

    public record Slot(String id, Role role, int capacity, Set<Face> insert, Set<Face> extract) {
        public Slot {
            validateId(id);
            Objects.requireNonNull(role);
            if (capacity < 1) throw new IllegalArgumentException("Invalid slot capacity: " + id);
            insert = Set.copyOf(insert);
            extract = Set.copyOf(extract);
            if (role == Role.PRODUCT && !insert.isEmpty())
                throw new IllegalArgumentException("External insertion into paid products: " + id);
        }
    }

    public record Channel(String id, List<String> sockets, String modifier, String tool, List<String> outputs) {
        public Channel {
            validateId(id);
            sockets = List.copyOf(sockets);
            outputs = List.copyOf(outputs);
            if (sockets.isEmpty() || outputs.isEmpty()) throw new IllegalArgumentException("Empty channel: " + id);
            if (modifier != null) validateId(modifier);
            if (tool != null) validateId(tool);
        }
    }

    public ProducerTopology {
        slots = List.copyOf(slots);
        channels = List.copyOf(channels);
        if (slots.isEmpty() || slots.size() > 512 || channels.isEmpty() || channels.size() > 64
            || exportFace == Face.UNSIDED) throw new IllegalArgumentException("Invalid producer topology");
        var byId = new HashMap<String, Slot>();
        for (Slot slot : slots)
            if (byId.putIfAbsent(slot.id(), slot) != null) throw new IllegalArgumentException("Duplicate slot: " + slot.id());
        var owned = new HashSet<String>();
        var tools = new HashSet<String>();
        var channelIds = new HashSet<String>();
        for (Channel channel : channels) {
            if (!channelIds.add(channel.id())) throw new IllegalArgumentException("Duplicate channel");
            for (String id : channel.sockets()) claim(byId, owned, id, Role.SOCKET);
            if (channel.modifier() != null) claim(byId, owned, channel.modifier(), Role.MODIFIER);
            for (String id : channel.outputs()) claim(byId, owned, id, Role.PRODUCT);
            if (channel.tool() != null) {
                requireRole(byId, channel.tool(), Role.TOOL);
                tools.add(channel.tool()); // Shared tool references are intentional.
            }
        }
        owned.addAll(tools);
        if (!owned.equals(byId.keySet())) throw new IllegalArgumentException("Unwired logical slots");
    }

    public int index(String id) {
        for (int i = 0; i < slots.size(); i++) if (slots.get(i).id().equals(id)) return i;
        throw new IllegalArgumentException("Unknown slot: " + id);
    }

    public static ProducerTopology geomancy() {
        var slots = new ArrayList<Slot>();
        var channels = new ArrayList<Channel>();
        slots.add(new Slot("core", Role.TOOL, 1, Set.of(), Set.of()));
        for (String axis : List.of("ns", "ew")) {
            List<String> sockets = List.of(axis + "_a", axis + "_b");
            List<String> outputs = List.of(axis + "_primary", axis + "_secondary");
            for (String id : sockets) slots.add(new Slot(id, Role.SOCKET, 1, Set.of(), Set.of()));
            slots.add(new Slot(axis + "_modifier", Role.MODIFIER, 1, Set.of(), Set.of()));
            for (String id : outputs) slots.add(new Slot(id, Role.PRODUCT, 2048, Set.of(), EnumSet.allOf(Face.class)));
            channels.add(new Channel(axis, sockets, axis + "_modifier", "core", outputs));
        }
        return new ProducerTopology(slots, channels, Face.UP);
    }

    private static void claim(Map<String, Slot> slots, Set<String> claimed, String id, Role role) {
        requireRole(slots, id, role);
        if (!claimed.add(id)) throw new IllegalArgumentException("Shared channel slot: " + id);
    }

    private static void requireRole(Map<String, Slot> slots, String id, Role role) {
        if (!slots.containsKey(id) || slots.get(id).role() != role)
            throw new IllegalArgumentException("Wrong slot role: " + id);
    }

    private static void validateId(String id) {
        if (id == null || !id.matches("[a-z][a-z0-9_]{0,63}"))
            throw new IllegalArgumentException("Invalid logical id: " + id);
    }
}
