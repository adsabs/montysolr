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
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpMultiPhraseQueryNodeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpNearQueryNodeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpSlopQueryNodeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpConstantQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpFuzzyModifierProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQFUNCProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQPHRASEProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpShortYearRangeProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TermRangeQuery;

import java.util.List;
import java.util.Map.Entry;

public class TestAqpQueryBuilderSurvivors extends AqpTestAbstractCase {

    @Override
    public void setUp() throws Exception {
        setGrammarName("ADS");
        super.setUp();
    }

    @Override
    public AqpQueryParser getParser() throws Exception {
        AqpAdsabsQueryConfigHandler config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);
        AqpSyntaxParser syntax = new AqpSyntaxParserLoadableImpl().initializeGrammar(grammarName);
        AqpAdsabsNodeProcessorPipeline processor = new AqpAdsabsNodeProcessorPipeline(config);
        AqpAdsabsQueryTreeBuilder builder = new AqpAdsabsQueryTreeBuilder();
        AqpQueryParser parser = new AqpAdsabsQueryParser(config, syntax, processor, builder);
        for (Entry<String, String> entry : parserArgs.entrySet()) {
            parser.setNamedParameter(entry.getKey(), entry.getValue());
        }
        parser.setDebug(debugParser);
        return parser;
    }

    public void testAbbreviatedUpperYearCanCrossCenturyButOtherFieldsStayTerms() throws Exception {
        assertQueryEquals("year:1880-921", null, "year:[1880 TO 1921]", TermRangeQuery.class);
        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            assertQueryEquals("title:1880-921", analyzer, "title:1880-921", TermQuery.class);
        }
    }

    public void testAbbreviatedYearRangeAllowsEqualEndpoints() throws Exception {
        assertQueryEquals("year:1920-20", null, "year:[1920 TO 1920]", TermRangeQuery.class);
    }

    public void testQuotedAbbreviatedYearRangePreservesTheSourceBounds() throws Exception {
        String input = "title:alpha AND year:\"1880-921\"";
        QueryNode syntax = new ADSSyntaxParser().parse(input, "");
        AqpShortYearRangeProcessor processor = new AqpShortYearRangeProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        TermRangeQueryNode range = findRange(processor.process(syntax));
        assertNotNull(range);
        int lower = input.indexOf("1880");
        int separator = input.indexOf('-');
        assertEquals("1880", range.getLowerBound().getTextAsString());
        assertEquals(lower, range.getLowerBound().getBegin());
        assertEquals(separator, range.getLowerBound().getEnd());
        assertEquals("1921", range.getUpperBound().getTextAsString());
        assertEquals(separator + 1, range.getUpperBound().getBegin());
        assertEquals(input.length() - 1, range.getUpperBound().getEnd());
    }

    public void testShortYearRewriteLeavesAnUnwrappedTermAlone() throws Exception {
        var parser = new ADSSyntaxParser();
        var terminal =
                (AqpANTLRNode) AqpQProcessor.getTerminalNode(parser.parse("placeholder", ""));
        terminal.setTokenLabel("QNORMAL");

        assertRewritesYearBeside(terminal);
        assertEquals("placeholder", terminal.getTokenInput());
    }

    public void testShortYearRewriteSkipsAPlaceholderWithoutSourceText() throws Exception {
        QueryNode placeholder = new ADSSyntaxParser().parse("title:\"placeholder\"", "");
        var terminal = (AqpANTLRNode) AqpQProcessor.getTerminalNode(placeholder);
        terminal.setTokenInput(null);

        assertRewritesYearBeside(placeholder);
        assertNull(terminal.getTokenInput());
    }

    public void testFunctionSyntaxReportsAnAbsentBuilderRegistry() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG);
        var processor = new AqpQFUNCProcessor();
        processor.setQueryConfigHandler(config);

        var ast = new ADSSyntaxParser().parse("pos(author:smith,1)", "");
        var error = expectThrows(QueryNodeException.class, () -> processor.process(ast));
        assertEquals("Invalid configuration", error.getMessageObject().getKey());
        assertEquals(
                "Missing FunctionQueryBuilder provider",
                error.getMessageObject().getArguments()[0]);
    }

    public void testFunctionDelimiterDoesNotSplitAnExactFieldValue() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .addProvider(
                        (name, source, configuration) ->
                                name.equals("capture")
                                        ? node -> {
                                            var arguments =
                                                    ((AqpFunctionQueryNode) node).getFuncValues();
                                            var query = new BooleanQuery.Builder();
                                            for (var argument : arguments) {
                                                query.add(
                                                        new TermQuery(
                                                                new Term(
                                                                        "argument",
                                                                        argument.value.trim())),
                                                        BooleanClause.Occur.MUST);
                                            }
                                            return query.build();
                                        }
                                        : null);
        var processor = new AqpQFUNCProcessor();
        processor.setQueryConfigHandler(config);

        var ast = (AqpANTLRNode) new ADSSyntaxParser().parse("capture(author:=,, omega)", "");
        var function = processor.createQNode(ast.findChild("QFUNC"));
        var actual = new AqpAdsabsQueryTreeBuilder().build(function);
        var expected =
                new BooleanQuery.Builder()
                        .add(
                                new TermQuery(new Term("argument", "author:=,")),
                                BooleanClause.Occur.MUST)
                        .add(new TermQuery(new Term("argument", "omega")), BooleanClause.Occur.MUST)
                        .build();
        assertEquals(expected, actual);
    }

    public void testLegacyFunctionBodyWithoutASourceClosingTokenStillSuppliesBothArguments()
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .setBuilder(
                        "capture",
                        node -> {
                            var arguments = ((AqpFunctionQueryNode) node).getFuncValues();
                            var query = new BooleanQuery.Builder();
                            for (var argument : arguments) {
                                query.add(
                                        new TermQuery(new Term("argument", argument.value)),
                                        BooleanClause.Occur.MUST);
                            }
                            return query.build();
                        });
        var processor = new AqpQFUNCProcessor();
        processor.setQueryConfigHandler(config);
        var ast = (AqpANTLRNode) new ADSSyntaxParser().parse("capture(alpha, beta)", "");
        var call = ast.findChild("QFUNC");
        var children = call.getChildren();
        call.set(children.subList(0, children.size() - 1));

        var expected =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("argument", "alpha")), BooleanClause.Occur.MUST)
                        .add(new TermQuery(new Term("argument", "beta")), BooleanClause.Occur.MUST)
                        .build();
        assertEquals(expected, new AqpAdsabsQueryTreeBuilder().build(processor.createQNode(call)));
    }

    public void testQuotedPhraseOffsetsExcludeDelimitersAndKeepEscapedSourceText()
            throws Exception {
        String input = "\"alpha\\\"beta gamma\"";
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_FIELD, "title");
        var processor = new AqpQPHRASEProcessor();
        processor.setQueryConfigHandler(config);

        QueryNode processed = processor.process(new ADSSyntaxParser().parse(input, ""));
        QuotedFieldQueryNode phrase = findQuotedPhrase(processed);

        assertNotNull(phrase);
        assertEquals("title", phrase.getFieldAsString());
        assertEquals("alpha\"beta gamma", phrase.getTextAsString());
        assertEquals(1, phrase.getBegin());
        assertEquals(input.length() - 2, phrase.getEnd());
        assertEquals(
                "alpha\\\"beta gamma", input.substring(phrase.getBegin(), phrase.getEnd() + 1));
    }

    private static QuotedFieldQueryNode findQuotedPhrase(QueryNode node) {
        if (node instanceof QuotedFieldQueryNode phrase) {
            return phrase;
        }
        if (node.getChildren() != null) {
            for (QueryNode child : node.getChildren()) {
                QuotedFieldQueryNode phrase = findQuotedPhrase(child);
                if (phrase != null) {
                    return phrase;
                }
            }
        }
        return null;
    }

    private static void assertRewritesYearBeside(QueryNode untouched) throws Exception {
        QueryNode year = new ADSSyntaxParser().parse("year:\"1880-921\"", "");
        var processor = new AqpShortYearRangeProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        QueryNode rewritten = processor.process(new BooleanQueryNode(List.of(untouched, year)));
        assertSame(untouched, rewritten.getChildren().getFirst());
        var range = findRange(rewritten.getChildren().getLast());
        assertNotNull(range);
        assertEquals("1880", range.getLowerBound().getTextAsString());
        assertEquals("1921", range.getUpperBound().getTextAsString());
    }

    public void testImplicitSlopCompensatesForAnalyzerPositionGap() throws Exception {
        PhraseQuery query = (PhraseQuery) new AqpSlopQueryNodeBuilder().build(slopNode(0));
        assertArrayEquals(new int[] {0, 1}, query.getPositions());
        assertEquals(2, query.getSlop());
    }

    public void testExplicitZeroSlopPreservesAnalyzerPositions() throws Exception {
        SlopQueryNode node = slopNode(0);
        node.setTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP, true);
        PhraseQuery query = (PhraseQuery) new AqpSlopQueryNodeBuilder().build(node);
        assertArrayEquals(new int[] {0, 3}, query.getPositions());
        assertEquals(0, query.getSlop());
    }

    public void testExactGraphPathKeepsPositionsWithRequestedSlop() throws Exception {
        SlopQueryNode node = slopNode(1);
        node.getChild().setTag(AqpPostAnalysisProcessor.EXACT_GRAPH_PATH, true);
        PhraseQuery query = (PhraseQuery) new AqpSlopQueryNodeBuilder().build(node);
        assertArrayEquals(new int[] {0, 3}, query.getPositions());
        assertEquals(1, query.getSlop());
    }

    public void testExactGraphMarkerOnSlopWrapperPreservesThePhrasePositions() throws Exception {
        SlopQueryNode node = slopNode(2);
        node.setTag(AqpPostAnalysisProcessor.EXACT_GRAPH_PATH, true);

        PhraseQuery phrase = (PhraseQuery) new AqpSlopQueryNodeBuilder().build(node);
        assertEquals(2, phrase.getSlop());
        assertArrayEquals(new int[] {0, 3}, phrase.getPositions());
    }

    public void testImplicitMultiPhraseSlopKeepsAlternativesAndPositions() throws Exception {
        SlopQueryNode branch = multiPhraseNode(0);
        branch.getChild()
                .getChildren()
                .getFirst()
                .setTag(AqpPostAnalysisProcessor.QUERY_BRANCH_SIZE, 2);
        MultiPhraseQuery query = (MultiPhraseQuery) new AqpSlopQueryNodeBuilder().build(branch);
        assertEquals(2, query.getSlop());
        assertArrayEquals(new int[] {0, 3}, query.getPositions());
        assertArrayEquals(
                new Term[] {new Term("title", "alpha"), new Term("title", "alfa")},
                query.getTermArrays()[0]);
    }

    public void testExplicitZeroMultiPhraseSlopKeepsTheAnalyzerGapDespiteTheSynonymHint()
            throws Exception {
        SlopQueryNode node = multiPhraseNode(0);
        node.setTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP, true);
        node.getChild()
                .getChildren()
                .getFirst()
                .setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 4);
        Query original = (Query) node.getChild().getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID);

        Query query = new AqpSlopQueryNodeBuilder().build(node);
        assertSame(original, query);
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertPhraseResult(query, analyzer, "alfa near distant beta", true);
            assertPhraseResult(query, analyzer, "alpha near beta", false);
        }
    }

    public void testMultiPhraseBuilderGroupsAlternativesAtZeroAndNonzeroPositions()
            throws Exception {
        var treeBuilder = new AqpAdsabsQueryTreeBuilder();
        treeBuilder.setBuilder(MultiPhraseQueryNode.class, new AqpMultiPhraseQueryNodeBuilder());

        try (var analyzer = new WhitespaceAnalyzer()) {
            Query fromZero =
                    treeBuilder.build(positionalMultiPhrase("alpha", "alfa", "omega", 0, 2));
            assertPhraseResult(fromZero, analyzer, "alpha spacer omega", true);
            assertPhraseResult(fromZero, analyzer, "alfa spacer omega", true);
            assertPhraseResult(fromZero, analyzer, "alpha omega", false);
            assertPhraseResult(fromZero, analyzer, "beta spacer omega", false);

            Query fromNonzero =
                    treeBuilder.build(positionalMultiPhrase("alpha", "alfa", "omega", 2, 5));
            assertPhraseResult(fromNonzero, analyzer, "alpha spacer middle omega", true);
            assertPhraseResult(fromNonzero, analyzer, "alfa spacer middle omega", true);
            assertPhraseResult(fromNonzero, analyzer, "alpha spacer omega", false);
            assertPhraseResult(fromNonzero, analyzer, "beta spacer middle omega", false);
        }
    }

    public void testExplicitMultiPhraseSlopOverridesSynonymSpanHint() throws Exception {
        SlopQueryNode implicit = multiPhraseNode(0);
        implicit.getChild()
                .getChildren()
                .get(0)
                .setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 4);
        assertEquals(
                4, ((MultiPhraseQuery) new AqpSlopQueryNodeBuilder().build(implicit)).getSlop());

        SlopQueryNode explicit = multiPhraseNode(1);
        explicit.getChild()
                .getChildren()
                .get(0)
                .setTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE, 4);
        explicit.setTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP, true);
        MultiPhraseQuery query = (MultiPhraseQuery) new AqpSlopQueryNodeBuilder().build(explicit);
        assertEquals(1, query.getSlop());
        assertArrayEquals(new int[] {0, 3}, query.getPositions());
    }

    public void testSingleMissingPositionDoesNotIncreaseImplicitPhraseSlop() throws Exception {
        FieldQueryNode child = new FieldQueryNode("title", "alpha beta", 0, 10);
        PhraseQuery phrase =
                new PhraseQuery.Builder()
                        .add(new Term("title", "alpha"), 0)
                        .add(new Term("title", "beta"), 2)
                        .build();
        child.setTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID, phrase);

        assertEquals(phrase, new AqpSlopQueryNodeBuilder().build(new SlopQueryNode(child, 0)));
    }

    public void testExplicitOneSlopIsNotTreatedAsAnImplicitPositionGap() throws Exception {
        SlopQueryNode node = slopNode(1);
        node.setTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP, true);
        PhraseQuery query = (PhraseQuery) new AqpSlopQueryNodeBuilder().build(node);
        assertEquals(1, query.getSlop());
        assertArrayEquals(new int[] {0, 1}, query.getPositions());
    }

    public void testUnchangedGraphSlopPreservesAProvidedPhraseRewrite() throws Exception {
        var scopedPhrase =
                new PhraseQuery(2, "title", "alpha", "beta") {
                    @Override
                    public Query rewrite(IndexSearcher searcher) {
                        return new BooleanQuery.Builder()
                                .add(
                                        new PhraseQuery(2, "title", "alpha", "beta"),
                                        BooleanClause.Occur.MUST)
                                .add(term("scope", "selected"), BooleanClause.Occur.FILTER)
                                .build();
                    }
                };
        var child = builtNode(scopedPhrase);
        child.setTag(AqpPostAnalysisProcessor.EXACT_GRAPH_PATH, true);
        Query query = (Query) new AqpSlopQueryNodeBuilder().build(new SlopQueryNode(child, 2));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "alpha intervening beta", analyzer);
            assertEquals(
                    "the specialized phrase does not match outside its scope",
                    0f,
                    index.search(query),
                    0f);
            index.addField("scope", "selected", analyzer);
            assertTrue("the phrase matches inside its scope", index.search(query) > 0f);
        }
    }

    public void testRawMultiPhrasePositionsDoNotIncreaseImplicitSlop() throws Exception {
        SlopQueryNode node = multiPhraseNode(0);
        node.getChild().setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        MultiPhraseQuery query = (MultiPhraseQuery) new AqpSlopQueryNodeBuilder().build(node);
        assertEquals(0, query.getSlop());
        assertArrayEquals(new int[] {0, 3}, query.getPositions());
        assertArrayEquals(
                new Term[] {new Term("title", "alpha"), new Term("title", "alfa")},
                query.getTermArrays()[0]);
    }

    public void testExactMultiPhrasePathPreservesAnalyzerPositionsAtRequestedSlop()
            throws Exception {
        SlopQueryNode node = multiPhraseNode(1);
        node.getChild().setTag(AqpPostAnalysisProcessor.EXACT_GRAPH_PATH, true);
        MultiPhraseQuery phrase = (MultiPhraseQuery) new AqpSlopQueryNodeBuilder().build(node);

        assertEquals(1, phrase.getSlop());
        assertArrayEquals(new int[] {0, 3}, phrase.getPositions());
    }

    public void testSlopWrapperKeepsAnExistingSpanQueryIntact() throws Exception {
        SpanNearQuery span =
                new SpanNearQuery(
                        new SpanQuery[] {
                            new SpanTermQuery(new Term("title", "alpha")),
                            new SpanTermQuery(new Term("title", "beta"))
                        },
                        2,
                        true);
        assertEquals(
                span, new AqpSlopQueryNodeBuilder().build(new SlopQueryNode(builtNode(span), 4)));
    }

    public void testImplicitPhraseSlopUsesTheDistanceBetweenNonzeroPositions() throws Exception {
        FieldQueryNode child = new FieldQueryNode("title", "alpha beta", 0, 10);
        child.setTag(
                QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID,
                new PhraseQuery.Builder()
                        .add(new Term("title", "alpha"), 2)
                        .add(new Term("title", "beta"), 6)
                        .build());

        PhraseQuery phrase =
                (PhraseQuery) new AqpSlopQueryNodeBuilder().build(new SlopQueryNode(child, 0));
        assertEquals(3, phrase.getSlop());
    }

    public void testImplicitMultiPhraseSlopUsesTheDistanceBetweenNonzeroPositions()
            throws Exception {
        MultiPhraseQueryNode child = new MultiPhraseQueryNode();
        child.add(new FieldQueryNode("title", "alpha", 0, 5));
        child.setTag(
                QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID,
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {new Term("title", "alpha"), new Term("title", "alfa")}, 2)
                        .add(new Term[] {new Term("title", "beta")}, 6)
                        .build());

        MultiPhraseQuery phrase =
                (MultiPhraseQuery) new AqpSlopQueryNodeBuilder().build(new SlopQueryNode(child, 0));
        assertEquals(3, phrase.getSlop());
        assertArrayEquals(new int[] {2, 6}, phrase.getPositions());
    }

    public void testNearBuilderEnforcesFixedGapRatherThanExtraSlop() throws Exception {
        AqpNearQueryNode node = near(term("title", "alpha"), term("title", "beta"));
        node.setInOrder(true);
        node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_GAPS, new int[] {0, 2});
        Query near = (Query) new AqpNearQueryNodeBuilder().build(node);

        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            MemoryIndex matching = new MemoryIndex();
            matching.addField("title", "alpha one two beta", analyzer);
            assertTrue(matching.search(near) > 0);
            MemoryIndex adjacent = new MemoryIndex();
            adjacent.addField("title", "alpha beta", analyzer);
            assertEquals(0f, adjacent.search(near), 0f);
        }
    }

    public void testNearRejectsAFixedGapThatStartsBeforeTheFirstOperand() {
        assertInvalidNearGaps(new int[] {1, 0}, "Invalid fixed-gap positions");
    }

    public void testNearRejectsAFixedGapWithAnOperandMissing() {
        assertInvalidNearGaps(new int[] {0}, "Invalid fixed-gap positions");
    }

    public void testNearRejectsANegativeGapBetweenOperands() {
        assertInvalidNearGaps(new int[] {0, -1}, "Negative fixed gap");
    }

    private void assertInvalidNearGaps(int[] gaps, String expectedMessage) {
        AqpNearQueryNode node = near(term("title", "alpha"), term("title", "beta"));
        node.setInOrder(true);
        node.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_GAPS, gaps);
        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class, () -> new AqpNearQueryNodeBuilder().build(node));
        assertTrue(error.getMessage(), error.getMessage().contains(expectedMessage));
    }

    public void testNearRejectsAnUnbuiltSingleOperand() {
        FieldQueryNode unbuilt = new FieldQueryNode("title", "alpha", 0, 5);
        AqpNearQueryNode node = new AqpNearQueryNode(List.of(unbuilt), 0);
        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class, () -> new AqpNearQueryNodeBuilder().build(node));
        assertTrue(error.getMessage(), error.getMessage().contains("One of the clauses"));
    }

    public void testNearRejectsAnOperandWithoutAnIndexedField() {
        AqpNearQueryNode node = near(new MatchNoDocsQuery(), term("title", "beta"));
        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class, () -> new AqpNearQueryNodeBuilder().build(node));
        assertTrue(
                error.getMessage(), error.getMessage().contains("do not share a concrete field"));
    }

    public void testSingleMissingPositionDoesNotIncreaseImplicitMultiPhraseSlop() throws Exception {
        var phrase =
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {new Term("title", "alpha"), new Term("title", "alfa")}, 0)
                        .add(new Term[] {new Term("title", "beta")}, 2)
                        .build();
        SlopQueryNode node = multiPhraseNode(0);
        node.getChild().setTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID, phrase);

        assertEquals(phrase, new AqpSlopQueryNodeBuilder().build(node));
    }

    public void testImplicitMultiPhraseGapDoesNotBroadenLuceneMatches() throws Exception {
        var phrase =
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {new Term("title", "alpha")}, 0)
                        .add(new Term[] {new Term("title", "beta")}, 2)
                        .build();
        SlopQueryNode node = multiPhraseNode(0);
        node.getChild().setTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID, phrase);
        Query query = new AqpSlopQueryNodeBuilder().build(node);

        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            MemoryIndex adjacent = new MemoryIndex();
            adjacent.addField("title", "alpha beta", analyzer);
            assertEquals(0f, adjacent.search(query), 0f);

            MemoryIndex matchingGap = new MemoryIndex();
            matchingGap.addField("title", "alpha between beta", analyzer);
            assertTrue(matchingGap.search(query) > 0f);
        }
    }

    public void testNearWithNoTermsDoesNotMatch() throws Exception {
        assertTrue(
                new AqpNearQueryNodeBuilder().build(new AqpNearQueryNode(List.of(), 0))
                        instanceof MatchNoDocsQuery);
    }

    public void testNearWithOnlyOneRemainingTermKeepsThatTerm() throws Exception {
        TermQuery onlyTerm = term("title", "alpha");
        AqpNearQueryNode node = new AqpNearQueryNode(List.of(builtNode(onlyTerm)), 2);
        assertEquals(onlyTerm, new AqpNearQueryNodeBuilder().build(node));
    }

    public void testNearWithOneNoMatchOperandStillMatchesNothing() throws Exception {
        Query none = new MatchNoDocsQuery("the remaining operand matched no terms");
        var node = new AqpNearQueryNode(List.of(builtNode(none)), 2);
        assertEquals(none, new AqpNearQueryNodeBuilder().build(node));
    }

    public void testNearAlignsUnfieldedAlternativesWithTheOnlySharedField() throws Exception {
        Query either =
                new DisjunctionMaxQuery(
                        List.of(term("title", "alpha"), term("abstract", "alpha")), 0);
        Query actual =
                (Query) new AqpNearQueryNodeBuilder().build(near(either, term("title", "beta")));

        SpanNearQuery expected =
                new SpanNearQuery(
                        new SpanQuery[] {
                            new SpanTermQuery(new Term("title", "alpha")),
                            new SpanTermQuery(new Term("title", "beta"))
                        },
                        0,
                        false);
        assertEquals(expected, actual);
    }

    public void testNearKeepsOpaqueSpanAlternativesWhenOperandsAlreadyShareOneField()
            throws Exception {
        // A span extension can be executable without publishing its terms to visitors.
        Query opaque =
                new SpanTermQuery(new Term("title", "variant")) {
                    @Override
                    public void visit(QueryVisitor visitor) {
                        visitor.visitLeaf(this);
                    }
                };
        Query either = new DisjunctionMaxQuery(List.of(term("title", "alpha"), opaque), 0);
        Query proximity =
                (Query) new AqpNearQueryNodeBuilder().build(near(either, term("title", "beta")));

        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "variant beta", analyzer);
            assertTrue(index.search(proximity) > 0f);

            index.reset();
            index.addField("title", "variant filler beta", analyzer);
            assertEquals(0f, index.search(proximity), 0f);
        }
    }

    public void testNearBuildsASeparateSpanQueryForEverySharedField() throws Exception {
        Query left =
                new DisjunctionMaxQuery(
                        List.of(term("title", "alpha"), term("abstract", "alpha")), 0);
        Query right =
                new DisjunctionMaxQuery(
                        List.of(term("title", "beta"), term("abstract", "beta")), 0);
        BooleanQuery actual = (BooleanQuery) new AqpNearQueryNodeBuilder().build(near(left, right));

        BooleanQuery.Builder expected = new BooleanQuery.Builder();
        for (String field : List.of("title", "abstract")) {
            expected.add(
                    new SpanNearQuery(
                            new SpanQuery[] {
                                new SpanTermQuery(new Term(field, "alpha")),
                                new SpanTermQuery(new Term(field, "beta"))
                            },
                            0,
                            false),
                    BooleanClause.Occur.SHOULD);
        }
        assertEquals(expected.build(), actual);
    }

    public void testConstantBuilderRejectsAnExtraOperandRatherThanDiscardingIt() {
        var node = new AqpConstantQueryNode(new FieldQueryNode("title", "dust", 0, 4));
        node.add(new FieldQueryNode("title", "rings", 5, 10));

        var error =
                expectThrows(
                        QueryNodeException.class,
                        () -> new AqpAdsabsQueryTreeBuilder().build(node));
        assertTrue(error.getMessage(), error.getMessage().contains("only one child"));
    }

    public void testNearRejectsAnAlignmentThatWouldDiscardARequiredClause() {
        Query compound =
                new BooleanQuery.Builder()
                        .add(term("title", "alpha"), BooleanClause.Occur.SHOULD)
                        .add(term("abstract", "alpha"), BooleanClause.Occur.MUST)
                        .build();
        AqpNearQueryNode node = near(compound, term("title", "beta"));
        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class, () -> new AqpNearQueryNodeBuilder().build(node));
        assertTrue(
                error.getMessage(), error.getMessage().contains("do not share a concrete field"));
    }

    public void testNearDoesNotAlignAcrossFieldsWhenAllSharedFieldsLoseARequiredClause() {
        Query left =
                new BooleanQuery.Builder()
                        .add(term("title", "alpha"), BooleanClause.Occur.MUST)
                        .add(term("abstract", "alpha"), BooleanClause.Occur.MUST)
                        .build();
        Query right =
                new DisjunctionMaxQuery(
                        List.of(term("title", "beta"), term("abstract", "beta")), 0f);

        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class,
                        () -> new AqpNearQueryNodeBuilder().build(near(left, right)));
        assertTrue(
                error.getMessage(), error.getMessage().contains("do not share a concrete field"));
    }

    public void testNearBuilderReturnsOrderedFieldSpecificSpanStructure() throws Exception {
        Query query = getParser(new WhitespaceAnalyzer()).parse("title:(alpha NEAR3 beta)", "");
        assertTrue(query.toString(), query instanceof SpanNearQuery);
        SpanNearQuery near = (SpanNearQuery) query;
        assertEquals(3, near.getSlop());
        assertTrue(near.toString(), near.toString().endsWith(", 3, false)"));
        SpanQuery[] clauses = near.getClauses();
        assertEquals(2, clauses.length);
        assertEquals("title", ((SpanTermQuery) clauses[0]).getTerm().field());
        assertEquals("alpha", ((SpanTermQuery) clauses[0]).getTerm().text());
        assertEquals("title", ((SpanTermQuery) clauses[1]).getTerm().field());
        assertEquals("beta", ((SpanTermQuery) clauses[1]).getTerm().text());
    }

    public void testNearKeepsTheFieldThatCanSatisfyTheRequiredOperand() throws Exception {
        Query left =
                new BooleanQuery.Builder()
                        .add(term("title", "alpha"), BooleanClause.Occur.MUST)
                        .add(term("abstract", "alpha"), BooleanClause.Occur.SHOULD)
                        .build();
        Query right =
                new DisjunctionMaxQuery(
                        List.of(term("title", "beta"), term("abstract", "beta")), 0f);

        var near = (SpanNearQuery) new AqpNearQueryNodeBuilder().build(near(left, right));
        assertEquals("title", near.getField());
        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            MemoryIndex index = new MemoryIndex();
            index.addField("abstract", "alpha beta", analyzer);
            index.addField("title", "alpha filler beta", analyzer);
            assertEquals(0f, index.search(near), 0f);

            index.reset();
            index.addField("title", "alpha beta", analyzer);
            assertTrue(index.search(near) > 0f);
        }
    }

    private static void assertPhraseResult(
            Query query, WhitespaceAnalyzer analyzer, String text, boolean expectedMatch)
            throws Exception {
        MemoryIndex index = new MemoryIndex();
        index.addField("title", text, analyzer);
        float score = index.search(query);
        if (expectedMatch) {
            assertTrue("expected phrase match in: " + text, score > 0f);
        } else {
            assertEquals("unexpected phrase match in: " + text, 0f, score, 0f);
        }
    }

    private static MultiPhraseQueryNode positionalMultiPhrase(
            String first,
            String alternative,
            String finalTerm,
            int firstPosition,
            int finalPosition) {
        MultiPhraseQueryNode phrase = new MultiPhraseQueryNode();
        phrase.add(positionedTerm(first, firstPosition));
        phrase.add(positionedTerm(alternative, 0));
        phrase.add(positionedTerm(finalTerm, finalPosition));
        return phrase;
    }

    private static FieldQueryNode positionedTerm(String text, int position) {
        FieldQueryNode term = new FieldQueryNode("title", text, 0, text.length());
        term.setPositionIncrement(position);
        return term;
    }

    private static TermRangeQueryNode findRange(QueryNode node) {
        if (node instanceof TermRangeQueryNode range) {
            return range;
        }
        if (node.getChildren() != null) {
            for (QueryNode child : node.getChildren()) {
                TermRangeQueryNode range = findRange(child);
                if (range != null) {
                    return range;
                }
            }
        }
        return null;
    }

    private static AqpNearQueryNode near(Query left, Query right) {
        return new AqpNearQueryNode(List.of(builtNode(left), builtNode(right)), 0);
    }

    private static FieldQueryNode builtNode(Query query) {
        FieldQueryNode node = new FieldQueryNode("title", "", 0, 0);
        node.setTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID, query);
        return node;
    }

    private static TermQuery term(String field, String value) {
        return new TermQuery(new Term(field, value));
    }

    private static SlopQueryNode multiPhraseNode(int slop) {
        MultiPhraseQueryNode child = new MultiPhraseQueryNode();
        child.add(new FieldQueryNode("title", "alpha", 0, 5));
        child.setTag(
                QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID,
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {new Term("title", "alpha"), new Term("title", "alfa")}, 0)
                        .add(new Term[] {new Term("title", "beta")}, 3)
                        .build());
        return new SlopQueryNode(child, slop);
    }

    private static SlopQueryNode slopNode(int slop) {
        FieldQueryNode child = new FieldQueryNode("title", "alpha beta", 0, 10);
        child.setTag(
                QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID,
                new PhraseQuery.Builder()
                        .add(new Term("title", "alpha"), 0)
                        .add(new Term("title", "beta"), 3)
                        .build());
        return new SlopQueryNode(child, slop);
    }
}
