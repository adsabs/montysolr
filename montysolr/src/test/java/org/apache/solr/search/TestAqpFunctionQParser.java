package org.apache.solr.search;

import org.apache.lucene.queryparser.flexible.aqp.NestedParseException;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.params.ModifiableSolrParams;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class TestAqpFunctionQParser extends LuceneTestCase {
    private static AqpFunctionQParser args(String... values) throws ParseException {
        var parser = new AqpFunctionQParser("", null, new ModifiableSolrParams(), null);
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        Arrays.stream(values)
                                .map(value -> new OriginalInput(value, 0, value.length()))
                                .toList()));
        return parser;
    }

    private static AqpFunctionQParser quotedArgument(String value) throws ParseException {
        String arguments = value + ",7";
        var parser = new AqpFunctionQParser(arguments, null, new ModifiableSolrParams(), null);
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        new OriginalInput(arguments, 0, arguments.length()),
                        new ArrayList<>(
                                List.of(
                                        new OriginalInput(value, 0, value.length()),
                                        new OriginalInput(
                                                "7", value.length() + 1, arguments.length())))));
        return parser;
    }

    public void testIntegerBoundsAndSyntaxErrors() throws Exception {
        assertEquals(Integer.MAX_VALUE, args("2147483647").parseInt());
        assertEquals(Integer.MIN_VALUE, args("-2147483648").parseInt());
        for (String value : new String[]{"", "\"\"", "author:\"Example, A\"",
                "2147483648", "-2147483649", "'2'"}) {
            SyntaxError error = expectThrows(SyntaxError.class, () -> args(value).parseInt());
            assertTrue(error.getCause() instanceof NumberFormatException);
        }
    }

    public void testFloatingPointArgumentsConsumeValidNumbers() throws Exception {
        var parser = args("-0.125", "3.25");
        assertEquals(-0.125, parser.parseDouble(), 0);
        assertEquals(3.25f, parser.parseFloat(), 0);
        assertFalse(parser.hasMoreArguments());
    }

    public void testFloatingPointArgumentsRejectQuotedNumbers() throws Exception {
        var doubleParser = quotedArgument("\"4.5\"");
        assertEquals("4.5", doubleParser.parseArg());
        SyntaxError doubleError = expectThrows(SyntaxError.class, doubleParser::parseDouble);
        assertTrue(doubleError.getMessage(), doubleError.getMessage().contains("quoted string"));

        var floatParser = quotedArgument("\"5.5\"");
        assertEquals("5.5", floatParser.parseArg());
        SyntaxError floatError = expectThrows(SyntaxError.class, floatParser::parseFloat);
        assertTrue(floatError.getMessage(), floatError.getMessage().contains("quoted string"));
    }

    public void testParseIdPreservesRawDelimitersAndReportsMissingArgumentSpans() throws Exception {
        String sourceText = "pos({!term f=author v='Example, A'},sum(1,2))";
        String nestedQuery = "{!term f=author v='Example, A'}";
        String nestedFunction = "sum(1,2)";
        int sourceStart = 37;
        int queryStart = sourceStart + sourceText.indexOf(nestedQuery);
        int functionStart = sourceStart + sourceText.indexOf(nestedFunction);
        var source = new OriginalInput(sourceText, sourceStart, sourceStart + sourceText.length());
        var query = new OriginalInput(nestedQuery, queryStart, queryStart + nestedQuery.length());
        var function =
                new OriginalInput(
                        nestedFunction, functionStart, functionStart + nestedFunction.length());
        var parser = new AqpFunctionQParser("", null, new ModifiableSolrParams(), null);
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos", null, source, new ArrayList<>(List.of(query, function))));

        assertEquals(nestedQuery, parser.parseId());
        assertTrue(parser.hasMoreArguments());
        assertEquals(nestedFunction, parser.parseId());
        assertFalse(parser.hasMoreArguments());

        NestedParseException exhausted = expectThrows(NestedParseException.class, parser::parseId);
        assertTrue(exhausted.getMessage(), exhausted.getMessage().contains("none is available"));
        assertTrue(exhausted.getMessage(), exhausted.getMessage().contains(source.toString()));
        assertTrue(exhausted.getMessage(), exhausted.getMessage().contains(query.toString()));
    }

    public void testIntegerParsingAcceptsDoubleQuotedDigits() throws Exception {
        assertEquals(42, args("\"42\"").parseInt());
    }

    public void testValueSourcesPreserveLongPrecisionAndLiteralText() throws Exception {
        var parser = args("9007199254740993", "-2.125", "16777217.0", "spiral", "\"42\"");
        var values = parser.parseValueSourceList();
        assertEquals(5, values.size());
        assertEquals(9_007_199_254_740_993L, values.get(0).getValues(Map.of(), null).longVal(0));
        assertEquals(-2.125, values.get(1).getValues(Map.of(), null).doubleVal(0), 0);
        assertEquals(16_777_217.0, values.get(2).getValues(Map.of(), null).doubleVal(0), 0);
        assertEquals("spiral", values.get(3).getValues(Map.of(), null).strVal(0));
        assertEquals("\"42\"", values.get(4).getValues(Map.of(), null).strVal(0));
        assertFalse(parser.hasMoreArguments());
        assertTrue(parser.parseValueSourceList().isEmpty());
    }

    public void testIntegerValueSourcesKeepLongLimitsAndDoNotRoundOverflowingLiterals()
            throws Exception {
        var parser =
                args(
                        "-9223372036854775808",
                        "9223372036854775807",
                        "-9223372036854775809",
                        "9223372036854775808");
        var values = parser.parseValueSourceList();

        assertEquals(Long.MIN_VALUE, values.get(0).getValues(Map.of(), null).longVal(0));
        assertEquals(Long.MAX_VALUE, values.get(1).getValues(Map.of(), null).longVal(0));
        assertEquals("-9223372036854775809", values.get(2).getValues(Map.of(), null).strVal(0));
        assertEquals("9223372036854775808", values.get(3).getValues(Map.of(), null).strVal(0));
    }

    public void testScientificValueSourcesPreservePrecisionInfinityAndMalformedText()
            throws Exception {
        var values = args("-1.6777217e7", "1e309", "1e-").parseValueSourceList();

        assertEquals(-16_777_217.0, values.get(0).getValues(Map.of(), null).doubleVal(0), 0);
        assertEquals(
                Double.POSITIVE_INFINITY, values.get(1).getValues(Map.of(), null).doubleVal(0), 0);
        assertEquals("1e-", values.get(2).getValues(Map.of(), null).strVal(0));
    }

    public void testMissingValueSourceParameterReportsSyntaxError() {
        var error = expectThrows(SyntaxError.class, () -> args("$missing").parseValueSourceList());
        assertTrue(error.getMessage(), error.getMessage().startsWith("Missing param $missing"));
    }

    public void testReplacingFunctionInputAlsoUpdatesSolrsQuotedArgumentReader() throws Exception {
        var parser = args("obsolete");
        String literal = "\"southern sky\"";
        String arguments = literal + ",7";
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "function",
                        null,
                        new OriginalInput(arguments, 0, arguments.length()),
                        new ArrayList<>(
                                List.of(
                                        new OriginalInput(literal, 0, literal.length()),
                                        new OriginalInput(
                                                "7", literal.length() + 1, arguments.length())))));

        assertEquals("southern sky", parser.parseArg());
        assertTrue(parser.argWasQuoted());
    }

    public void testSettingAnotherFunctionNodeResetsCursor() throws Exception {
        var parser = args("first", "second");
        assertEquals("first", parser.parseId());
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        List.of(new OriginalInput("replacement", 0, "replacement".length()))));
        assertEquals("replacement", parser.parseId());
        assertFalse(parser.hasMoreArguments());
    }
}
