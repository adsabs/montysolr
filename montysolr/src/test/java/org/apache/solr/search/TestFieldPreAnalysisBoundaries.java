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

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsFieldNodePreAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermRangeQuery;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.nio.file.Paths;
import java.text.FieldPosition;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** End-to-end boundaries for ADS field pre-analysis rewrites. */
public class TestFieldPreAnalysisBoundaries extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = TestAqpAdsabsSolrSearch.getSchemaFile();
        configString =
                SolrTestSetup.getRepoUrl(
                                Paths.get(
                                        "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml"))
                        .getFile();
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        try {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        } finally {
            super.tearDown();
        }
    }

    public void testQuotedYearRangeUsesInclusiveBoundsOnTheYearField() throws Exception {
        assertU(adoc("id", "97001", "bibcode", "year-range-lower-outside", "year", "1999"));
        assertU(adoc("id", "97002", "bibcode", "year-range-lower", "year", "2000"));
        assertU(adoc("id", "97003", "bibcode", "year-range-middle", "year", "2005"));
        assertU(adoc("id", "97004", "bibcode", "year-range-upper", "year", "2010"));
        assertU(adoc("id", "97005", "bibcode", "year-range-upper-outside", "year", "2011"));
        assertU(adoc("id", "97006", "bibcode", "year-lookalike-title", "title", "2000 2010"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "year:\"2000-2010\"", "fl", "id"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='97002']",
                "//doc/str[@name='id'][.='97003']",
                "//doc/str[@name='id'][.='97004']");

        Query titlePhrase = parse("title:\"2000-2010\"");
        assertFalse(
                "the year-only rewrite must not turn a title phrase into a range: " + titlePhrase,
                titlePhrase instanceof TermRangeQuery);
    }

    public void testPreAnalysisLeavesNoncanonicalYearPhrasesForTheOtherProcessors()
            throws Exception {
        var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());
        for (String text : new String[] {"2000-201", "2000-20x0", "2000/2010"}) {
            var output =
                    processor.process(new QuotedFieldQueryNode("year", text, 0, text.length()));
            assertTrue(
                    "pre-analysis treated " + text + " as a canonical year range: " + output,
                    output instanceof QuotedFieldQueryNode);
            assertEquals(text, ((QuotedFieldQueryNode) output).getTextAsString());
        }
    }

    public void testHumanizedPublicationYearSearchesItsMappedDateField() throws Exception {
        assertU(
                adoc(
                        "id",
                        "97011",
                        "bibcode",
                        "pubdate-range-start",
                        "pubdate",
                        "2012",
                        "date",
                        "2012-01-01T00:00:00Z"));
        assertU(
                adoc(
                        "id",
                        "97012",
                        "bibcode",
                        "pubdate-range-end",
                        "pubdate",
                        "2012",
                        "date",
                        "2012-12-31T00:00:00Z"));
        assertU(
                adoc(
                        "id",
                        "97013",
                        "bibcode",
                        "pubdate-range-outside",
                        "pubdate",
                        "2013",
                        "date",
                        "2013-01-01T00:00:00Z"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "pubdate:2012", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='97011']",
                "//doc/str[@name='id'][.='97012']");
    }

    public void testQuotedYearRewriteKeepsBothBoundsOnTheirOriginalDigits() throws Exception {
        var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());
        String input = "prefix 2000-2010 suffix";
        int start = input.indexOf("2000");
        var source = new QuotedFieldQueryNode("year", "2000-2010", start, start + 9);
        var range = (TermRangeQueryNode) processor.process(source);
        var lower = range.getLowerBound();
        var upper = range.getUpperBound();
        assertEquals("2000", input.substring(lower.getBegin(), lower.getEnd()));
        assertEquals("2010", input.substring(upper.getBegin(), upper.getEnd()));
        assertEquals("-", input.substring(lower.getEnd(), upper.getBegin()));
    }

    public void testSyntheticLowerDateEndpointInheritsTheUpperYearsCalendarWindow()
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(
                        "aqp.humanized.dates", "pubdate:date",
                        "aqp.dateFormat", "yyyy-MM-dd'T'HH:mm:ss",
                        "aqp.timestampFormat", "yyyy-MM-dd'T'HH:mm:ss.SSS"));
        try (SolrQueryRequest request = req()) {
            config.set(
                    StandardQueryConfigHandler.ConfigurationKeys.ANALYZER,
                    request.getSchema().getQueryAnalyzer());
            var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
            processor.setQueryConfigHandler(config);
            var node =
                    new TermRangeQueryNode(
                            new FieldQueryNode("pubdate", "*", 0, 0),
                            new FieldQueryNode("pubdate", "2012", 10, 14),
                            true,
                            true);
            var range = (TermRangeQueryNode) processor.process(node);
            assertEquals("date", range.getField().toString());
            assertEquals("2011-01-01T00:00:01", range.getLowerBound().getTextAsString());
            assertEquals("2012-12-31T23:59:59", range.getUpperBound().getTextAsString());
        }
    }

    public void testSyntheticUpperDateEndpointClosesTheDayButTypedStarStaysOpen() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(
                        "aqp.humanized.dates", "pubdate:date",
                        "aqp.dateFormat", "yyyy-MM-dd'T'HH:mm:ss",
                        "aqp.timestampFormat", "yyyy-MM-dd'T'HH:mm:ss.SSS"));
        try (var analyzer = new KeywordAnalyzer()) {
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
            processor.setQueryConfigHandler(config);
            String date = "2012-02-29T00:00:00";

            var shorthand =
                    (TermRangeQueryNode)
                            processor.process(
                                    new TermRangeQueryNode(
                                            new FieldQueryNode(
                                                    "pubdate", date, 8, 8 + date.length()),
                                            new FieldQueryNode("pubdate", "*", 0, 0),
                                            true,
                                            true));
            assertEquals("date", shorthand.getField().toString());
            assertEquals(date, shorthand.getLowerBound().getTextAsString());
            assertEquals("2012-02-29T23:59:59", shorthand.getUpperBound().getTextAsString());

            int star = 8 + date.length() + 4;
            var open =
                    (TermRangeQueryNode)
                            processor.process(
                                    new TermRangeQueryNode(
                                            new FieldQueryNode(
                                                    "pubdate", date, 8, 8 + date.length()),
                                            new FieldQueryNode("pubdate", "*", star, star + 1),
                                            true,
                                            true));
            assertEquals("date", open.getField().toString());
            assertEquals(date, open.getLowerBound().getTextAsString());
            assertEquals("", open.getUpperBound().getTextAsString());
        }
    }

    public void testReboundSyntheticLowerDateEndpointKeepsTheExtendedWindow() throws Exception {
        var range = processReboundDateEndpoint(true);
        assertEquals("2012-01-01T00:00:01", range.getLowerBound().getTextAsString());
        assertEquals("3012-12-31T23:59:59", range.getUpperBound().getTextAsString());
    }

    public void testReboundSyntheticUpperDateEndpointKeepsTheExtendedWindow() throws Exception {
        var range = processReboundDateEndpoint(false);
        assertEquals("3012-01-01T00:00:00", range.getLowerBound().getTextAsString());
        assertEquals("4011-12-31T23:59:59", range.getUpperBound().getTextAsString());
    }

    private TermRangeQueryNode processReboundDateEndpoint(boolean lower) throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(
                        "aqp.humanized.dates", "pubdate:date",
                        "aqp.dateFormat", "yyyy-MM-dd'T'HH:mm:ss",
                        "aqp.timestampFormat", "yyyy-MM-dd'T'HH:mm:ss.SSS"));
        try (SolrQueryRequest request = req()) {
            config.set(
                    StandardQueryConfigHandler.ConfigurationKeys.ANALYZER,
                    request.getSchema().getQueryAnalyzer());
            var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
            processor.setQueryConfigHandler(config);
            var star =
                    new FieldQueryNode("pubdate", "*", 0, 0) {
                        @Override
                        public void setField(CharSequence field) {
                            super.setField(field);
                            if ("date".contentEquals(field)) {
                                setBegin(8);
                                setEnd(9);
                            }
                        }
                    };
            var year = new FieldQueryNode("pubdate", "3012", 10, 14);
            return (TermRangeQueryNode)
                    processor.process(
                            new TermRangeQueryNode(
                                    lower ? star : year, lower ? year : star, true, true));
        }
    }

    public void testTimestampMappingUsesUtcEvenWhenTheHostUsesAnotherTimeZone() throws Exception {
        var previous = TimeZone.getDefault();
        try (var analyzer = new KeywordAnalyzer()) {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            config.set(
                    AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                    Map.of(
                            "aqp.humanized.dates", "observed:date:timestamp",
                            "aqp.dateFormat", "yyyy-MM-dd'T'HH:mm:ss",
                            "aqp.timestampFormat", "yyyy-MM-dd'T'HH:mm:ss.SSS"));
            var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
            processor.setQueryConfigHandler(config);

            String leapDay = "2020-02-29T00:00:00";
            var range =
                    (TermRangeQueryNode)
                            processor.process(
                                    new FieldQueryNode("observed", leapDay, 0, leapDay.length()));
            assertEquals("date", range.getField().toString());
            assertEquals("2020-02-29T00:00:00.000", range.getLowerBound().getTextAsString());
            assertEquals("2020-03-01T00:00:00.000", range.getUpperBound().getTextAsString());
            assertFalse(range.isUpperInclusive());
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    public void testConfiguredConstantScoringOnlyWrapsTheRequestedField() throws Exception {
        assertU(
                adoc(
                        "id",
                        "97021",
                        "bibcode",
                        "fieldboundaryprobe",
                        "title",
                        "fieldboundaryprobe"));
        assertU(adoc("id", "97022", "bibcode", "fieldboundaryprobe", "title", "othertext"));
        assertU(commit("waitSearcher", "true"));

        Query nested =
                parse(
                        "bibcode:fieldboundaryprobe AND title:fieldboundaryprobe",
                        "aqp.constant_scoring",
                        "bibcode^3");
        String rendered = nested.toString("field");
        assertTrue(rendered, rendered.contains("ConstantScore(bibcode:fieldboundaryprobe)"));
        assertFalse(rendered, rendered.contains("ConstantScore(title:"));

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "bibcode:fieldboundaryprobe AND title:fieldboundaryprobe",
                        "aqp.constant_scoring",
                        "bibcode^3",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='97021']");
    }

    public void testLargeBooleanQuerySharesDateAndConstantScorePolicyLookups() throws Exception {
        var reads = new HashMap<Object, Integer>();
        var settings =
                new HashMap<>(
                        Map.of(
                                "aqp.humanized.dates", "pubdate:date",
                                "aqp.dateFormat", "yyyy",
                                "aqp.timestampFormat", "yyyy-MM-dd'T'HH:mm:ss.SSS",
                                "aqp.constant_scoring", "bibcode^3")) {
                    @Override
                    public String get(Object key) {
                        reads.merge(key, 1, Integer::sum);
                        return super.get(key);
                    }
                };
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, settings);
        var processor = new AqpAdsabsFieldNodePreAnalysisProcessor();
        processor.setQueryConfigHandler(config);

        var clauses = new ArrayList<QueryNode>();
        for (int i = 0; i < 12; i++) {
            clauses.add(new FieldQueryNode("pubdate", Integer.toString(2000 + i), 0, 4));
            clauses.add(new FieldQueryNode("bibcode", "record" + i, 0, 8));
        }
        try (var analyzer = new KeywordAnalyzer()) {
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            var processed = processor.process(new BooleanQueryNode(clauses));
            var query = new AqpAdsabsQueryTreeBuilder().build(processed).toString();
            assertTrue(query, query.contains("date:[2000 TO 2001}"));
            assertTrue(query, query.contains("ConstantScore(bibcode:record11)"));
        }
        assertTrue(reads.toString(), reads.getOrDefault("aqp.humanized.dates", 0) <= 2);
        assertTrue(reads.toString(), reads.getOrDefault("aqp.constant_scoring", 0) <= 2);
    }

    public void testNumberDateFormatWritesEpochAndDateInputsIntoTheSuppliedBuffer()
            throws Exception {
        try (var request = req()) {
            var format = numberDateFormat(request);
            var instant = Instant.parse("2000-02-29T12:30:00Z");

            assertEquals(
                    "date=2000-02-29T12:30:00",
                    format.format(
                                    instant.toEpochMilli() + 0.5,
                                    new StringBuffer("date="),
                                    new FieldPosition(0))
                            .toString());
            assertEquals(
                    "date=2000-02-29T12:30:00",
                    format.format(
                                    Date.from(instant),
                                    new StringBuffer("date="),
                                    new FieldPosition(0))
                            .toString());
        }
    }

    public void testNumberDateFormatParsesFromTheSuppliedCursorAndRejectsInvalidDates()
            throws Exception {
        try (var request = req()) {
            var format = numberDateFormat(request);
            String source = "date=2000-02-29T12:30:00Z";
            var position = new ParsePosition(5);
            assertEquals(
                    Instant.parse("2000-02-29T12:30:00Z").toEpochMilli(),
                    format.parse(source, position).longValue());
            assertEquals(source.length() - 1, position.getIndex());

            var error = new ParsePosition(5);
            assertNull(format.parse("date=2001-02-29T12:30:00Z", error));
            assertEquals(5, error.getIndex());
            assertTrue(error.getErrorIndex() >= 5);
        }
    }

    private static AqpAdsabsQParser.NumberDateFormat numberDateFormat(SolrQueryRequest request)
            throws SyntaxError {
        var parser = (AqpAdsabsQParser) QParser.getParser("id:97021", "aqp", request);
        var formatter = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
        formatter.setTimeZone(TimeZone.getTimeZone("UTC"));
        formatter.setLenient(false);
        return parser.new NumberDateFormat(formatter);
    }

    private Query parse(String query, String... options) throws Exception {
        String[] parameters = new String[options.length + 4];
        parameters[0] = "defType";
        parameters[1] = "aqp";
        parameters[2] = "q";
        parameters[3] = query;
        System.arraycopy(options, 0, parameters, 4, options.length);
        try (SolrQueryRequest request = req(parameters)) {
            return getParser(request).parse();
        }
    }
}
