package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.*;
import java.util.*;
import static io.github.heatwaveqc.tyr.fullstack.production.ProducerTopology.*;

/** Strict data decoder; startup/reload ownership is separate from this schema. */
public final class ProducerTopologyJson {
    private ProducerTopologyJson() {}

    public static ProducerTopology decode(JsonObject json) {
        fields(json, "slots", "channels", "export", "baseline_tools", "physical_wear_fallback", "scale_product_capacity");
        var slots = new ArrayList<Slot>();
        for (JsonElement value : array(json, "slots", 512)) {
            var s = value.getAsJsonObject();
            fields(s, "id", "role", "capacity", "insert", "extract", "fluid");
            var capacity = required(s, "capacity");
            if (!capacity.isJsonPrimitive() || !capacity.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException("Expected numeric capacity");
            slots.add(new Slot(string(s, "id"), role(string(s, "role")),
                capacity.getAsBigDecimal().intValueExact(), faces(s, "insert"), faces(s, "extract"), fluid(s)));
        }
        var channels = new ArrayList<Channel>();
        for (JsonElement value : array(json, "channels", 64)) {
            var c = value.getAsJsonObject();
            fields(c, "id", "sockets", "modifier", "tool", "outputs");
            channels.add(new Channel(string(c, "id"), strings(c, "sockets"), optional(c, "modifier"),
                optional(c, "tool"), strings(c, "outputs")));
        }
        String export = json.has("export") ? string(json, "export") : "up";
        return new ProducerTopology(slots, channels, export.equals("off") ? null : face(export),
            json.has("baseline_tools")?strings(json,"baseline_tools"):List.of(),
            bool(json,"physical_wear_fallback"),bool(json,"scale_product_capacity"));
    }

    private static boolean bool(JsonObject obj,String key) {
        if(!obj.has(key)) return false;
        var value=required(obj,key);
        if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("Expected boolean: "+key);
        return value.getAsBoolean();
    }

    private static FluidPort fluid(JsonObject slot) {
        if (!slot.has("fluid")) return null;
        var data = required(slot,"fluid").getAsJsonObject();
        fields(data,"capacity","fill","drain");
        var capacity = required(data,"capacity");
        if (!capacity.isJsonPrimitive() || !capacity.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected numeric fluid capacity");
        return new FluidPort(capacity.getAsBigDecimal().intValueExact(),faces(data,"fill"),faces(data,"drain"));
    }

    private static Role role(String value) { return Role.valueOf(value.toUpperCase(Locale.ROOT)); }
    private static Face face(String value) { return Face.valueOf(value.toUpperCase(Locale.ROOT)); }
    private static Set<Face> faces(JsonObject obj, String key) {
        if (!obj.has(key)) return Set.of();
        var set = EnumSet.noneOf(Face.class);
        for (String value : strings(obj, key))
            if (!set.add(face(value))) throw new IllegalArgumentException("Duplicate access face");
        return set;
    }

    private static List<String> strings(JsonObject obj, String key) {
        var result = new ArrayList<String>();
        for (JsonElement value : array(obj, key, 512)) result.add(string(value));
        return List.copyOf(result);
    }

    private static String optional(JsonObject obj, String key) {
        return obj.has(key) ? string(obj, key) : null;
    }
    private static String string(JsonObject obj, String key) { return string(required(obj, key)); }
    private static String string(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected string");
        return value.getAsString();
    }
    private static JsonArray array(JsonObject obj, String key, int max) {
        var array = required(obj, key).getAsJsonArray();
        if (array.size() > max) throw new IllegalArgumentException("Oversized topology array: " + key);
        return array;
    }
    private static JsonElement required(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) throw new IllegalArgumentException("Missing field: " + key);
        return obj.get(key);
    }
    private static void fields(JsonObject obj, String... allowed) {
        if (!Set.of(allowed).containsAll(obj.keySet())) throw new IllegalArgumentException("Unknown topology field");
    }
}
