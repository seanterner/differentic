package com.arthenica.differentic.diff;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.jgit.diff.Edit;

/** Test helpers for key sequences and edit scripts. */
final class Sequences {

    private Sequences() {}

    /** One key per character, so {@code "ABCB"} is four tokens. */
    static KeySequence chars(String text) {
        return new KeySequence(text.chars().toArray());
    }

    /** One key per space-separated word. */
    static KeySequence words(String text, KeyInterner interner) {
        return new KeySequence(text.isEmpty() ? new int[0]
                : java.util.Arrays.stream(text.split(" ")).mapToInt(interner::intern).toArray());
    }

    static List<Integer> keys(KeySequence sequence) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < sequence.size(); i++) {
            out.add(sequence.key(i));
        }
        return out;
    }

    /** Applies an edit script to the original keys, taking inserted keys from the revised sequence. */
    static List<Integer> apply(KeySequence original, KeySequence revised, List<Edit> edits) {
        List<Integer> out = new ArrayList<>();
        int a = 0;
        for (Edit edit : edits) {
            while (a < edit.getBeginA()) {
                out.add(original.key(a++));
            }
            for (int b = edit.getBeginB(); b < edit.getEndB(); b++) {
                out.add(revised.key(b));
            }
            a = edit.getEndA();
        }
        while (a < original.size()) {
            out.add(original.key(a++));
        }
        return out;
    }

    /** Number of original tokens kept, which is the common subsequence length. */
    static int kept(KeySequence original, List<Edit> edits) {
        return original.size() - edits.stream().mapToInt(Edit::getLengthA).sum();
    }

    static String describe(List<Edit> edits) {
        return edits.toString();
    }
}
