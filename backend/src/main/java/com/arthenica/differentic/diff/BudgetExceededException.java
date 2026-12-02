package com.arthenica.differentic.diff;

/** Thrown from inside a word algorithm as soon as a budget count passes its limit. */
final class BudgetExceededException extends RuntimeException {

    private final BudgetKind kind;

    BudgetExceededException(BudgetKind kind) {
        super(kind + " budget exceeded", null, false, false);
        this.kind = kind;
    }

    BudgetKind kind() {
        return kind;
    }
}
