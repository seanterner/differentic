package com.arthenica.differentic.diff;

/** The visible change of a unified section or block. Suppressed differences alone do not count. */
public enum ChangeType {
    UNCHANGED,
    MODIFIED,
    ADDED,
    REMOVED
}
