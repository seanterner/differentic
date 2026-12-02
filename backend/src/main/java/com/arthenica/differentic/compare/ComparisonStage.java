package com.arthenica.differentic.compare;

/** The stage a started comparison was in when it failed. */
public enum ComparisonStage {
    /** Reading sections and warnings from the cached parsed documents. */
    EXTRACTION,
    /** Section matching. */
    MATCHING,
    /** Word diff and unified assembly. */
    DIFF
}
