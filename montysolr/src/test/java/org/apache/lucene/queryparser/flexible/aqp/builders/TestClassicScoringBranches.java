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

import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsScoringQueryNode;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.DoubleValuesSource;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SecondOrderCollectorTopN;
import org.apache.lucene.search.SecondOrderQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class TestClassicScoringBranches extends LuceneTestCase {

    public void testDismaxScoresBranchesBeforeAndAfterTheTopNSeed() throws Exception {
        // DisMax iterates a hash-based multiset, not the input list. Give the
        // fixture distinct, deterministic buckets on both sides of the TopN seed.
        TermQuery before = termWithHash("alpha", 0);
        TermQuery seed = term("seed");
        TermQuery after = termWithHash("omega", 2);
        var ranked =
                new SecondOrderQuery(seed, new SecondOrderCollectorTopN(2)) {
                    @Override
                    public int hashCode() {
                        return 1;
                    }
                };
        var branches = List.of(before, ranked, after);
        DisjunctionMaxQuery query = new DisjunctionMaxQuery(branches, 0.4f);
        assertEquals(
                "fixture needs an ordinary branch on each side of TopN",
                branches,
                List.copyOf(query.getDisjuncts()));

        DisjunctionMaxQuery scored = (DisjunctionMaxQuery) classicScore(query);
        assertEquals(0.4f, scored.getTieBreakerMultiplier(), 0.0f);
        Set<Query> ordinary = new HashSet<>();
        int seeds = 0;
        for (Query branch : scored.getDisjuncts()) {
            if (branch instanceof SecondOrderQuery secondOrder) {
                assertScored(seed, secondOrder.getQuery());
                seeds++;
            } else {
                assertTrue(branch.toString(), branch instanceof FunctionScoreQuery);
                assertTrue(ordinary.add(((FunctionScoreQuery) branch).getWrappedQuery()));
            }
        }
        assertEquals(1, seeds);
        assertEquals(Set.of(before, after), ordinary);
    }

    public void testConstantScoreKeepsFiltersUnscoredButStillScoresTheTopNSeed() throws Exception {
        TermQuery seed = term("seed");
        TermQuery filter = term("filter");
        TermQuery sibling = term("optional");
        BooleanQuery grouped =
                new BooleanQuery.Builder()
                        .add(filter, BooleanClause.Occur.FILTER)
                        .add(sibling, BooleanClause.Occur.SHOULD)
                        .add(top(seed), BooleanClause.Occur.SHOULD)
                        .setMinimumNumberShouldMatch(2)
                        .build();

        ConstantScoreQuery scored =
                (ConstantScoreQuery) classicScore(new ConstantScoreQuery(grouped));
        BooleanQuery rewritten = (BooleanQuery) scored.getQuery();
        assertEquals(2, rewritten.getMinimumNumberShouldMatch());
        assertEquals(
                new BooleanClause(filter, BooleanClause.Occur.FILTER), rewritten.clauses().get(0));
        assertEquals(
                new BooleanClause(sibling, BooleanClause.Occur.SHOULD), rewritten.clauses().get(1));
        assertScored(seed, ((SecondOrderQuery) rewritten.clauses().get(2).getQuery()).getQuery());
    }

    public void testTopNTakesClassicScoreWhileNonScoringClausesKeepTheirRole() throws Exception {
        TermQuery seed = term("seed");
        TermQuery first = term("alpha");
        TermQuery filter = term("category");
        TermQuery excluded = term("blocked");
        TermQuery last = term("omega");
        BooleanQuery query =
                new BooleanQuery.Builder()
                        .add(first, BooleanClause.Occur.SHOULD)
                        .add(filter, BooleanClause.Occur.FILTER)
                        .add(top(seed), BooleanClause.Occur.SHOULD)
                        .add(excluded, BooleanClause.Occur.MUST_NOT)
                        .add(last, BooleanClause.Occur.MUST)
                        .setMinimumNumberShouldMatch(1)
                        .build();

        BooleanQuery scored = (BooleanQuery) classicScore(query);
        List<BooleanClause> clauses = scored.clauses();
        assertEquals(1, scored.getMinimumNumberShouldMatch());
        assertEquals(new BooleanClause(filter, BooleanClause.Occur.FILTER), clauses.get(1));
        assertEquals(new BooleanClause(excluded, BooleanClause.Occur.MUST_NOT), clauses.get(3));
        assertEquals(BooleanClause.Occur.MUST, clauses.get(4).getOccur());
        assertScored(first, clauses.get(0).getQuery());
        assertScored(seed, ((SecondOrderQuery) clauses.get(2).getQuery()).getQuery());
        assertScored(last, clauses.get(4).getQuery());
    }

    public void testNestedFilterDoesNotScoreARegularSiblingOfTheTopNSeed() throws Exception {
        TermQuery seed = term("seed");
        TermQuery sibling = term("optional");
        TermQuery required = term("required");
        BooleanQuery query =
                new BooleanQuery.Builder()
                        .add(nestedTopN(seed, sibling), BooleanClause.Occur.FILTER)
                        .add(required, BooleanClause.Occur.MUST)
                        .build();

        BooleanQuery scored = (BooleanQuery) classicScore(query);
        var filter = scored.clauses().get(0);
        assertEquals(BooleanClause.Occur.FILTER, filter.getOccur());
        assertOnlyNestedSeedIsScored((BooleanQuery) filter.getQuery(), seed, sibling);
        assertScored(required, scored.clauses().get(1).getQuery());
    }

    public void testConstantScoreSuppressesScoringBelowANestedShouldClause() throws Exception {
        TermQuery seed = term("seed");
        TermQuery sibling = term("optional");
        BooleanQuery outer =
                new BooleanQuery.Builder()
                        .add(nestedTopN(seed, sibling), BooleanClause.Occur.SHOULD)
                        .build();

        var result = (ConstantScoreQuery) classicScore(new ConstantScoreQuery(outer));
        BooleanQuery nested =
                (BooleanQuery) ((BooleanQuery) result.getQuery()).clauses().get(0).getQuery();
        assertOnlyNestedSeedIsScored(nested, seed, sibling);
    }

    public void testNestedRequiredClauseScoresBothTheSeedAndItsRegularSibling() throws Exception {
        TermQuery seed = term("seed");
        TermQuery sibling = term("optional");
        BooleanQuery query =
                new BooleanQuery.Builder()
                        .add(nestedTopN(seed, sibling), BooleanClause.Occur.MUST)
                        .build();

        var scored = (BooleanQuery) classicScore(query);
        var required = scored.clauses().getFirst();
        assertEquals(BooleanClause.Occur.MUST, required.getOccur());
        var nested = (BooleanQuery) required.getQuery();
        assertEquals(1, nested.getMinimumNumberShouldMatch());
        assertScored(sibling, nested.clauses().getFirst().getQuery());
        assertScored(seed, ((SecondOrderQuery) nested.clauses().get(1).getQuery()).getQuery());
    }

    public void testConstantScoreDismaxKeepsOrdinaryBranchesUnscored() throws Exception {
        TermQuery before = term("alpha");
        TermQuery seed = term("seed");
        TermQuery after = term("omega");
        var query =
                new ConstantScoreQuery(
                        new DisjunctionMaxQuery(List.of(before, top(seed), after), 0.4f));

        var scored = (ConstantScoreQuery) classicScore(query);
        var dismax = (DisjunctionMaxQuery) scored.getQuery();
        assertEquals(0.4f, dismax.getTieBreakerMultiplier(), 0f);
        assertEquals(3, dismax.getDisjuncts().size());
        assertTrue(dismax.getDisjuncts().contains(before));
        assertTrue(dismax.getDisjuncts().contains(after));
        var scoredSeed =
                (SecondOrderQuery)
                        dismax.getDisjuncts().stream()
                                .filter(SecondOrderQuery.class::isInstance)
                                .findFirst()
                                .orElseThrow();
        assertScored(seed, scoredSeed.getQuery());
    }

    private static BooleanQuery nestedTopN(TermQuery seed, TermQuery sibling) {
        return new BooleanQuery.Builder()
                .add(sibling, BooleanClause.Occur.SHOULD)
                .add(top(seed), BooleanClause.Occur.SHOULD)
                .setMinimumNumberShouldMatch(1)
                .build();
    }

    private static void assertOnlyNestedSeedIsScored(
            BooleanQuery query, TermQuery seed, TermQuery sibling) {
        assertEquals(1, query.getMinimumNumberShouldMatch());
        assertEquals(
                new BooleanClause(sibling, BooleanClause.Occur.SHOULD), query.clauses().get(0));
        assertScored(seed, ((SecondOrderQuery) query.clauses().get(1).getQuery()).getQuery());
    }

    public void testClassicFactorWrapsAnExistingFunctionWhenThereIsNoSecondOrderSeed()
            throws Exception {
        var external = new FunctionScoreQuery(term("plain"), DoubleValuesSource.constant(3));
        Query scored = classicScore(external);
        assertScored(external, scored);
    }

    public void testTopNSeedRetainsTheOuterFunctionAndBoost() throws Exception {
        TermQuery seed = term("seed");
        DoubleValuesSource external = DoubleValuesSource.constant(3);
        Query query = new BoostQuery(new FunctionScoreQuery(top(seed), external), 2f);

        BoostQuery scored = (BoostQuery) classicScore(query);
        assertEquals(2f, scored.getBoost(), 0f);
        FunctionScoreQuery outer = (FunctionScoreQuery) scored.getQuery();
        assertEquals(external, outer.getSource());
        assertScored(seed, ((SecondOrderQuery) outer.getWrappedQuery()).getQuery());
    }

    private static Query classicScore(Query query) throws QueryNodeException {
        FieldQueryNode node = new FieldQueryNode("title", "", 0, 0);
        node.setTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID, query);
        return new AqpScoringQueryNodeBuilder()
                .build(new AqpAdsabsScoringQueryNode(node, "read_boost", 1f));
    }

    private static void assertScored(Query expected, Query actual) {
        assertTrue(actual.toString(), actual instanceof FunctionScoreQuery);
        assertEquals(expected, ((FunctionScoreQuery) actual).getWrappedQuery());
    }

    private static TermQuery term(String value) {
        return new TermQuery(new Term("title", value));
    }

    private static TermQuery termWithHash(String value, int hash) {
        return new TermQuery(new Term("title", value)) {
            @Override
            public int hashCode() {
                return hash;
            }
        };
    }

    private static SecondOrderQuery top(Query seed) {
        return new SecondOrderQuery(seed, new SecondOrderCollectorTopN(2));
    }
}
