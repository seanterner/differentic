package com.arthenica.differentic.matching;

import static com.arthenica.differentic.matching.MatchingDocs.doc;
import static com.arthenica.differentic.matching.MatchingDocs.sec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.arthenica.differentic.matching.PairEvidence.BodyEvidence;
import com.arthenica.differentic.matching.PairEvidence.Component;
import com.arthenica.differentic.matching.PairEvidence.SkipReason;
import com.arthenica.differentic.matching.PairEvidence.SkippedComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Jaccard, trigram Jaccard, TF-IDF cosine, and the fallback rule on hand-calculated fixtures. */
class BodyScoringTest {

    @Test
    void wordJaccardUsesDistinctTokens() {
        List<String> a = MatchingText.bodyTokens("alpha alpha beta");
        List<String> b = MatchingText.bodyTokens("alpha gamma");
        assertThat(Jaccard.similarity(Set.copyOf(a), Set.copyOf(b))).isEqualTo(1.0 / 3.0);
    }

    @Test
    void jaccardEdgeCases() {
        assertThat(Jaccard.similarity(Set.of(), Set.of())).isZero();
        assertThat(Jaccard.similarity(Set.of("a"), Set.of())).isZero();
        assertThat(Jaccard.similarity(Set.of("a", "b"), Set.of("b", "a"))).isEqualTo(1.0);
        assertThat(Jaccard.similarity(Set.of("a", "b", "c", "d"), Set.of("c", "d", "e"))).isEqualTo(2.0 / 5.0);
    }

    @Test
    void trigramJaccardUsesTheSameHelperOnContiguousTriples() {
        Set<WordTrigram> a = WordTrigram.of(MatchingText.bodyTokens("a b c d"));
        Set<WordTrigram> b = WordTrigram.of(MatchingText.bodyTokens("b c d e"));
        assertThat(a).containsExactlyInAnyOrder(new WordTrigram("a", "b", "c"), new WordTrigram("b", "c", "d"));
        // {abc, bcd} vs {bcd, cde}: 1 shared of 3.
        assertThat(Jaccard.similarity(a, b)).isEqualTo(1.0 / 3.0);
        // Same word set, different order: word Jaccard 1, trigram Jaccard 0.
        Set<WordTrigram> reordered = WordTrigram.of(MatchingText.bodyTokens("d c b a"));
        assertThat(Jaccard.similarity(a, reordered)).isZero();
    }

    @Test
    void bodiesShorterThanThreeTokensHaveNoTrigrams() {
        assertThat(WordTrigram.of(MatchingText.bodyTokens("two words"))).isEmpty();
        assertThat(Jaccard.similarity(WordTrigram.of(List.of("x", "y")), WordTrigram.of(List.of("x", "y")))).isZero();
    }

    @Test
    void tfIdfCosineMatchesTheHandCalculation() {
        // N = 2. df(alpha) = 2, df(beta) = df(gamma) = 1.
        TfIdfCorpus corpus = new TfIdfCorpus(List.of(
                MatchingText.bodyTokens("alpha alpha beta"), MatchingText.bodyTokens("alpha gamma")));
        double idfShared = Math.log(3.0 / 3.0) + 1.0;
        double idfUnique = Math.log(3.0 / 2.0) + 1.0;
        assertThat(corpus.idf("alpha")).isEqualTo(idfShared);
        assertThat(corpus.idf("beta")).isCloseTo(1.4054651081, within(1e-9));

        double alphaInA = (1.0 + Math.log(2)) * idfShared;
        assertThat(corpus.vector(0)).isEqualTo(Map.of("alpha", alphaInA, "beta", idfUnique));
        assertThat(corpus.vector(1)).isEqualTo(Map.of("alpha", idfShared, "gamma", idfUnique));

        double expected = (alphaInA * idfShared)
                / (Math.sqrt(alphaInA * alphaInA + idfUnique * idfUnique)
                        * Math.sqrt(idfShared * idfShared + idfUnique * idfUnique));
        assertThat(corpus.cosine(0, 1)).isCloseTo(expected, within(1e-12));
        assertThat(corpus.cosine(0, 1)).isCloseTo(0.4460782239, within(1e-9));
    }

    @Test
    void zeroVectorsGiveZeroCosine() {
        TfIdfCorpus corpus = new TfIdfCorpus(List.of(List.of(), MatchingText.bodyTokens("alpha")));
        assertThat(corpus.cosine(0, 1)).isZero();
        assertThat(corpus.cosine(0, 0)).isZero();
    }

    @Test
    void weightedJaccardEqualToTheThresholdSkipsFallback() {
        // 3 shared of 6 distinct tokens: weighted Jaccard 0.5 == threshold.
        PairEvidence pair = onlyPair(
                MatchingProperties.defaults(), "one two three", "one two three four five six");
        assertThat(pair.tokenJaccard()).isEqualTo(0.5);
        assertThat(pair.tfidfCosine()).isNull();
        assertThat(pair.bodyScore()).isEqualTo(0.5);
        assertThat(pair.bodyEvidence()).isEqualTo(BodyEvidence.TOKEN_JACCARD);
        assertThat(pair.skipped()).contains(
                new SkippedComponent(Component.TFIDF_COSINE, SkipReason.PRIMARY_AT_OR_ABOVE_THRESHOLD));
    }

    @Test
    void weightedJaccardBelowTheThresholdCalculatesFallback() {
        // 3 shared of 7 distinct tokens: 0.4286 < 0.5.
        PairEvidence pair = onlyPair(
                MatchingProperties.defaults(), "one two three", "one two three four five six seven");
        assertThat(pair.tokenJaccard()).isEqualTo(3.0 / 7.0);
        assertThat(pair.tfidfCosine()).isNotNull();
        assertThat(pair.skipped()).extracting(SkippedComponent::component).doesNotContain(Component.TFIDF_COSINE);
    }

    @Test
    void fallbackTriggerUsesTheWeightedPrimaryScore() {
        // Unweighted Jaccard is 0.5, but a 0.8 weight puts the weighted score (0.4) below the threshold.
        MatchingProperties lowJaccardWeight = new MatchingProperties(0.8, 0.5, 0.9, 0.35, 0.1, 0.02);
        PairEvidence pair = onlyPair(lowJaccardWeight, "one two three", "one two three four five six");
        assertThat(pair.tokenJaccard()).isEqualTo(0.5);
        assertThat(pair.weightedJaccard()).isCloseTo(0.4, within(1e-12));
        assertThat(pair.tfidfCosine()).isNotNull();
    }

    @Test
    void bodyScoreIsTheHigherWeightedResult() {
        String source = "alpha alpha alpha beta gamma delta";
        String target = "alpha alpha alpha epsilon zeta eta";
        PairEvidence tfidfWins = onlyPair(MatchingProperties.defaults(), source, target);
        assertThat(tfidfWins.weightedTfidf()).isGreaterThan(tfidfWins.weightedJaccard());
        assertThat(tfidfWins.bodyScore()).isEqualTo(tfidfWins.weightedTfidf());
        assertThat(tfidfWins.bodyEvidence()).isEqualTo(BodyEvidence.TFIDF_COSINE);

        MatchingProperties lowTfidfWeight = new MatchingProperties(1.0, 0.5, 0.1, 0.35, 0.1, 0.02);
        PairEvidence jaccardWins = onlyPair(lowTfidfWeight, source, target);
        assertThat(jaccardWins.weightedTfidf()).isLessThan(jaccardWins.weightedJaccard());
        assertThat(jaccardWins.bodyScore()).isEqualTo(jaccardWins.weightedJaccard());
        assertThat(jaccardWins.bodyEvidence()).isEqualTo(BodyEvidence.TOKEN_JACCARD);
    }

    @Test
    void fallbackUsesCorpusIdfFromBothDocuments() {
        // The extra sections raise N and the document frequency of "the", changing the cosine.
        String source = "the cat sat on the mat";
        String target = "the dog lay on the rug";
        PairEvidence alone = new SectionMatcher(MatchingProperties.defaults())
                .match(doc(sec("A", source)), doc(sec("B", target)))
                .candidates().getFirst();
        PairEvidence withCorpus = new SectionMatcher(MatchingProperties.defaults())
                .match(doc(sec("A", source), sec("X", "the end")), doc(sec("B", target), sec("Y", "the start")))
                .candidates().getFirst();

        TfIdfCorpus expected = new TfIdfCorpus(List.of(
                MatchingText.bodyTokens(source), MatchingText.bodyTokens("the end"),
                MatchingText.bodyTokens(target), MatchingText.bodyTokens("the start")));
        assertThat(withCorpus.tfidfCosine()).isCloseTo(expected.cosine(0, 2), within(1e-12));
        assertThat(withCorpus.tfidfCosine()).isNotCloseTo(alone.tfidfCosine(), within(1e-6));
    }

    @Test
    void idfIsBuiltOncePerComparisonAndVectorsAreReused() {
        List<TfIdfCorpus> built = new ArrayList<>();
        SectionMatcher matcher = new SectionMatcher(MatchingProperties.defaults(), documents -> {
            TfIdfCorpus corpus = new TfIdfCorpus(documents);
            built.add(corpus);
            return corpus;
        });

        MatchingOutcome outcome = matcher.match(
                doc(sec("A", "red green blue"), sec("B", "north south east"), sec("C", "one two three")),
                doc(sec("D", "red yellow pink"), sec("E", "north up down"), sec("F", "four five six")));

        long fallbackCandidates = outcome.candidates().stream().filter(c -> c.tfidfCosine() != null).count();
        assertThat(fallbackCandidates).isEqualTo(9);
        assertThat(built).hasSize(1);
        assertThat(built.getFirst().documentCount()).isEqualTo(6);
        assertThat(built.getFirst().vectorsBuilt()).isEqualTo(6);
    }

    @Test
    void comparisonsWithoutFallbackDoNotBuildTheCorpus() {
        List<TfIdfCorpus> built = new ArrayList<>();
        SectionMatcher matcher = new SectionMatcher(MatchingProperties.defaults(), documents -> {
            TfIdfCorpus corpus = new TfIdfCorpus(documents);
            built.add(corpus);
            return corpus;
        });
        matcher.match(doc(sec("A", "same words here")), doc(sec("A", "same words here")));
        assertThat(built).isEmpty();
    }

    private static PairEvidence onlyPair(MatchingProperties properties, String source, String target) {
        return new SectionMatcher(properties)
                .match(doc(sec("A", source)), doc(sec("B", target)))
                .candidates().getFirst();
    }
}
