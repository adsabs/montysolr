package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.pattern.PatternTokenizer;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpQueryParserUtil;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax;
import org.apache.lucene.search.*;

import java.util.Map.Entry;
import java.util.regex.Pattern;

public class TestAqpAdsabs extends AqpTestAbstractCase {


    public void setUp() throws Exception {
        setGrammarName("ADS");
        super.setUp();
    }


    public AqpQueryParser getParser() throws Exception {

        //AqpQueryParser qp = AqpAdsabsQueryParser.init(getGrammarName());

        AqpAdsabsQueryConfigHandler config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);
        AqpSyntaxParser parser = new AqpSyntaxParserLoadableImpl().initializeGrammar(grammarName);
        AqpAdsabsNodeProcessorPipeline processor = new AqpAdsabsNodeProcessorPipeline(config);
        AqpAdsabsQueryTreeBuilder builder = new AqpAdsabsQueryTreeBuilder();

        AqpQueryParser qp = new AqpAdsabsQueryParser(config, parser, processor, builder);
        for (Entry<String, String> e : parserArgs.entrySet()) {
            qp.setNamedParameter(e.getKey(), e.getValue());
        }
        qp.setDebug(this.debugParser);
        return qp;
    }

    public void testAnalyzers() throws Exception {
        Analyzer pa = new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                PatternTokenizer filter;
                filter = new PatternTokenizer(Pattern.compile("\\|"), -1);
                return new TokenStreamComponents(filter);
            }
        };

        assertQueryEquals("\"term germ\"~2", null, "\"term germ\"~2");
        assertQueryEquals("\"this\" AND that", null, "+this +that", BooleanQuery.class);

        assertQueryEquals("\"this\"", null, "this");
        assertQueryEquals("word:\"this  \"", pa, "word:this  ");
        assertQueryEquals("\"this  \"   ", pa, "this  ");
        assertQueryEquals("\"  this  \"", pa, "  this  ");
    }

    public void testAuthorField() throws Exception {
        // note: nothing too much exciting here - the real tests must be done with the
        // ADS author query, and for that we will need solr unittests - so for now, just basic stuff

        WhitespaceAnalyzer wsa = new WhitespaceAnalyzer();

        assertQueryEquals("author:\"A Einstein\"", null, "author:\"a einstein\"", PhraseQuery.class);
        // probably, this should construct a different query (a phrase perhaps)
        assertQueryEquals("=author:\"A Einstein\"", null, "author:A Einstein", TermQuery.class);

        assertQueryEquals("author:\"M. J. Kurtz\" author:\"G. Eichhorn\" 2004", wsa, "+author:\"M. J. Kurtz\" +author:\"G. Eichhorn\" +2004");
        assertQueryEquals("author:\"M. J. Kurtz\" =author:\"G. Eichhorn\" 2004", null, "+author:\"m j kurtz\" +author:G. Eichhorn");

        assertQueryEquals("author:\"huchra, j\"", wsa, "author:\"huchra, j\"");
        assertQueryEquals("author:\"huchra, j\"", null, "author:\"huchra j\"");
        assertQueryEquals("=author:\"huchra, j\"", wsa, "author:huchra, j", TermQuery.class);
        assertQueryEquals("author:\"huchra, j.*\"", wsa, "author:huchra, j*", PrefixQuery.class);

    }


    public void testAcronyms() throws Exception {
        assertQueryEquals("\"dark matter\" -LHC", null, "+\"dark matter\" -lhc");
    }

    public void testCurlyQuotePhraseEquivalence() throws Exception {
        AqpQueryParser qp = getParser();
        Query ascii = qp.parse("full:\"Simons Foundation\" full:\"00001470\"", "");
        Query mixed = qp.parse("full: “Simons Foundation” full:“00001470\"", "");
        Query curly = qp.parse("full:“Simons Foundation” full:“00001470”", "");
        assertEquals(ascii, mixed);
        assertEquals(ascii, curly);

        for (char opening : new char[]{'“', '”', '„'}) {
            for (char closing : new char[]{'“', '”', '„', '"'}) {
                assertEquals(ascii, qp.parse("full:" + opening + "Simons Foundation" + closing
                        + " full:" + opening + "00001470" + closing, ""));
                assertEquals(qp.parse("title:\"science*\"", ""),
                        qp.parse("title:" + opening + "science*" + closing, ""));
            }
        }

        assertEquals(qp.parse("title:\"science*\"", ""),
                qp.parse("title:“science*”", ""));
        assertEquals(qp.parse("title:\"science*\"", ""),
                qp.parse("title:“science*\"", ""));
        assertEquals(qp.parse("title:\"science?\"", ""),
                qp.parse("title:“science?”", ""));
        assertEquals(qp.parse("title:\"science?\"", ""),
                qp.parse("title:“science?\"", ""));
    }

    public void testCurlyQuotedPhraseTokens() throws Exception {
        AqpQueryParser parser = getParser(new WhitespaceAnalyzer());
        PhraseQuery preserved =
                (PhraseQuery) parser.parse("title:\"researcher's “curly” phrase\"", "");
        assertEquals("researcher's", preserved.getTerms()[0].text());
        assertEquals("“curly”", preserved.getTerms()[1].text());

        PhraseQuery escaped = (PhraseQuery) parser.parse("title:\"escaped \\\" quote\"", "");
        assertEquals("\"", escaped.getTerms()[1].text());
        assertEquals(escaped, parser.parse("title:“escaped \\\" quote\"", ""));

        PhraseQuery escapedSmartClose = (PhraseQuery) parser.parse("title:“escaped \\” quote”", "");
        assertEquals("”", escapedSmartClose.getTerms()[1].text());
    }

    public void testCurlyQuotesInRangesAndRegexps() throws Exception {
        AqpQueryParser parser = getParser();
        assertEquals(
                parser.parse("[\"this\" TO \"that\"]", ""), parser.parse("[“this” TO “that”]", ""));
        assertQueryEquals("author:/foo“bar”/", null, "author:/foo“bar”/",
                RegexpQuery.class);
    }

    public void testCurlyQuoteEscapingRoundTrips() throws Exception {
        AqpQueryParser parser = getParser(new WhitespaceAnalyzer());
        String curlyLiteral = "foo“bar”„baz";
        String utilityEscaped = AqpQueryParserUtil.escape(curlyLiteral);
        assertEquals("foo\\“bar\\”\\„baz", utilityEscaped);
        TermQuery utilityRoundTrip = (TermQuery) parser.parse(utilityEscaped, "title");
        assertEquals(curlyLiteral, utilityRoundTrip.getTerm().text());

        ADSEscapeQuerySyntaxImpl escaper = new ADSEscapeQuerySyntaxImpl();
        CharSequence adsEscaped = escaper.escape(
                curlyLiteral, java.util.Locale.ROOT, EscapeQuerySyntax.Type.NORMAL);
        assertEquals("foo\\“bar\\”\\„baz", adsEscaped.toString());
        TermQuery adsRoundTrip = (TermQuery) parser.parse(adsEscaped.toString(), "title");
        assertEquals(curlyLiteral, adsRoundTrip.getTerm().text());
        assertEquals(curlyLiteral, escaper.escape(
                curlyLiteral, java.util.Locale.ROOT, EscapeQuerySyntax.Type.STRING).toString());

        String asciiLiteral = new String("plain ASCII");
        assertSame(asciiLiteral, AqpQueryParserUtil.escape(asciiLiteral));
        assertEquals(parser.parse("title:\"foo\\\\\"", ""), parser.parse("title:“foo\\\\”", ""));
    }

    public void testMalformedCurlyQuotesRejected() throws Exception {
        for (char opening : new char[] {'“', '”', '„'}) {
            assertQueryNodeException("title:" + opening + "unterminated");
            assertQueryNodeException("title:" + opening + "foo\\" + opening);
        }

        assertQueryNodeException("title:“”");
        assertQueryNodeException("title:\u201D\u201C");
        assertQueryNodeException("title:\"foo”");
        assertQueryNodeException("title:“foo\\”");
        assertQueryNodeException("title:“unterminated\\");
        assertQueryNodeException("title:“unterminated");
        assertQueryNodeException("full:“unterminated");
    }

    public void testArxivIdentifiers() throws Exception {
        WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer();
        assertQueryEquals("arXiv:1012.5859", analyzer, "arxiv:1012.5859");
        assertQueryEquals("arXiv:astro-ph/0601223", analyzer, "arxiv:astro-ph/0601223");
        assertQueryEquals("xfield:arXiv:0711.2886", analyzer, "xfield:0711.2886");
    }

    public void testDoiIdentifiers() throws Exception {
        WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer();
        assertQueryEquals("xfield:10.1086/345794", analyzer, "xfield:10.1086/345794");
        assertQueryEquals("xfield:doi:10.1086/345794", analyzer, "xfield:10.1086/345794");
        assertQueryEquals(
                "one x:doi:word/word doi:word/123", analyzer, "+one +x:word/word +doi:word/123");
        assertQueryEquals("doi:hey/156-8569", analyzer, "doi:hey/156-8569");
        assertQueryEquals("doi:09-2012", analyzer, "doi:09-2012");
        assertQueryEquals("doi:10.1000/182", analyzer, "doi:10.1000/182");
    }

    public void testBibcodeIdentifiers() throws Exception {
        WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer();
        assertQueryEquals(
                "foo AND bar AND 2003AJ....125..525J", analyzer, "+foo +bar +2003aj....125..525j");
        assertQueryEquals("2003AJ….125..525J", analyzer, "2003aj....125..525j");
        // A malformed bibcode should remain an ordinary token.
        assertQueryEquals("200xAJ....125..525J", analyzer, "200xAJ....125..525J");
    }

    /**
     * OK, Apr19
     */
    public void testYearRangeExpansion() throws Exception {
        WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer();
        assertQueryEquals("xf:2011-2012", null, "xf:[2011 TO 2012]");
        assertQueryEquals("year:1-2018", null, "year:[0001 TO 2018]");
        assertQueryEquals("year:1-2020", null, "year:[0001 TO 2020]");
        assertQueryEquals("year:99-2020", null, "year:[0099 TO 2020]");
        assertQueryEquals("year:946-2020", null, "year:[0946 TO 2020]");
        assertQueryEquals("year:1980-3", null, "year:[1980 TO 1983]");
        assertQueryEquals("year:2018-20", null, "year:[2018 TO 2020]");
        assertQueryEquals("year:1880-921", null, "year:[1880 TO 1921]");
        assertQueryEquals("year:\"2001-03\"", null, "year:[2001 TO 2003]");
        assertQueryEquals("year:2018-2020", null, "year:[2018 TO 2020]");
        assertQueryEquals("year:18-20", analyzer, "year:18-20");
        assertQueryEquals("year:(2018-20)", null, "year:[2018 TO 2020]");
    }

    public void testDateRangeFieldAndTokenHandling() throws Exception {
        WhitespaceAnalyzer analyzer = new WhitespaceAnalyzer();
        assertQueryEquals("09-2012:foo", analyzer, "09-2012:foo");
        assertQueryEquals("year:doi:\"1-2018\"", analyzer, "year:1-2018");
        assertQueryEquals("year:/1-2018/", analyzer, "year:/1-2018/", RegexpQuery.class);
        assertQueryEquals("year:1-2018~1", analyzer, "year:1-2018~1", FuzzyQuery.class);
        assertQueryEquals("year:1\\-2018", analyzer, "year:1-2018");

        assertQueryEquals("year:(1900-1950)", null, "year:[1900 TO 1950]");
        assertQueryEquals("title:(1900-1950)", null, "title:[1900 TO 1950]");
        assertTrue(getQuery("date:(1995-1996)", null) instanceof TermRangeQuery);
        assertTrue(getQuery("xf:(1995-1996)", null) instanceof TermRangeQuery);
        assertQueryEquals("year:[1-2018 TO 2020]", null, "year:[1-2018 TO 2020]");
        assertQueryEquals("notdate 09-12", analyzer, "+notdate +09-12");
        assertQueryEquals("title:09-2012", analyzer, "title:09-2012");
        assertQueryEquals("notdate 09-2012", analyzer, "+notdate +09-2012");
    }

    public void testInvalidYearRangesRejected() throws Exception {
        QueryNodeException error =
                expectThrows(QueryNodeException.class, () -> getQuery("year:1998-02", null));
        assertTrue(
                error.getMessage(),
                error.getMessage().contains("specify both years with four digits"));
        assertQueryNodeException("year:946-0900");
    }

    public void testOpenEndedDateRangesAndBareYears() throws Exception {
        assertQueryEquals("2011-", null, "date:[2011 TO \\*]");
        assertQueryEquals("-2011", null, "date:[\\* TO 2011]");
        assertQueryEquals("-2009", null, "date:[\\* TO 2009]");
        assertQueryEquals("2009-", null, "date:[2009 TO \\*]");
        assertQueryEquals("year:2000-", null, "year:[2000 TO 2222]");
        assertQueryEquals("2000-", null, "date:[2000 TO \\*]");
        assertQueryEquals("2011", null, "MatchNoDocsQuery(\"\")");
        assertQueryEquals("2011", new WhitespaceAnalyzer(), "2011");
    }

    public void testNumericDateRangeSyntaxAndModifiers() throws Exception {
        assertQueryEquals("[20020101 TO 20030101]", null, "[20020101 TO 20030101]");
        assertQueryEquals("[20020101 TO 20030101]^0.5", null, "([20020101 TO 20030101])^0.5");
        assertQueryNodeException("[20020101 TO 20030101]^0.5~");
        assertQueryNodeException("[20020101 TO 20030101]^0.5~");
        assertQueryEquals("title:[20020101 TO 20030101]", null, "title:[20020101 TO 20030101]");
        assertQueryEquals(
                "title:[20020101 TO 20030101]^0.5", null, "(title:[20020101 TO 20030101])^0.5");
        assertQueryNodeException("title:[20020101 TO 20030101]^0.5~");
        assertQueryNodeException("title:[20020101 TO 20030101]^0.5~");
        assertQueryEquals("[* TO 20030101]", null, "[\\* TO 20030101]");
        assertQueryEquals("[20020101 TO *]^0.5", null, "([20020101 TO \\*])^0.5");
        assertQueryNodeException("[* 20030101]^0.5~");
        assertQueryNodeException("[20020101 *]^0.5~");
    }

    public void testTextTermRangeBounds() throws Exception {
        assertQueryEquals("[this TO that]", null, "[this TO that]");
        assertQueryEquals("[this that]", null, "[this TO that]");
        assertQueryEquals("[this TO *]", null, "[this TO \\*]");
        assertQueryEquals("[this]", null, "[this TO \\*]");
        assertQueryEquals("[* this]", null, "[\\* TO this]");
        assertQueryEquals("[* TO this]", null, "[\\* TO this]");
        assertQueryEquals("[\"this\" TO \"that*\"]", null, "[this TO that*]");
        assertQueryEquals(
                "[\"this phrase\" TO \"that phrase*\"]", null, "[this phrase TO that phrase*]");
        assertQueryEquals("[\"#$%^&\" TO \"&*()\"]", new WhitespaceAnalyzer(), "[#$%^& TO &*()]");
        assertQueryEquals("+a:[this TO that]", null, "a:[this TO that]");
        assertQueryEquals("+a:[   this TO that   ]", null, "a:[this TO that]");
        assertQueryEquals("year:[2000 TO *]", null, "year:[2000 TO 2222]");
    }

    public void testForbiddenLineNotation() throws Exception {
        assertEquals(getQuery("C\\[II\\]", null).toString("field"),
                getQuery("C[II]", null).toString("field"));
        assertEquals(getQuery("\\[OII\\]", null).toString("field"),
                getQuery("[OII]", null).toString("field"));
        assertEquals(getQuery("CII\\]", null).toString("field"),
                getQuery("CII]", null).toString("field"));
    }

    public void testTermBoostModifiers() throws Exception {
        assertQueryEquals("jakarta^4 apache", null, "+(jakarta)^4.0 +apache");
        assertQueryEquals(
                "\"jakarta apache\"^4 \"Apache Lucene\"",
                null,
                "+(\"jakarta apache\")^4.0 +\"apache lucene\"");
        assertQueryEquals("this +(that thus)^7", null, "+this +(+that +thus)^7.0");
        assertQueryEquals("this (+(that)^7)", null, "+this +(that)^7.0");

        assertQueryEquals("roam^", null, "(roam)^1.0");
        assertQueryEquals("roam^0.8", null, "(roam)^0.8");
        assertQueryEquals("roam^0.899999999", null, "(roam)^0.9");
        assertQueryEquals("roam^8", null, "(roam)^8.0");
    }

    public void testFuzzyBoostModifierCombinations() throws Exception {
        WhitespaceAnalyzer wsa = new WhitespaceAnalyzer();
        assertQueryEquals("roam~", null, "roam~2", FuzzyQuery.class);
        assertQueryNodeException("roam^~");
        assertQueryEquals("roam^0.8~", null, "(roam~2)^0.8");
        assertQueryEquals("roam^0.899999999~0.5", null, "(roam~2)^0.9");
        assertQueryEquals("roam~^", null, "(roam~2)^1.0");
        assertQueryEquals("roam~0.8^", null, "(roam~0)^1.0");
        assertQueryEquals("roam~0.899999999^0.5", null, "(roam~0)^0.5");

        assertQueryEquals("this^ 5", wsa, "+(this)^1.0 +5");
        assertQueryEquals("this^ 5", null, "(this)^1.0");
        assertQueryEquals("this^0. 5", wsa, "+this +5");
        assertQueryEquals("/this^0. 5/", wsa, "/this^0. 5/");
        assertQueryEquals("this^0.4 5", wsa, "+(this)^0.4 +5");
        assertQueryEquals("this^5~ 9", null, "(this~2)^5.0");
        assertQueryEquals("this^5~ 9", wsa, "+(this~2)^5.0 +9");
    }

    public void testStandaloneNumericTerms() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            for (String number : new String[] {"9999", "9999.1", "0.9999", "00000000.9999"}) {
                assertQueryEquals(number, analyzer, number);
            }
        }
    }

    public void testPhraseProximityAndBoostModifiers() throws Exception {
        assertQueryEquals("\"weak lensing\"~", null, "\"weak lensing\"~2");
        assertQueryEquals("\"jakarta apache\"~10", null, "\"jakarta apache\"~10");
        assertQueryEquals("\"jakarta apache\"^10", null, "(\"jakarta apache\")^10.0");
        assertQueryEquals("\"jakarta apache\"~10^", null, "(\"jakarta apache\"~10)^1.0");
        assertQueryEquals("\"jakarta apache\"^10~", null, "(\"jakarta apache\"~2)^10.0");
        assertQueryEquals("\"jakarta apache\"~10^0.6", null, "(\"jakarta apache\"~10)^0.6");
        assertQueryEquals("\"jakarta apache\"^10~0.6", null, "(\"jakarta apache\")^10.0");
        assertQueryEquals("\"jakarta apache\"^10~2.4", null, "(\"jakarta apache\"~2)^10.0");
    }

    public void testModifierAnalysisControls() throws Exception {
        WhitespaceAnalyzer wsa = new WhitespaceAnalyzer();
        assertQueryEquals("#5", null, "MatchNoDocsQuery(\"\")");
        assertQueryEquals("#(request synonyms 5)", null, "+request +synonyms");
        assertQueryEquals("this and (one #5)", null, "+this +(+one)");
        assertQueryEquals("this and (one #5)", wsa, "+this +(+one +5)");
        assertQueryEquals("=5", null, "5");
        assertQueryEquals("=(request synonyms 5)", null, "+request +synonyms +5");
        assertQueryEquals("this and (one =5)", null, "+this +(+one +5)");
        assertQueryEquals("this and (one =5)", wsa, "+this +(+one +5)");
    }


    public void testUnaryExclusions() throws Exception {
        assertRootExclusion(getQuery("-bibstem:(AAS)", null));
        assertRootExclusion(getQuery("NOT bibstem:(\"AAS\")", null));
        assertRootExclusion(getQuery("-m:(a b NEAR c d AND e)", null));
    }

    private void assertRootExclusion(Query query) {
        assertTrue(query instanceof BooleanQuery);
        boolean hasMatchAll = false;
        boolean hasProhibited = false;
        for (BooleanClause clause : ((BooleanQuery) query).clauses()) {
            if (clause.getOccur() == BooleanClause.Occur.MUST
                    && clause.getQuery() instanceof MatchAllDocsQuery) {
                hasMatchAll = true;
            }
            if (clause.getOccur() == BooleanClause.Occur.MUST_NOT) {
                hasProhibited = true;
            }
        }
        assertTrue(hasMatchAll);
        assertTrue(hasProhibited);
    }

    public void testExceptions() throws Exception {
        assertQueryNodeException("this (+(((+(that))))");
        assertQueryNodeException("this (++(((+(that)))))");

        assertQueryNodeException("this (+(((+(that))))");
        assertQueryNodeException("this (++(((+(that)))))");

        //assertQueryNodeException("escape:(\\+\\-\\&\\&\\|\\|\\!\\(\\)\\{\\}\\[\\]\\^\\\"\\~\\*\\?\\:\\\\)");

        assertQueryNodeException("[]");

        assertQueryNodeException("+field:");

        assertQueryNodeException("=");

        assertQueryNodeException("this =and that");
        assertQueryNodeException("(doi:tricky:01235)");

        assertQueryNodeException("two$");
        assertQueryNodeException("\"two phrase$\"");
        assertQueryEquals("$", null, "MatchNoDocsQuery(\"\")", MatchNoDocsQuery.class);
    }


    public void testWildCards() throws Exception {
        Query q = null;
        q = assertQueryEquals("te?t", null, "te?t", WildcardQuery.class);

        q = assertQueryEquals("test*", null, "test*", WildcardQuery.class);
        assertEquals(MultiTermQuery.CONSTANT_SCORE_BLENDED_REWRITE, ((MultiTermQuery) q).getRewriteMethod());

        q = assertQueryEquals("test?", null, "test?", WildcardQuery.class);
        assertEquals(MultiTermQuery.CONSTANT_SCORE_BLENDED_REWRITE, ((MultiTermQuery) q).getRewriteMethod());

        assertQueryEquals("te*t", null, "te*t", WildcardQuery.class);
        assertQueryEqualsAllowLeadingWildcard("*te*t", null, "*te*t");
        assertQueryEqualsAllowLeadingWildcard("*te*t*", null, "*te*t*");
        assertQueryEqualsAllowLeadingWildcard("?te*t?", null, "?te*t?");
        assertQueryEquals("te?t", null, "te?t", WildcardQuery.class);
        assertQueryEquals("te??t", null, "te??t", WildcardQuery.class);


        assertQueryNodeException("te*?t");
        assertQueryNodeException("te?*t");


        // as I am discovering, there is no such a thing as a quoted wildcard
        // query, it just turns into a regular wildcard query, well...

        assertQueryEquals("\"te*t phrase\"", null, "te*t phrase", WildcardQuery.class);
        assertQueryEquals("\"test* phrase\"", null, "test* phrase", WildcardQuery.class);
        assertQueryEquals("\"te*t phrase\"", null, "te*t phrase", WildcardQuery.class);
        assertQueryEqualsAllowLeadingWildcard("\"*te*t phrase\"", null, "*te*t phrase");
        assertQueryEqualsAllowLeadingWildcard("\"*te*t* phrase\"", null, "*te*t* phrase");
        assertQueryEqualsAllowLeadingWildcard("\"?te*t? phrase\"", null, "?te*t? phrase");
        assertQueryEquals("\"te?t phrase\"", null, "te?t phrase", WildcardQuery.class);
        assertQueryEquals("\"te??t phrase\"", null, "te??t phrase", WildcardQuery.class);
        assertQueryEquals("\"te*?t phrase\"", null, "te*?t phrase", WildcardQuery.class);


        assertQueryEquals("*", null, "*:*", MatchAllDocsQuery.class);
        assertQueryEquals("*:*", null, "*:*", MatchAllDocsQuery.class);

        assertQueryEqualsAllowLeadingWildcard("?", null, "?");


        // XXX: in fact, in the WildcardQuery, even escaped start \* will become *
        // so it is not possible to search for words that contain * as a literal
        // character, to have it differently, WildcardTermEnum class would have
        // to think of skipping \* and \?

        assertQueryEqualsAllowLeadingWildcard("*t\\*a", null, "*t*a");

        assertQueryEqualsAllowLeadingWildcard("*t*a\\*", null, "*t*a*");
        assertQueryEqualsAllowLeadingWildcard("*t*a\\?", null, "*t*a?");
        assertQueryEqualsAllowLeadingWildcard("*t*\\a", null, "*t*a");

        assertQueryEqualsAllowLeadingWildcard("title:*", null, "title:*", PrefixQuery.class);
        assertQueryEqualsAllowLeadingWildcard("doi:*", null, "doi:*", PrefixQuery.class);

    }

    public void testEscaped() throws Exception {
        WhitespaceAnalyzer wsa = new WhitespaceAnalyzer();
        assertQueryEquals("\\(1\\+1\\)\\:2", wsa, "(1+1):2", TermQuery.class);
        assertQueryEquals("th*is", wsa, "th*is", WildcardQuery.class);
        assertQueryEquals("th\\*is", wsa, "th*is", TermQuery.class);
        assertQueryEquals("a\\\\\\\\+b", wsa, "a\\\\+b", TermQuery.class);
        assertQueryEquals("a\\u0062c", wsa, "abc", TermQuery.class);
        assertQueryEquals("\\*t", wsa, "*t", TermQuery.class);
    }

    public void testBasicTermAndPhraseQueries() throws Exception {
        WhitespaceAnalyzer wsa = new WhitespaceAnalyzer();
        assertQueryEquals(
                "keyword:\"planets and satellites\"",
                wsa,
                "keyword:\"planets and satellites\"",
                PhraseQuery.class);
        assertQueryEqualsAllowLeadingWildcard("full:*", null, "full:*", PrefixQuery.class);
        assertQueryEquals("weak lensing", null, "+weak +lensing");
        assertQueryEquals("+contact +binaries -eclipsing", null, "+contact +binaries -eclipsing");
        assertQueryEquals(
                "+contact +foo:binaries -eclipsing", null, "+contact +foo:binaries -eclipsing");
        assertQueryEquals("intitle:\"yellow symbiotic\"", null, "intitle:\"yellow symbiotic\"");
        assertQueryEquals(
                "\"galactic rotation\"", null, "\"galactic rotation\"", PhraseQuery.class);
        assertQueryEquals("author:(muench-nashrallah)", wsa, "author:muench-nashrallah");
        assertQueryEquals(
                "\"dark matter\" OR (dark matter -LHC)",
                null,
                "\"dark matter\" (+dark +matter -lhc)");
        assertQueryEquals("this999", wsa, "this999");
        assertQueryEquals("this0.9", wsa, "this0.9");
        assertQueryEquals("\"a \\\"b c\\\" d\"", wsa, "\"a \"b c\" d\"", PhraseQuery.class);
        assertQueryEquals("\"a \\+b c d\"", wsa, "\"a +b c d\"");
        assertQueryEquals("\"+() AND that\"", wsa, "\"+() AND that\"");
        assertQueryEquals("\"func(a) AND that\"", wsa, "\"func(a) AND that\"");
        assertQueryEquals("CO2+", wsa, "CO2+", TermQuery.class);
    }

    public void testTopLevelBooleanOperators() throws Exception {
        assertQueryEquals(
                "title:\"X x\" AND text:go title:\"x y\" AND A",
                null,
                "+title:\"x x\" +text:go +title:\"x y\" +a");
        assertQueryEquals(
                "title:\"X x\" OR text:go title:\"x y\" OR A",
                null,
                "+(title:\"x x\" text:go) +(title:\"x y\" a)");
        assertQueryEquals("title:X Y Z", null, "+title:x +y +z");
        assertQueryEquals("title:(X Y Z)", null, "+title:x +title:y +title:z");
        assertQueryEquals("\"jakarta apache\" OR jakarta", null, "\"jakarta apache\" jakarta");
        assertQueryEquals(
                "\"jakarta apache\" AND \"Apache Lucene\"",
                null,
                "+\"jakarta apache\" +\"apache lucene\"");
        assertQueryEquals(
                "\"jakarta apache\" NOT \"Apache Lucene\"",
                null,
                "+\"jakarta apache\" -\"apache lucene\"");
        assertQueryEquals("(jakarta OR apache) AND website", null, "+(jakarta apache) +website");
        assertQueryEquals("a -b", null, "+a -b");
        assertQueryEquals("a +b", null, "+a +b");
        assertQueryEquals("A–b", null, "+a +b");
        assertQueryEquals("A + b", null, "+a +b");
        assertQueryEquals("+jakarta lucene", null, "+jakarta +lucene");
        assertQueryEquals("+jakarta OR lucene", null, "+jakarta lucene");
    }

    public void testNearAndProximityOperators() throws Exception {
        assertQueryEquals("weak NEAR lensing", null, "spanNear([weak, lensing], 5, false)");
        assertQueryEquals("weka NEAR2 lensing", null, "spanNear([weka, lensing], 2, false)");
    }

    public void testParenthesizedBooleanClauses() throws Exception {
        assertQueryEquals("this (that)", null, "+this +that");
        assertQueryEquals("this ((that))", null, "+this +that");
        assertQueryEquals("(this) ((((((that))))))", null, "+this +that");
        assertQueryEquals("(this) (that)", null, "+this +that");
        assertQueryEquals("this +(that)", null, "+this +that");
        assertQueryEquals("this OR +(that)", null, "this +that");
        assertQueryEquals("this ((((+(that)))))", null, "+this +that");
        assertQueryEquals("this (+(((+(that)))))", null, "+this +that");
        assertQueryEquals("this +((((+(that)))))", null, "+this +that");
        assertQueryEquals("this +(+((((that)))))", null, "+this +that");
        assertQueryEquals("(this that)", null, "+this +that");
        assertQueryEquals("(foo:this that)", null, "+foo:this +that");
    }

    public void testFieldScopedBooleanAndNegatedGroups() throws Exception {
        assertQueryEquals(
                "title:(+return +\"pink panther\")", null, "+title:return +title:\"pink panther\"");
        assertQueryEquals("field:(one two three)", null, "+one +two +three");
        assertQueryEquals("field:(one OR two OR three)", null, "one two three");
        assertQueryEquals(
                "fieldx:(one +two -three)", null, "+fieldx:one +fieldx:two -fieldx:three");
        assertQueryEquals("+field:(-one +two three)", null, "-one +two +three");
        assertQueryEquals("+field:(-one +two three) x:four", null, "+(-one +two +three) +x:four");
        assertQueryEquals("x:four -field:(-one +two three)", null, "+x:four -(-one +two +three)");
        assertQueryEquals(
                "x:four -foo:(-one +two x:three)", null, "+x:four -(-foo:one +foo:two +foo:three)");
        assertQueryEquals(
                "x:four -foo:(-one two x:three)", null, "+x:four -(-foo:one +foo:two +foo:three)");
        assertQueryEquals("x:a -f:(-b c x:z)", null, "+x:a -(-f:b +f:c +f:z)");
    }

    public void testFieldScopeForSimpleTerms() throws Exception {
        assertQueryEquals("a test:(one)", null, "+a +test:one");
        assertQueryEquals("a test:(a)", null, "+a +test:a");
        assertQueryEquals("test:(one)", null, "test:one");
        assertQueryEquals("field: (one)", null, "one");
        assertQueryEquals("field:( one )", null, "one");
        assertQueryEquals("+value", null, "value");
    }

    public void testFieldGroupPlacementInBooleanClauses() throws Exception {
        assertQueryEquals("m:(a b c)", null, "+m:a +m:b +m:c");
        assertQueryEquals("+m:(a b c)", null, "+m:a +m:b +m:c");
        assertQueryEquals("+m:(a b c) +x:d", null, "+(+m:a +m:b +m:c) +x:d");
        assertQueryEquals("+m:(a b c) x:d", null, "+(+m:a +m:b +m:c) +x:d");
        assertQueryEquals("+m:(a b c) OR x:d", null, "+(+m:a +m:b +m:c) x:d");
        assertQueryEquals("+m:(a b c) -x:d", null, "+(+m:a +m:b +m:c) -x:d");
        assertQueryEquals("+x:d +m:(a b c)", null, "+x:d +(+m:a +m:b +m:c)");
        assertQueryEquals("x:d +m:(a b c)", null, "+x:d +(+m:a +m:b +m:c)");
        assertQueryEquals("x:d OR +m:(a b c)", null, "x:d +(+m:a +m:b +m:c)");
        assertQueryEquals("-x:d +m:(a b c)", null, "-x:d +(+m:a +m:b +m:c)");
        assertQueryEquals("+x:d +m:(a b c) +y:e", null, "+x:d +(+m:a +m:b +m:c) +y:e");
        assertQueryEquals("x:d +m:(a b c) y:e", null, "+x:d +(+m:a +m:b +m:c) +y:e");
        assertQueryEquals("x:d OR +m:(a b c) OR y:e", null, "x:d +(+m:a +m:b +m:c) y:e");
        assertQueryEquals("-x:d +m:(a b c) -y:e", null, "-x:d +(+m:a +m:b +m:c) -y:e");
    }

    public void testFieldScopedOperatorsAndProximity() throws Exception {
        assertQueryEquals("+m:(a OR b OR c) x:d", null, "+(m:a m:b m:c) +x:d");
        assertQueryEquals("m:(+a b c)", null, "+m:a +m:b +m:c");
        assertQueryEquals("m:(+a b OR c)", null, "+m:a +(m:b m:c)");
        assertQueryEquals("m:(-a +b c)^0.6", null, "(-m:a +m:b +m:c)^0.6");
        assertQueryEquals("m:(a b c or d)", null, "+m:a +m:b +(m:c m:d)");
        assertQueryEquals("m:(a b c OR d)", null, "+m:a +m:b +(m:c m:d)");
        assertQueryEquals("m:(a b c AND d)", null, "+m:a +m:b +(+m:c +m:d)");
        assertQueryEquals("m:(a b c OR d NOT e)", null, "+m:a +m:b +(m:c (+m:d -m:e))");
        assertQueryEquals("m:(a b NEAR c)", null, "+m:a +spanNear([m:b, m:c], 5, false)");
        assertQueryEquals(
                "m:(a b NEAR c d AND e)",
                null,
                "+m:a +spanNear([m:b, m:c], 5, false) +(+m:d +m:e)");
        assertQueryEquals("m:(a b NEAR2 c)", null, "+m:a +spanNear([m:b, m:c], 2, false)");
        assertQueryEquals(
                "m:(a b NEAR3 c d AND e)",
                null,
                "+m:a +spanNear([m:b, m:c], 3, false) +(+m:d +m:e)");
        assertQueryNodeException("m:(a b NEAR7 c)");
    }


    public void _testMultiToken() throws Exception {

        KeywordAnalyzer a = new KeywordAnalyzer();
        //setDebug(true);
        assertQueryEquals("weak lensing", null, "weak lensing");
        assertQueryEquals("all:weak lensing", null, "all:weak lensing");
        assertQueryEquals("weak all:lensing", null, "weak all:lensing");

        // the grammar parses this as: A B D -E (which is actually correct)
        assertQueryEquals("A B (D -E)", null, "A B (D -E)");

        assertQueryEquals("A B +(D -E)", null, "A B (D -E)");

        assertQueryEquals("weak lensing", null, "+weak lensing");
        assertQueryEquals("weak lensing", null, "+weak lensing");
        assertQueryEquals("weak lensing", null, "+weak lensing");
    }

    public void testRegex() throws Exception {

        WhitespaceAnalyzer wsa = new WhitespaceAnalyzer();
        assertQueryEquals("/foo$/", wsa, "/foo$/", RegexpQuery.class);
        assertQueryEquals("keyword:/foo$/", wsa, "keyword:/foo$/", RegexpQuery.class);
        assertQueryEquals("keyword:/^foo$/", wsa, "keyword:/^foo$/", RegexpQuery.class);
        assertQueryEquals("keyword:/^foo$/ AND \"foo bar\"", wsa, "+keyword:/^foo$/ +\"foo bar\"", BooleanQuery.class);
    }

    public void testDelimitersWithTokenJoining() throws Exception {
        KeywordAnalyzer analyzer = new KeywordAnalyzer();
        parserArgs.clear();
        parserArgs.put("aqp.unfielded.tokens.strategy", "join");

        assertQueryEquals(
                "What , happens,with commas ,,",
                null,
                "+what +happens +with +commas",
                BooleanQuery.class);
        assertQueryEquals(
                "What ; happens;with semicolons ;;",
                null,
                "+what +happens +with +semicolons",
                BooleanQuery.class);
        assertQueryEquals(
                "What , happens,with commas ,,",
                analyzer,
                "What , happens,with commas ,,",
                TermQuery.class);
        assertQueryEquals(
                "What ; happens;with semicolons ;;",
                analyzer,
                "What ; happens;with semicolons ;;",
                TermQuery.class);
    }

    public void testDelimitersWithoutTokenJoining() throws Exception {
        KeywordAnalyzer analyzer = new KeywordAnalyzer();
        parserArgs.clear();

        assertQueryEquals(
                "What , happens,with commas ,,",
                null,
                "+what +happens +with +commas",
                BooleanQuery.class);
        assertQueryEquals(
                "What ; happens;with semicolons ;;",
                null,
                "+what +happens +with +semicolons",
                BooleanQuery.class);

        assertQueryEquals(
                "What , happens,with commas ,,",
                analyzer,
                "+What +happens +with +commas",
                BooleanQuery.class);
        assertQueryEquals(
                "What ; happens;with semicolons ;;",
                analyzer,
                "+What +happens +with +semicolons",
                BooleanQuery.class);
    }

    private void setUnfieldedTokenStrategy(String strategy, String type) {
        parserArgs.clear();
        parserArgs.put("aqp.unfielded.tokens.strategy", strategy);
        parserArgs.put("aqp.unfielded.tokens.new.type", type);
    }

    public void testJoinStrategyConcatenatesUnfieldedTokens() throws Exception {
        setUnfieldedTokenStrategy("join", "phrase");

        assertQueryEquals("foo:(A)", null, "foo:a");
        assertQueryEquals("foo:(A -B)", null, "+foo:a -foo:b");
        assertQueryEquals("foo:(A B D E)", null, "+foo:a +foo:b +foo:d +foo:e");
        assertQueryEquals("\"A B D E\"", null, "\"a b d e\"");
        assertQueryEquals("A B D E", null, "\"a b d e\"");
        assertQueryEquals("+A B D E", null, "\"a b d e\"");
        assertQueryEquals("A +B D E", null, "+a +\"b d e\"");
        assertQueryEquals("+(A B D E)", null, "\"a b d e\"");
        assertQueryEquals("=(A B D E)", null, "+A +B +D +E");
        assertQueryEquals("+foo:z +A B D E", null, "+foo:z +\"a b d e\"");
        assertQueryEquals("+A B D E +foo:z", null, "+\"a b d e\" +foo:z");
    }

    public void testAddStrategyAddsPhraseAlternatives() throws Exception {
        setUnfieldedTokenStrategy("add", "phrase");

        assertQueryEquals("foo:(A)", null, "foo:a");
        assertQueryEquals("foo:(A -B)", null, "+foo:a -foo:b");
        assertQueryEquals("foo:(A B D E)", null, "+foo:a +foo:b +foo:d +foo:e");
        assertQueryEquals("A B D E", null, "(+a +b +d +e) \"a b d e\"");
        assertQueryEquals("+A B D E", null, "(+a +b +d +e) \"a b d e\"");
        assertQueryEquals("A +B D E", null, "+a +((+b +d +e) \"b d e\")");
        assertQueryEquals("+foo:z +A B D E", null, "+foo:z +((+a +b +d +e) \"a b d e\")");
        assertQueryEquals("+A B D E +foo:z", null, "+((+a +b +d +e) \"a b d e\") +foo:z");

        KeywordAnalyzer kwa = new KeywordAnalyzer();
        assertQueryEquals("author:(huchra)", null, "author:huchra");
        assertQueryEquals("author:(huchra, j)", null, "+author:huchra +author:j");
        assertQueryEquals(
                "author:(kurtz; -eichhorn, g)", kwa, "+author:kurtz -author:eichhorn +author:g");
        assertQueryEquals(
                "author:(kurtz; -\"eichhorn, g\")", null, "+author:kurtz -author:\"eichhorn g\"");
        assertQueryEquals(
                "author:huchra nasa", null, "(+author:huchra +nasa) author:\"huchra nasa\"");
        assertQueryEquals(
                "author:accomazzi property:refereed apj",
                null,
                "+author:accomazzi +((+property:refereed +apj) property:\"refereed apj\")");
    }

    public void testAddStrategyAnalyzesNormalTokenAlternatives() throws Exception {
        setUnfieldedTokenStrategy("add", "normal");

        KeywordAnalyzer kwa = new KeywordAnalyzer();
        assertQueryEquals("foo:(A)", null, "foo:a");
        assertQueryEquals("foo:(A -B)", null, "+foo:a -foo:b");
        assertQueryEquals("foo:(A B D E)", kwa, "+foo:A +foo:B +foo:D +foo:E");
        assertQueryEquals("A B D E", kwa, "(+A +B +D +E) A B D E");
        assertQueryEquals("+A B D E", kwa, "(+A +B +D +E) A B D E");
        assertQueryEquals("A +B D E", kwa, "+A +((+B +D +E) B D E)");
        assertQueryEquals("+foo:z +A B D E", null, "+foo:z +((+a +b +d +e) (+a +b +d +e))");
        assertQueryEquals("+A B D E +foo:z", null, "+((+a +b +d +e) (+a +b +d +e)) +foo:z");
    }

    public void testMultiplyStrategyAddsPhraseAlternatives() throws Exception {
        setUnfieldedTokenStrategy("multiply", "phrase");

        KeywordAnalyzer kwa = new KeywordAnalyzer();
        assertQueryEquals("author:huchra nasa", kwa, "author:huchra nasa author:\"huchra nasa\"");
        assertQueryEquals(
                "author:accomazzi property:refereed apj",
                kwa,
                "+author:accomazzi +(property:refereed apj property:\"refereed apj\")");
    }


    public static junit.framework.Test suite() {
        return new junit.framework.JUnit4TestAdapter(TestAqpAdsabs.class);
    }

}
