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

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParamsImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpExtendedLuceneQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpChangeRewriteMethodProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryBuilder;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SynonymQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;

public class TestPostAnalysisFactoredBoundaries extends LuceneTestCase {
    public void testRewriteExtensionCompactsCoveredExactRawAliases() throws Exception {
        var shortRed = term("red", 0, 3);
        var shortPlanet = term("planet", 8, 14);
        var longRed = term("red", 0, 3);
        var longScarlet = term("scarlet", 0, 7);
        var longPlanet = term("planet", 8, 14);
        for (var node : List.of(shortRed, shortPlanet, longRed, longScarlet, longPlanet)) {
            node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        }

        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(shortRed), List.of(shortPlanet)),
                        List.of(List.of(longRed, longScarlet), List.of(longPlanet)));
        QueryNode processed = processor(paths).process(analyzedPhrase());
        Query beforeRewrite = query(processed);

        var rewriteConfig = new AqpAdsabsQueryConfigHandler();
        rewriteConfig.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
        var rewrite = new AqpChangeRewriteMethodProcessor();
        rewrite.setQueryConfigHandler(rewriteConfig);
        QueryNode rewritten = rewrite.process(processed);
        Query afterRewrite = query(rewritten);

        assertNotEquals(beforeRewrite, afterRewrite);
        assertTrue(matches(beforeRewrite, "red planet"));
        assertTrue(matches(afterRewrite, "red planet"));
        assertTrue(matches(afterRewrite, "scarlet planet"));
        assertFalse(matches(afterRewrite, "red x planet"));
    }

    public void testFactoredShortAliasesStaySeparateFromLongAlias() throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 7);
        var ruby = term("ruby", 0, 4);
        var giant = term("giant", 5, 10);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        scarlet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        ruby.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        giant.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        List<List<List<QueryNode>>> paths =
                List.of(List.of(List.of(red, scarlet)), List.of(List.of(ruby), List.of(giant)));
        Query query = query(processor(paths).process(analyzedPhrase()));

        assertTrue(matches(query, "red"));
        assertTrue(matches(query, "scarlet"));
        assertTrue(matches(query, "ruby giant"));
        assertFalse(matches(query, "ruby"));
        assertFalse(matches(query, "giant"));
        assertFalse(matches(query, "giant ruby"));
        assertFalse(matches(query, "ruby x giant"));
    }

    public void testFactoredAlternativesUseBestScoreWhenBothPathsMatch() throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 7);
        var ruby = term("ruby", 0, 4);
        var giant = term("giant", 5, 10);
        for (var node : List.of(red, scarlet, ruby, giant)) {
            node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        }
        List<List<List<QueryNode>>> paths =
                List.of(List.of(List.of(red, scarlet)), List.of(List.of(ruby), List.of(giant)));
        var builder = new AqpAdsabsQueryTreeBuilder();
        Query combined = builder.build(processor(paths).process(analyzedPhrase()));

        var shortRed = term("red", 0, 3);
        var shortScarlet = term("scarlet", 0, 7);
        shortRed.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        shortScarlet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        Query shortPath =
                builder.build(
                        processor(List.of(List.of(List.of(shortRed, shortScarlet))))
                                .process(analyzedPhrase()));

        var longRuby = term("ruby", 0, 4);
        var longGiant = term("giant", 5, 10);
        longRuby.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        longGiant.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        Query longPath =
                builder.build(
                        processor(List.of(List.of(List.of(longRuby), List.of(longGiant))))
                                .process(analyzedPhrase()));

        String document = "red ruby giant";
        assertEquals(
                Math.max(score(shortPath, document), score(longPath, document)),
                score(combined, document),
                0.00001f);
    }

    public void testMixedFixedAndVariablePathsUseBestOverlappingScore() throws Exception {
        var builder = new AqpAdsabsQueryTreeBuilder();
        Query combined =
                builder.build(
                        processor(List.of(fixedRedPlanetPath(), variableRedPlanetPath()))
                                .process(analyzedPhrase()));
        Query fixed =
                builder.build(processor(List.of(fixedRedPlanetPath())).process(analyzedPhrase()));
        Query variable =
                builder.build(
                        processor(List.of(variableRedPlanetPath())).process(analyzedPhrase()));

        String overlap = "red planet";
        assertTrue(matches(combined, overlap));
        assertEquals(
                Math.max(score(fixed, overlap), score(variable, overlap)),
                score(combined, overlap),
                0.00001f);
        assertTrue(matches(combined, "ruby giant planet"));
        assertFalse(matches(combined, "red giant planet"));
    }

    private static List<List<QueryNode>> fixedRedPlanetPath() {
        var red = term("red", 0, 3);
        var planet = term("planet", 4, 10);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        planet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        return List.of(List.of(red), List.of(planet));
    }

    private static List<List<QueryNode>> variableRedPlanetPath() {
        var red = term("red", 0, 3);
        var alias = exactPhrase("ruby", "giant");
        var planet = term("planet", 4, 10);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        alias.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        planet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        return List.of(List.of(red, alias), List.of(planet));
    }

    public void testSinglePositionRawAlternativesKeepSynonymQueryPolicy() throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 7);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        scarlet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        Query query =
                new AqpAdsabsQueryTreeBuilder()
                        .build(
                                processor(List.of(List.of(List.of(red, scarlet))))
                                        .process(analyzedPhrase()));

        assertTrue(
                "single-position raw alternatives should use synonym scoring",
                query instanceof SynonymQuery);
        assertTrue(matches(query, "red"));
        assertTrue(matches(query, "scarlet"));
        assertFalse(matches(query, "planet"));
    }

    public void testFactoredZeroGapUsesFieldDefaultUnlessPhysicalGapOverridesIt() throws Exception {
        var sharedHead = new AqpNearQueryNode(List.of(term("red", 0, 3), term("ruby", 4, 8)), 0);
        sharedHead.setInOrder(true);
        sharedHead.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        var implicitTail = term("star", 9, 13);
        implicitTail.setTag(AqpAnalyzerQueryNodeProcessor.RAW_INDEX_POSITION_DELTA, 1);
        var physicallyGappedTail = term("planet", 9, 15);
        physicallyGappedTail.setTag(AqpAnalyzerQueryNodeProcessor.RAW_INDEX_POSITION_DELTA, 2);
        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(sharedHead), List.of(implicitTail)),
                        List.of(List.of(sharedHead), List.of(physicallyGappedTail)));

        QueryNode processed = processor(paths).process(analyzedPhrase());
        Query query = queryWithFieldDefaultPositions(processed);

        assertTrue(matches(query, "red x x ruby x x star"));
        assertFalse(matches(query, "red x x ruby star"));
        assertTrue(matches(query, "red x x ruby x planet"));
        assertFalse(matches(query, "red x x ruby x x planet"));
    }

    public void testAnalyzedSinglePositionAlternativesRemainASynonymQuery() throws Exception {
        var phrase = new MultiPhraseQueryNode();
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 3);
        red.setPositionIncrement(1);
        scarlet.setPositionIncrement(0);
        phrase.add(red);
        phrase.add(scarlet);

        Query query = buildExtracted(phrase);

        assertTrue(query.toString(), query instanceof SynonymQuery);
        assertTrue(matches(query, "red"));
        assertTrue(matches(query, "scarlet"));
        assertFalse(matches(query, "planet"));
    }

    public void testOverlappingRawPathKeepsItsOwnPhraseBoundary() throws Exception {
        var phrase = analyzedPhrase();
        phrase.add(term("red", 0, 3));
        var contracted = term("rg", 0, 9);
        contracted.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        phrase.add(contracted);
        phrase.add(term("giant", 4, 9));
        phrase.add(term("star", 10, 14));

        Query query = query(new ExtractionProcessor().process(phrase));
        assertTrue(matches(query, "red giant star"));
        assertTrue(matches(query, "rg star"));
        assertFalse(matches(query, "rg giant star"));
        assertFalse(matches(query, "red star"));
    }

    public void testMixedFactoredHeadKeepsTermAlternativesSeparateFromMultiwordPath()
            throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 3);
        var alias = exactPhrase("ruby", "giant");
        alias.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var star = term("star", 4, 8);
        List<List<List<QueryNode>>> paths =
                List.of(List.of(List.of(red, scarlet, alias), List.of(star)));

        QueryNode result = processor(paths).process(analyzedPhrase());
        assertTrue(result instanceof AqpNearQueryNode);
        QueryNode head = result.getChildren().getFirst();
        assertTrue(head instanceof AqpOrQueryNode);
        List<QueryNode> alternatives = head.getChildren();
        assertEquals(2, alternatives.size());
        assertTrue(alternatives.getFirst() instanceof AqpOrQueryNode);
        assertEquals(Boolean.TRUE, alternatives.getFirst().getTag(AqpQueryTreeBuilder.SYNONYMS));
        assertEquals(2, alternatives.getFirst().getChildren().size());

        Query query = query(result);
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "scarlet star"));
        assertTrue(matches(query, "ruby giant star"));
        assertFalse(matches(query, "red giant star"));
        assertFalse(matches(query, "ruby star"));
    }

    public void testFactoredSuffixesKeepDifferentPositionalGaps() throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 3);
        var alias = exactPhrase("ruby", "giant");
        alias.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        List<QueryNode> head = List.of(red, scarlet, alias);
        var star = term("star", 4, 8);
        star.setTag(AqpAnalyzerQueryNodeProcessor.RAW_INDEX_POSITION_DELTA, 2);
        var cobalt = term("cobalt", 4, 10);
        cobalt.setTag(AqpAnalyzerQueryNodeProcessor.RAW_INDEX_POSITION_DELTA, 1);
        List<List<List<QueryNode>>> paths =
                List.of(List.of(head, List.of(star)), List.of(head, List.of(cobalt)));

        Query query = query(processor(paths).process(analyzedPhrase()));
        assertTrue(matches(query, "red x star"));
        assertTrue(matches(query, "ruby giant x star"));
        assertTrue(matches(query, "red cobalt"));
        assertTrue(matches(query, "ruby giant cobalt"));
        assertFalse(matches(query, "red star"));
        assertFalse(matches(query, "red x cobalt"));
    }

    public void testFactoredTerminalPrefixPreservesNestedRawPhrasePositions() throws Exception {
        var red = term("red", 0, 3);
        var alias = exactPhraseWithGap("ruby", "giant", 2);
        alias.getChild().setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        List<QueryNode> head = List.of(red, alias);
        var star = term("star", 4, 8);
        List<List<List<QueryNode>>> paths = List.of(List.of(head), List.of(head, List.of(star)));

        QueryNode result = processor(paths).process(analyzedPhrase());
        Query query = query(result);
        assertTrue(matches(query, "red"));
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "ruby x x giant"));
        assertTrue(matches(query, "ruby x x giant star"));
        assertFalse(matches(query, "ruby giant"));
        assertFalse(matches(query, "ruby giant star"));

        QueryNode terminal = result.getChildren().getFirst();
        assertSame(result, terminal.getParent());
    }

    public void testPositiveSlopKeepsIndependentRawPhrasePaths() throws Exception {
        var red = term("red", 0, 3);
        var giant = term("giant", 4, 9);
        var ruby = term("ruby", 0, 4);
        var planet = term("planet", 5, 11);
        for (var node : List.of(red, giant, ruby, planet)) {
            node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        }
        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(red), List.of(giant)),
                        List.of(List.of(ruby), List.of(planet)));

        QueryNode result = processor(paths).process(new SlopQueryNode(analyzedPhrase(), 1));
        Query query = new AqpAdsabsQueryTreeBuilder().build(result);

        assertTrue(query instanceof DisjunctionMaxQuery);
        assertTrue(matches(query, "red giant"));
        assertTrue(matches(query, "red x giant"));
        assertTrue(matches(query, "ruby planet"));
        assertFalse(matches(query, "red x y giant"));
        assertFalse(matches(query, "red planet"));
    }

    public void testPositiveSlopKeepsTerminalAndContinuingPathsIndependent() throws Exception {
        var red = term("red", 0, 3);
        var ruby = term("ruby", 0, 4);
        var planet = term("planet", 5, 11);
        for (var node : List.of(red, ruby, planet)) {
            node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        }
        List<List<List<QueryNode>>> paths =
                List.of(List.of(List.of(red)), List.of(List.of(ruby), List.of(planet)));

        QueryNode result = processor(paths).process(new SlopQueryNode(analyzedPhrase(), 1));
        Query query = new AqpAdsabsQueryTreeBuilder().build(result);

        assertTrue(query instanceof DisjunctionMaxQuery);
        assertTrue(matches(query, "red"));
        assertTrue(matches(query, "ruby planet"));
        assertTrue(matches(query, "ruby x planet"));
        assertFalse(matches(query, "ruby x y planet"));
        assertFalse(matches(query, "planet ruby"));
    }

    public void testPositiveSlopOverlappingPathsUseTheBestMatchScore() throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 7);
        var planet = term("planet", 8, 14);
        for (var node : List.of(red, scarlet, planet)) {
            node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        }
        var builder = new AqpAdsabsQueryTreeBuilder();
        Query combined =
                builder.build(
                        processor(
                                        List.of(
                                                List.of(List.of(red), List.of(planet)),
                                                List.of(List.of(scarlet), List.of(planet))))
                                .process(new SlopQueryNode(analyzedPhrase(), 1)));

        var redPath = term("red", 0, 3);
        var redPlanet = term("planet", 8, 14);
        redPath.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        redPlanet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        Query redOnly =
                builder.build(
                        processor(List.of(List.of(List.of(redPath), List.of(redPlanet))))
                                .process(new SlopQueryNode(analyzedPhrase(), 1)));

        var scarletPath = term("scarlet", 0, 7);
        var scarletPlanet = term("planet", 8, 14);
        scarletPath.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        scarletPlanet.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        Query scarletOnly =
                builder.build(
                        processor(List.of(List.of(List.of(scarletPath), List.of(scarletPlanet))))
                                .process(new SlopQueryNode(analyzedPhrase(), 1)));

        String document = "red scarlet planet";
        assertEquals(
                Math.max(score(redOnly, document), score(scarletOnly, document)),
                score(combined, document),
                0.00001f);
    }

    private static MultiPhraseQueryNode analyzedPhrase() {
        var phrase = new MultiPhraseQueryNode();
        phrase.add(term("input", 0, 5));
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        return phrase;
    }

    private static FieldQueryNode term(String text, int begin, int end) {
        return new FieldQueryNode("title", text, begin, end);
    }

    private static SlopQueryNode exactPhrase(String first, String second) {
        var phrase = new MultiPhraseQueryNode();
        var firstTerm = term(first, 0, first.length());
        firstTerm.setPositionIncrement(0);
        var secondTerm = term(second, first.length() + 1, first.length() + 1 + second.length());
        secondTerm.setPositionIncrement(1);
        phrase.add(firstTerm);
        phrase.add(secondTerm);
        return new SlopQueryNode(phrase, 0);
    }

    private static SlopQueryNode exactPhraseWithGap(
            String first, String second, int missingPositions) {
        var phrase = new MultiPhraseQueryNode();
        var firstTerm = term(first, 0, first.length());
        firstTerm.setPositionIncrement(0);
        var secondTerm =
                term(
                        second,
                        first.length() + missingPositions + 1,
                        first.length() + missingPositions + 1 + second.length());
        secondTerm.setPositionIncrement(missingPositions + 1);
        phrase.add(firstTerm);
        phrase.add(secondTerm);
        return new SlopQueryNode(phrase, 0);
    }

    private static Query buildExtracted(MultiPhraseQueryNode phrase) throws QueryNodeException {
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);
        return new AqpAdsabsQueryTreeBuilder().build(processor.process(phrase));
    }

    private static Query query(QueryNode node) throws QueryNodeException {
        return new AqpExtendedLuceneQueryTreeBuilder().build(node);
    }

    private static Query queryWithFieldDefaultPositions(QueryNode node) throws QueryNodeException {
        var builder = new AqpExtendedLuceneQueryTreeBuilder();
        builder.setBuilder(AqpNearQueryNode.class, new FieldDefaultNearQueryBuilder());
        return builder.build(node);
    }

    private static boolean matches(Query query, String text) throws Exception {
        return score(query, text) > 0f;
    }

    private static float score(Query query, String text) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", text, analyzer);
            return index.search(query);
        }
    }

    private static ExtractionProcessor processor(List<List<List<QueryNode>>> paths) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
        var processor = new ExtractionProcessor(paths);
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static final class FieldDefaultNearQueryBuilder implements QueryBuilder {
        private static final int DEFAULT_FIELD_GAP = 2;

        @Override
        public Query build(QueryNode queryNode) throws QueryNodeException {
            var near = (AqpNearQueryNode) queryNode;
            List<SpanQuery> clauses = new java.util.ArrayList<>();
            for (QueryNode child : near.getChildren()) {
                Object built = child.getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID);
                if (built instanceof SpanQuery span) {
                    clauses.add(span);
                } else if (built instanceof TermQuery term) {
                    clauses.add(new SpanTermQuery(term.getTerm()));
                } else {
                    throw new IllegalArgumentException("Unsupported positional operand: " + built);
                }
            }

            int[] explicitGaps = (int[]) near.getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_GAPS);
            var builder = new SpanNearQuery.Builder(clauses.get(0).getField(), near.getInOrder());
            for (int i = 0; i < clauses.size(); i++) {
                int gap = explicitGaps == null ? (i == 0 ? 0 : DEFAULT_FIELD_GAP) : explicitGaps[i];
                if (gap > 0) {
                    builder.addGap(gap);
                }
                builder.addClause(clauses.get(i));
            }
            builder.setSlop(near.getSlop());
            return builder.build();
        }
    }

    private static final class ExtractionProcessor extends AqpPostAnalysisProcessor {
        private final List<List<List<QueryNode>>> paths;

        private ExtractionProcessor() {
            paths = null;
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
            setQueryConfigHandler(config);
        }

        private ExtractionProcessor(List<List<List<QueryNode>>> paths) {
            this.paths = paths;
        }

        @Override
        protected List<List<List<QueryNode>>> extractQueries(QueryNode node)
                throws QueryNodeException {
            return paths == null ? super.extractQueries(node) : paths;
        }
    }
}
