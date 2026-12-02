package com.arthenica.differentic.diff;

/** Work and memory used by one word-algorithm run, with the limits it ran under. */
public record BudgetUsage(long workUsed, long workLimit, long memoryPeakBytes, long memoryLimitBytes) {

    static final BudgetUsage NONE = new BudgetUsage(0, 0, 0, 0);
}
