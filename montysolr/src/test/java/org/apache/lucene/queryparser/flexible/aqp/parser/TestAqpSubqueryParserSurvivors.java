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
package org.apache.lucene.queryparser.flexible.aqp.parser;

import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpFunctionQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQFUNCProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.search.FunctionQParser;
import org.apache.solr.search.QParser;
import org.apache.solr.search.SyntaxError;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class TestAqpSubqueryParserSurvivors extends LuceneTestCase {

    public void testSimplifyUnwrapsOnlySafeSingleClauseWrappers() throws Exception {
        AqpSubqueryParserFull parser = parser();
        TermQuery term = new TermQuery(new Term("title", "alpha"));

        assertEquals(term, parser.simplify(singleClause(term)));

        BoostQuery boosted = new BoostQuery(term, 2.0f);
        assertEquals(boosted, parser.simplify(singleClause(boosted)));

        DisjunctionMaxQuery singletonDisjunction = new DisjunctionMaxQuery(List.of(term), 0.0f);
        assertEquals(term, parser.simplify(singleClause(singletonDisjunction)));
    }

    public void testSimplifySkipsRenderingForNonUnitBoosts() {
        AqpSubqueryParserFull parser = parser();

        CountingTermQuery nonUnitTerm = new CountingTermQuery(new Term("title", "alpha"));
        BoostQuery nonUnitBoost = new BoostQuery(nonUnitTerm, 2.0f);
        assertSame(nonUnitBoost, parser.simplify(singleClause(nonUnitBoost)));
        assertEquals(0, nonUnitTerm.renderCount());

        CountingTermQuery unitTerm = new CountingTermQuery(new Term("title", "beta"));
        BoostQuery unitBoost = new BoostQuery(unitTerm, 1.0f);
        assertSame(unitBoost, parser.simplify(singleClause(unitBoost)));
        assertEquals(1, unitTerm.renderCount());
    }

    public void testSimplifyKeepsBothAlternativesInADismax() {
        Query disjunction =
                new DisjunctionMaxQuery(
                        List.of(
                                new TermQuery(new Term("title", "alpha")),
                                new TermQuery(new Term("title", "beta"))),
                        0.4f);
        assertEquals(disjunction, parser().simplify(singleClause(disjunction)));
    }

    public void testReparseKeepsTheBoostAndDismaxTieBreaker() throws Exception {
        QParser fieldRewrite =
                new QParser("alpha beta", null, null, null) {
                    @Override
                    public Query parse() {
                        return new TermQuery(new Term("reparsed", getString()));
                    }
                };
        Query source =
                new BoostQuery(
                        new DisjunctionMaxQuery(
                                List.of(
                                        new TermQuery(new Term("title", "alpha")),
                                        new TermQuery(new Term("title", "beta"))),
                                0.4f),
                        2f);
        Query expected =
                new BoostQuery(
                        new DisjunctionMaxQuery(
                                List.of(
                                        new TermQuery(new Term("reparsed", "title:alpha")),
                                        new TermQuery(new Term("reparsed", "title:beta"))),
                                0.4f),
                        2f);

        assertEquals(expected, parser().reParse(source, fieldRewrite, TermQuery.class));
    }

    public void testCombinedDismaxReparseUsesTheDelegateAtEachNestedTerm() throws Exception {
        var adapter =
                (AqpSubqueryParserFull)
                        AqpAdsabsSubQueryProvider.parsers.get("edismax_combined_aqp");
        var delegate =
                new QParser("original", null, null, null) {
                    @Override
                    public Query parse() {
                        return new TermQuery(new Term("reparsed", getString()));
                    }
                };
        var source =
                new DisjunctionMaxQuery(
                        List.of(
                                new TermQuery(new Term("title", "outer")),
                                new BoostQuery(
                                        new DisjunctionMaxQuery(
                                                List.of(
                                                        new TermQuery(new Term("title", "inner")),
                                                        new TermQuery(
                                                                new Term("abstract", "inner"))),
                                                0.25f),
                                        2f)),
                        0.5f);
        var expected =
                new DisjunctionMaxQuery(
                        List.of(
                                new TermQuery(new Term("reparsed", "title:outer")),
                                new BoostQuery(
                                        new DisjunctionMaxQuery(
                                                List.of(
                                                        new TermQuery(
                                                                new Term(
                                                                        "reparsed", "title:inner")),
                                                        new TermQuery(
                                                                new Term(
                                                                        "reparsed",
                                                                        "abstract:inner"))),
                                                0.25f),
                                        2f)),
                        0.5f);

        assertEquals(expected, adapter.reParse(source, delegate, TermQuery.class));
    }

    public void testReparseWalksBooleanChildrenAndExposesContextDuringTraversal() throws Exception {
        ContextParser parser = new ContextParser();
        AtomicInteger parses = new AtomicInteger();
        QParser replacementParser =
                new QParser("original input", null, null, null) {
                    @Override
                    public Query parse() {
                        parses.incrementAndGet();
                        return new TermQuery(new Term("reparsed", getString()));
                    }
                };

        BooleanQuery source =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("title", "alpha")), BooleanClause.Occur.SHOULD)
                        .add(new TermQuery(new Term("title", "beta")), BooleanClause.Occur.SHOULD)
                        .setMinimumNumberShouldMatch(2)
                        .build();
        Query reparsed = parser.reparseWithContext(source, replacementParser);

        assertTrue(reparsed instanceof BooleanQuery);
        BooleanQuery result = (BooleanQuery) reparsed;
        assertEquals(2, result.getMinimumNumberShouldMatch());
        assertEquals(2, result.clauses().size());
        assertEquals(2, parses.get());
        for (BooleanClause clause : result.clauses()) {
            assertTrue(clause.getQuery() instanceof TermQuery);
            assertEquals("reparsed", ((TermQuery) clause.getQuery()).getTerm().field());
        }
        assertEquals(Boolean.TRUE, parser.contextSeenDuringTraversal);
        assertArrayEquals(new Class<?>[] {TermQuery.class}, parser.selectedTypesDuringTraversal);
        assertNull(parser.contextAfterTraversal());
        assertNull(parser.getQtypes());
    }

    public void testReparseLeavesUnselectedTermClausesUnchanged() throws Exception {
        TermQuery alpha = new TermQuery(new Term("title", "alpha"));
        Query source = new BoostQuery(alpha, 2f);
        QParser replacementParser =
                new QParser("alpha", null, null, null) {
                    @Override
                    public Query parse() {
                        throw new AssertionError(
                                "An unselected term must not be sent to the replacement parser");
                    }
                };

        assertEquals(
                source, parser().reParse(source, replacementParser, DisjunctionMaxQuery.class));
    }

    public void testFailedReparseAllowsAnotherThreadToReparse() throws Exception {
        AqpSubqueryParserFull parser = parser();
        TermQuery source = new TermQuery(new Term("title", "alpha"));
        QParser invalid =
                new QParser("invalid", null, null, null) {
                    @Override
                    public Query parse() throws SyntaxError {
                        throw new SyntaxError("invalid nested query");
                    }
                };

        SyntaxError error =
                expectThrows(
                        SyntaxError.class, () -> parser.reParse(source, invalid, TermQuery.class));
        assertEquals("invalid nested query", error.getMessage());
        assertNull(parser.getParser());

        TermQuery replacement = new TermQuery(new Term("reparsed", "alpha"));
        QParser valid =
                new QParser("alpha", null, null, null) {
                    @Override
                    public Query parse() {
                        return replacement;
                    }
                };
        var next = new FutureTask<>(() -> parser.reParse(source, valid, TermQuery.class));
        Thread.ofVirtual().start(next);
        assertEquals(replacement, next.get(3, TimeUnit.SECONDS));
    }

    public void testSimplifyDropsAWrapperAroundAnEmptyBooleanQuery() {
        assertNull(parser().simplify(singleClause(new BooleanQuery.Builder().build())));
    }

    public void testHarvestInputUnescapesScalarsAndStopsAtTypedNestedFunction() throws Exception {
        QueryNode syntaxTree =
                new ADSSyntaxParser().parse("outer(alpha\\,beta, inner(3, 4), 5)", "title");
        AqpANTLRNode outer = findFunction(syntaxTree, "outer");
        assertNotNull(outer);
        AqpANTLRNode inner = findFunction(outer, "inner");
        assertNotNull(inner);

        AqpAdsabsQueryConfigHandler config = new AqpAdsabsQueryConfigHandler();
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .setBuilder("inner", node -> new TermQuery(new Term("function", "inner")));
        AqpQFUNCProcessor functionProcessor = new AqpQFUNCProcessor();
        functionProcessor.setQueryConfigHandler(config);
        QueryNode typedInner = functionProcessor.process(inner);

        assertTrue(typedInner instanceof AqpFunctionQueryNode);
        assertEquals(
                List.of("3", "4"),
                ((AqpFunctionQueryNode) typedInner)
                        .getFuncValues().stream().map(value -> value.value).toList());
        assertTrue(replaceNode(outer, inner, typedInner));

        QueryNode arguments = outer.getChildren().get(1);
        List<String> harvested = AqpFunctionQueryTreeBuilder.harvestInput(arguments);
        assertEquals(List.of("alpha,beta", ",", "#QFUNC", ",", "5"), harvested);
    }

    public void testLegacyConstructorKeepsTheCommaInsideANestedArgument() throws Exception {
        var syntaxTree =
                new ADSSyntaxParser().parse("outer(alpha\\,beta, inner(3, 4) , 5)", "title");
        var outer = findFunction(syntaxTree, "outer");
        var function =
                new AqpFunctionQueryNode("outer", null, (AqpANTLRNode) outer.getChildren().get(1));

        assertTrue(function.isLeaf());
        assertEquals("alpha\\,beta, inner(3, 4) , 5", function.getOriginalInput().value);
        assertEquals(
                List.of("alpha\\,beta", "inner(3, 4)", "5"),
                function.getFuncValues().stream().map(value -> value.value).toList());
    }

    public void testLegacyConstructorKeepsAFieldedCommaInItsArgument() throws Exception {
        // The exact-field modifier nests the first comma inside a value; the second is a separator.
        var syntaxTree = new ADSSyntaxParser().parse("outer(alpha, title:=, , omega)", "title");
        var outer = findFunction(syntaxTree, "outer");
        var function =
                new AqpFunctionQueryNode("outer", null, (AqpANTLRNode) outer.getChildren().get(1));

        assertEquals(
                List.of("alpha", "title:=,", "omega"),
                function.getFuncValues().stream().map(value -> value.value).toList());
    }

    public void testLegacyConstructorReadsALexerBackedScalarLeaf() throws Exception {
        var syntaxTree = new ADSSyntaxParser().parse("outer(alpha\\,beta)", "title");
        var outer = findFunction(syntaxTree, "outer");
        var scalar = (AqpANTLRNode) AqpQProcessor.getTerminalNode(outer.getChildren().get(1));
        assertNotNull(scalar);
        assertTrue(scalar.isLeaf());
        AqpFunctionQueryNode legacyScalar = new AqpFunctionQueryNode("outer", null, scalar);
        assertEquals("alpha\\,beta", legacyScalar.getOriginalInput().value);
        assertEquals(
                List.of("alpha\\,beta"),
                legacyScalar.getFuncValues().stream().map(value -> value.value).toList());
    }

    public void testLegacyConstructorDoesNotCreateAnArgumentAfterATrailingDelimiter()
            throws Exception {
        AqpANTLRNode trailingDelimiterFunction =
                findFunction(new ADSSyntaxParser().parse("outer(alpha,)", ""), "outer");
        assertNotNull(trailingDelimiterFunction);
        AqpFunctionQueryNode legacyTrailingDelimiter =
                new AqpFunctionQueryNode(
                        "outer",
                        null,
                        (AqpANTLRNode) trailingDelimiterFunction.getChildren().get(1));
        assertEquals(
                List.of("alpha"),
                legacyTrailingDelimiter.getFuncValues().stream()
                        .map(value -> value.value)
                        .toList());
    }

    private static AqpANTLRNode findFunction(QueryNode node, String name) {
        if (node instanceof AqpANTLRNode antlrNode) {
            if ("QFUNC".equals(antlrNode.getTokenLabel())
                    && antlrNode.getChildren().size() > 1
                    && (name + "(")
                            .equals(
                                    ((AqpANTLRNode) antlrNode.getChildren().get(0))
                                            .getTokenInput())) {
                return antlrNode;
            }
        }
        if (!node.isLeaf()) {
            for (QueryNode child : node.getChildren()) {
                AqpANTLRNode found = findFunction(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean replaceNode(
            AqpANTLRNode parent, QueryNode target, QueryNode replacement) {
        List<QueryNode> children = parent.getChildren();
        if (children == null) {
            return false;
        }
        children = new ArrayList<>(children);
        for (int i = 0; i < children.size(); i++) {
            QueryNode child = children.get(i);
            if (child == target) {
                children.set(i, replacement);
                parent.set(children);
                return true;
            }
            if (child instanceof AqpANTLRNode antlrChild
                    && replaceNode(antlrChild, target, replacement)) {
                return true;
            }
        }
        return false;
    }

    private static BooleanQuery singleClause(Query query) {
        return new BooleanQuery.Builder().add(query, BooleanClause.Occur.MUST).build();
    }

    private static AqpSubqueryParserFull parser() {
        return new AqpSubqueryParserFull() {
            @Override
            public Query parse(FunctionQParser fp) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static final class CountingTermQuery extends TermQuery {
        private int renderCount;

        CountingTermQuery(Term term) {
            super(term);
        }

        @Override
        public String toString(String field) {
            renderCount++;
            return super.toString(field);
        }

        int renderCount() {
            return renderCount;
        }
    }

    private static final class ContextParser extends AqpSubqueryParserFull {
        private Object contextSeenDuringTraversal;
        private Class<?>[] selectedTypesDuringTraversal;

        @Override
        public Query parse(FunctionQParser fp) {
            throw new UnsupportedOperationException();
        }

        Query reparseWithContext(Query query, QParser parser) throws SyntaxError {
            return reParse(query, parser, Boolean.TRUE, TermQuery.class);
        }

        Object contextAfterTraversal() {
            return getReParseContext();
        }

        @Override
        protected Query swimDeep(TermQuery query) throws SyntaxError {
            contextSeenDuringTraversal = getReParseContext();
            selectedTypesDuringTraversal = getQtypes();
            return super.swimDeep(query);
        }
    }
}
