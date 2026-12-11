package io.github.heatwaveqc.tyr.fullstack.production;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import static io.github.heatwaveqc.tyr.fullstack.production.ProductionRecipe.*;

/** Strict JSON decoder for the reusable payment/output data; registry resolution belongs to the loader. */
public final class ProductionRecipeJson {
    private ProductionRecipeJson() {}

    public static ProductionRecipe decode(JsonObject json) {
        fields(json, "outputs", "payment_options");
        return new ProductionRecipe(outputs(json), paymentOptions(json));
    }

    /** Shared weighted outcome decoder; geological outputs denote generated blocks. */
    static java.util.List<Outcome> outputs(JsonObject json) {
        var outputs = new ArrayList<Outcome>();
        for (JsonElement entry : array(json, "outputs")) {
            JsonObject object = entry.getAsJsonObject();
            fields(object, "item", "count", "weight");
            outputs.add(new Outcome(string(object, "item"),
                object.has("count") ? number(object.get("count")).intValueExact() : 1,
                number(required(object, "weight")).longValueExact()));
        }
        return java.util.List.copyOf(outputs);
    }

    /** Shared payment-group decoder for producer and geological definitions. */
    static java.util.List<PaymentGroup> paymentOptions(JsonObject json) {
        var options = new ArrayList<PaymentGroup>();
        for (JsonElement entry : array(json, "payment_options")) {
            JsonObject option = entry.getAsJsonObject();
            fields(option, "requirements");
            var requirements = new ArrayList<Requirement>();
            for (JsonElement value : array(option, "requirements")) {
                JsonObject requirement = value.getAsJsonObject();
                fields(requirement, "resource", "amount", "consumption_chance", "outcome_chances");
                var overrides = new HashMap<String, Integer>();
                if (requirement.has("outcome_chances")) {
                    for (Map.Entry<String, JsonElement> override : requirement.getAsJsonObject("outcome_chances").entrySet())
                        overrides.put(override.getKey(), chance(override.getValue()));
                }
                requirements.add(new Requirement(new ResourceKey(string(requirement, "resource")),
                    number(required(requirement, "amount")).longValueExact(),
                    requirement.has("consumption_chance") ? chance(requirement.get("consumption_chance")) : CERTAIN,
                    overrides));
            }
            options.add(new PaymentGroup(requirements));
        }
        return java.util.List.copyOf(options);
    }

    private static void fields(JsonObject object, String... permitted) {
        if (!Set.of(permitted).containsAll(object.keySet()))
            throw new IllegalArgumentException("Unknown production recipe field");
    }

    private static JsonElement required(JsonObject object, String key) {
        if (!object.has(key) || object.get(key).isJsonNull())
            throw new IllegalArgumentException("Missing production recipe field: " + key);
        return object.get(key);
    }

    private static JsonArray array(JsonObject object, String key) {
        JsonArray array = required(object, key).getAsJsonArray();
        if (array.size() > 64) throw new IllegalArgumentException("Oversized production recipe array");
        return array;
    }

    private static String string(JsonObject object, String key) {
        var value = required(object, key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected string: " + key);
        return value.getAsString();
    }

    private static BigDecimal number(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected numeric production recipe value");
        return value.getAsBigDecimal();
    }

    private static int chance(JsonElement value) {
        return number(value).multiply(BigDecimal.valueOf(CERTAIN)).intValueExact();
    }
}
