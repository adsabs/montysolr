package org.apache.lucene.queryparser.flexible.aqp.builders;


import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.queries.function.ValueSource;
import org.apache.lucene.queries.function.valuesource.ConstValueSource;
import org.apache.lucene.queries.function.valuesource.FloatFieldSource;
import org.apache.lucene.queries.function.valuesource.SumFloatFunction;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsScoringQueryNode;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.builders.StandardQueryBuilder;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SecondOrderQuery;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * @author rchyla
 * <p>
 * Will produce a FunctionScoreQuery which combines scores computed by
 * lucene with the value indexed in an index, using formula:
 * <p>
 * score = lucene_score * ( classic_factor + modifier )
 */
public class AqpScoringQueryNodeBuilder implements StandardQueryBuilder {

    public static final String TOPN_OWNED_SCORING_TAG = "aqp.topn.owned.scoring.tag";

    @SuppressWarnings("unchecked")
    public Query build(QueryNode queryNode) throws QueryNodeException {
        AqpAdsabsScoringQueryNode scoringNode = (AqpAdsabsScoringQueryNode) queryNode;
        Query query = (Query) queryNode.getChildren().get(0)
                .getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID);
        Object ownedTag = queryNode.getTag(TOPN_OWNED_SCORING_TAG);
        Set<Query> ownedScoring = ownedTag instanceof Set<?> ? (Set<Query>) ownedTag : null;
        return applyClassicScoring(query, scoringNode.getSource(), scoringNode.getModifier(), ownedScoring);
    }

    public static Query applyClassicScoring(
            Query query, String source, float modifier, Set<Query> ownedScoring) {
        if (ownedScoring != null && ownedScoring.contains(query)) {
            return query;
        }
        Query pushed = pushClassicScore(query, source, modifier, true, ownedScoring);
        return pushed == null ? wrapQuery(query, source, modifier) : pushed;
    }

    private static boolean containsOwnedScoring(Query query, Set<Query> ownedScoring) {
        if (ownedScoring == null) {
            return false;
        }
        if (ownedScoring.contains(query)) {
            return true;
        }
        if (query instanceof FunctionScoreQuery functionScoreQuery) {
            return containsOwnedScoring(functionScoreQuery.getWrappedQuery(), ownedScoring);
        }
        if (query instanceof BoostQuery boostQuery) {
            return containsOwnedScoring(boostQuery.getQuery(), ownedScoring);
        }
        if (query instanceof ConstantScoreQuery constantScoreQuery) {
            return containsOwnedScoring(constantScoreQuery.getQuery(), ownedScoring);
        }
        if (query instanceof SecondOrderQuery secondOrderQuery) {
            return containsOwnedScoring(secondOrderQuery.getQuery(), ownedScoring);
        }
        if (query instanceof BooleanQuery booleanQuery) {
            for (BooleanClause clause : booleanQuery.clauses()) {
                if (containsOwnedScoring(clause.getQuery(), ownedScoring)) {
                    return true;
                }
            }
        }
        if (query instanceof DisjunctionMaxQuery disjunctionMaxQuery) {
            for (Query disjunct : disjunctionMaxQuery.getDisjuncts()) {
                if (containsOwnedScoring(disjunct, ownedScoring)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Query pushClassicScore(
            Query query, String source, float modifier, boolean scoreOrdinaryBranches,
            Set<Query> ownedScoring) {
        if (containsOwnedScoring(query, ownedScoring)) {
            return null;
        }
        if (query instanceof SecondOrderQuery secondOrderQuery) {
            Query seedQuery = secondOrderQuery.getQuery();
            if (containsOwnedScoring(seedQuery, ownedScoring)) {
                return wrapQuery(query, source, modifier);
            }
            Query seed = pushClassicScore(seedQuery, source, modifier, true, ownedScoring);
            if (seed == null) {
                seed = wrapQuery(seedQuery, source, modifier);
            }
            return new SecondOrderQuery(seed, secondOrderQuery.getcollector());
        }
        if (query instanceof BoostQuery boostQuery) {
            Query wrapped = pushClassicScore(
                    boostQuery.getQuery(), source, modifier, scoreOrdinaryBranches, ownedScoring);
            return wrapped == null ? null : new BoostQuery(wrapped, boostQuery.getBoost());
        }
        if (query instanceof FunctionScoreQuery functionScoreQuery) {
            Query wrapped = pushClassicScore(functionScoreQuery.getWrappedQuery(), source, modifier,
                    scoreOrdinaryBranches, ownedScoring);
            return wrapped == null ? null : new FunctionScoreQuery(wrapped, functionScoreQuery.getSource());
        }
        if (query instanceof ConstantScoreQuery constantScoreQuery) {
            Query wrapped = pushClassicScore(
                    constantScoreQuery.getQuery(), source, modifier, false, ownedScoring);
            return wrapped == null ? null : new ConstantScoreQuery(wrapped);
        }
        if (query instanceof BooleanQuery booleanQuery) {
            List<BooleanClause> clauses = booleanQuery.clauses();
            BooleanQuery.Builder builder = null;
            for (int i = 0; i < clauses.size(); i++) {
                BooleanClause clause = clauses.get(i);
                if (containsOwnedScoring(clause.getQuery(), ownedScoring)) {
                    if (builder != null) {
                        builder.add(clause);
                    }
                    continue;
                }
                Query wrapped = pushClassicScore(clause.getQuery(), source, modifier,
                        scoreOrdinaryBranches && clause.isScoring(), ownedScoring);
                if (builder == null && wrapped != null) {
                    builder = new BooleanQuery.Builder()
                            .setMinimumNumberShouldMatch(booleanQuery.getMinimumNumberShouldMatch());
                    for (int previous = 0; previous < i; previous++) {
                        BooleanClause previousClause = clauses.get(previous);
                        if (scoreOrdinaryBranches && previousClause.isScoring()
                                && !containsOwnedScoring(previousClause.getQuery(), ownedScoring)) {
                            builder.add(wrapQuery(previousClause.getQuery(), source, modifier),
                                    previousClause.getOccur());
                        } else {
                            builder.add(previousClause);
                        }
                    }
                }
                if (builder != null) {
                    if (wrapped != null) {
                        builder.add(wrapped, clause.getOccur());
                    } else if (scoreOrdinaryBranches && clause.isScoring()
                            && !containsOwnedScoring(clause.getQuery(), ownedScoring)) {
                        builder.add(wrapQuery(clause.getQuery(), source, modifier), clause.getOccur());
                    } else {
                        builder.add(clause);
                    }
                }
            }
            return builder == null ? null : builder.build();
        }
        if (query instanceof DisjunctionMaxQuery disjunctionMaxQuery) {
            Collection<Query> disjuncts = disjunctionMaxQuery.getDisjuncts();
            List<Query> wrappedDisjuncts = null;
            int index = 0;
            for (Query disjunct : disjuncts) {
                if (containsOwnedScoring(disjunct, ownedScoring)) {
                    index++;
                    continue;
                }
                Query wrapped = pushClassicScore(disjunct, source, modifier, scoreOrdinaryBranches, ownedScoring);
                if (wrapped != null) {
                    if (wrappedDisjuncts == null) {
                        wrappedDisjuncts = new ArrayList<>(disjuncts);
                        if (scoreOrdinaryBranches) {
                            for (int previous = 0; previous < index; previous++) {
                                if (!containsOwnedScoring(wrappedDisjuncts.get(previous), ownedScoring)) {
                                    wrappedDisjuncts.set(previous,
                                            wrapQuery(wrappedDisjuncts.get(previous), source, modifier));
                                }
                            }
                        }
                    }
                    wrappedDisjuncts.set(index, wrapped);
                } else if (wrappedDisjuncts != null && scoreOrdinaryBranches
                        && !containsOwnedScoring(disjunct, ownedScoring)) {
                    wrappedDisjuncts.set(index, wrapQuery(disjunct, source, modifier));
                }
                index++;
            }
            return wrappedDisjuncts == null ? null
                    : new DisjunctionMaxQuery(wrappedDisjuncts, disjunctionMaxQuery.getTieBreakerMultiplier());
        }
        return null;
    }

    public static Query wrapQuery(Query q, String source, float modifier) {
        ValueSource vs = new SumFloatFunction(new ValueSource[]{
                new FloatFieldSource(source), // classic score
                new ConstValueSource(modifier) // modifier of how much lucene score to use
        });

        return FunctionScoreQuery.boostByValue(q, vs.asDoubleValuesSource());
    }

}

