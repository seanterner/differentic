package com.arthenica.differentic.matching;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Three contiguous body tokens. */
public record WordTrigram(String first, String second, String third) {

    /** Returns the distinct contiguous trigrams of a token sequence; empty for fewer than three tokens. */
    public static Set<WordTrigram> of(List<String> tokens) {
        Set<WordTrigram> trigrams = new HashSet<>();
        for (int i = 0; i + 2 < tokens.size(); i++) {
            trigrams.add(new WordTrigram(tokens.get(i), tokens.get(i + 1), tokens.get(i + 2)));
        }
        return trigrams;
    }
}
