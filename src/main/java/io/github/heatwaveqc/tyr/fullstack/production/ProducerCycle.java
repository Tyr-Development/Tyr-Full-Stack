package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Shared loaded-tick cadence and independent work counters. Immutable state can be snapshotted;
 * the caller must tick only while loaded, resolve real eligibility, and settle on the server thread.
 * No resources are debited and no output is produced here.
 */
public final class ProducerCycle {
    public static final int DEFAULT_INTERVAL = 100;
    public static final int MAX_INTERVAL = 6000;
    public static final long DEFAULT_CAPACITY = 10000;

    private ProducerCycle() {}

    /** A stable fingerprint covers the recipe, catalysts, modifier, core and current work quote. */
    public record Work(String fingerprint, long ticks) {
        public Work {
            if (ticks < 0 || (fingerprint == null && ticks != 0) || (fingerprint != null && fingerprint.isBlank()))
                throw new IllegalArgumentException("Invalid work snapshot");
        }
        public static Work idle() { return new Work(null, 0); }

        public Work tick(String currentFingerprint, boolean eligible) {
            if (!eligible) return idle();
            Objects.requireNonNull(currentFingerprint);
            return new Work(currentFingerprint, Math.addExact(Objects.equals(fingerprint, currentFingerprint) ? ticks : 0, 1));
        }

        public long budget(long ticksPerUnit, long maxUnits) {
            if (ticksPerUnit < 1 || maxUnits < 0) throw new IllegalArgumentException("Invalid work quote");
            return Math.min(ticks / ticksPerUnit, maxUnits);
        }

        /** Preserve only sub-unit progress; discard all uncompleted work on failure or throttling. */
        public Work settled(long ticksPerUnit, long completedUnits) {
            if (ticksPerUnit < 1 || completedUnits < 0 || completedUnits > ticks / ticksPerUnit)
                throw new IllegalArgumentException("Invalid completed work");
            if (fingerprint == null || completedUnits != ticks / ticksPerUnit) return idle();
            return new Work(fingerprint, ticks % ticksPerUnit);
        }
    }

    public record Input(String fingerprint, boolean eligible) {
        public Input {
            if (eligible && (fingerprint == null || fingerprint.isBlank()))
                throw new IllegalArgumentException("Missing eligible work identity");
        }
    }

    public record State(int elapsed, List<Work> channels) {
        public State {
            channels = List.copyOf(channels);
            if (elapsed < 0 || elapsed >= MAX_INTERVAL || channels.isEmpty() || channels.size() > 64)
                throw new IllegalArgumentException("Invalid cycle snapshot");
        }

        public static State initial(int channels) {
            if (channels < 1 || channels > 64) throw new IllegalArgumentException("Invalid channel count");
            return new State(0, java.util.Collections.nCopies(channels, Work.idle()));
        }

        /** Both channels reach the same settlement boundary; caller supplies independent eligibility. */
        public Step tick(int interval, List<Input> inputs) {
            if (interval < 1 || interval > MAX_INTERVAL || inputs.size() != channels.size())
                throw new IllegalArgumentException("Invalid producer interval or inputs");
            var work = new ArrayList<Work>(channels.size());
            for (int i = 0; i < channels.size(); i++) {
                Input input = inputs.get(i);
                work.add(channels.get(i).tick(input.fingerprint(), input.eligible()));
            }
            boolean due = elapsed + 1 >= interval;
            return new Step(new State(due ? 0 : elapsed + 1, work), due);
        }

        public State withSettledWork(List<Work> work) {
            if (work.size() != channels.size()) throw new IllegalArgumentException("Wrong channel count");
            return new State(elapsed, work);
        }
    }

    public record Step(State state, boolean due) {}
}
