package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpNormalizeFieldQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointRangeQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

import java.nio.file.Files;
import java.text.NumberFormat;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class TestFieldQueryNormalization extends SolrTestCaseJ4 {
    @BeforeClass
    public static void indexFixture() throws Exception {
        var schema = createTempDir().resolve("schema-normalization.xml");
        Files.writeString(
                schema,
                """
                <schema name="normalization" version="1.6">
                  <fieldType name="exact" class="solr.StrField"/>
                  <fieldType name="points" class="solr.IntPointField"/>
                  <fieldType name="raw" class="solr.TextField">
                    <analyzer><tokenizer class="solr.KeywordTokenizerFactory"/></analyzer>
                  </fieldType>
                  <fieldType name="lower" class="solr.TextField">
                    <analyzer><tokenizer class="solr.KeywordTokenizerFactory"/>
                      <filter class="solr.LowerCaseFilterFactory"/></analyzer>
                  </fieldType>
                  <fieldType name="folded" class="solr.TextField">
                    <analyzer><tokenizer class="solr.KeywordTokenizerFactory"/>
                      <filter class="solr.LowerCaseFilterFactory"/>
                      <filter class="solr.ASCIIFoldingFilterFactory"/></analyzer>
                  </fieldType>
                  <field name="id" type="exact" indexed="true" stored="true" required="true"/>
                  <field name="title" type="folded" indexed="true" stored="true"/>
                  <field name="abstract" type="raw" indexed="true" stored="true"/>
                  <field name="rank" type="points" indexed="true" stored="false"/>
                  <field name="title_query_normalizer" type="folded" indexed="false" stored="false"/>
                  <field name="query_normalizer" type="lower" indexed="false" stored="false"/>
                  <uniqueKey>id</uniqueKey>
                </schema>
                """);
        SolrTestSetup.initCore("solr/collection1/conf/solrconfig-wordcloud.xml", schema.toString());
        assertU(
                adoc(
                        "id",
                        "CaseTarget",
                        "title",
                        "Café arrivals",
                        "abstract",
                        "orbit",
                        "rank",
                        "10"));
        assertU(
                adoc(
                        "id",
                        "casetarget",
                        "title",
                        "Tea arrivals",
                        "abstract",
                        "shuttle",
                        "rank",
                        "20"));
        assertU(
                adoc(
                        "id",
                        "ExactLiteral",
                        "title",
                        "Distant galaxy",
                        "abstract",
                        "ORBIT",
                        "rank",
                        "30"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testFieldSpecificNormalizerOverridesTheGlobalOne() throws Exception {
        assertMatches(new WildcardQueryNode("title", "CAFÉ*", 0, 5), "CaseTarget");
    }

    public void testFuzzyQueryFallsBackToTheGlobalNormalizer() throws Exception {
        assertMatches(new FuzzyQueryNode("abstract", "ORBIT", 1f, 0, 5), "CaseTarget");
    }

    public void testWildcardOnStringFieldDoesNotApplyTheGlobalNormalizer() throws Exception {
        assertMatches(new WildcardQueryNode("id", "Case*", 0, 5), "CaseTarget");
    }

    public void testOrdinaryTermDoesNotUseTheMultiTermNormalizer() throws Exception {
        assertMatches(new FieldQueryNode("abstract", "ORBIT", 0, 5), "ExactLiteral");
    }

    public void testTermRangeNormalizesBothEndpointsBeforeSearch() throws Exception {
        var lower = new FieldQueryNode("abstract", "ORBIT", 0, 5);
        var upper = new FieldQueryNode("abstract", "ORBIT", 9, 14);
        assertMatches(new TermRangeQueryNode(lower, upper, true, true), "CaseTarget");
    }

    public void testExplicitNonAnalyzedRangeDoesNotFoldItsLiteralEndpoints() throws Exception {
        var lower = new AqpNonAnalyzedQueryNode("abstract", "ORBIT", 0, 5);
        var upper = new AqpNonAnalyzedQueryNode("abstract", "ORBIT", 9, 14);
        assertMatches(new TermRangeQueryNode(lower, upper, true, true), "ExactLiteral");
    }

    public void testNumericRangeKeepsItsPointBoundsAfterTextNormalization() throws Exception {
        var format = NumberFormat.getIntegerInstance(Locale.ROOT);
        var lower = new PointQueryNode("rank", 10, format);
        var upper = new PointQueryNode("rank", 20, format);
        var range =
                new PointRangeQueryNode(
                        lower, upper, true, false, new PointsConfig(format, Integer.class));

        assertMatches(range, "CaseTarget");
    }

    private static void assertMatches(QueryNode node, String... expected) throws Exception {
        try (var request = req()) {
            var config = new AqpAdsabsQueryConfigHandler();
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST)
                    .setRequest(request);
            config.set(
                    StandardQueryConfigHandler.ConfigurationKeys.ANALYZER,
                    request.getSchema().getQueryAnalyzer());
            var processor = new AqpNormalizeFieldQueryNodeProcessor();
            processor.setQueryConfigHandler(config);
            var query = new AqpAdsabsQueryTreeBuilder().build(processor.process(node));
            var searcher = request.getSearcher();
            var matches = new HashSet<String>();
            for (var hit : searcher.search(query, 10).scoreDocs) {
                matches.add(searcher.storedFields().document(hit.doc).get("id"));
            }
            assertEquals(Set.of(expected), matches);
        }
    }
}
