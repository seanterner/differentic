package com.arthenica.differentic.diff;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Word-diff safeguards (see design: Diff budgets). The same limits apply to a section-wide diff, to
 * each changed block after Histogram alignment, and to a heading diff.
 */
@ConfigurationProperties("differentic.diff")
public record DiffProperties(@DefaultValue Myers myers, @DefaultValue Lcs lcs, @DefaultValue Histogram histogram) {

    /**
     * @param maxWork diagonal visits plus token comparisons in the Myers core
     * @param maxMemory frontier and edit-list estimate, checked as it grows
     */
    public record Myers(@DefaultValue("20000000") long maxWork, @DefaultValue("1MB") DataSize maxMemory) {
        public Myers {
            requirePositive("myers.max-work", maxWork);
            requirePositive("myers.max-memory", maxMemory.toBytes());
        }
    }

    /**
     * @param maxCells {@code (n + 1) × (m + 1)} table cells, checked before allocation
     * @param maxMemory 4 bytes per cell, checked before allocation
     */
    public record Lcs(@DefaultValue("16000000") long maxCells, @DefaultValue("64MB") DataSize maxMemory) {
        public Lcs {
            requirePositive("lcs.max-cells", maxCells);
            requirePositive("lcs.max-memory", maxMemory.toBytes());
            if (maxCells > Integer.MAX_VALUE - 8) {
                throw new IllegalArgumentException("differentic.diff.lcs.max-cells must fit in one Java array");
            }
        }
    }

    /** @param maxChainLength JGit Histogram chain limit; the internal fallback algorithm is disabled */
    public record Histogram(@DefaultValue("64") int maxChainLength) {
        public Histogram {
            requirePositive("histogram.max-chain-length", maxChainLength);
        }
    }

    /** The agreed defaults. */
    public static DiffProperties defaults() {
        return new DiffProperties(
                new Myers(20_000_000, DataSize.ofMegabytes(1)),
                new Lcs(16_000_000, DataSize.ofMegabytes(64)),
                new Histogram(64));
    }

    private static void requirePositive(String name, long value) {
        if (value <= 0) {
            throw new IllegalArgumentException("differentic.diff." + name + " must be positive");
        }
    }
}
