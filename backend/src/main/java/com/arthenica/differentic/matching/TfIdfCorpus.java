package com.arthenica.differentic.matching;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Per-comparison TF-IDF over the sections of both documents, using sparse term maps.
 *
 * <p>{@code tf = 1 + ln(count)} and {@code idf = ln((1 + N) / (1 + df)) + 1}, where {@code N} is the
 * number of sections in both documents. IDF is computed once at construction; section vectors are
 * built on first use and reused across fallback candidates.
 */
public final class TfIdfCorpus {

    private final int documentCount;
    private final Map<String, Double> idf;
    private final Map<Integer, Map<String, Double>> vectors = new HashMap<>();
    private final List<List<String>> documents;

    /** @param documents the token sequence of every section; the list index is the document key */
    public TfIdfCorpus(List<List<String>> documents) {
        this.documents = List.copyOf(documents);
        this.documentCount = documents.size();
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (List<String> tokens : documents) {
            for (String term : new HashSet<>(tokens)) {
                documentFrequency.merge(term, 1, Integer::sum);
            }
        }
        Map<String, Double> weights = new HashMap<>();
        documentFrequency.forEach((term, df) -> weights.put(term, idf(documentCount, df)));
        this.idf = Map.copyOf(weights);
    }

    static double idf(int documentCount, int documentFrequency) {
        return Math.log((1.0 + documentCount) / (1.0 + documentFrequency)) + 1.0;
    }

    static double tf(int count) {
        return 1.0 + Math.log(count);
    }

    public int documentCount() {
        return documentCount;
    }

    /** The IDF of a term in this corpus; terms not in the corpus have no weight. */
    public double idf(String term) {
        return idf.getOrDefault(term, 0.0);
    }

    /** Number of section vectors built so far. */
    public int vectorsBuilt() {
        return vectors.size();
    }

    /** The sparse {@code tf × idf} vector of a corpus document, built once. */
    public Map<String, Double> vector(int document) {
        return vectors.computeIfAbsent(document, key -> {
            Map<String, Integer> counts = new HashMap<>();
            for (String term : documents.get(key)) {
                counts.merge(term, 1, Integer::sum);
            }
            Map<String, Double> weights = new HashMap<>();
            counts.forEach((term, count) -> weights.put(term, tf(count) * idf(term)));
            return Map.copyOf(weights);
        });
    }

    /** Cosine of two corpus documents; 0 when either vector has zero norm. */
    public double cosine(int a, int b) {
        return cosine(vector(a), vector(b));
    }

    static double cosine(Map<String, Double> a, Map<String, Double> b) {
        double normA = norm(a);
        double normB = norm(b);
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        Map<String, Double> smaller = a.size() <= b.size() ? a : b;
        Map<String, Double> larger = smaller == a ? b : a;
        double dot = 0.0;
        for (Map.Entry<String, Double> entry : smaller.entrySet()) {
            Double other = larger.get(entry.getKey());
            if (other != null) {
                dot += entry.getValue() * other;
            }
        }
        return dot / (normA * normB);
    }

    private static double norm(Map<String, Double> vector) {
        double sum = 0.0;
        for (double weight : vector.values()) {
            sum += weight * weight;
        }
        return Math.sqrt(sum);
    }
}
