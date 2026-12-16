package org.apache.lucene.queryparser.flexible.aqp;

import org.antlr.runtime.ANTLRStringStream;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQDATEProcessor;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;

public class TestDateRangeSourceBounds extends LuceneTestCase {
    public void testBothCalendarAlternativesKeepTheOriginalYearSpans() throws Exception {
        String query = "title:nebula AND 1996-2004";
        var processor = processor(new AqpAdsabsQueryConfigHandler());
        var ranges = ranges(processor, query);
        assertEquals(2, ranges.size());
        var year = rangeFor(ranges, "year");
        assertEquals("1996", year.getLowerBound().getTextAsString());
        assertEquals("2004", year.getUpperBound().getTextAsString());
        assertTrue(year.isUpperInclusive());
        var date = rangeFor(ranges, "date");
        assertEquals("1996-01-01T00:00:00Z", date.getLowerBound().getTextAsString());
        assertEquals("2005-01-01T00:00:00Z", date.getUpperBound().getTextAsString());
        assertFalse(date.isUpperInclusive());
        for (var range : ranges) {
            assertSource(query, "1996", range.getLowerBound());
            assertSource(query, "2004", range.getUpperBound());
        }
    }

    public void testOpenCalendarRangeRewritesOnlyTheTypedBound() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_DATE_RANGE_FIELD,
                "published");
        var processor = processor(config);

        String through = "title:nebula AND -2004";
        var upper = ranges(processor, through).getFirst();
        assertEquals("published", upper.getField().toString());
        assertEquals("*", upper.getLowerBound().getTextAsString());
        assertEquals("2005-01-01T00:00:00Z", upper.getUpperBound().getTextAsString());
        assertFalse(upper.isUpperInclusive());
        assertSource(through, "2004", upper.getUpperBound());

        String from = "title:nebula AND 1996-";
        var lower = ranges(processor, from).getFirst();
        assertEquals("published", lower.getField().toString());
        assertEquals("1996-01-01T00:00:00Z", lower.getLowerBound().getTextAsString());
        assertEquals("*", lower.getUpperBound().getTextAsString());
        assertTrue(lower.isLowerInclusive());
        assertSource(from, "1996", lower.getLowerBound());
    }

    public void testSyntheticOpenBoundsArePositionedOutsideTheDash() throws Exception {
        var processor = processor(new AqpAdsabsQueryConfigHandler());
        String through = "title:nebula AND -2004";
        int leadingDash = through.indexOf('-');
        var lower = ranges(processor, through).getFirst().getLowerBound();
        assertEquals("*", lower.getTextAsString());
        assertEquals(leadingDash - 1, lower.getBegin());
        assertEquals(leadingDash, lower.getEnd());

        String from = "title:nebula AND 1996-";
        int trailingDash = from.indexOf('-');
        var upper = ranges(processor, from).getFirst().getUpperBound();
        assertEquals("*", upper.getTextAsString());
        assertEquals(trailingDash + 1, upper.getBegin());
        assertEquals(trailingDash + 2, upper.getEnd());
    }

    public void testExplicitYearRangeDoesNotSearchTheCalendarDateField() throws Exception {
        String query = "title:nebula AND year:1996-2004";
        var ranges = ranges(processor(new AqpAdsabsQueryConfigHandler()), query);
        assertEquals(1, ranges.size());
        var year = rangeFor(ranges, "year");
        assertTrue(year.isUpperInclusive());
        assertSource(query, "1996", year.getLowerBound());
        assertSource(query, "2004", year.getUpperBound());
    }

    public void testExplicitConfiguredDateFieldExpandsYearBoundsInsideAGroup() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_DATE_RANGE_FIELD,
                "published");
        String query = "published:(1996-2004)";
        var parsed = ranges(processor(config), query);

        assertEquals(1, parsed.size());
        var range = rangeFor(parsed, "published");
        assertEquals("1996-01-01T00:00:00Z", range.getLowerBound().getTextAsString());
        assertEquals("2005-01-01T00:00:00Z", range.getUpperBound().getTextAsString());
        assertFalse(range.isUpperInclusive());
        assertSource(query, "1996", range.getLowerBound());
        assertSource(query, "2004", range.getUpperBound());
    }

    public void testStandaloneParserKeepsAnUnfieldedYearRangeWithoutAddingACalendarClause()
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);
        var parsed = ranges(processor(config), "1996-2004");

        assertEquals(1, parsed.size());
        var year = rangeFor(parsed, "year");
        assertEquals("1996", year.getLowerBound().getTextAsString());
        assertEquals("2004", year.getUpperBound().getTextAsString());
        assertTrue(year.isUpperInclusive());
    }

    public void testUnfieldedYearRangeUsesConfiguredCalendarAndDateFields() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_DATE_RANGE_FIELD,
                "published");
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, true);

        var parsed = ranges(processor(config), "1996-2004");

        assertEquals(2, parsed.size());
        var year = rangeFor(parsed, "year");
        assertEquals("1996", year.getLowerBound().getTextAsString());
        assertEquals("2004", year.getUpperBound().getTextAsString());
        var published = rangeFor(parsed, "published");
        assertEquals("1996-01-01T00:00:00Z", published.getLowerBound().getTextAsString());
        assertEquals("2005-01-01T00:00:00Z", published.getUpperBound().getTextAsString());
        assertFalse(published.isUpperInclusive());
    }

    public void testExplicitYearRangeStaysUnexpandedWhenYearIsTheConfiguredDateField()
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_DATE_RANGE_FIELD, "year");
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, true);

        var parsed = ranges(processor(config), "year:1996-2004");

        assertEquals(1, parsed.size());
        var range = rangeFor(parsed, "year");
        assertEquals("1996", range.getLowerBound().getTextAsString());
        assertEquals("2004", range.getUpperBound().getTextAsString());
        assertTrue(range.isUpperInclusive());
    }

    public void testFiscalRangeFromAnExtensionDoesNotAddAYearClause() throws Exception {
        var config = fiscalPeriodConfig();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);

        var range = fiscalRange(processor(config), "FY23", "FY24");
        assertEquals("fiscal_period", range.getField().toString());
    }

    public void testCalendarExpansionPreservesAlphanumericFiscalEndpoints() throws Exception {
        var config = fiscalPeriodConfig();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, true);

        var range = fiscalRange(processor(config), "FY23", "FY24");
        assertEquals("fiscal_period", range.getField().toString());
        assertEquals("FY23", range.getLowerBound().getTextAsString());
        assertEquals("FY24", range.getUpperBound().getTextAsString());
        assertTrue(range.isUpperInclusive());
    }

    public void testMixedDateAndFiscalRangeExpandsOnlyTheCalendarEndpoint() throws Exception {
        var range = fiscalRange(processor(fiscalPeriodConfig()), "2023", "FY24");

        assertEquals("fiscal_period", range.getField().toString());
        assertEquals("2023-01-01T00:00:00Z", range.getLowerBound().getTextAsString());
        assertEquals("FY24", range.getUpperBound().getTextAsString());
        assertTrue(range.isUpperInclusive());
    }

    public void testMissingDefaultFieldReportsTheConfigurationProblem() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_DATE_RANGE_FIELD);
        QueryNodeException error =
                expectThrows(
                        QueryNodeException.class, () -> ranges(processor(config), "1996-2004"));
        assertEquals(
                "DefaultDateRangeField is missing from configuration",
                error.getMessageObject().getArguments()[0]);
    }

    private static AqpAdsabsQueryConfigHandler fiscalPeriodConfig() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_DATE_RANGE_FIELD,
                "fiscal_period");
        return config;
    }

    private static TermRangeQueryNode fiscalRange(
            AqpQDATEProcessor processor, String lower, String upper) throws Exception {
        // An alternative grammar can attach a non-calendar range to the QDATE marker.
        String source = lower + "-" + upper;
        var tree = (AqpANTLRNode) new ADSSyntaxParser().parse("2023-2024", "");
        var date = tree.findChild("QDATE");
        var value = (AqpANTLRNode) date.getChildren().getFirst();
        value.getTree().getToken().setInputStream(new ANTLRStringStream(source));
        value.setTokenInput(source);

        var found = new ArrayList<TermRangeQueryNode>();
        collect(processor.process(tree), found);
        assertEquals(1, found.size());
        var range = found.getFirst();
        assertSource(source, lower, range.getLowerBound());
        assertSource(source, upper, range.getUpperBound());
        return range;
    }

    private static AqpQDATEProcessor processor(AqpAdsabsQueryConfigHandler config) {
        var processor = new AqpQDATEProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static List<TermRangeQueryNode> ranges(AqpQDATEProcessor processor, String query)
            throws Exception {
        var ranges = new ArrayList<TermRangeQueryNode>();
        collect(processor.process(new ADSSyntaxParser().parse(query, "")), ranges);
        return ranges;
    }

    private static void collect(QueryNode node, List<TermRangeQueryNode> ranges) {
        if (node instanceof TermRangeQueryNode range) {
            ranges.add(range);
        } else if (node.getChildren() != null) {
            for (var child : node.getChildren()) {
                collect(child, ranges);
            }
        }
    }

    private static TermRangeQueryNode rangeFor(List<TermRangeQueryNode> ranges, String field) {
        return ranges.stream()
                .filter(range -> field.contentEquals(range.getField()))
                .findFirst()
                .orElseThrow();
    }

    private static void assertSource(String text, String expected, FieldQueryNode node) {
        assertEquals(expected, text.substring(node.getBegin(), node.getEnd()));
    }
}
