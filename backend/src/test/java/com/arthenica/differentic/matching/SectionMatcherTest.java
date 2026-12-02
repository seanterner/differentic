package com.arthenica.differentic.matching;

import static com.arthenica.differentic.matching.MatchingDocs.doc;
import static com.arthenica.differentic.matching.MatchingDocs.sec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.matching.MatchDecision.Outcome;
import com.arthenica.differentic.matching.MatchDecision.TieBreak;
import com.arthenica.differentic.matching.MatchDecision.UnmatchedReason;
import com.arthenica.differentic.matching.PairEvidence.BodyEvidence;
import com.arthenica.differentic.matching.PairEvidence.Eligibility;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceRecorder;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The scored fixture examples recorded in the design (D1 and D2), plus eligibility, ranking,
 * tie-breaking, exclusive assignment, and independence from the diff Ignore settings.
 */
class SectionMatcherTest {

    private static final double DESIGN_PRECISION = 5e-4;

    private final SectionMatcher matcher = new SectionMatcher(MatchingProperties.defaults());

    @Test
    void exactHeadingWithLightEditMatchesWithoutFallback() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("1.2  PROJECT   SCOPE:", "The project delivers a billing API and a reporting dashboard for finance teams.")),
                doc(sec("Project Scope", "The project delivers a billing API and a reporting dashboard for the finance team.")));

        PairEvidence pair = candidate(outcome, 0, 0);
        assertThat(pair.heading().score()).isEqualTo(1.0);
        assertThat(pair.tokenJaccard()).isEqualTo(11.0 / 13.0).isCloseTo(0.846, within(DESIGN_PRECISION));
        assertThat(pair.tfidfCosine()).isNull();
        assertThat(pair.overallScore()).isCloseTo(0.946, within(DESIGN_PRECISION));
        assertMatched(outcome, "s1", "s1", TieBreak.NONE);
    }

    @Test
    void renamedSectionWithRewrittenBodyMatchesThroughFallback() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Budget", "Hardware costs are 40,000 EUR. Licences add 12,000 EUR per year. Contingency is 10%."),
                        sec("Team", "Two engineers and one designer work on the project full time.")),
                doc(sec("Costs and Funding", "Hardware will cost 40,000 EUR, and licences cost 12,000 EUR each year. We hold 10% contingency."),
                        sec("Team", "Two engineers and one designer work on the project full time.")));

        PairEvidence renamed = candidate(outcome, 0, 0);
        assertThat(renamed.heading().score()).isCloseTo(0.118, within(DESIGN_PRECISION));
        assertThat(renamed.tokenJaccard()).isCloseTo(0.421, within(DESIGN_PRECISION));
        assertThat(renamed.tfidfCosine()).isCloseTo(0.502, within(DESIGN_PRECISION));
        assertThat(renamed.weightedTfidf()).isCloseTo(0.452, within(DESIGN_PRECISION));
        assertThat(renamed.bodyEvidence()).isEqualTo(BodyEvidence.TFIDF_COSINE);
        assertThat(renamed.overallScore()).isCloseTo(0.464, within(DESIGN_PRECISION));
        assertThat(outcome.matching().pairs()).extracting(p -> p.originalSectionId() + ">" + p.revisedSectionId())
                .containsExactly("s1>s1", "s2>s2");
    }

    @Test
    void perfectHeadingCannotRescueAnUnrelatedBody() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Notes", "Deployment runs nightly from the main branch.")),
                doc(sec("Notes", "Customer interviews start in March with five pilot accounts.")));

        PairEvidence pair = candidate(outcome, 0, 0);
        assertThat(pair.heading().score()).isEqualTo(1.0);
        assertThat(pair.bodyScore()).isZero();
        assertThat(pair.eligibility()).isEqualTo(Eligibility.BELOW_BODY_FLOOR);
        assertThat(pair.overallScore()).isNull();
        assertUnmatched(outcome, "s1", UnmatchedReason.NO_ELIGIBLE_CANDIDATE);
        assertThat(outcome.matching().removedSections()).extracting(SectionMatching.Unmatched::sectionId).containsExactly("s1");
        assertThat(outcome.matching().addedSections()).extracting(SectionMatching.Unmatched::sectionId).containsExactly("s1");
    }

    @Test
    void commonWordsAloneStayBelowTheFloor() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Background", "The team has been working on the new system for a year and it is now in the final stage of the review."),
                        sec("Scope", "The scope of the work is the migration of the data from the old platform to the new one.")),
                doc(sec("Context", "In the last quarter of the year the company saw a rise in the number of support calls from the users of the app."),
                        sec("Scope", "The work covers the migration of all data from the old platform to the new cloud platform.")));

        double bestUnrelated = outcome.candidates().stream()
                .filter(c -> !(c.sourceIndex() == 1 && c.targetIndex() == 1))
                .mapToDouble(PairEvidence::bodyScore)
                .max().orElseThrow();
        assertThat(bestUnrelated).isCloseTo(0.245, within(DESIGN_PRECISION)).isLessThan(0.35);
        assertUnmatched(outcome, "s1", UnmatchedReason.NO_ELIGIBLE_CANDIDATE);
        assertMatched(outcome, "s2", "s2", TieBreak.NONE);
    }

    @Test
    void contendingSourcesAreAssignedExclusivelyByBestScore() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Risks", "Supplier delays may push the launch. Currency changes may raise costs."),
                        sec("Open risks", "Supplier delays may push the launch. Staff turnover may slow delivery.")),
                doc(sec("Risks", "Supplier delays may push the launch. Currency changes may raise costs. Staff turnover may slow delivery.")));

        assertThat(candidate(outcome, 0, 0).overallScore()).isCloseTo(0.814, within(DESIGN_PRECISION));
        assertThat(candidate(outcome, 1, 0).overallScore()).isCloseTo(0.764, within(DESIGN_PRECISION));

        MatchDecision winner = assertMatched(outcome, "s1", "s1", TieBreak.NONE);
        assertThat(winner.assignmentOrder()).isEqualTo(1);
        MatchDecision loser = assertUnmatched(outcome, "s2", UnmatchedReason.ELIGIBLE_TARGETS_TAKEN);
        assertThat(loser.assignmentOrder()).isEqualTo(2);
        assertThat(loser.eligibleCount()).isEqualTo(1);
        assertThat(loser.unavailableTargetIds()).containsExactly("s1");
    }

    @Test
    void laterSourceProcessedFirstWhenItsBestScoreIsHigher() {
        // s2 holds the stronger claim on the shared target, so it is assigned first even though s1 comes first.
        MatchingOutcome outcome = matcher.match(
                doc(sec("Open risks", "Supplier delays may push the launch. Staff turnover may slow delivery."),
                        sec("Risks", "Supplier delays may push the launch. Currency changes may raise costs.")),
                doc(sec("Risks", "Supplier delays may push the launch. Currency changes may raise costs. Staff turnover may slow delivery.")));

        assertThat(decision(outcome, "s2").assignmentOrder()).isEqualTo(1);
        assertMatched(outcome, "s2", "s1", TieBreak.NONE);
        assertUnmatched(outcome, "s1", UnmatchedReason.ELIGIBLE_TARGETS_TAKEN);
        assertThat(outcome.matching().pairs()).containsExactly(
                new SectionMatching.Pair("s2", 1, "s1", 0, candidate(outcome, 1, 0).overallScore()));
    }

    @Test
    void contendedSourceFallsBackToItsNextFreeTarget() {
        String shared = "Supplier delays may push the launch. Currency changes may raise costs.";
        MatchingOutcome outcome = matcher.match(
                doc(sec("Risks", shared), sec("Risk list", shared + " Weather")),
                doc(sec("Risks", shared), sec("Other risks", shared + " Storms")));

        assertMatched(outcome, "s1", "s1", TieBreak.NONE);
        MatchDecision second = assertMatched(outcome, "s2", "s2", TieBreak.NONE);
        assertThat(second.unavailableTargetIds()).containsExactly("s1");
        assertThat(second.rank()).isEqualTo(2);
    }

    @Test
    void trigramsResolveACloseTieAndKeepTheOriginalScores() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Contact", "Email the support team for help with any billing question.")),
                doc(sec("Contact", "Email the support team for any billing question and help."),
                        sec("Support", "Email the support team for help with billing question.")));

        PairEvidence first = candidate(outcome, 0, 0);
        PairEvidence second = candidate(outcome, 0, 1);
        assertThat(first.overallScore()).isCloseTo(0.918, within(DESIGN_PRECISION));
        assertThat(second.overallScore()).isCloseTo(0.914, within(DESIGN_PRECISION));
        assertThat(first.trigramJaccard()).isEqualTo(1.0 / 3.0);
        assertThat(second.trigramJaccard()).isEqualTo(0.5);

        MatchDecision decision = assertMatched(outcome, "s1", "s2", TieBreak.TRIGRAM);
        assertThat(decision.rank()).isEqualTo(2);
        assertThat(decision.contenderIds()).containsExactly("s1", "s2");
        assertThat(decision.overallScore()).isEqualTo(second.overallScore());
        assertThat(decision.bodyScore()).isEqualTo(second.bodyScore());
        assertThat(decision.trigramJaccard()).isEqualTo(0.5);
    }

    @Test
    void targetOrderResolvesAnEqualTrigramComparison() {
        String disclaimer = "This document is provided as is without warranty.";
        MatchingOutcome outcome = matcher.match(
                doc(sec("Disclaimer", disclaimer)),
                doc(sec("Disclaimer", disclaimer), sec("Disclaimer", disclaimer)));

        assertThat(candidate(outcome, 0, 0).overallScore()).isCloseTo(1.1, within(1e-12));
        assertThat(candidate(outcome, 0, 1).overallScore()).isCloseTo(1.1, within(1e-12));
        MatchDecision decision = assertMatched(outcome, "s1", "s1", TieBreak.TARGET_ORDER);
        assertThat(decision.rank()).isEqualTo(1);
        assertThat(decision.contenderIds()).containsExactly("s1", "s2");
        assertThat(outcome.matching().addedSections()).extracting(SectionMatching.Unmatched::sectionId).containsExactly("s2");
    }

    @Test
    void candidatesOutsideTheMarginDoNotContend() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Contact", "Email the support team for help with any billing question.")),
                doc(sec("Contact", "Email the support team for help with any billing question."),
                        sec("Support", "Email the support team for help with billing question.")));

        assertMatched(outcome, "s1", "s1", TieBreak.NONE);
        assertThat(decision(outcome, "s1").contenderIds()).containsExactly("s1");
        assertThat(candidate(outcome, 0, 0).trigramJaccard()).isNull();
        assertThat(candidate(outcome, 0, 1).trigramJaccard()).isNull();
    }

    @Test
    void shortBodiesGetNoHeadingOnlyRule() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Timeline", "TBD."), sec("Owner", "Alice")),
                doc(sec("Timeline", "To be confirmed."), sec("Owner", "Alice.")));

        assertThat(candidate(outcome, 0, 0).bodyScore()).isZero();
        assertUnmatched(outcome, "s1", UnmatchedReason.NO_ELIGIBLE_CANDIDATE);
        assertMatched(outcome, "s2", "s2", TieBreak.NONE);
    }

    @Test
    void emptyBodiesPairOnlyOnAnExactHeading() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Appendix", ""), sec("Glossary", "")),
                doc(sec("Appendix", ""), sec("Glossary terms", "")));

        PairEvidence exact = candidate(outcome, 0, 0);
        assertThat(exact.bodyScore()).isNull();
        assertThat(exact.tokenJaccard()).isNull();
        assertThat(exact.bodyEvidence()).isEqualTo(BodyEvidence.EMPTY_BODIES);
        assertThat(exact.eligibility()).isEqualTo(Eligibility.EMPTY_BODIES_EXACT_HEADING);
        assertThat(exact.overallScore()).isCloseTo(0.1, within(1e-12));
        assertThat(candidate(outcome, 1, 1).eligibility()).isEqualTo(Eligibility.EMPTY_BODIES_HEADING_MISMATCH);

        assertMatched(outcome, "s1", "s1", TieBreak.NONE);
        assertUnmatched(outcome, "s2", UnmatchedReason.NO_ELIGIBLE_CANDIDATE);
    }

    @Test
    void emptyBodiesWithMissingHeadingsNeverPair() {
        MatchingOutcome outcome = matcher.match(doc(sec(null, ""), sec(":", "")), doc(sec(null, ""), sec(":", "")));
        assertThat(outcome.candidates()).allSatisfy(
                c -> assertThat(c.eligibility()).isEqualTo(Eligibility.EMPTY_BODIES_HEADING_MISMATCH));
        assertThat(outcome.matching().pairs()).isEmpty();
    }

    @Test
    void anEmptyBodyAgainstANonEmptyBodyIsIneligible() {
        PairEvidence pair = candidate(matcher.match(doc(sec("Appendix", "")), doc(sec("Appendix", "Table of rates"))), 0, 0);
        assertThat(pair.tokenJaccard()).isZero();
        assertThat(pair.tfidfCosine()).isZero();
        assertThat(pair.eligibility()).isEqualTo(Eligibility.BELOW_BODY_FLOOR);
    }

    @Test
    void headingFreeDocumentsMatchOnBodyEvidence() {
        MatchingOutcome outcome = matcher.match(
                doc(sec(null, "Plain notes about the release plan and its owners.")),
                doc(sec(null, "Plain notes about the release plan and the owners.")));
        PairEvidence pair = candidate(outcome, 0, 0);
        assertThat(pair.heading().method()).isEqualTo(HeadingEvidence.Method.MISSING);
        assertThat(pair.overallScore()).isEqualTo(pair.bodyScore());
        assertMatched(outcome, "s1", "s1", TieBreak.NONE);
    }

    @Test
    void rankingFollowsTheConfiguredFormula() {
        ParsedDocument original = doc(sec("Scope", "alpha beta gamma delta"));
        ParsedDocument revised = doc(sec("Scope", "alpha beta gamma epsilon"), sec("Other", "alpha beta gamma delta zeta"));

        // Default bonus: the exact heading (0.6 + 0.1) beats the closer body (0.8 + 0.1 × heading).
        MatchingOutcome withBonus = matcher.match(original, revised);
        assertThat(candidate(withBonus, 0, 0).overallScore()).isCloseTo(0.7, within(1e-12));
        assertThat(decision(withBonus, "s1").targetSectionId()).isEqualTo("s2");

        // A large bonus lets the exact heading win among eligible candidates.
        MatchingOutcome headingHeavy = new SectionMatcher(new MatchingProperties(1.0, 0.5, 0.9, 0.35, 1.0, 0.02))
                .match(original, revised);
        assertThat(decision(headingHeavy, "s1").targetSectionId()).isEqualTo("s1");

        // Raising the floor makes both candidates ineligible.
        MatchingOutcome strictFloor = new SectionMatcher(new MatchingProperties(1.0, 0.5, 0.9, 0.9, 0.1, 0.02))
                .match(original, revised);
        assertUnmatched(strictFloor, "s1", UnmatchedReason.NO_ELIGIBLE_CANDIDATE);
    }

    @Test
    void reportsNoCandidatesWhenTheRevisedDocumentHasNoSections() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("Scope", "alpha")), new ParsedDocument(DocumentFormat.TEXT, List.of(), List.of()));
        assertThat(outcome.candidates()).isEmpty();
        MatchDecision decision = assertUnmatched(outcome, "s1", UnmatchedReason.NO_CANDIDATES);
        assertThat(decision.candidateCount()).isZero();
    }

    @Test
    void everySectionAppearsExactlyOnceInThePairing() {
        MatchingOutcome outcome = matcher.match(
                doc(sec("A", "one two three"), sec("B", "four five six"), sec("C", "seven eight nine")),
                doc(sec("C", "seven eight nine"), sec("X", "ten eleven twelve"), sec("A", "one two three")));
        SectionMatching matching = outcome.matching();
        assertThat(matching.pairs()).extracting(p -> p.originalSectionId() + ">" + p.revisedSectionId())
                .containsExactly("s1>s3", "s3>s1");
        assertThat(matching.removedSections()).containsExactly(new SectionMatching.Unmatched("s2", 1));
        assertThat(matching.addedSections()).containsExactly(new SectionMatching.Unmatched("s2", 1));
        assertThat(outcome.candidates()).hasSize(9);
        assertThat(outcome.decisions()).extracting(MatchDecision::sourceSectionId).containsExactly("s1", "s2", "s3");
    }

    @Test
    void matchingIsAFunctionOfTheDocumentsAlone() {
        ParsedDocument original = doc(sec("1. Scope", "We use C++ for 5% of the work."), sec("Risks", "Delays."));
        ParsedDocument revised = doc(sec("Scope:", "We use C for 5 % of the WORK"), sec("RISKS", "  Delays  "));
        assertThat(matcher.match(original, revised)).isEqualTo(matcher.match(original, revised));
    }

    @Test
    void parenthesizedProseReachesEveryBodyScorer() {
        String api = "(API) reference documentation lists stable details.";
        String rfc = "(RFC) reference documentation lists stable details.";
        List<String> apiTokens = MatchingText.bodyTokens(api);
        List<String> rfcTokens = MatchingText.bodyTokens("> " + rfc);
        assertThat(apiTokens).containsExactly("api", "reference", "documentation", "lists", "stable", "details");
        assertThat(rfcTokens).first().isEqualTo("rfc");
        assertThat(MatchingText.bodyTokens("  (iv) " + api.substring(6))).first().isEqualTo("iv");

        // Word Jaccard, trigram Jaccard, and TF-IDF all see the distinguishing first term.
        assertThat(Jaccard.similarity(Set.copyOf(apiTokens), Set.copyOf(rfcTokens))).isEqualTo(5.0 / 7.0);
        assertThat(WordTrigram.of(apiTokens)).contains(new WordTrigram("api", "reference", "documentation"));
        assertThat(WordTrigram.of(rfcTokens)).contains(new WordTrigram("rfc", "reference", "documentation"));
        TfIdfCorpus corpus = new TfIdfCorpus(List.of(apiTokens, rfcTokens));
        assertThat(corpus.vector(0)).containsKey("api").doesNotContainKey("rfc");
        assertThat(corpus.vector(1)).containsKey("rfc").doesNotContainKey("api");
        assertThat(corpus.cosine(0, 1)).isLessThan(1.0);

        // The matcher's own evidence for the pair uses the same tokens.
        MatchingOutcome outcome = matcher.match(doc(sec("Reference", api)), doc(sec("Reference", rfc)));
        assertThat(candidate(outcome, 0, 0).tokenJaccard()).isEqualTo(5.0 / 7.0);
        assertThat(decision(outcome, "s1").targetSectionId()).isEqualTo("s1");
    }

    @Test
    void ignoreSettingsCannotReachMatching() {
        // Matching evidence is computed only from parsed documents and matching settings. No public
        // entry point of the matching package accepts anything else, so the diff Ignore settings cannot
        // change normalised inputs or pairing evidence.
        Set<Class<?>> allowed = Set.of(
                ParsedDocument.class, String.class, MatchingProperties.class, TraceRecorder.class,
                SectionMatcher.class, MatchingOutcomeCache.class, ReviewMetrics.class,
                double.class, List.class, java.util.Set.class, int.class);
        List<Executable> entryPoints = new ArrayList<>();
        for (Class<?> type : List.of(SectionMatcher.class, SectionMatchingService.class, MatchingText.class)) {
            for (Constructor<?> constructor : type.getConstructors()) {
                entryPoints.add(constructor);
            }
            for (Method method : type.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    entryPoints.add(method);
                }
            }
        }
        assertThat(entryPoints).isNotEmpty().allSatisfy(executable -> assertThat(executable.getParameterTypes())
                .as(executable.toString())
                .allSatisfy(parameter -> assertThat(allowed).contains(parameter)));
        assertThat(MatchingProperties.class.getRecordComponents())
                .extracting(component -> component.getName().toLowerCase())
                .noneMatch(name -> name.contains("ignore"));
    }

    private static PairEvidence candidate(MatchingOutcome outcome, int sourceIndex, int targetIndex) {
        return outcome.candidates().stream()
                .filter(c -> c.sourceIndex() == sourceIndex && c.targetIndex() == targetIndex)
                .findFirst()
                .orElseThrow();
    }

    private static MatchDecision decision(MatchingOutcome outcome, String sourceId) {
        return outcome.decisions().stream()
                .filter(d -> d.sourceSectionId().equals(sourceId))
                .findFirst()
                .orElseThrow();
    }

    private static MatchDecision assertMatched(MatchingOutcome outcome, String sourceId, String targetId, TieBreak tieBreak) {
        MatchDecision decision = decision(outcome, sourceId);
        assertThat(decision.outcome()).isEqualTo(Outcome.MATCHED);
        assertThat(decision.targetSectionId()).isEqualTo(targetId);
        assertThat(decision.tieBreak()).isEqualTo(tieBreak);
        assertThat(decision.unmatchedReason()).isNull();
        return decision;
    }

    private static MatchDecision assertUnmatched(MatchingOutcome outcome, String sourceId, UnmatchedReason reason) {
        MatchDecision decision = decision(outcome, sourceId);
        assertThat(decision.outcome()).isEqualTo(Outcome.UNMATCHED);
        assertThat(decision.unmatchedReason()).isEqualTo(reason);
        assertThat(decision.targetSectionId()).isNull();
        assertThat(decision.rank()).isNull();
        return decision;
    }
}
