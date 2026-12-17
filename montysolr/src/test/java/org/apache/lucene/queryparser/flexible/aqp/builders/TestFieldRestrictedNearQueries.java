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
package org.apache.lucene.queryparser.flexible.aqp.builders;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class TestFieldRestrictedNearQueries extends LuceneTestCase {
    public void testConstantScorePrefixAlternativesMatchOnlyWithinTheirField() throws Exception {
        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            Query prefixes =
                    new ConstantScoreQuery(
                            new DisjunctionMaxQuery(
                                    List.of(
                                            new PrefixQuery(new Term("title", "alp")),
                                            new PrefixQuery(new Term("title", "alpi")),
                                            new PrefixQuery(new Term("abstract", "alp")),
                                            new PrefixQuery(new Term("abstract", "alpi"))),
                                    0f));
            Query alternatives = disjunction(term("title", "beta"), term("abstract", "beta"));
            Query proximity = buildNear(prefixes, alternatives, new AqpNearQueryNodeBuilder());

            assertEquals(1, count(proximity, analyzer, "alpha beta", ""));
            assertEquals(1, count(proximity, analyzer, "", "alpine beta"));
            assertEquals(0, count(proximity, analyzer, "alpha filler beta", ""));
            assertEquals(0, count(proximity, analyzer, "alpha", "beta"));
        }
    }

    public void testNestedSpanOperandIsRestrictedToItsConcreteField() throws Exception {
        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            SpanQuery titlePhrase =
                    new SpanNearQuery(
                            new SpanQuery[] {
                                new SpanTermQuery(new Term("title", "alpha")),
                                new SpanTermQuery(new Term("title", "gamma"))
                            },
                            0,
                            true);
            Query alternatives = disjunction(term("title", "beta"), term("abstract", "beta"));
            Query proximity = buildNear(titlePhrase, alternatives, new AqpNearQueryNodeBuilder());

            assertEquals(1, count(proximity, analyzer, "alpha gamma beta", ""));
            assertEquals(0, count(proximity, analyzer, "alpha filler gamma beta", ""));
            assertEquals(0, count(proximity, analyzer, "", "alpha gamma beta"));
        }
    }

    public void testNestedPhraseCanHideTermsFromVisitorsWithoutLosingItsConcreteField()
            throws Exception {
        var opaquePhrase =
                new SpanNearQuery(
                        new SpanQuery[] {
                            new SpanTermQuery(new Term("title", "red")),
                            new SpanTermQuery(new Term("title", "giant"))
                        },
                        0,
                        true) {
                    @Override
                    public void visit(QueryVisitor visitor) {
                        visitor.visitLeaf(this);
                    }
                };
        var right = disjunction(term("title", "star"), term("abstract", "star"));
        var near = buildNear(opaquePhrase, right, new AqpNearQueryNodeBuilder());

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertEquals(1, count(near, analyzer, "red giant star", ""));
            assertEquals(0, count(near, analyzer, "red giant", "star"));
            assertEquals(0, count(near, analyzer, "", "red giant star"));
        }
    }

    public void testBooleanAlternativesKeepTheirMinimumShouldMatchAfterFieldRestriction()
            throws Exception {
        BooleanQuery.Builder alternatives = new BooleanQuery.Builder();
        alternatives.add(term("title", "alpha"), BooleanClause.Occur.SHOULD);
        alternatives.add(term("title", "alfa"), BooleanClause.Occur.SHOULD);
        alternatives.add(term("abstract", "alpha"), BooleanClause.Occur.SHOULD);
        alternatives.add(term("abstract", "alfa"), BooleanClause.Occur.SHOULD);
        alternatives.setMinimumNumberShouldMatch(1);

        Query right = disjunction(term("title", "beta"), term("abstract", "beta"));
        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            Query proximity = buildNear(alternatives.build(), right, new AqpNearQueryNodeBuilder());

            assertEquals(1, count(proximity, analyzer, "alpha beta", ""));
            assertEquals(1, count(proximity, analyzer, "", "alfa beta"));
            assertEquals(0, count(proximity, analyzer, "alpha", "beta"));
        }
    }

    public void testUnalignableBooleanGroupsDoNotCreateSpansFromDroppedClauses() throws Exception {
        Query requiredAcrossFields =
                new BooleanQuery.Builder()
                        .add(term("title", "left"), BooleanClause.Occur.MUST)
                        .add(term("abstract", "right"), BooleanClause.Occur.MUST)
                        .build();
        Query prohibitedAcrossFields =
                new BooleanQuery.Builder()
                        .add(term("title", "left"), BooleanClause.Occur.MUST)
                        .add(term("abstract", "forbidden"), BooleanClause.Occur.MUST_NOT)
                        .build();
        BooleanQuery minimumAcrossFields =
                new BooleanQuery.Builder()
                        .add(term("title", "maybe"), BooleanClause.Occur.SHOULD)
                        .add(term("abstract", "maybe"), BooleanClause.Occur.SHOULD)
                        .setMinimumNumberShouldMatch(2)
                        .build();
        Query allRejected =
                new BooleanQuery.Builder()
                        .add(requiredAcrossFields, BooleanClause.Occur.SHOULD)
                        .add(prohibitedAcrossFields, BooleanClause.Occur.SHOULD)
                        .setMinimumNumberShouldMatch(1)
                        .build();
        Query emptyDisjunction = new DisjunctionMaxQuery(List.of(allRejected), 0f);
        Query fallback =
                new BooleanQuery.Builder()
                        .add(emptyDisjunction, BooleanClause.Occur.SHOULD)
                        .add(minimumAcrossFields, BooleanClause.Occur.SHOULD)
                        .add(term("title", "fallback"), BooleanClause.Occur.SHOULD)
                        .add(term("abstract", "fallback"), BooleanClause.Occur.SHOULD)
                        .setMinimumNumberShouldMatch(1)
                        .build();
        Query right = disjunction(term("title", "beta"), term("abstract", "beta"));

        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            Query proximity = buildNear(fallback, right, new AqpNearQueryNodeBuilder());
            assertEquals(0, count(proximity, analyzer, "left maybe beta", "right maybe beta"));
        }
    }

    public void testBoostedAlternativesStillRequireBothOperandsInOneField() throws Exception {
        Query alternatives =
                disjunction(
                        new BoostQuery(term("title", "alpha"), 2f),
                        new BoostQuery(term("abstract", "gamma"), 3f));
        Query right = disjunction(term("title", "beta"), term("abstract", "beta"));
        Query boosted =
                buildNear(new BoostQuery(alternatives, 3f), right, new AqpNearQueryNodeBuilder());

        try (WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer()) {
            assertEquals(1, count(boosted, analyzer, "alpha beta", ""));
            assertEquals(1, count(boosted, analyzer, "", "gamma beta"));
            assertEquals(0, count(boosted, analyzer, "gamma beta", "alpha beta"));
            assertEquals(0, count(boosted, analyzer, "alpha", "beta"));
        }
    }

    public void testFieldRestrictionCannotDropAProhibitionFromANearOperand() {
        Query guarded =
                new BooleanQuery.Builder()
                        .add(term("title", "alpha"), BooleanClause.Occur.MUST)
                        .add(term("abstract", "forbidden"), BooleanClause.Occur.MUST_NOT)
                        .build();
        var error =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                buildNear(
                                        guarded,
                                        term("title", "beta"),
                                        new AqpNearQueryNodeBuilder()));
        assertTrue(
                error.getMessage(), error.getMessage().contains("do not share a concrete field"));
    }

    public void testUnusableProximityProjectionDoesNotAdvertiseTermsInAnotherField()
            throws Exception {
        Query unusable =
                new BooleanQuery.Builder()
                        .add(term("title", "left"), BooleanClause.Occur.MUST)
                        .add(term("abstract", "right"), BooleanClause.Occur.MUST)
                        .build();
        Query left = disjunction(unusable, term("abstract", "gamma"));
        Query right = disjunction(term("title", "beta"), term("abstract", "beta"));
        var query = buildNear(left, right, new AqpNearQueryNodeBuilder());
        Set<Term> visibleTerms = new HashSet<>();
        query.visit(QueryVisitor.termCollector(visibleTerms));
        assertEquals(
                Set.of(new Term("abstract", "gamma"), new Term("abstract", "beta")), visibleTerms);

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertEquals(1, count(query, analyzer, "", "gamma beta"));
            assertEquals(0, count(query, analyzer, "left beta", "right"));
        }
    }

    private static Query buildNear(Query left, Query right, AqpNearQueryNodeBuilder builder)
            throws QueryNodeException {
        return (Query)
                builder.build(new AqpNearQueryNode(List.of(builtNode(left), builtNode(right)), 0));
    }

    private static FieldQueryNode builtNode(Query query) {
        FieldQueryNode node = new FieldQueryNode("title", "", 0, 0);
        node.setTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID, query);
        return node;
    }

    private static Query disjunction(Query... queries) {
        return new DisjunctionMaxQuery(List.of(queries), 0f);
    }

    private static TermQuery term(String field, String text) {
        return new TermQuery(new Term(field, text));
    }

    private static int count(
            Query query, WhitespaceAnalyzer analyzer, String title, String abstractText)
            throws IOException {
        return index(analyzer, title, abstractText).createSearcher().count(query);
    }

    private static MemoryIndex index(
            WhitespaceAnalyzer analyzer, String title, String abstractText) {
        MemoryIndex index = new MemoryIndex();
        index.addField("title", title, analyzer);
        index.addField("abstract", abstractText, analyzer);
        return index;
    }
}
