package com.arthenica.differentic.matching;

import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.matching.MatchDecision.Outcome;
import com.arthenica.differentic.matching.MatchDecision.TieBreak;
import com.arthenica.differentic.matching.MatchDecision.UnmatchedReason;
import com.arthenica.differentic.matching.PairEvidence.BodyEvidence;
import com.arthenica.differentic.matching.PairEvidence.Component;
import com.arthenica.differentic.matching.PairEvidence.Eligibility;
import com.arthenica.differentic.matching.PairEvidence.SkipReason;
import com.arthenica.differentic.matching.PairEvidence.SkippedComponent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Scores every original and revised section pair and assigns each revised section to at most one
 * original section.
 *
 * <p>Matching reads only the parsed documents and the matching settings. It has no access to the
 * diff Ignore settings, so they cannot change its inputs or evidence. Original sections are assigned
 * in descending order of their best eligible overall score, then in document order. Each takes the
 * best free eligible target; candidates within the tie margin are ranked by word-trigram Jaccard,
 * and an equal trigram score goes to the first in target order.
 */
public final class SectionMatcher {

    /** Absorbs floating-point noise when testing whether a score is within the tie margin. */
    static final double SCORE_EPSILON = 1e-9;

    private final MatchingProperties properties;
    private final Function<List<List<String>>, TfIdfCorpus> corpusFactory;

    public SectionMatcher(MatchingProperties properties) {
        this(properties, TfIdfCorpus::new);
    }

    SectionMatcher(MatchingProperties properties, Function<List<List<String>>, TfIdfCorpus> corpusFactory) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.corpusFactory = Objects.requireNonNull(corpusFactory, "corpusFactory");
    }

    MatchingProperties properties() {
        return properties;
    }

    public MatchingOutcome match(ParsedDocument original, ParsedDocument revised) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(revised, "revised");
        List<Section> sources = sections(original, 0);
        List<Section> targets = sections(revised, sources.size());
        Corpus corpus = new Corpus(sources, targets);

        Candidate[][] grid = new Candidate[sources.size()][targets.size()];
        for (Section source : sources) {
            for (Section target : targets) {
                grid[source.index][target.index] = score(source, target, corpus);
            }
        }
        List<MatchDecision> decisions = assign(sources, targets, grid);

        List<PairEvidence> evidence = new ArrayList<>();
        for (Candidate[] row : grid) {
            for (Candidate candidate : row) {
                evidence.add(candidate.toEvidence());
            }
        }
        return new MatchingOutcome(evidence, decisions, pairing(decisions, targets));
    }

    private Candidate score(Section source, Section target, Corpus corpus) {
        Candidate c = new Candidate(source, target, HeadingEvidence.of(source.heading, target.heading));
        if (source.tokens.isEmpty() && target.tokens.isEmpty()) {
            c.bodyEvidence = BodyEvidence.EMPTY_BODIES;
            c.eligibility = c.heading.method() == HeadingEvidence.Method.EXACT
                    ? Eligibility.EMPTY_BODIES_EXACT_HEADING
                    : Eligibility.EMPTY_BODIES_HEADING_MISMATCH;
            if (c.eligibility.eligible()) {
                c.overall = properties.headingBonus() * c.heading.score();
            }
            return c;
        }
        c.tokenJaccard = Jaccard.similarity(source.distinct, target.distinct);
        c.weightedJaccard = properties.jaccardWeight() * c.tokenJaccard;
        c.body = c.weightedJaccard;
        c.bodyEvidence = BodyEvidence.TOKEN_JACCARD;
        if (c.weightedJaccard < properties.fallbackThreshold()) {
            c.tfidfCosine = corpus.get().cosine(source.corpusIndex, target.corpusIndex);
            c.weightedTfidf = properties.tfidfWeight() * c.tfidfCosine;
            if (c.weightedTfidf > c.weightedJaccard) {
                c.body = c.weightedTfidf;
                c.bodyEvidence = BodyEvidence.TFIDF_COSINE;
            }
        }
        c.eligibility = c.body >= properties.bodyFloor() ? Eligibility.BODY_FLOOR_MET : Eligibility.BELOW_BODY_FLOOR;
        if (c.eligibility.eligible()) {
            c.overall = c.body + properties.headingBonus() * c.heading.score();
        }
        return c;
    }

    private List<MatchDecision> assign(List<Section> sources, List<Section> targets, Candidate[][] grid) {
        Comparator<Candidate> byRank = Comparator.comparingDouble((Candidate c) -> c.overall)
                .reversed()
                .thenComparingInt(c -> c.target.index);
        List<List<Candidate>> ranked = new ArrayList<>();
        for (Section source : sources) {
            List<Candidate> eligible = new ArrayList<>();
            for (Candidate candidate : grid[source.index]) {
                if (candidate.eligibility.eligible()) {
                    eligible.add(candidate);
                }
            }
            eligible.sort(byRank);
            ranked.add(eligible);
        }

        List<Section> order = new ArrayList<>(sources);
        order.sort(Comparator.comparing(
                        (Section s) -> ranked.get(s.index).isEmpty() ? null : ranked.get(s.index).getFirst().overall,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparingInt(s -> s.index));

        boolean[] taken = new boolean[targets.size()];
        MatchDecision[] decisions = new MatchDecision[sources.size()];
        int assignmentOrder = 0;
        for (Section source : order) {
            assignmentOrder++;
            List<Candidate> eligible = ranked.get(source.index);
            List<Candidate> free = eligible.stream()
                    .filter(c -> !taken[c.target.index])
                    .sorted(Comparator.comparingInt(c -> c.target.index))
                    .toList();
            List<String> unavailable = eligible.stream()
                    .filter(c -> taken[c.target.index])
                    .sorted(Comparator.comparingInt(c -> c.target.index))
                    .map(c -> c.target.id)
                    .toList();
            int candidateCount = targets.size();
            if (free.isEmpty()) {
                UnmatchedReason reason = targets.isEmpty()
                        ? UnmatchedReason.NO_CANDIDATES
                        : eligible.isEmpty() ? UnmatchedReason.NO_ELIGIBLE_CANDIDATE : UnmatchedReason.ELIGIBLE_TARGETS_TAKEN;
                decisions[source.index] = new MatchDecision(
                        source.id, source.index, Outcome.UNMATCHED, assignmentOrder, candidateCount, eligible.size(),
                        unavailable, null, null, null, null, null, null, null, null, null, reason);
                continue;
            }

            double best = free.stream().mapToDouble(c -> c.overall).max().orElseThrow();
            List<Candidate> contenders = free.stream()
                    .filter(c -> c.overall >= best - properties.tieMargin() - SCORE_EPSILON)
                    .toList();
            Candidate winner;
            TieBreak tieBreak;
            if (contenders.size() == 1) {
                winner = contenders.getFirst();
                tieBreak = TieBreak.NONE;
            } else {
                for (Candidate contender : contenders) {
                    contender.trigram = Jaccard.similarity(source.trigrams(), contender.target.trigrams());
                }
                double bestTrigram = contenders.stream().mapToDouble(c -> c.trigram).max().orElseThrow();
                List<Candidate> leaders = contenders.stream().filter(c -> c.trigram == bestTrigram).toList();
                winner = leaders.getFirst();
                tieBreak = leaders.size() == 1 ? TieBreak.TRIGRAM : TieBreak.TARGET_ORDER;
            }
            taken[winner.target.index] = true;
            decisions[source.index] = new MatchDecision(
                    source.id, source.index, Outcome.MATCHED, assignmentOrder, candidateCount, eligible.size(),
                    unavailable, winner.target.id, winner.target.index, eligible.indexOf(winner) + 1,
                    winner.overall, winner.body, winner.heading.score(), winner.trigram, tieBreak,
                    contenders.stream().map(c -> c.target.id).toList(), null);
        }
        return List.of(decisions);
    }

    private static SectionMatching pairing(List<MatchDecision> decisions, List<Section> targets) {
        List<SectionMatching.Pair> pairs = new ArrayList<>();
        List<SectionMatching.Unmatched> removed = new ArrayList<>();
        Set<Integer> matchedTargets = new HashSet<>();
        for (MatchDecision decision : decisions) {
            if (decision.matched()) {
                pairs.add(new SectionMatching.Pair(
                        decision.sourceSectionId(), decision.sourceIndex(),
                        decision.targetSectionId(), decision.targetIndex(), decision.overallScore()));
                matchedTargets.add(decision.targetIndex());
            } else {
                removed.add(new SectionMatching.Unmatched(decision.sourceSectionId(), decision.sourceIndex()));
            }
        }
        List<SectionMatching.Unmatched> added = targets.stream()
                .filter(t -> !matchedTargets.contains(t.index))
                .map(t -> new SectionMatching.Unmatched(t.id, t.index))
                .toList();
        return new SectionMatching(pairs, removed, added);
    }

    private static List<Section> sections(ParsedDocument document, int corpusOffset) {
        List<Section> sections = new ArrayList<>();
        List<DocumentSection> parsed = document.sections();
        for (int i = 0; i < parsed.size(); i++) {
            DocumentSection section = parsed.get(i);
            String body = section.paragraphs().stream().map(DocumentParagraph::text).collect(Collectors.joining("\n"));
            sections.add(new Section(
                    section.id(), i, corpusOffset + i,
                    MatchingText.normalizeHeading(section.heading()), MatchingText.bodyTokens(body)));
        }
        return sections;
    }

    /** Matching features of one section. Trigrams are built only when the section enters a tie. */
    private static final class Section {
        final String id;
        final int index;
        final int corpusIndex;
        final String heading;
        final List<String> tokens;
        final Set<String> distinct;
        private Set<WordTrigram> trigrams;

        Section(String id, int index, int corpusIndex, String heading, List<String> tokens) {
            this.id = id;
            this.index = index;
            this.corpusIndex = corpusIndex;
            this.heading = heading;
            this.tokens = tokens;
            this.distinct = Set.copyOf(tokens);
        }

        Set<WordTrigram> trigrams() {
            if (trigrams == null) {
                trigrams = WordTrigram.of(tokens);
            }
            return trigrams;
        }
    }

    /** Builds the per-comparison TF-IDF corpus on first use, so comparisons without fallback skip it. */
    private final class Corpus {
        private final List<List<String>> documents = new ArrayList<>();
        private TfIdfCorpus corpus;

        Corpus(List<Section> sources, List<Section> targets) {
            sources.forEach(s -> documents.add(s.tokens));
            targets.forEach(t -> documents.add(t.tokens));
        }

        TfIdfCorpus get() {
            if (corpus == null) {
                corpus = corpusFactory.apply(documents);
            }
            return corpus;
        }
    }

    private static final class Candidate {
        final Section source;
        final Section target;
        final HeadingEvidence heading;
        Double tokenJaccard;
        Double weightedJaccard;
        Double tfidfCosine;
        Double weightedTfidf;
        Double body;
        BodyEvidence bodyEvidence;
        Eligibility eligibility;
        Double overall;
        Double trigram;

        Candidate(Section source, Section target, HeadingEvidence heading) {
            this.source = source;
            this.target = target;
            this.heading = heading;
        }

        PairEvidence toEvidence() {
            List<SkippedComponent> skipped = new ArrayList<>();
            switch (heading.method()) {
                case MISSING -> skipped.add(new SkippedComponent(Component.HEADING_LEVENSHTEIN, SkipReason.HEADING_MISSING));
                case EXACT -> skipped.add(new SkippedComponent(Component.HEADING_LEVENSHTEIN, SkipReason.HEADINGS_EQUAL));
                case LEVENSHTEIN -> {}
            }
            if (bodyEvidence == BodyEvidence.EMPTY_BODIES) {
                skipped.add(new SkippedComponent(Component.TOKEN_JACCARD, SkipReason.EMPTY_BODIES));
                skipped.add(new SkippedComponent(Component.TFIDF_COSINE, SkipReason.EMPTY_BODIES));
            } else if (tfidfCosine == null) {
                skipped.add(new SkippedComponent(Component.TFIDF_COSINE, SkipReason.PRIMARY_AT_OR_ABOVE_THRESHOLD));
            }
            boolean eligible = eligibility.eligible();
            if (!eligible) {
                skipped.add(new SkippedComponent(Component.OVERALL_SCORE, SkipReason.INELIGIBLE));
            }
            if (trigram == null) {
                skipped.add(new SkippedComponent(
                        Component.TRIGRAM_JACCARD, eligible ? SkipReason.NOT_IN_TIE : SkipReason.INELIGIBLE));
            }
            return new PairEvidence(
                    source.id, source.index, target.id, target.index, heading,
                    source.distinct.size(), target.distinct.size(),
                    tokenJaccard, weightedJaccard, tfidfCosine, weightedTfidf, body, bodyEvidence, eligibility,
                    overall, trigram, skipped);
        }
    }
}
