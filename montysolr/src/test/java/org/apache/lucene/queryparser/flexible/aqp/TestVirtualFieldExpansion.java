package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpVirtualFieldsQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public class TestVirtualFieldExpansion extends LuceneTestCase {
    public void testSingleAliasResolvesToItsRealFieldWithConfiguredWeight() throws Exception {
        Query query =
                build(
                        processor(Map.of("short", Map.of("title", 2.5f)))
                                .process(term("short", "probe")));
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = index(analyzer, "title", "probe", "short", "unrelated");
            float unboosted = index.search(new TermQuery(new Term("title", "probe")));
            assertTrue(unboosted > 0f);
            assertEquals(unboosted * 2.5f, index.search(query), 0.00001f);
            assertEquals(0f, index(analyzer, "short", "probe").search(query), 0f);
        }
    }

    public void testVirtualDisjunctionMatchesEitherRealFieldButNotAnotherAlias() throws Exception {
        var fields =
                Map.of("full", Map.of("title", 2f, "abstract", 1f), "short", Map.of("keyword", 1f));
        Query query = build(processor(fields).process(term("full", "probe")));
        try (var analyzer = new WhitespaceAnalyzer()) {
            var titleIndex = index(analyzer, "title", "probe");
            var abstractIndex = index(analyzer, "abstract", "probe");
            float titleScore = titleIndex.search(query);
            float abstractScore = abstractIndex.search(query);
            assertTrue(titleScore > 0f);
            assertTrue(abstractScore > 0f);
            assertEquals(
                    titleIndex.search(new TermQuery(new Term("title", "probe"))) * 2f,
                    titleScore,
                    0.00001f);
            assertEquals(
                    abstractIndex.search(new TermQuery(new Term("abstract", "probe"))),
                    abstractScore,
                    0.00001f);
            assertEquals(0f, index(analyzer, "keyword", "probe").search(query), 0f);
            assertEquals(0f, index(analyzer, "full", "probe").search(query), 0f);
        }
    }

    public void testAnExtensionCanRankEquivalentPhysicalDisjunctionsByTheirVirtualField()
            throws Exception {
        var destinations = Map.of("title", 1f, "abstract", 1f);
        var expansion = processor(Map.of("editorial", destinations, "ordinary", destinations));
        Query ordinary = withEditorialBoost(expansion.process(term("ordinary", "probe")));
        Query editorial = withEditorialBoost(expansion.process(term("editorial", "probe")));

        try (var analyzer = new WhitespaceAnalyzer()) {
            for (String physicalField : List.of("title", "abstract")) {
                var match = index(analyzer, physicalField, "probe");
                assertTrue(match.search(ordinary) > 0f);
                assertEquals(3 * match.search(ordinary), match.search(editorial), 0.00001f);
            }
            assertEquals(0f, index(analyzer, "keyword", "probe").search(editorial), 0f);
        }
    }

    private static Query withEditorialBoost(QueryNode expanded) throws Exception {
        return build(
                "editorial".equals(expanded.getTag("virtual-field"))
                        ? new BoostQueryNode(expanded, 3)
                        : expanded);
    }

    public void testVirtualProximityKeepsBothOperandsInOneRealField() throws Exception {
        var processor = processor(Map.of("full", Map.of("title", 2f, "abstract", 1f)));
        var near = new AqpNearQueryNode(List.of(term("full", "red"), term("full", "planet")), 1);
        Query query = build(processor.process(near));
        try (var analyzer = new WhitespaceAnalyzer()) {
            var titleIndex = index(analyzer, "title", "red planet");
            var abstractIndex = index(analyzer, "abstract", "red dusty planet");
            assertTrue(titleIndex.search(query) > 0f);
            assertTrue(abstractIndex.search(query) > 0f);
            assertEquals(
                    0f, index(analyzer, "title", "red", "abstract", "planet").search(query), 0f);
            assertEquals(
                    0f, index(analyzer, "abstract", "red distant dusty planet").search(query), 0f);
        }
    }

    public void testVirtualProximityAppliesNondefaultWeightsToTheDestinationOperands()
            throws Exception {
        var near = new AqpNearQueryNode(List.of(term("full", "red"), term("full", "planet")), 1);
        var expanded = processor(Map.of("full", Map.of("title", 2f, "abstract", 1f))).process(near);
        var clauses = expanded.getChildren().getFirst().getChildren();
        var weights = new java.util.HashMap<String, List<Float>>();
        for (var clause : clauses) {
            var values = new java.util.ArrayList<Float>();
            String field = null;
            for (var operand : clause.getChildren()) {
                if (operand
                        instanceof
                        org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode boosted) {
                    values.add(boosted.getValue());
                    operand = boosted.getChild();
                } else {
                    values.add(1f);
                }
                var term = (FieldQueryNode) operand;
                if (field == null) {
                    field = term.getFieldAsString();
                } else {
                    assertEquals(field, term.getFieldAsString());
                }
            }
            weights.put(field, values);
        }
        assertEquals(Map.of("title", List.of(2f, 2f), "abstract", List.of(1f, 1f)), weights);
    }

    public void testMixedFieldProximityOnlyMatchesTheSharedPhysicalField() throws Exception {
        var aliases =
                Map.of(
                        "full", Map.of("title", 1f, "abstract", 1f),
                        "short", Map.of("keyword", 1f));
        var near = new AqpNearQueryNode(List.of(term("full", "red"), term("title", "planet")), 1);
        Query query = build(processor(aliases).process(near));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(index(analyzer, "title", "red planet").search(query) > 0f);
            assertEquals(0f, index(analyzer, "abstract", "red planet").search(query), 0f);
            assertEquals(
                    0f, index(analyzer, "title", "red", "abstract", "planet").search(query), 0f);
        }
    }

    public void testExplicitRealFieldAndNullWeightKeepOrdinaryTermSemantics() throws Exception {
        var aliases = Map.of("full", Collections.singletonMap("title", (Float) null));
        assertEquals(
                new TermQuery(new Term("title", "probe")),
                build(processor(aliases).process(term("full", "probe"))));
        assertEquals(
                new TermQuery(new Term("keyword", "probe")),
                build(processor(aliases).process(term("keyword", "probe"))));
    }

    public void testEmptyAliasLeavesAnOrdinaryTermSearchable() throws Exception {
        var aliases = Map.of("title", Map.<String, Float>of(), "full", Map.of("abstract", 2f));
        Query query = build(processor(aliases).process(term("title", "probe")));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(index(analyzer, "title", "probe").search(query) > 0f);
            assertEquals(0f, index(analyzer, "abstract", "probe").search(query), 0f);
        }
    }

    public void testEmptyAliasDoesNotEraseAProximityQuery() throws Exception {
        var aliases = Map.of("title", Map.<String, Float>of());
        var near = new AqpNearQueryNode(List.of(term("title", "red"), term("title", "planet")), 1);
        Query query = build(processor(aliases).process(near));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(index(analyzer, "title", "red planet").search(query) > 0f);
            assertEquals(
                    0f, index(analyzer, "title", "red distant dusty planet").search(query), 0f);
        }
    }

    public void testVirtualProximityExpandsAnUnweightedDestination() throws Exception {
        var aliases = Map.of("full", Collections.singletonMap("title", (Float) null));
        var near = new AqpNearQueryNode(List.of(term("full", "red"), term("full", "planet")), 1);
        Query query = build(processor(aliases).process(near));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(index(analyzer, "title", "red planet").search(query) > 0f);
            assertEquals(0f, index(analyzer, "full", "red planet").search(query), 0f);
        }
    }

    public void testNoVirtualFieldsConfigurationIsAnErrorForFieldedTerms() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.VIRTUAL_FIELDS);
        var processor = new AqpVirtualFieldsQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        expectThrows(
                IllegalArgumentException.class, () -> processor.process(term("full", "probe")));
    }

    private static AqpVirtualFieldsQueryNodeProcessor processor(
            Map<String, Map<String, Float>> aliases) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.VIRTUAL_FIELDS, aliases);
        var processor = new AqpVirtualFieldsQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static FieldQueryNode term(String field, String text) {
        return new FieldQueryNode(field, text, 0, text.length());
    }

    private static Query build(QueryNode node) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(node);
    }

    private static MemoryIndex index(Analyzer analyzer, String... fieldsAndValues) {
        var index = new MemoryIndex();
        for (int i = 0; i < fieldsAndValues.length; i += 2) {
            index.addField(fieldsAndValues[i], fieldsAndValues[i + 1], analyzer);
        }
        return index;
    }
}
