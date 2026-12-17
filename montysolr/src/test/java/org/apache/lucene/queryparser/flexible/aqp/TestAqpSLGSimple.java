package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.Query;

/**
 * This test case is a copy of the core Lucene query parser test, it was adapted
 * to use new QueryParserHelper instead of the old query parser.
 * <p>
 * Tests QueryParser.
 */
public class TestAqpSLGSimple extends AqpTestAbstractCase {

    private final boolean verbose = true;

    @Override
    public void setUp() throws Exception {
        super.setUp();
        setGrammarName("StandardLuceneGrammar");
    }

    private AqpQueryParser newAndParser() throws Exception {
        AqpQueryParser parser = getParser(new WhitespaceAnalyzer());
        parser.setDefaultOperator(Operator.AND);
        return parser;
    }

    public void testNestedModifierRewriting() throws Exception {
        AqpQueryParser qp = newAndParser();
        assertQueryMatch(qp, "a -(-(+(-(x)^0.6))^0.2)^0.3", "", "+a -(x)^0.3");
        assertQueryMatch(qp, "-(-(+(-(x)^0.6))^0.2)^0.3", "", "(x)^0.3");
        assertQueryMatch(qp, "-(-(+(-(x)^0.6))^0.2)^", "", "(x)^1.0");
        assertQueryMatch(qp, "-(-(+(-(x)^))^0.2)^0.1", "", "(x)^0.1");
        assertQueryMatch(qp, "+(-(-(-(x)^0.6))^0.2)^", "field", "(field:x)^1.0");
        assertQueryMatch(qp, "+(-(-(-(x)^0.6))^0.2)^0.5", "field", "(field:x)^0.5");

        assertQueryMatch(qp, "(+(-(a b)))^0.8 OR -(x y)^0.2", "field",
                "+(+field:a +field:b)^0.8 -(+field:x +field:y)^0.2");
        assertQueryMatch(qp, "(+(-(a b)))^0.8 AND -(x y)^0.2", "field",
                "+(+field:a +field:b)^0.8 -(+field:x +field:y)^0.2");
        assertQueryMatch(qp, "(+(-(a b)))^0.8 -(x y)", "field",
                "+(+field:a +field:b)^0.8 -(+field:x +field:y)");
        assertQueryMatch(qp, "+((+(-(a b)))^0.8)^0.7 OR -(x y)^0.2", "field",
                "+(+field:a +field:b)^0.7 -(+field:x +field:y)^0.2");

        assertQueryMatch(qp, "+title:(dog cat)", "field", "+title:dog +title:cat");
        assertQueryMatch(qp, "title:(+dog -cat)", "field", "+title:dog -title:cat");
        assertQueryMatch(qp, "-one:(two three)^0.8", "field", "(+one:two +one:three)^0.8");
        assertQueryMatch(qp, "one:(two three)^0.8", "field", "(+one:two +one:three)^0.8");
        assertQueryMatch(qp, "+one:(two three)^0.8", "field", "(+one:two +one:three)^0.8");
    }

    public void testStandardParserCompatibility() throws Exception {
        WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer();
        AqpQueryParser qp = newAndParser();
        StandardQueryParser standard = (StandardQueryParser) getParser(analyzer, true);
        standard.setDefaultOperator(Operator.AND);

        Query expected = standard.parse("kahnn-strauss", "x");
        assertQueryMatch(qp, "kahnn-strauss", "x", expected.toString());

        expected = standard.parse("a \\\"b \\\"c d", "x");
        assertQueryMatch(qp, "a \\\"b \\\"c d", "x", expected.toString());

        expected = standard.parse("\"a \\\"b c\\\" d\"", "x");
        assertQueryMatch(qp, "\"a \\\"b c\\\" d\"", "x", expected.toString());
    }

    public void testBooleanOperatorSemantics() throws Exception {
        AqpQueryParser qp = newAndParser();
        assertQueryMatch(qp, "A AND B C AND D", "field",
                "+field:A +field:B +field:C +field:D");
        assertQueryMatch(qp, "A AND B C AND D OR E", "field",
                "+(+field:A +field:B) +((+field:C +field:D) field:E)");
        assertQueryMatch(qp, "one OR +two", "f", "f:one +f:two");
        assertQueryMatch(qp, "one OR two NOT three", "field",
                "field:one (+field:two -field:three)");
        assertQueryMatch(qp, "one OR (two AND three) NOT four", "field",
                "field:one (+(+field:two +field:three) -field:four)");
        assertQueryMatch(qp, "-one -two", "field", "-field:one -field:two");
        assertQueryMatch(qp, "x:one NOT y:two -three^0.5", "field",
                "+(+x:one -y:two) -(field:three)^0.5");
        assertQueryMatch(qp, "one NOT two -three~0.2", "field",
                "+(+field:one -field:two) -field:three~2");
        assertQueryMatch(qp, "one NOT two NOT three~0.2", "field",
                "+field:one -field:two -field:three~2");
        assertQueryMatch(qp, "one two^0.5 three~0.2", "field",
                "+field:one +(field:two)^0.5 +field:three~2");
    }

    public void testFieldAndTermSyntax() throws Exception {
        AqpQueryParser qp = newAndParser();
        qp.setAllowLeadingWildcard(true);
        assertQueryMatch(qp, "\\*", "field", "field:*");
        qp.setAllowLeadingWildcard(false);
        assertQueryMatch(qp, "term~", "field", "field:term~2");
        assertQueryMatch(qp, "term~1", "field", "field:term~1");
        assertQueryMatch(qp, "term~2", "field", "field:term~2");

        assertQueryMatch(qp, "something", "field", "field:something");
        assertQueryMatch(qp, "x:something", "field", "x:something");
        assertQueryMatch(qp, "x:\"something else\"", "field", "x:\"something else\"");
        assertQueryMatch(qp, "x:\"someth*\"", "field", "x:someth*");
        assertQueryMatch(qp, "x:\"someth?ng\"", "field", "x:someth?ng");
    }

    public void testRangeSyntax() throws Exception {
        AqpQueryParser qp = newAndParser();
        assertQueryMatch(qp, "[one TO five]", "field", "field:[one TO five]");
        assertQueryMatch(qp, "z:[one TO five]", "field", "z:[one TO five]");
        assertQueryMatch(qp, "{one TO five}", "field", "field:{one TO five}");
        assertQueryMatch(qp, "z:{one TO five}", "field", "z:{one TO five}");
        assertQueryMatch(qp, "z:{\"one\" TO \"five\"}", "field", "z:{one TO five}");
        assertQueryMatch(qp, "z:{one TO *}", "field", "z:{one TO *}");
    }

    public void testGroupedBooleanClauses() throws Exception {
        AqpQueryParser qp = newAndParser();
        assertQueryMatch(qp, "this +(that)", "field", "+field:this +field:that");
        assertQueryMatch(qp, "(this) (that)", "field", "+field:this +field:that");
        assertQueryMatch(qp, "this ((((+(that))))) ", "field",
                "+field:this +field:that");
        assertQueryMatch(qp, "this (+(that)^0.7)", "field",
                "+field:this +(field:that)^0.7");
        assertQueryMatch(qp, "this (+(that thus)^0.7)", "field",
                "+field:this +(+field:that +field:thus)^0.7");
        assertQueryMatch(qp, "this (-(+(that thus))^0.7)", "field",
                "+field:this -(+field:that +field:thus)^0.7");
        assertQueryMatch(qp, "this (+(-(+(-(that thus))^0.1))^0.3)", "field",
                "+field:this +(+field:that +field:thus)^0.3");
    }

    public void testBooleanClauseLimit() throws Exception {
        int maxClauses = BooleanQuery.getMaxClauseCount();
        try {
            BooleanQuery.setMaxClauseCount(2);
            AqpQueryParser qp = getParser(new WhitespaceAnalyzer());
            try {
                qp.parse("one two three", "field");
                fail("ParseException expected due to too many boolean clauses");
            } catch (QueryNodeException expected) {
                // too many boolean clauses, so ParseException is expected
            }
        } finally {
            BooleanQuery.setMaxClauseCount(maxClauses);
        }
    }

    public void testWildcardQueries() throws Exception {
        AqpQueryParser qp = newAndParser();
        assertQueryMatch(qp, "*:*", "field", "*:*");
        qp.setAllowLeadingWildcard(true);
        assertQueryMatch(qp, "*", "field", "field:*");
        assertQueryMatch(qp, "field:*", "field", "field:*");
    }

    public void testCurlyQuotedPhrases() throws Exception {
        AqpQueryParser qp = getParser(new WhitespaceAnalyzer());
        String asciiQuery = "full:\"Simons Foundation\" full:\"00001470\"";
        String mixedQuery = "full: “Simons Foundation” full:“00001470\"";
        assertEquals(qp.parse(asciiQuery, "field"), qp.parse(mixedQuery, "field"));

        for (char opening : new char[]{'“', '”', '„'}) {
            for (char closing : new char[]{'“', '”', '„', '"'}) {
                assertEquals(qp.parse(asciiQuery, "field"),
                        qp.parse("full:" + opening + "Simons Foundation" + closing
                                + " full:" + opening + "00001470" + closing, "field"));
                assertEquals(qp.parse("title:\"science*\"", "field"),
                        qp.parse("title:" + opening + "science*" + closing, "field"));
            }
            assertQueryNodeException("title:" + opening + "unterminated");
            assertQueryNodeException("title:" + opening + "foo\\" + opening);
        }

        PhraseQuery preserved = (PhraseQuery) qp.parse(
                "title:\"researcher's “curly” phrase\"", "field");
        assertEquals("researcher's", preserved.getTerms()[0].text());
        assertEquals("“curly”", preserved.getTerms()[1].text());

        PhraseQuery escaped = (PhraseQuery) qp.parse(
                "title:\"escaped \\\" quote\"", "field");
        assertEquals("\"", escaped.getTerms()[1].text());

        assertEquals(qp.parse("title:\"foo\\\\\"", "field"),
                qp.parse("title:“foo\\\\”", "field"));

        assertQueryNodeException("title:“”");
        assertQueryNodeException("title:\u201D\u201C");
        assertQueryNodeException("title:\"foo”");
        assertQueryNodeException("title:“foo\\”");
        assertQueryNodeException("title:“unterminated\\");
        assertQueryNodeException("title:“unterminated");
        assertQueryNodeException("title:\"unterminated");
    }

}
