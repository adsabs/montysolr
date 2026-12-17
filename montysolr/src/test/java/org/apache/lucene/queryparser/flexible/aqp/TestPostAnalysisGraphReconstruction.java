/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.lucene.queryparser.flexible.aqp;

import static org.apache.lucene.queryparser.flexible.aqp.PostAnalysisTestSupport.*;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.charfilter.MappingCharFilter;
import org.apache.lucene.analysis.charfilter.NormalizeCharMap;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.standard.StandardTokenizer;
import org.apache.lucene.analysis.synonym.SynonymGraphFilter;
import org.apache.lucene.analysis.synonym.SynonymMap;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParamsImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.core.processors.NoChildOptimizationQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.core.processors.RemoveDeletedQueryNodesProcessor;
import org.apache.lucene.queryparser.flexible.standard.processors.RemoveEmptyNonLeafQueryNodeProcessor;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.CharsRef;

import java.io.Reader;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TestPostAnalysisGraphReconstruction extends LuceneTestCase {
    public void testExplicitSlopKeepsARealPositionHoleAndSameSpanAlternatives() throws Exception {
        var phrase = new MultiPhraseQueryNode();
        var red = positioned("red", 0, 3, 0, 1);
        var scarlet = positioned("scarlet", 0, 3, 0, 1);
        var dwarf = positioned("dwarf", 4, 9, 1, 2);
        var planet = positioned("planet", 12, 18, 4, 5);
        planet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        phrase.add(red);
        phrase.add(scarlet);
        phrase.add(dwarf);
        phrase.add(planet);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query = buildProcessed(new SlopQueryNode(phrase, 1));
        assertTrue(matches(query, "red dwarf x y planet"));
        assertTrue(matches(query, "scarlet dwarf x y planet"));
        assertTrue(matches(query, "red dwarf x planet"));
        assertFalse(matches(query, "red dwarf planet"));
        assertFalse(matches(query, "red scarlet bright distant dwarf x y planet"));
    }

    public void testExplicitSlopLeavesASinglePositionedPathUnwrapped() throws Exception {
        var phrase = new MultiPhraseQueryNode();
        phrase.add(positioned("red", 0, 3, 0, 1));
        phrase.add(positioned("scarlet", 0, 3, 0, 1));
        var star = positioned("star", 4, 8, 1, 2);
        star.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        phrase.add(star);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        QueryNode processed = process(new SlopQueryNode(phrase, 1));
        assertTrue(processed.toString(), processed instanceof SlopQueryNode);
        Query query = new AqpAdsabsQueryTreeBuilder().build(processed);
        assertTrue(matches(query, "scarlet x star"));
        assertFalse(matches(query, "star scarlet"));
    }

    public void testExplicitSlopMarksDisjunctionOfNativeAndRawPaths() throws Exception {
        QueryNode processed = process(new SlopQueryNode(rawLiteralPathPhrase(), 1));

        assertTrue(processed.toString(), processed instanceof AqpOrQueryNode);
        var alternatives = (AqpOrQueryNode) processed;
        assertEquals(
                Boolean.TRUE, alternatives.getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH));
        assertEquals(Boolean.TRUE, alternatives.getTag(AqpQueryTreeBuilder.SYNONYMS));
        assertEquals(2, alternatives.getChildren().size());

        Query query = new AqpAdsabsQueryTreeBuilder().build(processed);
        assertTrue(matches(query, "nyc"));
        assertTrue(matches(query, "new bright york"));
        assertFalse(matches(query, "york new"));
    }

    public void testSourceIndexPositionsDoNotChangeOffsetGraphExtraction() throws Exception {
        String source = "red blue";
        var red = indexedToken(source, "red", 0, 1);
        var blue = indexedToken(source, "blue", 4, 5);

        List<List<List<QueryNode>>> paths = extract(source, List.of(), red, blue);

        assertEquals(1, paths.size());
        assertEquals(
                List.of("red", "blue"),
                paths.getFirst().stream().map(slot -> text(slot.getFirst())).toList());
    }

    public void testPositionedPhraseKeepsItsHoleWithoutRawAliasMetadata() throws Exception {
        var red = new FieldQueryNode("title", "red", 0, 3);
        var scarlet = new FieldQueryNode("title", "scarlet", 0, 3);
        var star = new FieldQueryNode("title", "star", 4, 8);
        red.setPositionIncrement(0);
        scarlet.setPositionIncrement(0);
        star.setPositionIncrement(2);
        red.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "red");
        scarlet.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "red");
        star.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "star");
        var analyzed = phrase(red, scarlet, star);
        analyzed.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query = buildProcessed(analyzed);
        assertTrue(query.toString(), matches(query, "red gap star"));
        assertTrue(query.toString(), matches(query, "scarlet gap star"));
        assertFalse(query.toString(), matches(query, "red star"));
    }

    public void testPathSelectionUsesSpanWidthRatherThanAbsoluteOffsets() throws Exception {
        String source = "abcdefghijk";
        var shifted = new FieldQueryNode("title", "shifted", ORIGIN + 2, ORIGIN + 11);
        var wide = new FieldQueryNode("title", "wide", ORIGIN, ORIGIN + 10);

        List<List<List<QueryNode>>> paths = extract(source, List.of(), shifted, wide);

        assertEquals(1, paths.size());
        assertEquals("wide", text(paths.getFirst().getFirst().getFirst()));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "wide"));
        assertFalse(matches(query, "shifted"));
    }

    public void testConvergingMultiTokenPathSelectionUsesSpanCoverage() throws Exception {
        String source = "red giant star";
        var laterStart = token(source, "giant");
        var wideAlias = new FieldQueryNode("title", "rg", ORIGIN, ORIGIN + 9);
        var tail = token(source, "star");

        List<List<List<QueryNode>>> paths = extract(source, List.of(), laterStart, wideAlias, tail);

        assertEquals(1, paths.size());
        assertEquals(
                List.of("rg", "star"),
                paths.getFirst().stream().map(slot -> text(slot.getFirst())).toList());
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "rg star"));
        assertFalse(matches(query, "giant star"));
    }

    public void testPathLengthLimitAcceptsExactlyOneEdge() throws Exception {
        String source = "red blue";
        var red = indexedToken(source, "red", 0, 1);
        var blue = indexedToken(source, "blue", 1, 2);

        List<List<List<QueryNode>>> paths =
                extract(source, List.of(), Map.of("aqp.maxPathLength", "1"), red, blue);
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertFalse(matches(query, "red distant blue"));

        var limitedRed = indexedToken(source, "red", 0, 1);
        var limitedBlue = indexedToken(source, "blue", 1, 2);
        var error =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                extract(
                                        source,
                                        List.of(),
                                        Map.of("aqp.maxPathLength", "0"),
                                        limitedRed,
                                        limitedBlue));
        assertTrue(error.getMessage(), error.getMessage().contains("maxAllowedDepth"));
    }

    public void testPathLengthLimitCountsADeepRouteToAVisitedSharedSuffix() {
        String source = "amber bronze copper red violet";
        var amber = omittedToken(source, "amber", 0, 1);
        var bronze = omittedToken(source, "bronze", 1, 2);
        var copper = omittedToken(source, "copper", 2, 3);
        var red = indexedToken(source, "red", 3, 4);
        var violet = omittedToken(source, "violet", 4, 5);
        List<int[]> omittedRanges =
                List.of(range(amber), range(bronze), range(copper), range(violet));

        var error =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                extract(
                                        source,
                                        omittedRanges,
                                        Map.of("aqp.maxPathLength", "3"),
                                        red,
                                        amber,
                                        bronze,
                                        copper,
                                        violet));
        assertTrue(error.getMessage(), error.getMessage().contains("maxAllowedDepth"));
    }

    public void testAnalyzedPhraseWithoutTheSolrContextReportsTheMissingConfiguration()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var phrase = analyzedPhrase("red star", analyzer);
            var config = new AqpAdsabsQueryConfigHandler();
            config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST);
            var processor = new AqpPostAnalysisProcessor();
            processor.setQueryConfigHandler(config);

            var error = expectThrows(QueryNodeException.class, () -> processor.process(phrase));
            assertEquals(
                    "Configuration error: SOLR_REQUEST is missing",
                    error.getMessageObject().getArguments()[0]);
        }
    }

    public void testPostAnalysisLeavesAnEmptiedGroupForBooleanCleanup() throws Exception {
        var discarded = new GroupQueryNode(token("pruned", "pruned"));
        discarded.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        discarded.set(List.of());
        var root = new AqpOrQueryNode(List.of(discarded, token("retained", "retained")));

        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        var cleanup = new QueryNodeProcessorPipeline(config);
        cleanup.add(new AqpPostAnalysisProcessor());
        cleanup.add(new NoChildOptimizationQueryNodeProcessor());
        cleanup.add(new RemoveDeletedQueryNodesProcessor());
        cleanup.add(new RemoveEmptyNonLeafQueryNodeProcessor());

        Query query = new AqpAdsabsQueryTreeBuilder().build(cleanup.process(root));
        assertTrue(matches(query, "retained"));
        assertFalse(matches(query, "pruned"));
    }

    public void testAnalyzedGroupKeepsItsOnlyModifiedOperandAfterPruning() throws Exception {
        var required =
                new ModifierQueryNode(
                        token("retained", "retained"), ModifierQueryNode.Modifier.MOD_REQ);
        var group = new GroupQueryNode(new BooleanQueryNode(List.of(required)));
        group.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query = buildProcessed(group);
        assertTrue(matches(query, "retained"));
        assertFalse(matches(query, "pruned"));
    }

    public void testAnalyzedGroupWithoutDefaultProximityReportsTheMissingConfiguration() {
        String source = "red star";
        var group =
                new GroupQueryNode(
                        new BooleanQueryNode(List.of(token(source, "red"), token(source, "star"))));
        group.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        config.unset(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_PROXIMITY);
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);

        var error = expectThrows(QueryNodeException.class, () -> processor.process(group));
        assertEquals(
                "Configuration error: DefaultProximity value is missing",
                error.getMessageObject().getArguments()[0]);
    }

    public void testAnalyzedAlternativesScoreOnlyTheBestOverlappingPath() throws Exception {
        String source = "red giant star";
        var terms =
                List.<QueryNode>of(
                        token(source, "red"),
                        new FieldQueryNode("title", "rg", ORIGIN, ORIGIN + 9),
                        token(source, "giant"),
                        token(source, "star"));
        for (var term : terms) {
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT, source);
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START, ORIGIN);
        }
        var group = new GroupQueryNode(new BooleanQueryNode(terms));
        group.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        Query query = buildProcessed(group);

        assertTrue(query.toString(), matches(query, "red giant star"));
        assertTrue(query.toString(), matches(query, "rg star"));
        assertFalse(query.toString(), matches(query, "giant star"));

        String bothPaths = "red giant rg star";
        var full = new BooleanQuery.Builder();
        for (String term : List.of("red", "giant", "star")) {
            full.add(new TermQuery(new Term("title", term)), BooleanClause.Occur.MUST);
        }
        var contracted =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("title", "rg")), BooleanClause.Occur.MUST)
                        .add(new TermQuery(new Term("title", "star")), BooleanClause.Occur.MUST);
        assertEquals(
                Math.max(score(full.build(), bothPaths), score(contracted.build(), bothPaths)),
                score(query, bothPaths),
                0.00001f);
    }

    public void testRawAnalyzedGroupLetsAnExtensionApplySlopToAPhraseAlternative()
            throws Exception {
        var raw = new FieldQueryNode("title", "ruby", ORIGIN, ORIGIN + 4);
        raw.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var nativeAlternative = new FieldQueryNode("title", "garnet", ORIGIN, ORIGIN + 4);
        var group = new GroupQueryNode(new BooleanQueryNode(List.of(raw, nativeAlternative)));
        group.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        var groupedAlternatives = process(group);

        var fog = new FieldQueryNode("title", "fog", 0, 3);
        var cloud = new FieldQueryNode("title", "cloud", 4, 9);
        fog.setPositionIncrement(0);
        cloud.setPositionIncrement(1);
        var phrase = new TokenizedPhraseQueryNode();
        phrase.add(fog);
        phrase.add(cloud);

        Query query =
                buildProcessed(
                        new SlopQueryNode(
                                new AqpOrQueryNode(List.of(groupedAlternatives, phrase)), 1));
        assertTrue(matches(query, "garnet"));
        assertTrue(matches(query, "fog x cloud"));
        assertFalse(matches(query, "fog x y cloud"));
    }

    public void testSameSpanRecoveredOptionalTokenJoinsTheExistingPosition() throws Exception {
        String source = "red star";
        FieldQueryNode red = token(source, "red");
        FieldQueryNode star = token(source, "star");
        FieldQueryNode recoveredSynonym =
                new FieldQueryNode("title", "scarlet", red.getBegin(), red.getEnd());
        recoveredSynonym.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN, true);

        List<List<List<QueryNode>>> paths = extract(source, List.of(), red, star, recoveredSynonym);
        assertEquals(1, paths.size());
        assertEquals(2, paths.getFirst().size());
        assertEquals(
                Set.of("red", "scarlet"),
                paths.getFirst().getFirst().stream()
                        .map(PostAnalysisTestSupport::text)
                        .collect(Collectors.toSet()));

        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "scarlet star"));
        assertFalse(matches(query, "red scarlet distant star"));
    }

    public void testIndexedQueryKeepsRecoveredBoundaryWordsOptional() throws Exception {
        String source = "amber red blue violet";
        var red = indexedToken(source, "red", 1, 2);
        var blue = indexedToken(source, "blue", 2, 3);
        var amber = omittedToken(source, "amber", 0, 1);
        var violet = omittedToken(source, "violet", 3, 4);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        List<int[]> omittedRanges = List.of(range(amber), range(violet));

        Query query =
                buildProcessed(
                        analyzedOptionalPhrase(source, omittedRanges, red, blue, amber, violet));
        assertTrue(query.toString(), matches(query, "red blue"));
        assertTrue(query.toString(), matches(query, "amber red blue"));
        assertTrue(query.toString(), matches(query, "red blue violet"));
        assertTrue(query.toString(), matches(query, "amber red blue violet"));
        assertFalse(query.toString(), matches(query, "amber blue violet"));
    }

    public void testOverlappingRecoveredTrailingAlternativesRemainIndependent() throws Exception {
        String source = "red blue amberx";
        var red = indexedToken(source, "red", 0, 1);
        var blue = indexedToken(source, "blue", 1, 2);
        var amber = omittedToken(source, "amber", 2, 3);
        var amberx = omittedToken(source, "amberx", 2, 3);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        List<int[]> omittedRanges = List.of(range(amber), range(amberx));

        Query query =
                buildProcessed(
                        analyzedOptionalPhrase(source, omittedRanges, red, blue, amber, amberx));
        float withoutAlternative = score(query, "red blue filler");
        assertTrue(query.toString(), withoutAlternative > 0f);
        assertTrue(query.toString(), score(query, "red blue amber") > withoutAlternative);
        assertTrue(query.toString(), score(query, "red blue amberx") > withoutAlternative);
    }

    public void testExplicitSlopKeepsOptionalBoundariesAndRawSourceGap() throws Exception {
        String source = "amber red hidden blue gold";
        var red = indexedToken(source, "red", 1, 2);
        var blue = indexedToken(source, "blue", 3, 4);
        var amber = omittedToken(source, "amber", 0, 1);
        var hidden = omittedToken(source, "hidden", 2, 3);
        var gold = omittedToken(source, "gold", 4, 5);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        List<int[]> omittedRanges = List.of(range(amber), range(hidden), range(gold));

        Query query =
                buildProcessed(
                        new SlopQueryNode(
                                analyzedOptionalPhrase(
                                        source, omittedRanges, red, blue, amber, hidden, gold),
                                1));
        assertTrue(query.toString(), matches(query, "red x blue"));
        assertTrue(query.toString(), matches(query, "red hidden blue"));
        assertTrue(query.toString(), matches(query, "amber red x blue gold"));
        assertFalse(query.toString(), matches(query, "red x x x blue"));
    }

    public void testSameSpanPayloadAfterAnExistingPhrasePrefixStaysOnePosition() throws Exception {
        String source = "red star tail";
        FieldQueryNode red = token(source, "red");
        FieldQueryNode star = token(source, "star");
        FieldQueryNode tail = token(source, "tail");
        FieldQueryNode planet =
                new FieldQueryNode("title", "planet", star.getBegin(), star.getEnd());

        List<List<List<QueryNode>>> paths = extract(source, List.of(), red, star, tail, planet);
        assertEquals(1, paths.size());
        assertEquals(3, paths.getFirst().size());
        assertEquals(
                Set.of("star", "planet"),
                paths.getFirst().get(1).stream()
                        .map(PostAnalysisTestSupport::text)
                        .collect(Collectors.toSet()));

        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red star tail"));
        assertTrue(matches(query, "red planet tail"));
        assertFalse(matches(query, "red star planet tail"));
    }

    public void testFactoredLiteralAndPhrasePathsKeepTheirOwnWidths() throws Exception {
        Query exact = buildProcessed(rawLiteralPathPhrase());
        assertTrue(matches(exact, "nyc"));
        assertTrue(matches(exact, "new york"));
        assertFalse(matches(exact, "new bright york"));
    }

    public void testTokenizedRawPhraseBuilderKeepsTheInputOrder() throws Exception {
        var phrase = new TokenizedPhraseQueryNode();
        phrase.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var red = positioned("red", 0, 3, 0, 1);
        red.setPositionIncrement(0);
        var planet = positioned("planet", 4, 10, 1, 2);
        planet.setPositionIncrement(1);
        phrase.add(red);
        phrase.add(planet);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query = buildProcessed(phrase);
        assertTrue(matches(query, "red planet"));
        assertFalse(matches(query, "planet red"));
    }

    public void testOneWordRawAliasWithAnIndexedAcronymDoesNotBroadenThePhrase() throws Exception {
        var acronym = new FieldQueryNode("title", "acr::novatrace", 0, 11);
        var alias = new FieldQueryNode("title", "::novatrace", 0, 11);
        acronym.setPositionIncrement(0);
        acronym.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "ACRONYM");
        alias.setPositionIncrement(0);
        alias.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
        alias.setTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS, true);
        var tail = new FieldQueryNode("title", "tail", 12, 16);
        tail.setPositionIncrement(1);
        var phrase = phrase(acronym, alias, tail);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query = buildProcessed(phrase);
        assertTrue(matches(query, "acr::novatrace tail"));
        assertFalse(matches(query, "novatrace tail"));
        assertFalse(matches(query, "tail acr::novatrace"));
    }

    public void testEmptyAliasReplayKeepsTheExistingPhraseInsteadOfAddingAnEmptyBranch()
            throws Exception {
        String source = "red planet";
        var red = indexedToken(source, "red", 0, 1);
        var planet = indexedToken(source, "planet", 1, 2);
        red.setPositionIncrement(0);
        planet.setPositionIncrement(1);
        red.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "red");
        planet.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "planet");
        var phrase = phrase(red, planet);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        try (var replay = new StandardAnalyzer(new CharArraySet(List.of("red", "planet"), false))) {
            Query query = buildProcessed(phrase, replay);
            assertTrue(query.toString(), matches(query, "red planet"));
            assertFalse(query.toString(), matches(query, "red"));
            assertFalse(query.toString(), matches(query, "planet red"));
        }
    }

    public void testRecoveredLeadingAndTrailingWordsRemainIndependentPhraseAlternatives()
            throws Exception {
        String source = "amber red blue violet";
        var leading = token(source, "amber");
        var trailing = token(source, "violet");
        leading.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN, true);
        trailing.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN, true);
        var ranges =
                List.of(
                        new int[] {leading.getBegin(), leading.getEnd()},
                        new int[] {trailing.getBegin(), trailing.getEnd()});
        var paths =
                extract(
                        source,
                        ranges,
                        token(source, "red"),
                        token(source, "blue"),
                        leading,
                        trailing);
        var signatures =
                paths.stream()
                        .map(
                                path ->
                                        path.stream()
                                                .map(slot -> text(slot.getFirst()))
                                                .collect(Collectors.joining(" ")))
                        .collect(Collectors.toSet());

        assertEquals(
                Set.of("red blue", "amber red blue", "red blue violet", "amber red blue violet"),
                signatures);
        assertFalse(matches(phraseAlternatives(paths), "amber blue violet"));
    }

    public void testSharedSuffixDoesNotExhaustTheGraphDepthBudgetOnRevisit() throws Exception {
        String source = "amber copper red blue gold";
        var red = token(source, "red");
        var blue = token(source, "blue");
        var amber = omittedToken(source, "amber", 0, 1);
        var copper = omittedToken(source, "copper", 1, 2);
        var gold = omittedToken(source, "gold", 4, 5);
        Query query =
                phraseAlternatives(
                        extract(
                                source,
                                List.of(range(amber), range(copper), range(gold)),
                                Map.of("aqp.maxPathLength", "3"),
                                red,
                                blue,
                                copper,
                                amber,
                                gold));

        assertTrue(matches(query, "red blue gold"));
        assertTrue(matches(query, "amber copper red blue gold"));
        assertFalse(matches(query, "amber copper blue gold"));
    }

    public void testRawGraphExportDoesNotRenormalizeTermsAlreadyPositionedForTheIndex()
            throws Exception {
        String source = "NASA BLUE";
        var raw = token(source, "NASA");
        raw.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var positioned = extract(source, List.of(), raw, token(source, "BLUE"));
        var ordinary = extract(source, List.of(), token(source, "NASA"), token(source, "BLUE"));

        // An extension normalizes ordinary text but treats exported physical
        // terms as already analyzed for the target field.
        try (var normalizer = new StandardAnalyzer()) {
            for (var paths : List.of(positioned, ordinary)) {
                for (var path : paths) {
                    for (var slot : path) {
                        for (var node : slot) {
                            var field = (FieldQueryNode) node;
                            if (!Boolean.TRUE.equals(
                                    field.getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH))) {
                                field.setText(
                                        normalizer.normalize("title", text(field)).utf8ToString());
                            }
                        }
                    }
                }
            }
        }

        var rawQuery = phraseAlternatives(positioned);
        assertTrue(matches(rawQuery, "NASA BLUE"));
        assertFalse(matches(rawQuery, "NASA blue"));
        assertTrue(matches(phraseAlternatives(ordinary), "nasa blue"));
    }

    public void testStackedAlternativeCannotHideAnEarlierBranchOverTheDepthLimit()
            throws Exception {
        String source = "red giant planet star";
        var tail = token(source, "star");
        // The query analyzer contributes overlapping spans, then a recovered token
        // and finally the normal token for that same source interval.
        var outer = new FieldQueryNode("title", "outer", ORIGIN, ORIGIN + 8);
        var inner = new FieldQueryNode("title", "inner", ORIGIN + 2, ORIGIN + 10);
        var recovered = new FieldQueryNode("title", "recovered", ORIGIN + 4, ORIGIN + 13);
        recovered.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN, true);
        var stacked =
                new FieldQueryNode("title", "stacked", recovered.getBegin(), recovered.getEnd());
        var ranges = List.of(range(recovered));
        var budget = Map.of("aqp.maxPathLength", "1");

        Query withinBudget =
                phraseAlternatives(extract(source, ranges, budget, tail, outer, inner, recovered));
        assertTrue(matches(withinBudget, "outer inner star"));

        var tooDeep =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                extract(
                                        source, ranges, budget, tail, outer, inner, recovered,
                                        stacked));
        assertTrue(tooDeep.getMessage(), tooDeep.getMessage().contains("maxAllowedDepth"));
    }

    public void testRecoveredPrefixDoesNotCreateATruncatedPhraseAlternative() throws Exception {
        String source = "red amberblue violet";
        var red = indexedToken(source, "red", 0, 1);
        var joined = indexedToken(source, "amberblue", 1, 2);
        var violet = indexedToken(source, "violet", 2, 3);
        var amber = omittedToken(source, "amber", 1, 2);

        var query =
                phraseAlternatives(
                        extract(source, List.of(range(amber)), red, joined, violet, amber));

        assertTrue(query.toString(), matches(query, "red amberblue violet"));
        assertFalse(query.toString(), matches(query, "red amber"));
    }

    public void testRecoveredSourceWordRemainsSearchableWithASamePositionSynonym()
            throws Exception {
        String source = "red amber blue";
        try (Analyzer analyzer = contextualSynonymAnalyzer()) {
            Query exact = buildProcessed(analyzedPhrase(source, analyzer), analyzer);
            assertTrue(exact.toString(), matches(exact, "red amber blue"));
            assertTrue(exact.toString(), matches(exact, "scarlet amber blue"));
            assertFalse(exact.toString(), matches(exact, "red unknown blue"));

            Query slopped =
                    buildProcessed(
                            new SlopQueryNode(analyzedPhrase(source, analyzer), 1), analyzer);
            assertTrue(slopped.toString(), matches(slopped, "red amber blue"));
            assertTrue(slopped.toString(), matches(slopped, "scarlet amber unknown blue"));
            assertFalse(slopped.toString(), matches(slopped, "red amber x y blue"));
        }
    }

    public void testDetachedTokenWithoutSourceOffsetsDoesNotBecomeAPhrasePrefix() throws Exception {
        var red = positioned("red", 0, 3, 0, 1);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var blue = positioned("blue", 4, 8, 1, 2);
        var unanchored = new FieldQueryNode("title", "unanchored", -1, -1);
        var phrase = phrase(red, blue, unanchored);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        Query query = buildProcessed(phrase);

        assertTrue(matches(query, "red blue"));
        assertFalse(matches(query, "unanchored blue"));
    }

    public void testWhitespaceBoundariesAndLongGapSelectTheFullPhrasePath() throws Exception {
        String source = "    red   blue   ";
        var red = token(source, "red");
        var blue = token(source, "blue");
        var competingPrefix = new FieldQueryNode("title", "prefix", ORIGIN, ORIGIN + 11);

        List<List<List<QueryNode>>> paths = extract(source, List.of(), red, blue, competingPrefix);

        assertEquals(
                List.of("red blue"),
                paths.stream()
                        .map(
                                path ->
                                        path.stream()
                                                .map(slot -> text(slot.getFirst()))
                                                .collect(Collectors.joining(" ")))
                        .toList());
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertFalse(matches(query, "prefix"));
    }

    private static MultiPhraseQueryNode rawLiteralPathPhrase() {
        var phrase = new MultiPhraseQueryNode();
        var literal = new FieldQueryNode("title", "nyc", ORIGIN, ORIGIN + 8);
        literal.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        phrase.add(literal);
        phrase.add(positioned("new", ORIGIN, ORIGIN + 3, 0, 1));
        phrase.add(positioned("york", ORIGIN + 4, ORIGIN + 8, 1, 2));
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        return phrase;
    }

    private static MultiPhraseQueryNode analyzedOptionalPhrase(
            String source, List<int[]> omittedRanges, FieldQueryNode... terms) {
        for (FieldQueryNode term : terms) {
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT, source);
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START, ORIGIN);
            term.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES, omittedRanges);
        }
        MultiPhraseQueryNode phrase = phrase(terms);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        return phrase;
    }

    private static FieldQueryNode indexedToken(
            String source, String text, int positionStart, int positionEnd) {
        FieldQueryNode node = token(source, text);
        node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, positionStart);
        node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, positionEnd);
        return node;
    }

    private static FieldQueryNode omittedToken(
            String source, String text, int positionStart, int positionEnd) {
        FieldQueryNode node = indexedToken(source, text, positionStart, positionEnd);
        node.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN, true);
        return node;
    }

    private static FieldQueryNode positioned(
            String text, int begin, int end, int sourceStart, int sourceEnd) {
        FieldQueryNode node = new FieldQueryNode("title", text, begin, end);
        node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, sourceStart);
        node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, sourceEnd);
        return node;
    }

    private static List<List<List<QueryNode>>> extract(
            String source, List<int[]> omitted, FieldQueryNode... terms) throws QueryNodeException {
        return extract(source, omitted, Map.of(), terms);
    }

    private static List<List<List<QueryNode>>> extract(
            String source,
            List<int[]> omitted,
            Map<String, String> namedParameters,
            FieldQueryNode... terms)
            throws QueryNodeException {
        return paths(source, omitted, namedParameters, terms);
    }

    private static QueryNode process(QueryNode node) throws QueryNodeException {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);
        return processor.process(node);
    }

    private static Query buildProcessed(QueryNode node) throws QueryNodeException {
        return buildProcessed(node, null);
    }

    private static Query buildProcessed(QueryNode node, Analyzer analyzer)
            throws QueryNodeException {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        if (analyzer != null) {
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        }
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);
        return new AqpAdsabsQueryTreeBuilder().build(processor.process(node));
    }

    private static QueryNode analyzedPhrase(String source, Analyzer analyzer)
            throws QueryNodeException {
        var config = new StandardQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        var processor = new AqpAnalyzerQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        QueryNode phrase =
                processor.process(
                        new QuotedFieldQueryNode(
                                "title", source, ORIGIN, ORIGIN + source.length()));
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        return phrase;
    }

    private static Analyzer contextualSynonymAnalyzer() throws Exception {
        var synonyms = new SynonymMap.Builder(true);
        synonyms.add(new CharsRef("red"), new CharsRef("scarlet"), true);
        SynonymMap synonymMap = synonyms.build();
        var normalization = new NormalizeCharMap.Builder();
        normalization.add("amber ", "");
        NormalizeCharMap charMap = normalization.build();
        return new Analyzer() {
            @Override
            protected Reader initReader(String fieldName, Reader reader) {
                return new MappingCharFilter(charMap, reader);
            }

            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                var tokenizer = new StandardTokenizer();
                return new TokenStreamComponents(
                        tokenizer, new SynonymGraphFilter(tokenizer, synonymMap, false));
            }
        };
    }
}
