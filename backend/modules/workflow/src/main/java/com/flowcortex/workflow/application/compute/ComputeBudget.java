package com.flowcortex.workflow.application.compute;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * The one deadline and the one amount of output a computation may use, both checked while it runs. A computed value is
 * counted when it is made and again when it is written, so values that are later dropped cannot pile up in memory.
 */
public final class ComputeBudget {

    /** Reading the clock for every cell would cost more than the cell. */
    private static final int TICKS_PER_CLOCK_READ = 256;

    private final LongSupplier nanoTime;
    private final long deadline;
    private final long maxCharacters;
    private long characters;
    private int ticks;

    public ComputeBudget(Duration time, long maxCharacters) {
        this(time, maxCharacters, System::nanoTime);
    }

    ComputeBudget(Duration time, long maxCharacters, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.deadline = nanoTime.getAsLong() + time.toNanos();
        this.maxCharacters = maxCharacters;
    }

    /** One small piece of work. */
    void tick() {
        ticks++;
        if (ticks % TICKS_PER_CLOCK_READ == 0 && nanoTime.getAsLong() - deadline > 0) {
            throw ComputeException.tooLarge("The table takes too long to compute.");
        }
    }

    void spend(long more) {
        characters += more;
        if (characters > maxCharacters) {
            throw ComputeException.tooLarge("The computed table is too large.");
        }
    }
}
