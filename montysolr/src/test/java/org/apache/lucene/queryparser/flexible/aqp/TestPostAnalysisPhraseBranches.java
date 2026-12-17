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
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpExtendedLuceneQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;

public class TestPostAnalysisPhraseBranches extends LuceneTestCase {
    public void testMultidimensionalBranchDoesNotAffectFollowingPlainBranch() throws Exception {
        var red = term("red", 0, 3);
        red.setPositionIncrement(0);
        var scarlet = term("scarlet", 0, 7);
        scarlet.setPositionIncrement(0);
        var planet = term("planet", 8, 14);
        planet.setPositionIncrement(1);
        var blue = term("blue", 0, 4);
        blue.setPositionIncrement(0);
        var star = term("star", 5, 9);
        star.setPositionIncrement(1);

        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(red, scarlet), List.of(planet)),
                        List.of(List.of(blue), List.of(star)));
        Query query =
                new AqpExtendedLuceneQueryTreeBuilder()
                        .build(processor(paths).process(analyzedPhrase()));

        assertTrue(query.toString(), query instanceof BooleanQuery);
        var branches = ((BooleanQuery) query).clauses();
        assertTrue(
                branches.toString(),
                branches.stream()
                        .map(BooleanClause::getQuery)
                        .anyMatch(MultiPhraseQuery.class::isInstance));
        assertTrue(
                branches.toString(),
                branches.stream()
                        .map(BooleanClause::getQuery)
                        .anyMatch(PhraseQuery.class::isInstance));
        assertTrue(matches(query, "scarlet planet"));
        assertTrue(matches(query, "blue star"));
        assertFalse(matches(query, "blue planet"));
    }

    public void testExtensionSlopIsAppliedToEveryFactoredAlternative() throws Exception {
        var red = term("red", 0, 3);
        var blue = term("blue", 0, 4);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        blue.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(red), List.of(alias("ruby", "giant"))),
                        List.of(List.of(blue), List.of(alias("cobalt", "planet"))));
        var processor = processor(paths);
        QueryNode joined = processor.process(analyzedPhrase());
        QueryNode extended = processor.applySlopExtension(new SlopQueryNode(joined, 1));
        Query query = new AqpExtendedLuceneQueryTreeBuilder().build(extended);

        assertTrue(matches(query, "red ruby giant"));
        assertTrue(matches(query, "red x ruby giant"));
        assertFalse(matches(query, "red x y ruby giant"));
        assertTrue(matches(query, "blue cobalt planet"));
        assertTrue(matches(query, "blue x cobalt planet"));
        assertFalse(matches(query, "blue x y cobalt planet"));
        assertFalse(matches(query, "red x cobalt planet"));
        assertFalse(matches(query, "blue x ruby giant"));
    }

    public void testExplicitSlopAppliesToSynonymPhraseBranches() throws Exception {
        var red = term("red", 0, 3);
        var scarlet = term("scarlet", 0, 7);
        var planet = term("planet", 8, 14);
        var ruby = term("ruby", 0, 4);
        var giant = term("giant", 5, 10);
        for (var node : List.of(red, scarlet, planet, ruby, giant)) {
            node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        }
        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(red, scarlet), List.of(planet)),
                        List.of(List.of(ruby), List.of(giant)));

        QueryNode result = processor(paths).process(new SlopQueryNode(analyzedPhrase(), 1));
        Query query = new AqpExtendedLuceneQueryTreeBuilder().build(result);

        assertTrue(matches(query, "red planet"));
        assertTrue(matches(query, "scarlet planet"));
        assertTrue(matches(query, "red x planet"));
        assertTrue(matches(query, "scarlet x planet"));
        assertFalse(matches(query, "red x y planet"));
        assertTrue(matches(query, "ruby x giant"));
        assertFalse(matches(query, "ruby x y giant"));
    }

    public void testTokenizedAnalyzerGraphKeepsAContractedEdgeIndependent() throws Exception {
        var phrase = new TokenizedPhraseQueryNode();
        var red = term("red", 0, 3);
        red.setPositionIncrement(0);
        var contracted = term("rg", 0, 9);
        contracted.setPositionIncrement(0);
        contracted.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var giant = term("giant", 4, 9);
        giant.setPositionIncrement(1);
        var star = term("star", 10, 14);
        star.setPositionIncrement(1);
        phrase.add(red);
        phrase.add(contracted);
        phrase.add(giant);
        phrase.add(star);
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query =
                new AqpExtendedLuceneQueryTreeBuilder()
                        .build(extractingProcessor().process(phrase));

        assertTrue(matches(query, "red giant star"));
        assertTrue(matches(query, "rg star"));
        assertFalse(matches(query, "rg giant star"));
        assertFalse(matches(query, "red star"));
    }

    public void testFactoredNearPathRetainsSlopForAnExtensionWrapper() throws Exception {
        var red = term("red", 0, 3);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        var ruby = term("ruby", 0, 4);
        ruby.setPositionIncrement(0);
        var giant = term("giant", 5, 10);
        giant.setPositionIncrement(1);
        var alias = new MultiPhraseQueryNode();
        alias.add(ruby);
        alias.add(giant);

        List<List<QueryNode>> path = List.of(List.<QueryNode>of(red), List.<QueryNode>of(alias));
        ExtractionProcessor processor = processor(List.of(path));
        QueryNode joined = processor.process(analyzedPhrase());
        assertTrue(joined instanceof AqpNearQueryNode);

        QueryNode extended = processor.applySlopExtension(new SlopQueryNode(joined, 1));
        Query query = new AqpExtendedLuceneQueryTreeBuilder().build(extended);

        assertTrue(matches(query, "red ruby giant"));
        assertTrue(matches(query, "red x ruby giant"));
        assertFalse(matches(query, "red x y ruby giant"));
        assertFalse(matches(query, "ruby giant red"));
    }

    public void testFactoredQueryKeyIsStableAcrossOrdersOfStackedAnalyzerTokens() throws Exception {
        Query canonical = factoredAliasesWithLeadingSynonyms(false);
        Query permuted = factoredAliasesWithLeadingSynonyms(true);

        assertEquals(
                "a permutation of the same alternatives should share the factored query key",
                canonical,
                permuted);
        assertTrue(matches(permuted, "red dwarf star"));
        assertTrue(matches(permuted, "scarlet giant moon"));
        assertFalse(matches(permuted, "red dwarf moon"));
    }

    private static Query factoredAliasesWithLeadingSynonyms(boolean reverseSecondStack)
            throws QueryNodeException {
        var red = term("red", 0, 3);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var scarlet = term("scarlet", 0, 3);
        var secondRed = term("red", 0, 3);
        secondRed.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var secondScarlet = term("scarlet", 0, 3);

        List<List<List<QueryNode>>> paths =
                List.of(
                        List.of(List.of(red, scarlet), List.of(alias("dwarf", "star"))),
                        List.of(
                                reverseSecondStack
                                        ? List.of(secondScarlet, secondRed)
                                        : List.of(secondRed, secondScarlet),
                                List.of(alias("giant", "moon"))));
        return new AqpExtendedLuceneQueryTreeBuilder()
                .build(processor(paths).process(analyzedPhrase()));
    }

    public void testFactoredDisjunctionPreservesSlopForAnAddedPhraseBranch() throws Exception {
        var red = term("red", 0, 3);
        var blue = term("blue", 0, 3);
        red.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        blue.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var processor =
                processor(
                        List.of(
                                List.of(List.of(red), List.of(term("planet", 4, 10))),
                                List.of(List.of(blue), List.of(term("planet", 4, 10)))));
        QueryNode factored = processor.process(analyzedPhrase());

        // An extension can append an ordinary phrase to a completed raw-position
        // disjunction and apply the user's slop to that additional branch.
        var extended =
                new SlopQueryNode(new AqpOrQueryNode(List.of(factored, alias("fog", "cloud"))), 1);
        Query query = new AqpAdsabsQueryTreeBuilder().build(processor.applySlopExtension(extended));

        assertTrue(matches(query, "red planet"));
        assertTrue(matches(query, "blue planet"));
        assertTrue(matches(query, "fog x cloud"));
        assertFalse(matches(query, "fog x y cloud"));
    }

    public void testSlopExtensionLeavesAStandaloneDisjunctOutsidePhraseBranches() throws Exception {
        var near = new AqpNearQueryNode(List.of(term("ruby", 0, 4), term("giant", 5, 10)), 0);
        near.setInOrder(true);
        near.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var disjunction = new AqpOrQueryNode(List.of(near, term("planet", 0, 6)));

        QueryNode rewritten =
                processor(List.of()).applySlopExtension(new SlopQueryNode(disjunction, 1));
        Query query = new AqpAdsabsQueryTreeBuilder().build(rewritten);

        assertTrue(matches(query, "ruby x giant"));
        assertTrue(matches(query, "planet"));
        assertFalse(matches(query, "ruby x y giant"));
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

    private static MultiPhraseQueryNode alias(String first, String second) {
        var phrase = new MultiPhraseQueryNode();
        var firstTerm = term(first, 0, first.length());
        firstTerm.setPositionIncrement(0);
        var secondTerm = term(second, first.length() + 1, first.length() + 1 + second.length());
        secondTerm.setPositionIncrement(1);
        phrase.add(firstTerm);
        phrase.add(secondTerm);
        return phrase;
    }

    private static boolean matches(Query query, String text) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", text, analyzer);
            return index.search(query) > 0f;
        }
    }

    private static ExtractionProcessor processor(List<List<List<QueryNode>>> paths) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
        var processor = new ExtractionProcessor(paths);
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static ExtractionProcessor extractingProcessor() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
        var processor = new ExtractionProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static final class ExtractionProcessor extends AqpPostAnalysisProcessor {
        private final List<List<List<QueryNode>>> paths;

        private ExtractionProcessor() {
            paths = null;
        }

        private ExtractionProcessor(List<List<List<QueryNode>>> paths) {
            this.paths = paths;
        }

        @Override
        protected List<List<List<QueryNode>>> extractQueries(QueryNode node)
                throws QueryNodeException {
            return paths == null ? super.extractQueries(node) : paths;
        }

        private QueryNode applySlopExtension(QueryNode node) throws QueryNodeException {
            return postProcessNode(node);
        }
    }
}
