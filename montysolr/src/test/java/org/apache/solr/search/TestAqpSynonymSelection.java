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
package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpChangeRewriteMethodProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpFuzzyModifierProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.builders.PrefixWildcardQueryNodeBuilder;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode;
import org.apache.lucene.queryparser.flexible.standard.processors.MultiTermRewriteMethodProcessor;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.SolrException;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.List;
import java.util.Map;

public class TestAqpSynonymSelection extends SolrTestCaseJ4 {
    private static final String FIELD = "keyword_facet";
    private static final String COMMON = "syn::common";
    private static final String RARE = "syn::rare";
    private static final String RARE_TIE = "syn::faux";
    private static final String COMMON_TIE = "syn::parcel";
    private static final String LONG_RARE = "syn::rare expansion";
    private static final String SPACE_PREFIXED_ALIAS = " padded";
    private static final String LITERAL = "literalterm";

    @BeforeClass
    public static void indexDifferentSynonymFrequencies() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig.xml", conf + "schema.xml");
        assertU(
                adoc(
                        "id",
                        "1",
                        "bibcode",
                        "synonym-frequencies-1",
                        FIELD,
                        COMMON,
                        FIELD,
                        RARE,
                        FIELD,
                        RARE_TIE,
                        FIELD,
                        COMMON_TIE,
                        FIELD,
                        LONG_RARE,
                        FIELD,
                        LITERAL,
                        FIELD,
                        SPACE_PREFIXED_ALIAS));
        assertU(
                adoc(
                        "id",
                        "2",
                        "bibcode",
                        "synonym-frequencies-2",
                        FIELD,
                        COMMON,
                        FIELD,
                        COMMON_TIE,
                        FIELD,
                        LITERAL));
        assertU(
                adoc(
                        "id",
                        "3",
                        "bibcode",
                        "synonym-frequencies-3",
                        FIELD,
                        COMMON,
                        FIELD,
                        COMMON_TIE,
                        FIELD,
                        LITERAL));
        assertU(adoc("id", "4", "bibcode", "synonym-frequencies-4", FIELD, LITERAL));
        assertU(commit("waitSearcher", "true"));
    }

    public void testShortInputChoosesTheMostFrequentEligibleSynonym() throws Exception {
        FieldQueryNode literal = term(LITERAL, 10, 12);
        literal.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "ALPHANUM");
        FieldQueryNode selected = select(term(RARE, 10, 12), literal, term(COMMON, 10, 12));
        assertEquals(COMMON, selected.getTextAsString());
    }

    public void testLongInputChoosesTheLongerSynonymWhenTheLowestFrequenciesTie() throws Exception {
        FieldQueryNode selected =
                select(term(RARE, 10, 42), term(LONG_RARE, 10, 42), term(COMMON, 10, 42));
        assertEquals(LONG_RARE, selected.getTextAsString());
    }

    public void testRatioAtTheSlackBoundarySelectsTheShorterTokenStrategy() throws Exception {
        FieldQueryNode selected =
                select(term(COMMON, 0, 6), term(RARE, 0, 5), term("syn::alpha", 0, 6));
        assertEquals(RARE, selected.getTextAsString());
    }

    public void testEqualLengthRareFrequencyTieKeepsTheFirstSynonym() throws Exception {
        FieldQueryNode selected = select(term(RARE, 10, 42), term(RARE_TIE, 10, 42));
        assertEquals(RARE, selected.getTextAsString());
    }

    public void testEqualLengthCommonFrequencyTieKeepsTheFirstSynonym() throws Exception {
        FieldQueryNode selected = select(term(COMMON, 0, 2), term(COMMON_TIE, 0, 2));
        assertEquals(COMMON, selected.getTextAsString());
    }

    public void testMostFrequentTieChoosesTheShorterSynonymEvenWhenItComesSecond()
            throws Exception {
        FieldQueryNode selected = select(term(LONG_RARE, 0, 1), term(RARE, 0, 1));
        assertEquals(RARE, selected.getTextAsString());
    }

    public void testNoIndexedExpansionFallsBackToTheLongestAvailableTerm() throws Exception {
        String longest = "syn::unindexed longer form";
        FieldQueryNode selected = select(term("syn::unindexed", 10, 12), term(longest, 10, 12));
        assertEquals(longest, selected.getTextAsString());
    }

    public void testLongestFallbackKeepsTheFirstOfEqualLengthUnindexedSynonyms() throws Exception {
        FieldQueryNode selected =
                select(term("syn::unknowna", 0, 20), term("syn::unknownb", 0, 20));
        assertEquals("syn::unknowna", selected.getTextAsString());
    }

    public void testInputWidthsResolveAnUndecidedFrequencyChoice() throws Exception {
        FieldQueryNode selected = select(term(RARE, 0, 4), term(COMMON, 0, 6));
        assertEquals(COMMON, selected.getTextAsString());
    }

    public void testUnknownTermsCompareSourceWidthRatherThanAbsoluteOffsets() throws Exception {
        FieldQueryNode selected =
                select(term("syn::ghost", 19, 25), term("syn::ghost growth", 19, 25));
        assertEquals("syn::ghost", selected.getTextAsString());
    }

    public void testUnknownTermsPreferALongerSynonymWhenItsWidthIsCloser() throws Exception {
        FieldQueryNode selected = select(term("syn::abcd", 19, 26), term("syn::abcdefgh", 19, 26));
        assertEquals("syn::abcdefgh", selected.getTextAsString());
    }

    public void testEquidistantUnknownTermsKeepTheFirstSynonym() throws Exception {
        FieldQueryNode selected = select(term("syn::abcd", 0, 6), term("syn::abcdefgh", 0, 6));
        assertEquals("syn::abcd", selected.getTextAsString());
    }

    public void testFrequencyCandidatesEquidistantFromAverageUseClosestInputWidth()
            throws Exception {
        FieldQueryNode selected =
                select(
                        term(RARE, 0, 5),
                        term(COMMON, 0, 5),
                        term("syn::abcdefghijklmnopqrst", 0, 20));
        assertEquals("syn::abcdefghijklmnopqrst", selected.getTextAsString());
    }

    public void testUnequalAverageDistancesChooseTheLessFrequentLongerSynonym() throws Exception {
        FieldQueryNode selected =
                select(term(COMMON, 0, 6), term(RARE, 0, 6), term(LONG_RARE, 0, 6));

        assertEquals(LONG_RARE, selected.getTextAsString());
    }

    public void testWidthOneDoesNotCreateAMultiTokenWidthHint() throws Exception {
        FieldQueryNode rare = term(RARE, 0, 2);
        rare.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 1);

        FieldQueryNode selected = select(term(COMMON, 0, 2), rare);

        assertEquals(COMMON, selected.getTextAsString());
        assertNull(selected.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
    }

    public void testSelectedSynonymInheritsWidthOnlyFromTheSameSourceSpan() throws Exception {
        FieldQueryNode sameSpan = term(RARE, 10, 12);
        sameSpan.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 3);
        FieldQueryNode differentSpan = term(LONG_RARE, 11, 13);
        differentSpan.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 9);
        FieldQueryNode selected = select(sameSpan, differentSpan, term(COMMON, 10, 12));
        assertEquals(COMMON, selected.getTextAsString());
        assertEquals(3, selected.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
    }

    public void testZeroWidthSourceSpanStillTransfersItsMultiTokenWidth() throws Exception {
        FieldQueryNode common = term(COMMON, 0, 0);
        common.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 2);
        FieldQueryNode rare = term(RARE, 0, 0);
        rare.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 5);

        FieldQueryNode selected = select(common, rare);

        assertEquals(COMMON, selected.getTextAsString());
        assertEquals(5, selected.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
    }

    public void testPositiveWidthSourceSpanStartingAtZeroTransfersItsMultiTokenWidth()
            throws Exception {
        FieldQueryNode common = term(COMMON, 0, 1);
        common.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 2);
        FieldQueryNode rare = term(RARE, 0, 1);
        rare.setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 5);

        FieldQueryNode selected = select(common, rare);

        assertEquals(COMMON, selected.getTextAsString());
        assertEquals(5, selected.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
    }

    public void testSingleWordSynonymsKeepSeparateLiteralAndExpandedPhrasePaths() throws Exception {
        try (SolrQueryRequest request = req()) {
            var source = stackedPhrase(COMMON);
            QueryNode alternatives =
                    processor(request, Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                            .process(source);

            assertTrue(alternatives instanceof AqpOrQueryNode);
            assertEquals(2, alternatives.getChildren().size());
            assertPhrasePath(alternatives.getChildren().get(0), LITERAL);
            assertPhrasePath(alternatives.getChildren().get(1), COMMON);
            var expandedTail =
                    (FieldQueryNode) alternatives.getChildren().get(1).getChildren().get(1);
            assertEquals("Tail", expandedTail.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
        }
    }

    public void testMultiwordSynonymDoesNotCreateAnIndependentLiteralPhrasePath() throws Exception {
        try (SolrQueryRequest request = req()) {
            QueryNode result =
                    processor(request, Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                            .process(stackedPhrase(LONG_RARE));

            assertPhrasePath(result, LONG_RARE);
        }
    }

    public void testSpaceAtTheStartOfASynonymStillUsesTheExpandedPhrasePath() throws Exception {
        try (SolrQueryRequest request = req()) {
            // The string field stores the space as part of the indexed term.
            QueryNode result =
                    processor(request, Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                            .process(stackedPhrase(SPACE_PREFIXED_ALIAS));

            assertPhrasePath(result, SPACE_PREFIXED_ALIAS);
        }
    }

    public void testMultiPhraseRewriteRejectsAnUndefinedSchemaField() {
        var phrase = stackedPhrase(COMMON);
        String field = "missing_rewrite_field";
        for (QueryNode term : phrase.getChildren()) {
            ((FieldQueryNode) term).setField(field);
        }
        try (SolrQueryRequest request = req()) {
            SolrException error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    processor(
                                                    request,
                                                    Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                                            .process(phrase));
            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("undefined field " + field));
        }
    }

    public void testOnlyTokenAtAPositionIsKeptEvenWhenAnalysisMarksItAsASynonym() throws Exception {
        var source = stackedPhrase(COMMON);
        source.getChildren()
                .getLast()
                .setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
        try (SolrQueryRequest request = req()) {
            QueryNode alternatives =
                    processor(request, Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                            .process(source);

            assertEquals(2, alternatives.getChildren().size());
            assertPhrasePath(alternatives.getChildren().get(0), LITERAL);
            assertPhrasePath(alternatives.getChildren().get(1), COMMON);
        }
    }

    public void testSingleAlternativeAtEachPositionDoesNotRequireAnIndexForMultiwordSynonyms()
            throws Exception {
        var source = new MultiPhraseQueryNode();
        var expanded = atPosition("alpha beta", 0);
        expanded.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
        source.add(expanded);
        source.add(atPosition("tail", 2));

        var rewrite = new AqpChangeRewriteMethodProcessor();
        var config = new AqpAdsabsQueryConfigHandler();
        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST);
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.multiphrase.keep_one", "SYNONYM"));
        rewrite.setQueryConfigHandler(config);

        QueryNode result = rewrite.process(source);
        List<FieldQueryNode> terms =
                result.getChildren().stream().map(FieldQueryNode.class::cast).toList();
        assertEquals(
                List.of("alpha beta", "tail"),
                terms.stream().map(FieldQueryNode::getTextAsString).toList());
        assertEquals(
                List.of(0, 2), terms.stream().map(FieldQueryNode::getPositionIncrement).toList());
    }

    public void testUnstackedPhrasePositionsKeepTheirGapWithoutConsultingAnIndex()
            throws Exception {
        var phrase = new MultiPhraseQueryNode();
        phrase.add(atPosition("red", 0));
        phrase.add(atPosition("planet", 2));

        var config = new AqpAdsabsQueryConfigHandler();
        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST);
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.multiphrase.keep_one", "SYNONYM"));
        var rewrite = new AqpChangeRewriteMethodProcessor();
        rewrite.setQueryConfigHandler(config);
        var query = new AqpAdsabsQueryTreeBuilder().build(rewrite.process(phrase));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var gapped = new MemoryIndex();
            gapped.addField("title", "red dusty planet", analyzer);
            var adjacent = new MemoryIndex();
            adjacent.addField("title", "red planet", analyzer);
            assertEquals(1, gapped.createSearcher().count(query));
            assertEquals(0, adjacent.createSearcher().count(query));
        }
    }

    public void testCustomPhraseBuilderCanDistinguishTokenizedAndLiteralFields() throws Exception {
        String expandedText = "spiral probe";
        try (SolrQueryRequest request = req();
                var tokens = new WhitespaceAnalyzer();
                var literal = new KeywordAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", expandedText, tokens);
            index.addField(FIELD, expandedText, literal);

            var builder = new AqpAdsabsQueryTreeBuilder();
            builder.setBuilder(
                    MultiPhraseQueryNode.class,
                    node -> {
                        var phrase = (MultiPhraseQueryNode) node;
                        var expansion = (FieldQueryNode) phrase.getChildren().getFirst();
                        String field = phrase.getField().toString();
                        String text = expansion.getTextAsString();
                        return Boolean.TRUE.equals(phrase.getTag("field.is.tokenized"))
                                ? new PhraseQuery(field, text.split(" "))
                                : new TermQuery(new Term(field, text));
                    });

            for (String field : List.of("title", FIELD)) {
                var node = new MultiPhraseQueryNode();
                var expansion = new FieldQueryNode(field, expandedText, 0, expandedText.length());
                expansion.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
                node.add(expansion);
                QueryNode rewritten =
                        processor(request, Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                                .process(node);

                assertTrue(
                        "custom query must match the indexed representation of " + field,
                        index.search(builder.build(rewritten)) > 0f);
            }
        }
    }

    public void testSynonymOnlyStackedPositionDoesNotCreateALiteralPhrasePath() throws Exception {
        var source = new MultiPhraseQueryNode();
        FieldQueryNode common = term(COMMON, 10, 16);
        common.setPositionIncrement(0);
        source.add(common);
        FieldQueryNode rare = term(RARE, 10, 16);
        rare.setPositionIncrement(0);
        source.add(rare);
        FieldQueryNode tail = term("tail", 20, 24);
        tail.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "ALPHANUM");
        tail.setPositionIncrement(2);
        source.add(tail);

        try (SolrQueryRequest request = req()) {
            QueryNode result =
                    processor(request, Map.of("aqp.multiphrase.keep_one", "SYNONYM"))
                            .process(source);

            assertTrue(result instanceof MultiPhraseQueryNode);
            List<FieldQueryNode> terms =
                    result.getChildren().stream().map(FieldQueryNode.class::cast).toList();
            assertEquals(2, terms.size());
            assertTrue(List.of(COMMON, RARE).contains(terms.get(0).getTextAsString()));
            assertEquals("tail", terms.get(1).getTextAsString());
            assertEquals(
                    List.of(0, 2),
                    terms.stream().map(FieldQueryNode::getPositionIncrement).toList());
        }
    }

    public void testIgnoredFieldRetainsStackedTermsWithoutMultiTokenProximityHints()
            throws Exception {
        var source = stackedPhrase(LONG_RARE);
        source.getChildren().get(1).setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 3);
        try (SolrQueryRequest request = req()) {
            QueryNode result =
                    processor(
                                    request,
                                    Map.of(
                                            "aqp.multiphrase.keep_one",
                                            "SYNONYM",
                                            "aqp.multiphrase.keep_one.ignore.fields",
                                            FIELD))
                            .process(source);

            assertTrue(result instanceof MultiPhraseQueryNode);
            List<QueryNode> terms = result.getChildren();
            assertEquals(
                    List.of(LITERAL, LONG_RARE, "tail"),
                    terms.stream()
                            .map(FieldQueryNode.class::cast)
                            .map(FieldQueryNode::getTextAsString)
                            .toList());
            assertEquals(
                    0, terms.get(1).getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
        }
    }

    private static MultiPhraseQueryNode stackedPhrase(String alias) {
        var phrase = new MultiPhraseQueryNode();
        FieldQueryNode literal = term(LITERAL, 10, 12);
        literal.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "ALPHANUM");
        literal.setPositionIncrement(0);
        phrase.add(literal);

        FieldQueryNode alternative = term(alias, 10, 12);
        alternative.setPositionIncrement(0);
        phrase.add(alternative);

        FieldQueryNode tail = term("tail", 15, 19);
        tail.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "ALPHANUM");
        tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "Tail");
        tail.setPositionIncrement(2);
        phrase.add(tail);
        return phrase;
    }

    private static void assertPhrasePath(QueryNode path, String first) {
        assertTrue(path instanceof MultiPhraseQueryNode);
        List<FieldQueryNode> terms =
                path.getChildren().stream().map(FieldQueryNode.class::cast).toList();
        assertEquals(
                List.of(first, "tail"),
                terms.stream().map(FieldQueryNode::getTextAsString).toList());
        assertEquals(
                List.of(0, 2), terms.stream().map(FieldQueryNode::getPositionIncrement).toList());
    }

    public void testCompactionDropsOnlyExactAlternativesWithTheSamePositions() throws Exception {
        var covering = new MultiPhraseQueryNode();
        covering.add(atPosition("alpha", 0));
        covering.add(atPosition("alias", 0));
        covering.add(atPosition("beta", 1));
        QueryNode result =
                processor(null, Map.of())
                        .process(
                                synonyms(
                                        List.of(
                                                exact(covering),
                                                exact(phrase(1)),
                                                exact(phrase(2)))));

        List<QueryNode> branches = result.getChildren();
        assertEquals(2, branches.size());
        assertTrue(((SlopQueryNode) branches.get(0)).getChild() instanceof MultiPhraseQueryNode);
        QueryNode gapped = ((SlopQueryNode) branches.get(1)).getChild();
        assertEquals(2, ((FieldQueryNode) gapped.getChildren().get(1)).getPositionIncrement());
    }

    public void testDistinctExactPhraseAlternativesAreNotDetachedDuringCompaction()
            throws Exception {
        class TrackedPhrase extends SlopQueryNode {
            private boolean detached;

            TrackedPhrase(int lastPosition) {
                super(phrase(lastPosition), 0);
                setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
            }

            @Override
            public void removeFromParent() {
                detached |= getParent() != null;
                super.removeFromParent();
            }
        }

        var adjacent = new TrackedPhrase(1);
        var gapped = new TrackedPhrase(2);
        var alternatives = synonyms(List.of(adjacent, gapped));
        adjacent.detached = false;
        gapped.detached = false;

        var rewrite =
                new AqpChangeRewriteMethodProcessor() {
                    @Override
                    public QueryNode postProcessNode(QueryNode node) throws QueryNodeException {
                        return super.postProcessNode(node);
                    }
                };
        rewrite.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());
        assertEquals(
                List.of(adjacent, gapped), rewrite.postProcessNode(alternatives).getChildren());
        assertFalse(
                "compaction detached the adjacent phrase without removing it", adjacent.detached);
        assertFalse("compaction detached the gapped phrase without removing it", gapped.detached);
    }

    public void testTwoExactPhraseAlternativesCompactWhenOneCoversDistinctTerms() throws Exception {
        QueryNode result =
                processor(null, Map.of())
                        .process(
                                synonyms(
                                        List.of(
                                                exact(stackedPhraseCoveringDistinctTerms()),
                                                exact(phraseWithTerms("alias", "gamma")))));

        assertEquals(1, result.getChildren().size());
        assertTrue(
                ((SlopQueryNode) result.getChildren().get(0)).getChild()
                        instanceof MultiPhraseQueryNode);
    }

    public void testExactSynonymCanBeAPrefixOfAnotherWithoutLosingTheShortMatch() throws Exception {
        var prefix = exact(phraseWithTerms("alpha", "beta"));
        var longer = new MultiPhraseQueryNode();
        longer.add(atPosition("alpha", 0));
        longer.add(atPosition("beta", 1));
        longer.add(atPosition("gamma", 2));

        var query =
                new AqpAdsabsQueryTreeBuilder()
                        .build(
                                processor(null, Map.of())
                                        .process(synonyms(List.of(prefix, exact(longer)))));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var prefixOnly = new MemoryIndex();
            prefixOnly.addField("title", "alpha beta", analyzer);
            var complete = new MemoryIndex();
            complete.addField("title", "alpha beta gamma", analyzer);
            var interrupted = new MemoryIndex();
            interrupted.addField("title", "alpha unrelated beta gamma", analyzer);

            assertEquals(1, prefixOnly.createSearcher().count(query));
            assertEquals(1, complete.createSearcher().count(query));
            assertEquals(0, interrupted.createSearcher().count(query));
        }
    }

    public void testCompactionChecksEveryAlternativeAtAStackedPosition() throws Exception {
        var narrower = new MultiPhraseQueryNode();
        narrower.add(atPosition("alpha", 0));
        narrower.add(atPosition("alias", 0));
        narrower.add(atPosition("beta", 1));
        QueryNode result =
                processor(null, Map.of())
                        .process(
                                synonyms(
                                        List.of(
                                                exact(stackedPhraseCoveringDistinctTerms()),
                                                exact(narrower))));

        assertEquals(1, result.getChildren().size());
        var retained = (SlopQueryNode) result.getChildren().getFirst();
        assertEquals(
                List.of("alpha", "alias", "beta", "gamma"),
                retained.getChild().getChildren().stream()
                        .map(FieldQueryNode.class::cast)
                        .map(FieldQueryNode::getTextAsString)
                        .toList());
    }

    public void testCompactionDoesNotTreatAnUnorderedNearAlternativeAsAnExactPhrase()
            throws Exception {
        var near = new AqpNearQueryNode(List.of(atPosition("alpha", 0), atPosition("beta", 1)), 2);
        QueryNode result =
                processor(null, Map.of()).process(synonyms(List.of(exact(phrase(1)), exact(near))));

        assertEquals(2, result.getChildren().size());
        var preserved = (SlopQueryNode) result.getChildren().get(1);
        assertEquals(Integer.valueOf(2), ((AqpNearQueryNode) preserved.getChild()).getSlop());
    }

    public void testNestedCompactionRemovesCoveredBranchesAndEmptyGroups() throws Exception {
        QueryNode retainedNested =
                synonyms(
                        List.of(
                                exact(phraseWithTerms("alias", "gamma")),
                                new SlopQueryNode(phrase(1), 0)));
        QueryNode emptiedNested = synonyms(List.of(exact(phrase(1))));
        QueryNode result =
                processor(null, Map.of())
                        .process(
                                synonyms(
                                        List.of(
                                                exact(stackedPhraseCoveringDistinctTerms()),
                                                retainedNested,
                                                emptiedNested)));

        assertEquals(2, result.getChildren().size());
        assertTrue(result.getChildren().get(1) instanceof AqpOrQueryNode);
        List<QueryNode> remaining = result.getChildren().get(1).getChildren();
        assertEquals(1, remaining.size());
        assertTrue(remaining.get(0) instanceof SlopQueryNode);
        assertNull(remaining.get(0).getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH));
    }

    public void testPhraseWithAnExtraPositionDoesNotCoverItsShorterPrefix() throws Exception {
        MultiPhraseQueryNode longer = stackedPhraseCoveringDistinctTerms();
        longer.add(atPosition("extra", 2));
        QueryNode result =
                processor(null, Map.of())
                        .process(
                                synonyms(
                                        List.of(
                                                exact(longer),
                                                exact(phraseWithTerms("alias", "gamma")))));

        assertEquals(2, result.getChildren().size());
    }

    public void testSamePositionSynonymSelectionDoesNotDropThePhraseAlternative() throws Exception {
        try (SolrQueryRequest request = req()) {
            var phraseAlternative = new SlopQueryNode(phraseWithTerms("literal", "path"), 2);
            var root =
                    synonyms(List.of(term(RARE, 10, 12), phraseAlternative, term(COMMON, 10, 12)));
            var result =
                    processor(
                                    request,
                                    Map.of(
                                            "aqp.multiphrase.fields",
                                            FIELD,
                                            "aqp.multiphrase.keep_one",
                                            "SYNONYM"))
                            .process(root);

            assertEquals(2, result.getChildren().size());
            assertEquals(
                    COMMON, ((FieldQueryNode) result.getChildren().getFirst()).getTextAsString());
            var preserved = (SlopQueryNode) result.getChildren().get(1);
            assertEquals(2, preserved.getValue());
            assertEquals(
                    List.of("literal", "path"),
                    preserved.getChild().getChildren().stream()
                            .map(FieldQueryNode.class::cast)
                            .map(FieldQueryNode::getTextAsString)
                            .toList());
        }
    }

    public void testExplicitSlopAppliesToEachSynonymAlternative() throws Exception {
        SlopQueryNode source = new SlopQueryNode(synonyms(List.of(phrase(1), phrase(2))), 3);
        source.setTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP, true);
        QueryNode result = processor(null, Map.of()).process(source);

        assertEquals(Boolean.TRUE, result.getTag(AqpQueryTreeBuilder.SYNONYMS));
        assertEquals(2, result.getChildren().size());
        for (QueryNode branch : result.getChildren()) {
            assertEquals(3, ((SlopQueryNode) branch).getValue());
            assertEquals(Boolean.TRUE, branch.getTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP));
        }
    }

    public void testCompactionPreservesPhrasesOutsideRawExactPaths() throws Exception {
        SlopQueryNode nonRawExact = new SlopQueryNode(phrase(1), 0);
        SlopQueryNode sloppy = new SlopQueryNode(phrase(1), 1);
        sloppy.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        QueryNode result =
                processor(null, Map.of())
                        .process(synonyms(List.of(exact(phrase(1)), nonRawExact, sloppy)));

        assertEquals(3, result.getChildren().size());
        assertNull(
                result.getChildren().get(1).getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH));
        assertEquals(1, ((SlopQueryNode) result.getChildren().get(2)).getValue());
    }

    public void testUnknownPrefixRewritePolicyIsRejected() throws Exception {
        PrefixWildcardQueryNode node = new PrefixWildcardQueryNode("title", "probe*", 0, 6);
        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                processor(null, Map.of("aqp.qprefix.scoring.title", "unsupported"))
                                        .process(node));
        assertTrue(error.getMessage(), error.getMessage().contains("Unknown rewrite method"));
    }

    public void testPrefixRewritePoliciesOverrideAnInheritedScoringMethod() throws Exception {
        var modes =
                Map.of(
                        "constant", MultiTermQuery.CONSTANT_SCORE_BLENDED_REWRITE.getClass(),
                        "constant_boolean",
                                MultiTermQuery.CONSTANT_SCORE_BOOLEAN_REWRITE.getClass(),
                        "topterms", MultiTermQuery.TopTermsScoringBooleanQueryRewrite.class,
                        "topterms_blended", MultiTermQuery.TopTermsBlendedFreqScoringRewrite.class,
                        "topterms_boosted",
                                MultiTermQuery.TopTermsBoostOnlyBooleanQueryRewrite.class);
        for (var mode : modes.entrySet()) {
            var node = new PrefixWildcardQueryNode("title", "probe*", 0, 6);
            node.setTag(
                    MultiTermRewriteMethodProcessor.TAG_ID, MultiTermQuery.SCORING_BOOLEAN_REWRITE);
            QueryNode rewritten =
                    processor(null, Map.of("aqp.qprefix.scoring.title", mode.getKey()))
                            .process(node);
            PrefixQuery query = new PrefixWildcardQueryNodeBuilder().build(rewritten);
            assertEquals(mode.getKey(), mode.getValue(), query.getRewriteMethod().getClass());
        }
    }

    private static FieldQueryNode select(FieldQueryNode... alternatives) throws Exception {
        try (SolrQueryRequest request = req()) {
            AqpChangeRewriteMethodProcessor processor =
                    processor(
                            request,
                            Map.of(
                                    "aqp.multiphrase.fields",
                                    FIELD,
                                    "aqp.multiphrase.keep_one",
                                    "SYNONYM"));
            QueryNode result = processor.process(synonyms(List.of(alternatives)));
            assertEquals(1, result.getChildren().size());
            return (FieldQueryNode) result.getChildren().get(0);
        }
    }

    private static AqpChangeRewriteMethodProcessor processor(
            SolrQueryRequest request, Map<String, String> options) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, options);
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(request);
        var processor = new AqpChangeRewriteMethodProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static AqpOrQueryNode synonyms(List<QueryNode> alternatives) {
        var node = new AqpOrQueryNode(alternatives);
        node.setTag(AqpQueryTreeBuilder.SYNONYMS, true);
        return node;
    }

    private static FieldQueryNode term(String text, int begin, int end) {
        var node = new FieldQueryNode(FIELD, text, begin, end);
        node.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
        return node;
    }

    private static TokenizedPhraseQueryNode phrase(int lastPosition) {
        var phrase = new TokenizedPhraseQueryNode();
        phrase.add(atPosition("alpha", 0));
        phrase.add(atPosition("beta", lastPosition));
        return phrase;
    }

    private static TokenizedPhraseQueryNode phraseWithTerms(String first, String second) {
        var phrase = new TokenizedPhraseQueryNode();
        phrase.add(atPosition(first, 0));
        phrase.add(atPosition(second, 1));
        return phrase;
    }

    private static MultiPhraseQueryNode stackedPhraseCoveringDistinctTerms() {
        var phrase = new MultiPhraseQueryNode();
        phrase.add(atPosition("alpha", 0));
        phrase.add(atPosition("alias", 0));
        phrase.add(atPosition("beta", 1));
        phrase.add(atPosition("gamma", 1));
        return phrase;
    }

    private static FieldQueryNode atPosition(String text, int position) {
        var node = new FieldQueryNode("title", text, 0, text.length());
        node.setPositionIncrement(position);
        return node;
    }

    private static SlopQueryNode exact(QueryNode phrase) {
        var node = new SlopQueryNode(phrase, 0);
        node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        return node;
    }
}
