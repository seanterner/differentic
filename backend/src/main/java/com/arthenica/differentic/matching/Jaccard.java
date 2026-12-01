package com.arthenica.differentic.matching;

import java.util.Set;

/** The shared Jaccard helper for distinct word tokens and word trigrams. */
public final class Jaccard {

    private Jaccard() {}

    /** Returns {@code |a ∩ b| / |a ∪ b|}, or 0 when both sets are empty. */
    public static <T> double similarity(Set<T> a, Set<T> b) {
        Set<T> smaller = a.size() <= b.size() ? a : b;
        Set<T> larger = smaller == a ? b : a;
        int intersection = 0;
        for (T element : smaller) {
            if (larger.contains(element)) {
                intersection++;
            }
        }
        int union = a.size() + b.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }
}
