package com.arthenica.differentic.diff;

/**
 * Work and memory accounting for one word-algorithm run. A count equal to its limit passes; the
 * first count above it throws {@link BudgetExceededException}. Usage stays readable afterwards.
 */
final class DiffBudget {

    private final long maxWork;
    private final long maxMemoryBytes;
    private long work;
    private long memoryPeakBytes;

    DiffBudget(long maxWork, long maxMemoryBytes) {
        this.maxWork = maxWork;
        this.maxMemoryBytes = maxMemoryBytes;
    }

    /** Adds work units and aborts when the total passes the work limit. */
    void addWork(long units) {
        work += units;
        if (work > maxWork) {
            throw new BudgetExceededException(BudgetKind.WORK);
        }
    }

    /** Records the current memory estimate and aborts when it passes the memory limit. */
    void memory(long bytes) {
        if (bytes > memoryPeakBytes) {
            memoryPeakBytes = bytes;
        }
        if (bytes > maxMemoryBytes) {
            throw new BudgetExceededException(BudgetKind.MEMORY);
        }
    }

    /**
     * Records a planned allocation's work and memory without performing it, then checks work before
     * memory. Used by LCS before its table exists.
     */
    void plan(long units, long bytes) {
        work = units;
        memoryPeakBytes = bytes;
        if (units > maxWork) {
            throw new BudgetExceededException(BudgetKind.WORK);
        }
        if (bytes > maxMemoryBytes) {
            throw new BudgetExceededException(BudgetKind.MEMORY);
        }
    }

    BudgetUsage usage() {
        return new BudgetUsage(work, maxWork, memoryPeakBytes, maxMemoryBytes);
    }
}
