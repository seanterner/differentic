package com.arthenica.differentic.diff;

import org.eclipse.jgit.diff.Sequence;
import org.eclipse.jgit.diff.SequenceComparator;

/**
 * A sequence of interned comparison keys. Equal keys are equal under the active Ignore settings, so
 * Myers, LCS, and Histogram all use the same equality.
 */
final class KeySequence extends Sequence {

    static final SequenceComparator<KeySequence> COMPARATOR = new SequenceComparator<>() {
        @Override
        public boolean equals(KeySequence a, int ai, KeySequence b, int bi) {
            return a.keys[ai] == b.keys[bi];
        }

        @Override
        public int hash(KeySequence seq, int ptr) {
            return seq.keys[ptr];
        }
    };

    private final int[] keys;

    KeySequence(int[] keys) {
        this.keys = keys;
    }

    int key(int index) {
        return keys[index];
    }

    @Override
    public int size() {
        return keys.length;
    }
}
