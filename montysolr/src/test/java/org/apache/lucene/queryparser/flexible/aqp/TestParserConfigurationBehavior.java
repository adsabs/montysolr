package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.DateTools.Resolution;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpFieldQueryNodeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpExtendedLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAuthorPreProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpNormalizeFieldQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.QueryNodeParseException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

public class TestParserConfigurationBehavior extends LuceneTestCase {
    public void testUnspecifiedNearDistanceUsesTheUpdatedProximityLimit() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = adsParser(analyzer);
            parser.setDefaultProximity(1);
            Query adjacent = parser.parse("red NEAR planet", "title");
            parser.setDefaultProximity(3);
            Query wider = parser.parse("red NEAR planet", "title");
            assertEquals(Integer.valueOf(3), parser.getDefaultProximity());
            assertTrue(score(adjacent, "title", "red bright planet", analyzer) > 0f);
            assertEquals(0f, score(adjacent, "title", "red very distant planet", analyzer), 0f);
            assertTrue(score(wider, "title", "red very distant planet", analyzer) > 0f);
        }
    }

    public void testOnlyImplicitFuzzinessRequiresAConfiguredDefault() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = adsParser(analyzer);
            parser.getQueryConfigHandler()
                    .unset(AqpStandardQueryConfigHandler.ConfigurationKeys.IMPLICIT_FUZZY);

            var failure =
                    expectThrows(QueryNodeException.class, () -> parser.parse("sepal~", "title"));
            assertTrue(failure.getMessage(), failure.getMessage().contains("Configuration error:"));
            assertTrue(failure.getMessage(), failure.getMessage().contains("missing"));

            Query explicit = parser.parse("sepal~1", "title");
            assertTrue(score(explicit, "title", "sepul", analyzer) > 0f);
            assertEquals(0f, score(explicit, "title", "sopul", analyzer), 0f);
        }
    }

    public void testLocaleAndFieldResolutionChooseTheNormalizedCalendarTerms() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = adsParser(analyzer);
            parser.setLocale(Locale.UK);
            parser.setDateResolution(Resolution.YEAR);
            var resolutions = Map.<CharSequence, Resolution>of("released", Resolution.MONTH);
            parser.setDateResolutionMap(resolutions);
            Query query = parser.parse("released:[03/04/2024 TO 16/04/2024]", "title");

            assertEquals(Locale.UK, parser.getLocale());
            assertEquals(Resolution.YEAR, parser.getDateResolution());
            assertEquals(resolutions, parser.getDateResolutionMap());
            assertTrue(score(query, "released", "202404", analyzer) > 0f);
            assertEquals(0f, score(query, "released", "202403", analyzer), 0f);
            assertEquals(0f, score(query, "released", "202405", analyzer), 0f);
        }
    }

    public void testPerFieldBoostIsAppliedToScoresFromTheConfiguredAnalyzer() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = adsParser(analyzer);
            var boost = Map.of("title", 3f);
            parser.setFieldsBoost(boost);
            var query = parser.parse("title:red", "body");
            Analyzer configured = parser.getAnalyzer();
            var index = index(configured, "title", "red planet");
            float ordinary = index.search(new TermQuery(new Term("title", "red")));
            assertEquals(boost, parser.getFieldsBoost());
            assertTrue(ordinary > 0f);
            assertEquals(ordinary * 3f, index.search(query), 0.00001f);
            assertEquals(0f, score(query, "body", "red planet", configured), 0f);
        }
    }

    public void testAnalyzerConvenienceFactoriesStemTermsInBothLuceneGrammars() throws Exception {
        try (var analyzer = new EnglishAnalyzer();
                var indexedTerms = new WhitespaceAnalyzer()) {
            for (var parser :
                    new AqpQueryParser[] {
                        new AqpExtendedLuceneParser().init(analyzer),
                        new AqpStandardLuceneParser().init(analyzer)
                    }) {
                Query query = parser.parse("title:rotating", "body");
                assertTrue(score(query, "title", "rotat", indexedTerms) > 0f);
                assertEquals(0f, score(query, "title", "rotating", indexedTerms), 0f);
                assertEquals(0f, score(query, "body", "rotat", indexedTerms), 0f);
            }
        }
    }

    public void testWildcardCaseNormalizationWorksWithoutASolrRequest() throws Exception {
        try (var queryAnalyzer = new StandardAnalyzer();
                var indexAnalyzer = new WhitespaceAnalyzer()) {
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, queryAnalyzer);
            var normalizer = new AqpNormalizeFieldQueryNodeProcessor();
            normalizer.setQueryConfigHandler(config);
            var wildcard = new WildcardQueryNode("title", "StAr*", 0, 5);

            Query normalized = new AqpAdsabsQueryTreeBuilder().build(normalizer.process(wildcard));

            assertTrue(score(normalized, "title", "starlight", indexAnalyzer) > 0f);
            assertEquals(0f, score(normalized, "title", "STARLIGHT", indexAnalyzer), 0f);
            assertEquals(0f, score(normalized, "title", "planet", indexAnalyzer), 0f);
        }
    }

    public void testStandaloneAuthorPreprocessorWithoutRoutingKeepsTheLiteralField()
            throws Exception {
        var processor = new AqpAdsabsAuthorPreProcessor();
        processor.setQueryConfigHandler(new StandardQueryConfigHandler());
        var node = new FieldQueryNode("author", "Avery", 0, 5);
        Query query = new AqpAdsabsQueryTreeBuilder().build(processor.process(node));

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(score(query, "author", "Avery", analyzer) > 0f);
            assertEquals(0f, score(query, "editor", "Avery", analyzer), 0f);
            assertEquals(0f, score(query, "author", "avery", analyzer), 0f);
        }
    }

    public void testNamedExtendedGrammarKeepsTheExplicitOrAcrossFields() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = AqpExtendedLuceneParser.init("ExtendedLuceneGrammar");
            parser.setAnalyzer(analyzer);
            Query query = parser.parse("title:mars OR abstract:orbit", "title");
            assertTrue(score(query, "title", "mars", analyzer) > 0f);
            assertTrue(score(query, "abstract", "orbit", analyzer) > 0f);
            assertEquals(0f, score(query, "title", "orbit", analyzer), 0f);
        }
    }

    public void testPositionIncrementPolicyControlsTheStopwordHoleInAParsedPhrase()
            throws Exception {
        try (var queryAnalyzer = new EnglishAnalyzer();
                var indexAnalyzer = new WhitespaceAnalyzer()) {
            var parser = AqpStandardLuceneParser.init();
            parser.setAnalyzer(queryAnalyzer);
            parser.getQueryConfigHandler()
                    .unset(StandardQueryConfigHandler.ConfigurationKeys.ENABLE_POSITION_INCREMENTS);
            assertFalse(parser.getEnablePositionIncrements());
            parser.setEnablePositionIncrements(false);
            assertFalse(parser.getEnablePositionIncrements());
            Query collapsed = parser.parse("\"blue the sun\"", "title");
            parser.setEnablePositionIncrements(true);
            assertTrue(parser.getEnablePositionIncrements());
            Query withHole = parser.parse("\"blue the sun\"", "title");

            assertTrue(score(collapsed, "title", "blue sun", indexAnalyzer) > 0f);
            assertEquals(0f, score(collapsed, "title", "blue bright sun", indexAnalyzer), 0f);
            assertEquals(0f, score(withHole, "title", "blue sun", indexAnalyzer), 0f);
            assertTrue(score(withHole, "title", "blue bright sun", indexAnalyzer) > 0f);
        }
    }

    public void testDebugModeShowsTheActualQueryBuilderAndTurnsItsTraceBackOff() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = adsParser(analyzer);
            Query ordinary = parser.parse("title:probe", "body");
            var buffer = new ByteArrayOutputStream();
            PrintStream old = System.out;
            try (var stream = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
                System.setOut(stream);
                parser.setDebug(true);
                assertEquals(ordinary, parser.parse("title:probe", "body"));
                String trace = buffer.toString(StandardCharsets.UTF_8);
                assertTrue(trace, trace.contains("0. starting"));
                assertTrue(
                        trace,
                        trace.contains("builder: " + AqpFieldQueryNodeBuilder.class.getName()));
                assertTrue(trace, trace.contains("title:probe  <"));

                parser.setDebug(false);
                buffer.reset();
                assertEquals(ordinary, parser.parse("title:probe", "body"));
                assertEquals("", buffer.toString(StandardCharsets.UTF_8));
            } finally {
                System.setOut(old);
            }
        }
    }

    public void testMissingConfiguredGrammarReportsTheLoaderFailure() throws Exception {
        var buffer = new ByteArrayOutputStream();
        var previous = System.err;
        try (var diagnostics = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setErr(diagnostics);
            var failure =
                    expectThrows(
                            QueryNodeParseException.class,
                            () ->
                                    new AqpSyntaxParserLoadableImpl()
                                            .initializeGrammar("MissingFixtureGrammar"));
            assertTrue(failure.getCause() instanceof ClassNotFoundException);
        } finally {
            System.setErr(previous);
        }
        String details = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(
                details,
                details.contains("ClassNotFoundException")
                        && details.contains("MissingFixtureGrammarLexer"));
    }

    private static AqpQueryParser adsParser(Analyzer analyzer) throws Exception {
        var parser = AqpAdsabsQueryParser.init("ADS");
        parser.getQueryConfigHandler()
                .set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);
        parser.setAnalyzer(analyzer);
        return parser;
    }

    private static MemoryIndex index(Analyzer analyzer, String field, String value) {
        var index = new MemoryIndex();
        index.addField(field, value, analyzer);
        return index;
    }

    private static float score(Query query, String field, String value, Analyzer analyzer) {
        return index(analyzer, field, value).search(query);
    }
}
