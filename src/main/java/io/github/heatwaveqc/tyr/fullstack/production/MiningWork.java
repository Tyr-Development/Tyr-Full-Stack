package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.OptionalLong;

/** Single-block virtual mining timing and expected ordinary tool wear; never mutates a tool. */
public final class MiningWork {
    private MiningWork() {}

    /** Native effective item speed is supplied before Efficiency, including passive item properties. */
    public static OptionalLong ticks(double hardness, double toolSpeed, int efficiency, boolean harvestEligible) {
        if (!Double.isFinite(hardness) || !Double.isFinite(toolSpeed) || toolSpeed < 0 || efficiency < 0)
            throw new IllegalArgumentException("Invalid mining properties");
        if (!harvestEligible) return OptionalLong.empty();
        return ticks(hardness,toolSpeed,efficiency,30);
    }

    static OptionalLong ticks(double hardness,double toolSpeed,int efficiency,int divisor) {
        if (!Double.isFinite(hardness) || !Double.isFinite(toolSpeed) || toolSpeed < 0 || efficiency < 0
            || (divisor!=30 && divisor!=100))
            throw new IllegalArgumentException("Invalid mining properties");
        if (hardness < 0) return OptionalLong.empty();
        if (hardness == 0) return OptionalLong.of(1);
        double speed = toolSpeed;
        if (speed > 1 && efficiency > 0) speed += (double) efficiency * efficiency + 1;
        if (speed == 0) return OptionalLong.empty();
        double ticks = Math.ceil(hardness * divisor / speed);
        if (!Double.isFinite(ticks) || ticks >= Long.MAX_VALUE) return OptionalLong.empty();
        return OptionalLong.of(Math.max(1, (long) ticks));
    }

    /** Exact rational expected standard tool damage per generated block. */
    public record Wear(int numerator, long denominator) {
        public Wear {
            if (numerator < 0 || denominator < 1) throw new IllegalArgumentException("Invalid wear");
        }
    }

    public static Wear expectedWear(int damagePerBlock, int unbreaking, boolean damageable, double hardness) {
        if (damagePerBlock < 0 || unbreaking < 0 || !Double.isFinite(hardness) || hardness < 0)
            throw new IllegalArgumentException("Invalid wear properties");
        return !damageable || hardness == 0 ? new Wear(0, 1)
            : new Wear(damagePerBlock, (long) unbreaking + 1);
    }
}
