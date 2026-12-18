package org.apache.solr.search;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.queries.mlt.MoreLikeThisQuery;
import org.apache.lucene.queryparser.flexible.aqp.TestAqpAdsabs;
import org.apache.lucene.search.*;
import org.apache.lucene.index.MultiTerms;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.util.BitSet;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.automaton.ByteRunAutomaton;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.solr.common.util.ContentStream;
import org.apache.solr.common.util.ContentStreamBase;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.common.util.Utils;
import org.apache.solr.request.SolrQueryRequestBase;
import org.apache.solr.util.RefCounted;
import org.junit.BeforeClass;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.io.StringReader;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

import java.util.Map;
/**
 * This unittest is for queries that require solr core
 *
 * @author rchyla
 * <p>
 * XXX: I was uneasy about the family of these tests because they depend
 * on the settings from the other project (contrib/examples) - on the
 * other hand, I don't want to duplicate the code/config files. So, for
 * now I resigned, and I think of contrib/examples as a dependency for
 * adsabs
 * <p>
 * contrib/examples should contain only a code for the live site
 * (setup), but we are developing components for it here and we'll test
 * it here (inside contrib/adsabs)
 * <p>
 * Let's do it pragmatically (not as code puritans)
 * @see TestAqpAdsabs for the other tests
 */

public class TestAqpAdsabsSolrSearch extends MontySolrQueryTestCase {
    @SuppressWarnings("unchecked")
    private static Map<String, Float> responseScores(String response) {
        Map<String, Object> parsed = (Map<String, Object>) Utils.fromJSONString(response);
        Map<String, Object> responseBody = (Map<String, Object>) parsed.get("response");
        List<Map<String, Object>> docs = (List<Map<String, Object>>) responseBody.get("docs");
        Map<String, Float> scores = new LinkedHashMap<>();
        for (Map<String, Object> doc : docs) {
            scores.put(String.valueOf(doc.get("id")), ((Number) doc.get("score")).floatValue());
        }
        return scores;
    }

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = getSchemaFile();

        Path config = createTempDir("quote-parsers").resolve("solrconfig.xml");
        Path original = Paths.get(SolrTestSetup.getRepoUrl(Paths.get(
                "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml")).toURI());
        Files.writeString(config, Files.readString(original).replace("</config>",
                "<queryParser name=\"native_lucene\" class=\"solr.LuceneQParserPlugin\"/>\n</config>"));
        configString = config.toString();

        SolrTestSetup.initCore(configString, schemaString);
    }

    public static String getSchemaFile() {

        /*
         * For purposes of the test, we make a copy of the schema.xml, and create our
         * own synonym files
         */

        String configFile = null;
        try {
            configFile = SolrTestSetup
                    .getRepoUrl(Paths.get("deploy/adsabs/server/solr/collection1/conf/schema.xml"))
                    .getFile();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        File newConfig;
        try {

            newConfig = duplicateFile(new File(configFile));

            File multiSynonymsFile = createTempFile("hubble\0space\0telescope, HST", "r\0s\0t, RST",
                    "dark\0energy, DE", "very\0large\0array, VLA");
            replaceInFile(newConfig, "synonyms=\"ads_text_multi.synonyms\"",
                    "synonyms=\"" + multiSynonymsFile.getAbsolutePath() + "\"");

            File synonymsFile = createTempFile("weak => lightweak", "lensing => mikrolinseneffekt",
                    "pink => pinkish", "stephen, stephens => stephen", "bremßtrahlung => brehmen",
                    "protostars, protostellar, protostar, protosterne, circumprotostellar, protoestrellas, protosellar, prototstars, photostellar, preprotostars, protoetoile, protostellarlike, protostarlike => protostars");
            replaceInFile(newConfig, "synonyms=\"ads_text_simple.synonyms\"",
                    "synonyms=\"" + synonymsFile.getAbsolutePath() + "\"");

            // hand-curated synonyms
            File curatedSynonyms = createTempFile("JONES, CHRISTINE;FORMAN, CHRISTINE" // the famous
                    // post-synonym
                    // expansion
            );
            replaceInFile(newConfig, "synonyms=\"author_curated.synonyms\"",
                    "synonyms=\"" + curatedSynonyms.getAbsolutePath() + "\"");

        } catch (IOException e) {
            e.printStackTrace();
            throw new IllegalStateException(e.getMessage());
        }

        return newConfig.getAbsolutePath();
    }

    @Override
    public void tearDown() throws Exception {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
        super.tearDown();
    }

    public void testDateYearRangeQueries() throws Exception {
        assertU(adoc("id", "7000", "bibcode", "year-lower-bound", "year", "0001"));
        assertU(adoc("id", "7001", "bibcode", "year-in-range", "year", "1976"));
        assertU(adoc("id", "7002", "bibcode", "year-upper-bound", "year", "2018", "title", "galaxy"));
        assertU(adoc("id", "7003", "bibcode", "year-after-2018", "year", "2019"));
        assertU(adoc("id", "7004", "bibcode", "volume-literal", "volume", "09-2012", "title", "09-2012"));
        assertU(adoc("id", "7005", "bibcode", "volume-range-sentinel", "volume", "1500"));
        assertU(adoc("id", "7006", "bibcode", "doi-literal", "doi", "doi:09-2012"));
        assertU(adoc("id", "7007", "bibcode", "doi-sentinel", "doi", "doi:1500"));
        assertU(adoc("id", "7008", "bibcode", "year-abbreviated-upper-bound", "year", "2020"));
        assertU(adoc("id", "7009", "bibcode", "year-after-2020", "year", "2021", "title", "galaxy"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("defType", "aqp", "q", "year:1-2018"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='7000']",
                "//doc/str[@name='id'][.='7001']",
                "//doc/str[@name='id'][.='7002']");
        assertQ(req("defType", "aqp", "q", "year:2018-20"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='7002']",
                "//doc/str[@name='id'][.='7003']",
                "//doc/str[@name='id'][.='7008']");
        assertQEx("Descending shorthand must be a client error",
                req("defType", "aqp", "q", "year:1998-02"), 400);
        assertQ(req("defType", "aqp", "q", "volume:09-2012"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7004']");
        assertQ(req("defType", "aqp", "q", "doi:09-2012"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7006']");
        assertQ(req("defType", "aqp", "q", "\"09-2012\"", "qf", "year title"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7004']");
        assertQ(req("defType", "aqp", "q", "09-2012", "df", "year"), "//*[@numFound='0']");
        assertQ(req("defType", "aqp", "q", "edismax_always_aqp(09-2012)", "qf", "year volume",
                        "aqp.constant_scoring", "author"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7004']");

        for (String query : new String[]{"year:2018-20 galaxy", "year:2018-2020 galaxy"}) {
            assertQ(req("defType", "aqp", "q", query, "qf", "title",
                            "aqp.unfielded.ignore.fields", "author", "aqp.unfielded.tokens.strategy", "join",
                            "aqp.unfielded.tokens.new.type", "normal"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='7002']");
        }
    }

    public void testGroupedDateYearRangeQueries() throws Exception {
        assertU(adoc("id", "7008", "bibcode", "grouped-year-lower", "year", "1900"));
        assertU(adoc("id", "7009", "bibcode", "grouped-year-upper", "year", "1950"));
        assertU(adoc("id", "7010", "bibcode", "grouped-year-outside", "year", "1951"));
        assertU(adoc("id", "7011", "bibcode", "grouped-title-lower", "title", "1900"));
        assertU(adoc("id", "7012", "bibcode", "grouped-title-upper", "title", "1950"));
        assertU(adoc("id", "7013", "bibcode", "grouped-title-outside", "title", "1951"));
        assertU(commit("waitSearcher", "true"));
        assertQueryEquals(req("defType", "aqp", "q", "year:(1900-1950)"),
                "year:[1900 TO 1950]", TermRangeQuery.class);
        assertQ(req("defType", "aqp", "q", "year:(1900-1950)",
                        "fq", "{!terms f=id}7008,7009,7010"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='7008']",
                "//doc/str[@name='id'][.='7009']");
        assertQueryEquals(req("defType", "aqp", "q", "title:(1900-1950)"),
                "title:[1900 TO 1950]", TermRangeQuery.class);
        assertQ(req("defType", "aqp", "q", "title:(1900-1950)",
                        "fq", "{!terms f=id}7011,7012,7013"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='7011']",
                "//doc/str[@name='id'][.='7012']");
        assertU(adoc("id", "7014", "bibcode", "grouped-date-lower", "date", "1995-01-01T00:00:00Z"));
        assertU(adoc("id", "7015", "bibcode", "grouped-date-upper", "date", "1996-12-31T23:59:59Z"));
        assertU(adoc("id", "7016", "bibcode", "grouped-date-outside", "date", "1997-01-01T00:00:00Z"));
        assertU(commit("waitSearcher", "true"));
        assertQueryEquals(req("defType", "aqp", "q", "date:(1995-1996)"),
                "date:[788918400000 TO 852076799999]", null);
        assertQ(req("defType", "aqp", "q", "date:(1995-1996)",
                        "fq", "{!terms f=id}7014,7015,7016"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='7014']",
                "//doc/str[@name='id'][.='7015']");
        assertQ(req("defType", "aqp", "q", "date:(year:1995-1996)",
                        "fq", "{!terms f=id}7014,7015,7016"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='7014']",
                "//doc/str[@name='id'][.='7015']");
    }

    public void testVirtualFieldExclusionInUnfieldedSearch() {
        assertU(adoc("id", "2101", "bibcode", "2101test", "title", "netpune atmospheres"));
        assertU(adoc("id", "2102", "bibcode", "2102test", "title", "netpune exoplanet atmospheres"));
        assertU(adoc("id", "2103", "bibcode", "2103test", "title", "netpune atmospheres", "abstract", "exoplanet"));
        assertU(commit("waitSearcher", "true"));

        // A virtual full-field exclusion must remain prohibited after the
        // virtual field is expanded into its concrete fields.
        assertQ(req("defType", "aqp", "q", "netpune -full:exoplanet atmospheres", "qf", "title"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='2101']");
        assertQ(req("defType", "aqp", "q", "netpune atmospheres -full:exoplanet", "qf", "title"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='2101']");
        assertQ(req("defType", "aqp", "q", "netpune -full:\"exoplanet\" atmospheres", "qf", "title"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='2101']");
    }

    public void testDefaultUnfieldedSearchIncludesAcknowledgments() {
        assertU(adoc("id", "3401", "bibcode", "issue34-ack",
                "ack", "issue34acktoken"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("defType", "aqp", "q", "issue34acktoken", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='3401']");
    }

    public void testNearAcrossFieldAliasesAndExplicitFields() throws Exception {
        assertQueryEquals(
                req("defType", "aqp", "q", "foo NEAR2 bar", "qf", "bibcode^5 title^10",
                        "aqp.unfielded.tokens.strategy", "disjuncts", "aqp.unfielded.tokens.new.type",
                        "simple", "aqp.constant_scoring", "bibcode^6"),
                "", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "foo NEAR2 bar NEAR2 title:baz", "qf",
                "bibcode^5 title^10", "aqp.unfielded.tokens.strategy", "disjuncts",
                "aqp.unfielded.tokens.new.type", "simple", "aqp.constant_scoring", "bibcode^6"),
                "", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "foo NEAR2 (bar NEAR2 baz)", "qf",
                "bibcode^5 title^10", "aqp.unfielded.tokens.strategy", "disjuncts",
                "aqp.unfielded.tokens.new.type", "simple", "aqp.constant_scoring", "bibcode^6"),
                "", BooleanQuery.class);

        assertQueryParseException(req("defType", "aqp", "q", "bibcode:foo NEAR2 title:bar"));
    }

    public void testUnfieldedNearMatchesOnlyWithinOneField() {
        assertU(adoc("id", "7801", "bibcode", "2000TEST...7801F", "title", "Frew bridge J"));
        assertU(adoc("id", "7802", "bibcode", "frew", "title", "J"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("defType", "aqp", "df", "unfielded_search", "q", "frew NEAR2 j",
                        "qf", "bibcode^5 title^10",
                        "aqp.unfielded.tokens.strategy", "disjuncts",
                        "aqp.unfielded.tokens.new.type", "simple", "aqp.constant_scoring", "bibcode^6"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7801']");
        assertQ(req("defType", "aqp", "df", "unfielded_search", "q", "frew NEAR2 j",
                        "qf", "bibcode^5 title^10", "debugQuery", "true",
                        "aqp.unfielded.tokens.strategy", "disjuncts",
                        "aqp.unfielded.tokens.new.type", "simple", "aqp.constant_scoring", "bibcode^6"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7801']");
    }

    public void testNearRequiresEveryTermInConjunction() {
        assertU(
                adoc(
                        "id",
                        "7803",
                        "bibcode",
                        "group-positive",
                        "title",
                        "alpha bridge beta gamma"));
        assertU(adoc("id", "7804", "bibcode", "beta", "title", "alpha gamma"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("defType", "aqp", "q", "title:(alpha AND beta) NEAR2 gamma",
                        "qf", "title", "aqp.unfielded.tokens.strategy", "disjuncts",
                        "aqp.unfielded.tokens.new.type", "simple"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='7803']");
    }

    public void testUnfieldedPhraseHonorsUppercaseTokenLimit() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "FOO BAR BAZ", "aqp.unfielded.tokens.strategy", "disjuncts",
                        "aqp.unfielded.tokens.new.type", "simple", "aqp.unfielded.max.uppercase.tokens", "2", "qf", "title"),
                "(((title:foo) (title:bar) (title:baz)) | title:\"foo bar baz\")", DisjunctionMaxQuery.class);
    }

    public void testUnfieldedConstantScoringAndFieldBoosts() throws Exception {
        assertQueryEquals(
                req("defType", "aqp", "q", "foo bar", "qf", "bibcode^5 title^10", "aqp.constant_scoring", "bibcode^6"),
                "+(((ConstantScore(bibcode:foo))^6.0)^5.0 | (title:foo)^10.0) +(((ConstantScore(bibcode:bar))^6.0)^5.0 | (title:bar)^10.0)",
                BooleanQuery.class);
        assertQueryEquals(
                req("defType", "aqp", "q", "foo bar", "qf", "bibcode^1 title^10", "aqp.constant_scoring", "bibcode^6"),
                "+((ConstantScore(bibcode:foo))^6.0 | (title:foo)^10.0) +((ConstantScore(bibcode:bar))^6.0 | (title:bar)^10.0)",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "foo bar", "qf", "bibcode^5 title^10", "aqp.constant_scoring", ""),
                "+((bibcode:foo)^5.0 | (title:foo)^10.0) +((bibcode:bar)^5.0 | (title:bar)^10.0)", BooleanQuery.class);
    }

    public void testUnfieldedAuthorExpansionUsesAdismax() throws Exception {
        /*
         * Unfielded search should be expanded automatically by edismax
         *
         * However, edismax is not smart enough to deal properly with boolean clauses
         * and default operators, so I have decided to use the edismax on the "value"
         * level only. First, we parse the query, then we pass it to the 'adismax' query
         * parser (a modified edismax) to expand it; adismax will use aqp to build the
         * individual queries - so it is best of both worlds
         *
         */
        // first the individual elements explicitly (notice edismax differs from
        // adismax)
        assertQueryEquals(req("defType", "aqp", "q", "adismax(MÜLLER)", "qf", "author^2.3 title abstract^0.4"),
                "((Synonym(abstract:acr::muller abstract:acr::müller))^0.4 | ((author:müller, | author:müller,* | author:mueller, | author:mueller,* | author:muller, | author:muller,*))^2.3 | Synonym(title:acr::muller title:acr::müller))",
                DisjunctionMaxQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "edismax(MÜLLER)", "qf", "author^2.3 title abstract^0.4"),
                "(" + "(Synonym(abstract:acr::muller abstract:acr::müller))^0.4 | "
                        + "Synonym(title:acr::muller title:acr::müller) | "
                        + "(Synonym(author:mueller, author:muller, author:müller,))^2.3" + ")",
                DisjunctionMaxQuery.class);

        // unfielded search should handle authors like adismax (with expansions)
        assertQueryEquals(req("defType", "aqp", "q", "MÜLLER", "qf", "author^2.3 title abstract^0.4"),
                "((Synonym(abstract:acr::muller abstract:acr::müller))^0.4 | ((author:müller, | author:müller,* | author:mueller, | author:mueller,* | author:muller, | author:muller,*))^2.3 | Synonym(title:acr::muller title:acr::müller))",
                DisjunctionMaxQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "\"forman, c\"", "qf", "author^2.3 title abstract^0.4"),
                "((abstract:\"forman c\")^0.4 | ((author:forman, c | author:forman, christine | author:jones, c | author:jones, christine | author:forman, c* | author:forman,))^2.3 | title:\"forman c\")",
                DisjunctionMaxQuery.class);

        // now add a normal element
        assertQueryEquals(req("defType", "aqp", "q", "title:foo or MÜLLER", "qf", "author^2.3 title abstract^0.4"),
                "title:foo ((Synonym(abstract:acr::muller abstract:acr::müller))^0.4 | ((author:müller, | author:müller,* | author:mueller, | author:mueller,* | author:muller, | author:muller,*))^2.3 | Synonym(title:acr::muller title:acr::müller))",
                BooleanQuery.class);
        assertQueryEquals(
                req("defType", "aqp", "q", "title:foo or \"forman, c\"", "qf", "author^2.3 title abstract^0.4"),
                "title:foo ((abstract:\"forman c\")^0.4 | ((author:forman, c | author:forman, christine | author:jones, c | author:jones, christine | author:forman, c* | author:forman,))^2.3 | title:\"forman c\")",
                BooleanQuery.class);
    }

    public void testUnfieldedAuthorUsesDefaultFieldWithoutQf() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "accomazzi", "df", "author"),
                "author:accomazzi, author:accomazzi,*", BooleanQuery.class);
    }

    public void testUnfieldedTokensFollowingFieldedAuthor() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "author:accomazzi, alberto property:refereed apj"),
                "+(author:accomazzi, author:accomazzi,*) +all:alberto +property:refereed +all:apj", BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "author:huchra supernova"),
                "+(author:huchra, author:huchra,*) +all:supernova", BooleanQuery.class);

        // smarter handling of missing parentheses/brackets with the special strategy
        // i expect following:
        // edismax receives: 'author:accomazzi, alberto' and also 'author:"accomazzi,
        // alberto"
        // "" : 'property:refereed r s t' and 'property:"refereed r s t"'
        assertQueryEquals(
                req("defType", "aqp", "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type",
                        "simple", "qf", "title keyword", "q", "author:accomazzi, alberto property:refereed r s t"),
                "+((((author:accomazzi, author:accomazzi,*)) (keyword:alberto | title:alberto)) (author:accomazzi, alberto | author:accomazzi, alberto * | author:accomazzi, a | author:accomazzi, a * | author:accomazzi,)) +((property:refereed (keyword:r | title:r) (keyword:s | title:s) (keyword:t | title:t)) property:refereedrst)",
                BooleanQuery.class);
        // the same as above + enhanced by multisynonym
        // i expect to see syn::r s t, acr::rst
        // only active with the special parameter ...workaround=true
        assertQueryEquals(
                req("defType", "aqp", "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type",
                        "simple", "aqp.unfielded.phrase.edismax.synonym.workaround", "true", "q",
                        "author:accomazzi, alberto property:refereed r s t", "qf", "title keyword^0.5"),
                "+((((author:accomazzi, author:accomazzi,*)) ((keyword:alberto)^0.5 | title:alberto)) (author:accomazzi, alberto | author:accomazzi, alberto * | author:accomazzi, a | author:accomazzi, a * | author:accomazzi,)) +((property:refereed ((keyword:r)^0.5 | title:r) ((keyword:s)^0.5 | title:s) ((keyword:t)^0.5 | title:t)) ((title:syn::r s t)^1.0 (title:syn::rst)^1.0 (title:acr::rst)^1.0 (keyword:syn::r s t)^0.45 (keyword:syn::rst)^0.45 (keyword:acr::rst)^0.45 property:refereedrst))",
                BooleanQuery.class);

        // +((+((author:accomazzi, author:accomazzi,*)) +((keyword:alberto)^0.5 |
        // title:alberto)) (((author:accomazzi, alberto author:accomazzi, alberto *
        // author:accomazzi, a author:accomazzi, a * author:accomazzi,))~1))
        // +((+property:refereed +((keyword:r)^0.5 | title:r) +((keyword:s)^0.5 |
        // title:s) +((keyword:t)^0.5 | title:t)) ((title:syn::r s t)^1.0
        // (title:acr::rst)^1.0 (keyword:syn::r s t)^0.45 (keyword:acr::rst)^0.45
        // property:refereedrst))

    }

    public void testUnfieldedMultiplyKeepsSingleTokenSynonyms() throws Exception {
        // #238 - single synonyms were caught by the multi-synonym component
        // also note:
        // the 'qf' is not set, but still edismax is responsible for parsing this query
        // and since edismax is using default OR (that is hardcoded!), we cannot change
        // that, we would have to parse the query ourselves; but after a long discussion
        // it was decided that we'll use OR for the unfielded searches, so it should be
        // OK - if not, I have to rewrite edismax parsing logic myself
        // 22/10/13 - I've introduced a new strategy that emits both the
        // original query string and the phrase query, this is a workaround
        // for edismax
        // 30/09/16 - edismax is using default AND
        assertQueryEquals(
                req("defType", "aqp", "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type",
                        "simple", "q", "pink elephant"),
                "((Synonym(all:pink all:syn::pinkish)) (all:elephant)) all:\"(pink syn::pinkish) elephant\"",
                BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "pink elephant", "aqp.unfielded.tokens.strategy", "multiply",
                        "aqp.unfielded.tokens.new.type", "simple", "qf", "title keyword"),
                "((Synonym(keyword:pink keyword:syn::pinkish) | Synonym(title:pink title:syn::pinkish)) (keyword:elephant | title:elephant)) (keyword:\"(pink syn::pinkish) elephant\" | title:\"(pink syn::pinkish) elephant\")",
                BooleanQuery.class);

        // if we make q.op to be the default AND (6.x behaviour)
        assertQueryEquals(
                req("defType", "aqp", "q", "pink elephant", "aqp.unfielded.tokens.strategy", "multiply",
                        "aqp.unfielded.tokens.new.type", "simple", "qf", "title keyword", "q.op", "AND"),
                "(+(Synonym(keyword:pink keyword:syn::pinkish) | Synonym(title:pink title:syn::pinkish)) +(keyword:elephant | title:elephant)) (+(keyword:\"(pink syn::pinkish) elephant\" | title:\"(pink syn::pinkish) elephant\"))",
                BooleanQuery.class);

        // when combined, the ADS's default AND operator should be visible +foo
        assertQueryEquals(
                req("defType", "aqp", "q", "pink elephant title:foo", "aqp.unfielded.tokens.strategy", "multiply",
                        "aqp.unfielded.tokens.new.type", "simple", "qf", "title keyword", "q.op", "AND"),
                "+((+(Synonym(keyword:pink keyword:syn::pinkish) | Synonym(title:pink title:syn::pinkish)) +(keyword:elephant | title:elephant)) (+(keyword:\"(pink syn::pinkish) elephant\" | title:\"(pink syn::pinkish) elephant\"))) +title:foo",
                BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "pink elephant title:foo", "aqp.unfielded.tokens.strategy", "multiply",
                        "aqp.unfielded.tokens.new.type", "simple", "qf", "title keyword"),
                "+(((Synonym(keyword:pink keyword:syn::pinkish) | Synonym(title:pink title:syn::pinkish)) (keyword:elephant | title:elephant)) (keyword:\"(pink syn::pinkish) elephant\" | title:\"(pink syn::pinkish) elephant\")) +title:foo",
                BooleanQuery.class);
    }

    public void testUnfieldedStrategiesKeepMultiTokenSynonyms() throws Exception {
        assertQueryEquals(
                req("defType", "aqp", "q", "r s t", "aqp.unfielded.tokens.strategy", "disjuncts",
                        "aqp.unfielded.tokens.new.type", "simple", "aqp.unfielded.phrase.edismax.synonym.workaround",
                        "false", "qf", "title^0.9 keyword^0.7"),
                "((((keyword:r)^0.7 | (title:r)^0.9) ((keyword:s)^0.7 | (title:s)^0.9) ((keyword:t)^0.7 | (title:t)^0.9)) | (((keyword:\"r s t\" | Synonym(keyword:acr::rst keyword:syn::r s t keyword:syn::rst)))^0.7 | ((title:\"r s t\" | Synonym(title:acr::rst title:syn::r s t title:syn::rst)))^0.9))",
                DisjunctionMaxQuery.class);
        assertQueryEquals(
                req("defType", "aqp", "q", "r s t", "aqp.unfielded.tokens.strategy", "disjuncts",
                        "aqp.unfielded.tokens.tiebreaker", "0.5", "aqp.unfielded.tokens.new.type", "simple",
                        "aqp.unfielded.phrase.edismax.synonym.workaround", "false", "qf", "title^0.9 keyword^0.7"),
                "((((keyword:r)^0.7 | (title:r)^0.9) ((keyword:s)^0.7 | (title:s)^0.9) ((keyword:t)^0.7 | (title:t)^0.9)) | (((keyword:\"r s t\" | Synonym(keyword:acr::rst keyword:syn::r s t keyword:syn::rst)))^0.7 | ((title:\"r s t\" | Synonym(title:acr::rst title:syn::r s t title:syn::rst)))^0.9))~0.5",
                DisjunctionMaxQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "r s t", "aqp.unfielded.tokens.strategy", "multiply",
                        "aqp.unfielded.tokens.new.type", "simple", "aqp.unfielded.phrase.edismax.synonym.workaround",
                        "false", "qf", "title^0.9 keyword^0.7"),
                "(((keyword:r)^0.7 | (title:r)^0.9) ((keyword:s)^0.7 | (title:s)^0.9) ((keyword:t)^0.7 | (title:t)^0.9)) (((keyword:\"r s t\" | Synonym(keyword:acr::rst keyword:syn::r s t keyword:syn::rst)))^0.7 | ((title:\"r s t\" | Synonym(title:acr::rst title:syn::r s t title:syn::rst)))^0.9)",
                BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "x r s t y", "aqp.unfielded.tokens.strategy", "multiply",
                        "aqp.unfielded.tokens.new.type", "simple", "aqp.unfielded.phrase.edismax.synonym.workaround",
                        "false", "qf", "title^0.9 keyword_norm^0.7"),
                "(((keyword_norm:x)^0.7 | (title:x)^0.9) ((keyword_norm:r)^0.7 | (title:r)^0.9) ((keyword_norm:s)^0.7 | (title:s)^0.9) ((keyword_norm:t)^0.7 | (title:t)^0.9) ((keyword_norm:y)^0.7 | (title:y)^0.9)) ((keyword_norm:\"x r s t y\")^0.7 | ((title:\"x r s t y\" | title:\"x (syn::r s t syn::rst acr::rst) ? ? y\"~3))^0.9)",
                BooleanQuery.class);
    }

    public void testUnfieldedMultiplyInterpretsCommaSeparatedName() throws Exception {
        // author search, unfielded (which looks as one token) - it looks like that to
        // adismax, but aqp will see two tokens...
        // the result is crazy because of recursive parsing
        // 1: accomazzi,alberto
        // 2: author:accomazzi,alberto -> author:accomazzi AND adismax(alberto)
        // 3: adismax(alberto) -> title:alberto OR author:alberto^2.3
        assertQueryEquals(
                req("defType", "aqp", "q", "accomazzi,alberto", "qf", "author^2.3 title",
                        "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type", "simple"),
                "(((+(author:accomazzi, author:accomazzi,*) +(((author:alberto, author:alberto,*))^2.3 | title:alberto)))^2.3 | ((+title:accomazzi +(((author:alberto, author:alberto,*))^2.3 | title:alberto)))) (((author:accomazzi, alberto | author:accomazzi, alberto * | author:accomazzi, a | author:accomazzi, a * | author:accomazzi,))^2.3 | (title:accomazzialberto | title:\"accomazzi alberto\"))",
                BooleanQuery.class);

        // see what happens during normal parsing
        // author search, unfielded (which looks as one token)
        assertQueryEquals(req("defType", "aqp", "q", "author:accomazzi,alberto"),
                "+(author:accomazzi, author:accomazzi,*) +all:alberto", BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "author:accomazzi,alberto", "qf", "author^2.3 title",
                        "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type", "simple"),
                "((+(author:accomazzi, author:accomazzi,*) +(((author:alberto, author:alberto,*))^2.3 | title:alberto))) (author:accomazzi, alberto | author:accomazzi, alberto * | author:accomazzi, a | author:accomazzi, a * | author:accomazzi,)",
                BooleanQuery.class);

    }
    /**
     * An unfielded phrase is broadcast to the author field, but the author
     * expansion must retain all phrase terms rather than adding a
     * surname-only wildcard or a shortened multi-part variant.
     */
    public void testUnfieldedAuthorPhraseDoesNotMatchSurnameOnly() throws Exception {
        assertU(adoc("id", "1740", "bibcode", "b1740", "author", "B, Kepler 1362"));
        assertU(adoc("id", "1741", "bibcode", "b1741", "author", "B, Other"));
        assertU(adoc("id", "1742", "bibcode", "b1742", "author", "B, Kepler"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("defType", "aqp", "q", "\"Kepler 1362 b\"", "qf", "author",
                        "fl", "id", "rows", "100"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1740']");
    }

    public void testMixedSemicolonAuthorOrderKeepsPerNameVariations() throws Exception {
        List<String> naturalFirst = authorQueryTokens("Kepler 1362 b; Smith, John Paul");
        assertTrue(naturalFirst.toString(), naturalFirst.contains("smith, john"));
        assertTrue(naturalFirst.toString(), naturalFirst.contains("smith, j"));
        assertFalse(naturalFirst.toString(), naturalFirst.contains("b, kepler"));

        List<String> naturalLast = authorQueryTokens("Smith, John Paul; Kepler 1362 b");
        assertTrue(naturalLast.toString(), naturalLast.contains("smith, john"));
        assertTrue(naturalLast.toString(), naturalLast.contains("smith, j"));
        assertFalse(naturalLast.toString(), naturalLast.contains("b, kepler"));
        assertTrue(naturalLast.toString(), naturalLast.contains("b, kepler 1362"));
    }

    private List<String> authorQueryTokens(String input) throws IOException {
        TokenStream stream = h.getCore().getLatestSchema().getQueryAnalyzer()
                .tokenStream("author", new StringReader(input));
        List<String> terms = new ArrayList<String>();
        try {
            stream.reset();
            CharTermAttribute term = stream.getAttribute(CharTermAttribute.class);
            while (stream.incrementToken()) {
                terms.add(term.toString());
            }
            stream.end();
        } finally {
            stream.close();
        }
        return terms;
    }


    public void testMixedCurlyAndStraightQuotes() throws Exception {
        assertU(adoc("id", "35201", "bibcode", "b35201",
                "ack", "Simons Foundation acknowledged funding 00001470",
                "date", "2017-01-01T00:00:00Z"));
        assertU(adoc("id", "35202", "bibcode", "b35202",
                "ack", "Simons Foundation acknowledged funding 00000000",
                "date", "2018-01-01T00:00:00Z"));
        assertU(commit("waitSearcher", "true"));

        String asciiQuery = "full:\"Simons Foundation\" full:\"00001470\"";
        String mixedQuery = "full: “Simons Foundation” full:“00001470\"";
        Query ascii = assertQueryEquals(req("defType", "aqp", "q", asciiQuery),
                "", BooleanQuery.class);
        Query mixed = assertQueryEquals(req("defType", "aqp", "q", mixedQuery),
                "", BooleanQuery.class);
        assertEquals(ascii, mixed);

        assertQ(req("defType", "aqp", "q", mixedQuery, "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='35201']",
                "not(//doc/str[@name='id'][.='35202'])");
        Query asciiEscapedClose = getParser(req("defType", "aqp", "q",
                "full:\"foo\\\\\"")).parse();
        Query curlyEscapedClose = getParser(req("defType", "aqp", "q",
                "full:“foo\\\\”")).parse();
        assertEquals(asciiEscapedClose, curlyEscapedClose);

        String asciiTopn = "topn(\"1\",full:Simons)";
        String curlyTopn = "topn(“1”,full:Simons)";
        String curlyAsciiTopn = "topn(“1\",full:Simons)";
        for (String topnQuery : new String[]{asciiTopn, curlyTopn, curlyAsciiTopn}) {
            assertQ(req("defType", "aqp", "q", topnQuery, "fl", "id"),
                    "//*[@numFound='1']");
        }

        String asciiTopnSort = "topn(1,full:Simons,\"DATE DESC\")";
        String lowercaseTopnSort = "topn(1,full:Simons,\"date desc\")";
        String curlyTopnSort = "topn(1,full:Simons,“DATE DESC”)";
        String curlyAsciiTopnSort = "topn(1,full:Simons,“DATE DESC\")";
        String singleQuotedTopnSort = "topn(1,full:Simons,'DATE DESC')";
        for (String topnSortQuery : new String[]{
                asciiTopnSort, lowercaseTopnSort, curlyTopnSort, curlyAsciiTopnSort, singleQuotedTopnSort}) {
            assertQ(req("defType", "aqp", "q", topnSortQuery, "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='35202']",
                    "not(//doc/str[@name='id'][.='35201'])");
        }

        assertQueryParseException(req("defType", "aqp", "q", "topn('1',full:Simons)"));

        assertQueryParseException(req("defType", "aqp", "q", "full:“”"));
        assertQueryParseException(req("defType", "aqp", "q", "full:\u201D\u201C"));
        assertQueryParseException(req("defType", "aqp", "q", "full:\"foo”"));
        assertQueryParseException(req("defType", "aqp", "q", "full:“foo\\”"));
        assertQueryParseException(req("defType", "aqp", "q", "full:“unterminated\\"));
        assertQueryParseException(req("defType", "aqp", "q", "full:“unterminated"));
    }

    public void testTypographicQuotesInAuthorFunctions() throws Exception {
        assertU(adoc("id", "35203", "bibcode", "b35203",
                "author", "Other, B", "author", "Example, A",
                "date", "2017-01-01T00:00:00Z"));
        assertU(adoc("id", "35204", "bibcode", "b35204",
                "author", "Example, A", "author", "Other, B",
                "date", "2018-01-01T00:00:00Z"));
        assertU(adoc("id", "35205", "bibcode", "b35205",
                "author", "Example, Cur”ly"));
        assertU(commit("waitSearcher", "true"));

        for (char opening : new char[]{'“', '”', '„'}) {
            for (char closing : new char[]{'“', '”', '„', '"'}) {
                String author = "author:" + opening + "Example, A" + closing;
                assertQ(req("q", "pos(" + author + "," + opening + "2" + closing + ")"),
                        "//*[@numFound='1']", "//doc/str[@name='id'][.='35203']");
                assertQ(req("q", "topn(" + opening + "1" + closing + "," + author
                                + "," + opening + "DATE DESC" + closing + ")"),
                        "//*[@numFound='1']", "//doc/str[@name='id'][.='35204']");
            }
        }
        assertQ(req("q", "author:”Example, A”^2 AND id:35203"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='35203']");
        assertQ(req("q", "author:\"Example, Cur”ly\""),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='35205']");
        assertQ(req("q", "pos(author:\"Example, Cur”ly\",1)"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='35205']");
        assertQueryContains(req("q", "title:/foo:”bar/"), "”", null);
        assertQueryContains(req("q", "title:foo OR /foo:”bar/"), "”", null);

        for (String query : new String[]{
                "pos(1,author:\"Example, A\")",
                "pos(author:\"Example, A\",\"\")",
                "pos(author:\"Example, A\",2147483648)",
                "topn(notanumber,author:\"Example, A\")"}) {
            assertQEx("Invalid integer arguments must be client errors", req("q", query), 400);
        }
    }

    public void testTypographicQuotesInDelegatedQueries() throws Exception {
        assertU(adoc("id", "35206", "bibcode", "b35206", "title", "dark matter"));
        assertU(adoc("id", "35207", "bibcode", "b35207", "title", "dark abundant matter"));
        assertU(adoc("id", "35208", "bibcode", "b35208",
                "title", "dark", "keyword", "matter"));
        assertU(commit("waitSearcher", "true"));

        Query ascii = getParser(req("q", "lucene(title:\"dark matter\")")).parse();
        for (String query : new String[]{
                "lucene(title:”dark matter”)",
                "lucene(title:„dark matter“)",
                "lucene((title:„dark matter“))"}) {
            assertEquals(ascii, getParser(req("q", query)).parse());
            assertQ(req("q", query),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='35206']");
        }
        // Unlike the configured lucene alias, edismax uses Solr's native parser.
        for (String query : new String[]{
                "edismax(title:„dark matter“)",
                "edismax({!type=edismax v='title:„dark matter“'}*)",
                "edismax( {!type=edismax v='title:„dark matter“'}* )",
                "lucene({!type=native_lucene}({!type=native_lucene v='title:„dark matter“'}*))",
                "lucene({!type=native_lucene}title:„dark matter“)",
                "lucene({!type=native_lucene v='title:„dark matter“'}*)",
                "lucene( {!type=native_lucene v='title:„dark matter“'}* )"}) {
            String control = query.replace('„', '"').replace('“', '"');
            assertEquals(getParser(req("q", control, "qf", "title", "df", "title")).parse(),
                    getParser(req("q", query, "qf", "title", "df", "title")).parse());
            assertQ(req("q", query, "qf", "title", "df", "title"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='35206']");
        }
        assertQ(req("q", "topn(1,{!type=edismax}title:„dark matter“)", "qf", "title"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='35206']");
        assertQ(req("q", "edismax({!type=aqp}title:„dark matter“)"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='35206']");
        assertEquals(getParser(req("q", "{!lucene}title:\"dark ” matter\"")).parse(),
                getParser(req("q", "lucene(title:\"dark ” matter\")")).parse());
        assertQueryContains(req("q", "lucene(title:/foo:”bar/)"), "”", null);
        assertQ(req("q", "edismax_always_aqp(dark matter)", "qf", "title keyword", "q.op", "AND"),
                "//*[@numFound='2']", "not(//doc/str[@name='id'][.='35208'])");
        for (String query : new String[]{
                "lucene({!type=native_lucene}({!type=native_lucene v='title:„unterminated'}*))",
                "lucene({!type=native_lucene}({!type=native_lucene v='title:”“'}*))"}) {
            assertQEx("Malformed delegated phrases must be client errors", req("q", query), 400);
        }
    }

    public void testExactHyphenatedPhraseMatchesCompoundOnly() throws Exception {
        assertU(adoc("id", "4401", "bibcode", "b4401", "title", "dust-dust plasma"));
        assertU(adoc("id", "4402", "bibcode", "b4402", "title", "dust dust plasma"));
        assertU(adoc("id", "4403", "bibcode", "b4403", "title", "dust-dust and dust-plasma interaction"));
        assertU(adoc("id", "4404", "bibcode", "b4404", "title", "the dust, and the dust-plasma"));
        assertU(adoc("id", "4405", "bibcode", "b4405", "title", "Dust-dust plasma waves"));
        assertU(adoc("id", "4406", "bibcode", "b4406", "title", "on the dust and dust on the plasma"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("defType", "aqp", "q", "=title:\"dust-dust plasma\"", "fq", "id:[4401 TO 4406]"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='4401']",
                "//doc/str[@name='id'][.='4405']");
        // Slop counts from the compound's indexed positions, so one extra word may intervene.
        assertQ(req("defType", "aqp", "q", "=title:\"dust-dust plasma\"~1", "fq", "id:[4401 TO 4406]"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='4401']",
                "//doc/str[@name='id'][.='4403']",
                "//doc/str[@name='id'][.='4405']");
    }

    public void testPunctuationIdentifierQueries() throws Exception {
        assertU(adoc("id", "1101", "bibcode", "b1101", "ack", "mentions 10.17909/T9XG63"));
        assertU(adoc("id", "1102", "bibcode", "b1102", "ack", "mentions 10 words later 17909"));
        assertU(adoc("id", "1103", "bibcode", "b1103", "ack", "contains grant7-code"));
        assertU(adoc("id", "1104", "bibcode", "b1104", "ack", "contains grant7 unrelatedmarker code"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("q", "ack:10.17909"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1101']",
                "not(//doc/str[@name='id'][.='1102'])");
        assertQ(req("q", "ack:\"10.17909\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1101']",
                "not(//doc/str[@name='id'][.='1102'])");
        assertQ(req("q", "full:10.17909"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1101']",
                "not(//doc/str[@name='id'][.='1102'])");
        assertQ(req("q", "full:\"10.17909\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1101']",
                "not(//doc/str[@name='id'][.='1102'])");
        assertQ(req("q", "ack:grant7-code"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1103']",
                "not(//doc/str[@name='id'][.='1104'])");
        assertQ(req("q", "full:(grant7 code)"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1103']",
                "//doc/str[@name='id'][.='1104']");
    }

    public void testNearStopWordInTitle() throws Exception {
        String title = "Shear viscosity measurements in the binary mixture butyl "
                + "cellosolve-water near its upper and lower critical consolute points";
        assertU(adoc("id", "216", "bibcode", "issue216-positive", "title", title));
        assertU(adoc("id", "217", "bibcode", "issue216-negative", "title",
                "Shear viscosity measurements in the binary mixture butyl "
                        + "cellosolve-water near its upper and lower critical consolute temperature"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("q", "title:(Shear viscosity measurements in the binary mixture "
                        + "butyl cellosolve-water near its upper and lower critical consolute points)"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='216']");

        assertQ(req("q", "title:(its NEAR its)"), "//*[@numFound='0']");
    }
    public void testQuotedFirstAuthorKeepsFollowingClauses() throws Exception {
        try {
            assertU(adoc("id", "15001", "bibcode", "issue150-first",
                    "author", "Henneken, E", "title", "ADS", "year", "2017"));
            assertU(adoc("id", "15002", "bibcode", "issue150-later",
                    "author", "Other, B", "author", "Henneken, E",
                    "title", "ADS", "year", "2017"));
            assertU(adoc("id", "15003", "bibcode", "issue150-text",
                    "author", "Other, B", "title", "Henneken E ADS", "year", "2017"));
            assertU(adoc("id", "15004", "bibcode", "issue150-missing-term",
                    "author", "Henneken, E", "title", "unrelated", "year", "2017"));
            assertU(adoc("id", "15005", "bibcode", "issue150-other-year",
                    "author", "Henneken, E", "title", "ADS", "year", "2018"));
            assertU(commit("waitSearcher", "true"));

            char[] quotes = {'"', '\u201C', '\u201D', '\u201E'};
            for (char opening : quotes) {
                for (char closing : quotes) {
                    if (opening == '"' && closing != '"') {
                        continue;
                    }
                    assertQ(req("q", "^" + opening + "Henneken,E" + closing + " ADS year:2017"),
                            "//*[@numFound='1']", "//doc/str[@name='id'][.='15001']");
                }
            }
            for (String query : new String[] {
                    "^\"Henneken\" ADS year:2017",
                    "^\"Henneken, E*\" ADS year:2017",
                    "author:^\"Henneken,E\" ADS year:2017",
                    "^\"Henneken,E\" AND ADS AND year:2017",
                    "^\"Henneken,E\" year:2017 (ADS OR title:missing)"}) {
                assertQ(req("q", query),
                        "//*[@numFound='1']", "//doc/str[@name='id'][.='15001']");
            }
            assertQ(req("q", "^\"Henneken,E\" ADS"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='15001']",
                    "//doc/str[@name='id'][.='15005']");
            assertQ(req("q", "^\"Henneken,E\" ADS year:2018"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='15005']");
            for (String query : new String[] {
                    "^2\"Henneken,E\" ADS", "^\"Henneken,E\"$ ADS",
                    "^”Henneken,E”$ ADS", "^\"Henneken,E ADS", "^”Henneken,E ADS"}) {
                assertQEx("Invalid quoted positional author syntax must be a client error",
                        req("q", query), 400);
            }
        } finally {
            for (String id : new String[] {"15001", "15002", "15003", "15004", "15005"}) {
                assertU(delI(id));
            }
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testQuotedFirstAuthorPreservesNamePunctuation() throws Exception {
        try {
            assertU(adoc("id", "15011", "bibcode", "issue150-literal-curly",
                    "author", "Quotecontent, Cur”ly", "title", "ADS"));
            assertU(adoc("id", "15012", "bibcode", "issue150-literal-field",
                    "author", "Quotefield, year:smith", "title", "ADS"));
            assertU(adoc("id", "15013", "bibcode", "issue150-escaped-quote",
                    "author", "Escapequote, Cur\"ly", "title", "ADS"));
            assertU(commit("waitSearcher", "true"));

            assertQ(req("q", "^\"Quotecontent, Cur”ly\" ADS"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='15011']");
            assertQ(req("q", "^\"Quotefield, year:smith\" ADS"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='15012']");
            assertQ(req("q", "^\"Escapequote, Cur\\\"ly\" ADS"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='15013']");
            assertQEx("Literal quotes must not hide the unsupported last-author marker",
                    req("q", "^\"Quotecontent, Cur”ly\"$ ADS"), 400);
        } finally {
            for (String id : new String[] {"15011", "15012", "15013"}) {
                assertU(delI(id));
            }
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testFirstAuthorInitialWithMoreThanLuceneClauseLimit() throws Exception {
        final int matchingAuthors = 1025;
        for (int i = 0; i < matchingAuthors; i++) {
            String id = Integer.toString(344000 + i);
            String bibcode = "344broad" + i;
            assertU(adoc("id", id, "bibcode", bibcode, "author", "Li, S" + i,
                    "year", "2020"));
        }
        assertU(adoc("id", "345100", "bibcode", "344later",
                "author", "Other, O|Li, Slater", "year", "2020"));
        assertU(adoc("id", "345101", "bibcode", "344otherYear",
                "author", "Li, Sother", "year", "2019"));
        assertU(commit("waitSearcher", "true"));

        final int productionClauseLimit = 1024;
        final int originalClauseLimit = IndexSearcher.getMaxClauseCount();
        try {
            IndexSearcher.setMaxClauseCount(productionClauseLimit);

            Query query;
            SolrQueryRequestBase queryRequest =
                    (SolrQueryRequestBase) req("defType", "aqp", "q",
                            "author:\"^Li, S\" year:2020");
            try {
                query = getParser(queryRequest).parse();
            } finally {
                queryRequest.close();
            }

            List<ByteRunAutomaton> authorExpansions = new ArrayList<>();
            query.visit(new QueryVisitor() {
                @Override
                public QueryVisitor getSubVisitor(BooleanClause.Occur occur, Query parent) {
                    return this;
                }

                @Override
                public void consumeTermsMatching(Query source, String field,
                                                 Supplier<ByteRunAutomaton> automaton) {
                    if ("author".equals(field)) {
                        authorExpansions.add(automaton.get());
                    }
                }
            });
            assertFalse("Expected a positional author multi-term query",
                    authorExpansions.isEmpty());

            RefCounted<SolrIndexSearcher> searcher = h.getCore().getSearcher();
            try {
                Terms terms = MultiTerms.getTerms(searcher.get().getIndexReader(), "author");
                assertNotNull("Expected indexed author terms", terms);
                int[] expansionCounts = new int[authorExpansions.size()];
                TermsEnum termsEnum = terms.iterator();
                for (BytesRef term = termsEnum.next(); term != null; term = termsEnum.next()) {
                    for (int i = 0; i < authorExpansions.size(); i++) {
                        ByteRunAutomaton automaton = authorExpansions.get(i);
                        if (automaton.run(term.bytes, term.offset, term.length)) {
                            expansionCounts[i]++;
                        }
                    }
                }
                int largestExpansion = 0;
                for (int count : expansionCounts) {
                    largestExpansion = Math.max(largestExpansion, count);
                }
                assertTrue("Expected an actual author dictionary expansion above the production "
                                + "limit; largest was " + largestExpansion,
                        largestExpansion > productionClauseLimit);
            } finally {
                searcher.decref();
            }

            assertQ(req("defType", "aqp", "q", "author:\"^Li, S\" year:2020",
                            "fl", "id", "rows", "1100"),
                    "//*[@numFound='1025']",
                    "//doc/str[@name='id'][.='344000']",
                    "//doc/str[@name='id'][.='345024']",
                    "not(//doc/str[@name='id'][.='345100'])",
                    "not(//doc/str[@name='id'][.='345101'])");
            assertQ(req("defType", "aqp", "q", "author:\"Li, S\" year:2020",
                            "fl", "id", "rows", "1100"),
                    "//*[@numFound='1026']",
                    "//doc/str[@name='id'][.='345100']",
                    "not(//doc/str[@name='id'][.='345101'])");
        } finally {
            IndexSearcher.setMaxClauseCount(originalClauseLimit);
        }
    }

    public void testExactAuthorConstantScoring() throws Exception {
        assertU(adoc("id", "19801", "bibcode", "b19801", "author", "Foo",
                "author", "Bar", "first_author", "Foo", "cite_read_boost", "0"));
        assertU(adoc("id", "19802", "bibcode", "b19802", "author", "Bar",
                "author", "Foo", "first_author", "Bar", "cite_read_boost", "0"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("q", "=author:\"foo\"", "fl", "id,score",
                        "aqp.constant_scoring", "author^1",
                        "aqp.classic_scoring.modifier", "0.6"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='19801']/float[@name='score'][. > 0.5999 and . < 0.6001]",
                "//doc[str[@name='id']='19802']/float[@name='score'][. > 0.5999 and . < 0.6001]");
        assertQ(req("q", "=author:\"^foo\"", "fl", "id,score",
                        "aqp.constant_scoring", "author^1",
                        "aqp.classic_scoring.modifier", "0.6"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='19801']/float[@name='score'][. > 0.5999 and . < 0.6001]");

    }

    public void testTwoLetterAuthorAbbreviationPrefix() throws Exception {
        assertU(adoc("id", "34501", "bibcode", "2016TEST....34501S",
                "author", "Testname, Yuri", "year", "2016"));
        assertU(adoc("id", "34502", "bibcode", "2016TEST....34502S",
                "author", "Testname, Yu. V.", "year", "2016"));
        assertU(adoc("id", "34503", "bibcode", "2016TEST....34503S",
                "author", "Testname, Yevgeny", "year", "2016"));
        assertU(adoc("id", "34504", "bibcode", "2016TEST....34504S",
                "author", "Elsewhere, Yuri", "year", "2016"));
        assertU(adoc("id", "34505", "bibcode", "2016TEST....34505S",
                "author", "Other, Author", "author", "Testname, Yuri", "year", "2016"));
        assertU(adoc("id", "34506", "bibcode", "2016TEST....34506S",
                "author", "Testname, Yuri L.", "year", "2016"));
        assertU(adoc("id", "34507", "bibcode", "2016TEST....34507S",
                "author", "Testname, Yu", "year", "2016"));
        assertU(adoc("id", "34508", "bibcode", "2016TEST....34508S",
                "author", "Testname, Yuliana", "year", "2016"));
        assertU(commit("waitSearcher", "true"));

        for (String abbreviation : new String[]{"author:\"^testname, yu.\" year:2016",
                "author:\"^testname, yu\" year:2016"}) {
            assertQ(req("defType", "aqp", "q", abbreviation),
                    "//*[@numFound='5']",
                    "//doc/str[@name='id'][.='34501']",
                    "//doc/str[@name='id'][.='34502']",
                    "//doc/str[@name='id'][.='34506']",
                    "//doc/str[@name='id'][.='34507']",
                    "//doc/str[@name='id'][.='34508']",
                    "not(//doc/str[@name='id'][.='34503'])",
                    "not(//doc/str[@name='id'][.='34504'])",
                    "not(//doc/str[@name='id'][.='34505'])");
        }

        assertQ(req("defType", "aqp", "q", "author:\"testname, yu\" year:2016"),
                "//*[@numFound='6']",
                "//doc/str[@name='id'][.='34505']",
                "//doc/str[@name='id'][.='34507']",
                "//doc/str[@name='id'][.='34508']");
        assertQ(req("defType", "aqp", "q", "author:\"^testname, y\" year:2016"),
                "//doc/str[@name='id'][.='34501']");
        assertQ(req("defType", "aqp", "q", "author:\"^testname, yuri\" year:2016"),
                "//doc/str[@name='id'][.='34501']",
                "not(//doc/str[@name='id'][.='34503'])",
                "not(//doc/str[@name='id'][.='34508'])");
        assertQ(req("defType", "aqp", "q", "author:\"^testname, yuri l\" year:2016"),
                "//doc/str[@name='id'][.='34501']",
                "//doc/str[@name='id'][.='34506']",
                "not(//doc/str[@name='id'][.='34503'])",
                "not(//doc/str[@name='id'][.='34508'])");
        assertQ(req("defType", "aqp", "q", "=author:\"^testname, yuri\" year:2016"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='34501']",
                "not(//doc/str[@name='id'][.='34506'])");
        assertQ(req("defType", "aqp", "q", "=author:\"^testname, yu\" year:2016"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='34507']",
                "not(//doc/str[@name='id'][.='34501'])",
                "not(//doc/str[@name='id'][.='34508'])");
        assertQ(req("defType", "aqp", "q", "=author:\"^testname, yu.\" year:2016"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='34507']",
                "not(//doc/str[@name='id'][.='34501'])",
                "not(//doc/str[@name='id'][.='34508'])");
    }

    public void testTwoLetterAuthorPrefixRetainsBoundedRewriteMatches() throws Exception {
        int previousLimit = IndexSearcher.getMaxClauseCount();
        try {
            // Isolate the configured term selection from the separate nested clause limit.
            IndexSearcher.setMaxClauseCount(4096);
            assertU(adoc("id", "3451000", "bibcode", "2016TEST..3451000S",
                    "author", "Boundedprefix, Yu", "year", "2016"));
            for (int i = 0; i < 1024; i++) {
                String suffix = "" + (char) ('a' + i / (26 * 26))
                        + (char) ('a' + (i / 26) % 26) + (char) ('a' + i % 26);
                assertU(adoc("id", Integer.toString(3451001 + i),
                        "bibcode", "2016TEST..3451001S" + suffix,
                        "author", "Boundedprefix, Yu " + suffix, "year", "2016"));
            }
            assertU(commit("waitSearcher", "true"));

            // The literal takes one of the broad prefix's 1024 slots. The separate
            // space prefix must retain its last selected name rather than lose that paper.
            assertQ(req("q", "author:\"^boundedprefix, yu\" year:2016",
                            "aqp.qprefix.scoring.author", "topterms", "rows", "0"),
                    "//*[@numFound='1025']");
            assertQ(req("q", "author:\"^boundedprefix, yu\" year:2016",
                            "aqp.qprefix.scoring.author", "topterms",
                            "fq", "id:3452024", "rows", "1", "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/*[@name='id'][.='3452024']");
            assertQ(req("q", "author_notrans:\"^boundedprefix, yu\" year:2016",
                            "aqp.authorFields", "author_notrans",
                            "aqp.qprefix.scoring.author", "topterms",
                            "fq", "id:3452024", "rows", "1", "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/*[@name='id'][.='3452024']");
        } finally {
            IndexSearcher.setMaxClauseCount(previousLimit);
        }
    }

    private void indexUnfieldedStopwordControls() {
        assertU(adoc("id", "1171", "bibcode", "2014AJ....147..133P",
                "title", "Magnetite Authigenesis and the Warming of Early Mars"));
        assertU(adoc("id", "1172", "bibcode", "2014AJ....147..134P",
                "title", "Completely Different Article"));
        assertU(adoc("id", "1173", "bibcode", "2014AJ....147..135P",
                "identifier", "the", "title", "Unrelated Identifier Control"));
        assertU(adoc("id", "1174", "bibcode", "2014AJ....147..136P",
                "identifier", "the", "title", "the Magnetite"));
        assertU(adoc("id", "1175", "bibcode", "2014AJ....147..137P",
                "title", "Magnetite Negative Exact Control"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testPastedTitleWithConjunctionsAndStopwords() {
        indexUnfieldedStopwordControls();
        String[] queries = {
                "Magnetite Authigenesis and the Warming of Early Mars",
                "Magnetite Authigenesis Warming of Early Mars",
                "\"Magnetite Authigenesis\" and \"the Warming of Early Mars\"",
                "\"Magnetite Authigenesis\" and the Warming of Early Mars",
                "\"Magnetite Authigenesis\" and Warming of Early Mars",
                "(Magnetite Authigenesis Warming Early Mars)^2",
                "(Magnetite Authigenesis Warming Early Mars)~5"
        };
        for (String query : queries) {
            assertQ(req("defType", "aqp", "q", query),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='1171']",
                    "//doc/str[@name='id'][not(.='1172')]",
                    "//doc/str[@name='id'][not(.='1173')]");
        }
    }

    public void testExactUnfieldedStopwordIsRequired() {
        indexUnfieldedStopwordControls();
        assertQ(req("defType", "aqp", "q", "=the AND Magnetite"),
                "//*[@numFound='1']",
                "not(//doc/str[@name='id'][.='1171'])",
                "//doc/str[@name='id'][.='1174']",
                "//doc/str[@name='id'][not(.='1175')]");
        assertQ(req("defType", "aqp", "q", "=(the Magnetite)"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1174']",
                "//doc/str[@name='id'][not(.='1171')]",
                "//doc/str[@name='id'][not(.='1175')]");
    }

    public void testIdentifierFieldRetainsStopword() {
        indexUnfieldedStopwordControls();
        assertQ(req("defType", "aqp", "q", "identifier:the"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1173']",
                "//doc/str[@name='id'][.='1174']",
                "//doc/str[@name='id'][not(.='1171')]",
                "//doc/str[@name='id'][not(.='1172')]");
    }

    public void testSignedUnfieldedStopwordsRemainClauses() {
        indexUnfieldedStopwordControls();
        assertQ(req("defType", "aqp", "q", "Magnetite -the"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1171']",
                "//doc/str[@name='id'][.='1175']",
                "//doc/str[@name='id'][not(.='1173')]",
                "//doc/str[@name='id'][not(.='1174')]");
        assertQ(req("defType", "aqp", "q", "Magnetite +the"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1174']",
                "//doc/str[@name='id'][not(.='1171')]",
                "//doc/str[@name='id'][not(.='1173')]",
                "//doc/str[@name='id'][not(.='1175')]");
    }

    public void testQuotedAndUnquotedStopwordsDifferInPastedSearch() {
        // Reversed terms prevent the companion phrase branch from hiding a
        // required stopword in the normal unquoted whitespace branch.
        assertU(adoc("id", "1176", "bibcode", "b1176", "title", "glacial quartz"));
        assertU(adoc("id", "1177", "bibcode", "b1177", "title", "quartz unrelated"));
        assertU(commit("waitSearcher", "true"));
        assertQ(
                req("defType", "aqp", "q", "quartz the glacial"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1176']",
                "not(//doc/str[@name='id'][.='1177'])");
        assertQ(req("defType", "aqp", "q", "\"quartz the glacial\""), "//*[@numFound='0']");
    }

    public void testUnrelatedPastedTitleMatchesNothing() {
        indexUnfieldedStopwordControls();
        assertQ(req("defType", "aqp", "q",
                        "The case for a minute-long merger-driven gamma-ray burst from fast-cooling synchrotron emission"),
                "//*[@numFound='0']");
    }

    public void testFuzzyAndWildcardStopwordsRemainClauses() {
        indexUnfieldedStopwordControls();
        assertQ(req("defType", "aqp", "q", "Magnetite AND the~0.8"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1174']",
                "//doc/str[@name='id'][not(.='1175')]");
        assertQ(req("defType", "aqp", "q", "Magnetite AND the*"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1174']",
                "//doc/str[@name='id'][not(.='1175')]");
    }

    public void testGroupedUnfieldedSlopRequiresAllTerms() throws Exception {
        assertU(adoc("id", "1179", "bibcode", "b1179", "title",
                "Magnetite noise noise Authigenesis noise noise Warming noise Early noise"));
        assertU(adoc("id", "1178", "bibcode", "b1178", "title",
                "Magnetite Authigenesis Warming Early Mars noise noise noise noise noise noise noise"));
        assertU(commit("waitSearcher", "true"));

        try {
            assertQ(req("defType", "aqp", "q", "(Magnetite Authigenesis Warming Early Mars)~5",
                            "qf", "title", "aqp.unfielded.tokens.strategy", "disjuncts",
                            "fl", "id,score"),
                    "//*[@numFound='1']",
                    "//result/doc[1]/str[@name='id'][.='1178']",
                    "not(//result/doc/str[@name='id'][.='1179'])");
        } finally {
            assertU(delI("1178"));
            assertU(delI("1179"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testJoinedUnfieldedGroupSlopIsRejected() throws Exception {
        assertQueryParseException(req("defType", "aqp", "q", "(foo bar)~5",
                "qf", "title", "aqp.unfielded.tokens.strategy", "join",
                "aqp.unfielded.tokens.new.type", "simple"));
    }

    public void testDirectAdismaxPreservesSignedStopwords() throws Exception {
        assertU(adoc("id", "11760", "bibcode", "b11760", "title", "Magnetite",
                "identifier", "the"));
        assertU(adoc("id", "11761", "bibcode", "b11761", "title", "Magnetite",
                "identifier", "other"));
        assertU(commit("waitSearcher", "true"));

        try {
            assertQ(req("defType", "aqp", "q", "adismax(Magnetite -the)",
                            "qf", "title identifier",
                            "fq", "id:(11760 OR 11761)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='11761']",
                    "not(//doc/str[@name='id'][.='11760'])");
            assertQ(req("defType", "aqp", "q", "adismax(Magnetite +the)",
                            "qf", "title identifier", "fq", "id:(11760 OR 11761)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='11760']",
                    "not(//doc/str[@name='id'][.='11761'])");
            assertQ(req("defType", "aqp",
                            "q", "adismax(-the* AND Magnetite AND the)",
                            "qf", "title identifier",
                            "fq", "id:(11760 OR 11761)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='11761']",
                    "not(//doc/str[@name='id'][.='11760'])");
        } finally {
            assertU(delI("11760"));
            assertU(delI("11761"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testAdismaxMultipliesFunctionBoosts() throws Exception {
        indexQuartzForScoring();
        float baseScore = adismaxQuartzScore();
        assertTrue(baseScore > 0);
        assertEquals(2 * baseScore, adismaxQuartzScore("boost", "2"), 0.00001f);
        assertEquals(6 * baseScore, adismaxQuartzScore("boost", "2", "boost", "3"), 0.00001f);
    }

    public void testAdismaxAddsWeightedFunctionScore() throws Exception {
        indexQuartzForScoring();
        float baseScore = adismaxQuartzScore();
        assertEquals(baseScore + 3, adismaxQuartzScore("bf", "sum(1,2)"), 0.00001f);
        assertEquals(baseScore + 6, adismaxQuartzScore("bf", "sum(1,2)^2"), 0.00001f);
    }

    private void indexQuartzForScoring() {
        assertU(adoc("id", "223001", "bibcode", "quartz-score", "title", "Quartz"));
        assertU(adoc("id", "223002", "bibcode", "quartz-decoy", "title", "Unrelated article"));
        assertU(commit("waitSearcher", "true"));
    }

    private float adismaxQuartzScore(String... boostParams) throws Exception {
        try (SolrQueryRequest request = req(params("qf", "title"), boostParams)) {
            Query query = QParser.getParser("quartz", "adismax", request).getQuery();
            TopDocs hits = request.getSearcher().search(query, 2);
            assertEquals(1L, hits.totalHits.value);
            return hits.scoreDocs[0].score;
        }
    }

    public void testUnfieldedAuthorAndKeyword() throws Exception {
        assertU(adoc("id", "222001", "bibcode", "2020ApJ...901..221A", "author", "Jarmak, Stephanie",
                "abstract", "JWST starshade alignment"));
        assertU(adoc("id", "222002", "bibcode", "2020ApJ...901..222A", "author", "Kelbert, Anna",
                "abstract", "modem electromagnetic geophysical studies"));
        assertU(adoc("id", "222003", "bibcode", "2020ApJ...901..223A", "author", "Colwell, Josh",
                "abstract", "Saturn rings and related research"));
        assertU(adoc("id", "222004", "bibcode", "2020ApJ...901..224A", "author", "Other, Author",
                "abstract", "Erin Leonard Europa Clipper mission"));
        assertU(adoc("id", "222005", "bibcode", "2020ApJ...901..225A", "author", "Becker, Tracy",
                "abstract", "Saturn rings and moon-induced effects"));
        assertU(adoc("id", "222006", "bibcode", "2020ApJ...901..226A", "author", "Control, Author",
                "abstract", "DarkMatter BlackHole merger"));
        assertU(adoc("id", "222007", "bibcode", "2020ApJ...901..227A", "author", "Control, Author",
                "title", "Dark Matter Black Hole merger", "abstract", "unrelated observational study"));
        assertU(adoc("id", "222099", "bibcode", "2020ApJ...901..299A", "author", "JWST, A.",
                "abstract", "unrelated topic"));
        assertU(adoc("id", "222008", "bibcode", "2020ApJ...901..228A", "author", "Smith, John A",
                "abstract", "galaxy spectra"));
        assertU(adoc("id", "222009", "bibcode", "2020ApJ...901..229A", "author", "Doe, Jane",
                "abstract", "stellar outflows driven by solar wind"));
        assertU(adoc("id", "222010", "bibcode", "2020ApJ...901..230A", "author", "Doe, Jane",
                "abstract", "stellar outflows"));
        assertU(adoc("id", "222011", "bibcode", "2020ApJ...901..231A", "author", "Jarmak, Stephanie",
                "author", "Colwell, Josh", "abstract", "hyperion rings"));
        assertU(adoc("id", "222012", "bibcode", "2020ApJ...901..232A", "author", "Jarmak, Stephanie",
                "abstract", "alpha bravo charlie delta echo foxtrot"));
        assertU(adoc("id", "222013", "bibcode", "2020ApJ...901..233A", "author", "Other, Author",
                "abstract", "Europa Clipper Erin probe Leonard"));
        assertU(adoc("id", "222014", "bibcode", "2020ApJ...901..234A", "author", "Li, Na",
                "abstract", "unrelated puzzle"));
        assertU(adoc("id", "222015", "bibcode", "2020ApJ...901..235A", "author", "Other, Author",
                "abstract", "Li Na anticorrelation in globular cluster stars"));

        assertU(commit("waitSearcher", "true"));

        assertQ(req("defType", "aqp", "q", "Stephanie Jarmak JWST"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222001']",
                "//doc[not(str[@name='id'][.='222099'])]");
        assertQ(req("defType", "aqp", "q", "stephanie jarmak JWST"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222001']");
        assertQ(req("defType", "aqp", "q", "Anna Kelbert modem"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222002']");
        assertQ(req("defType", "aqp", "q", "Josh Colwell Saturn"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222003']");
        assertQ(req("defType", "aqp", "q", "Erin Leonard Europa"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222004']",
                "//doc[not(str[@name='id'][.='222099'])]");
        assertQ(req("defType", "aqp", "q", "Tracy Becker Saturn"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222005']");
        assertQ(req("defType", "aqp", "q", "DarkMatter BlackHole merger"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222006']");
        assertQ(req("defType", "aqp", "q", "Dark Matter Black Hole merger"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222007']");

        assertQ(req("defType", "aqp", "q", "John Smith galaxy"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222008']");
        assertQ(req("defType", "aqp", "q", "Jane Doe stellar wind"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222009']",
                "//doc/str[@name='id'][not(.='222010')]");

        assertQ(req("defType", "aqp", "q", "JWST Stephanie Jarmak"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222001']");
        assertQ(req("defType", "aqp", "q", "Saturn Josh Colwell"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222003']");
        assertQ(req("defType", "aqp", "q", "starshade Stephanie Jarmak JWST"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222001']");
        assertQ(req("defType", "aqp", "q", "Jarmak Stephanie JWST"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222001']");
        assertQ(req("defType", "aqp", "q", "Stephanie Jarmak Josh Colwell hyperion"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222011']");
        assertQ(req("defType", "aqp", "q", "Jarmak Stephanie Jarmak hyperion"),
                "//*[@numFound='0']");

        assertQ(req("defType", "aqp", "q", "alpha bravo charlie delta echo foxtrot Stephanie Jarmak"),
                "//*[@numFound='0']");
        assertQ(req("defType", "aqp", "q", "alpha bravo charlie delta echo foxtrot Stephanie Jarmak",
                        "aqp.unfielded.author.maxWordIndex", "6"),
                "//*[@numFound='0']");
        assertQ(req("defType", "aqp", "q", "alpha bravo charlie delta echo foxtrot Stephanie Jarmak",
                        "aqp.unfielded.author.maxWordIndex", "7"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222012']");
        assertQ(req("defType", "aqp", "q", "Stephanie Jarmak alpha bravo charlie delta echo zulu"),
                "//*[@numFound='0']");
        assertQ(req("defType", "aqp", "q", "Stephanie Jarmak JWST",
                        "aqp.unfielded.author.maxWordIndex", "0"),
                "//*[@numFound='0']");
        assertQ(req("defType", "aqp", "q", "Stephanie Jarmak JWST",
                        "aqp.unfielded.author.maxWordIndex", "abc"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222001']");

        assertQ(req("defType", "aqp", "q", "Europa Erin Leonard"),
                "//*[@numFound='2']", "//doc/str[@name='id'][.='222004']",
                "//doc/str[@name='id'][.='222013']");

        assertQ(req("defType", "aqp", "q", "Stephanie Jarmak Josh Colwell"),
                "//*[@numFound='0']");

        assertQ(req("defType", "aqp", "q", "Li Na anticorrelation globular"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222015']");
        assertQ(req("defType", "aqp", "q", "globular cluster Li Na anticorrelation"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='222015']");
    }

    public void testIssue182UnfieldedFuzzySearch() throws Exception {
        assertU(adoc("id", "900", "bibcode", "b900", "abstract", "galaxy"));
        assertU(adoc("id", "901", "bibcode", "b901", "abstract", "galaxyx"));
        assertU(adoc("id", "902", "bibcode", "b902", "abstract", "nebula"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("defType", "aqp", "q", "abstract:galaxy~0.8 NOT abstract:galaxy"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='901']",
                "not(//doc/str[@name='id'][.='902'])");
        assertQ(req("defType", "aqp", "q", "=abstract:galaxy~0.8 NOT =abstract:galaxy"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='901']",
                "not(//doc/str[@name='id'][.='902'])");
        assertQ(req("defType", "aqp", "q", "galaxy~0.8 NOT galaxy"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='901']",
                "not(//doc/str[@name='id'][.='902'])");
        assertQ(req("defType", "aqp", "q", "=galaxy~0.8 NOT =galaxy"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='901']",
                "not(//doc/str[@name='id'][.='902'])");

    }

    public void testIssue183QuotedBracketLiteral() throws Exception {
        try {
            assertU(adoc("id", "920", "bibcode", "b920", "title", "B[e]"));
            assertU(adoc("id", "921", "bibcode", "b921", "title", "B(e)"));
            assertU(adoc("id", "922", "bibcode", "b922", "title", "B[e]-stars"));
            assertU(commit("waitSearcher", "true"));

            assertQ(req("q", "\"B[e]\""),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='920']",
                    "not(//doc/str[@name='id'][.='921'])");
            assertQ(req("q", "title:\"B[e]\""),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='920']",
                    "not(//doc/str[@name='id'][.='921'])");
            assertQ(req("q", "title:\"B[e],\""),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='920']",
                    "not(//doc/str[@name='id'][.='921'])");
            assertQ(req("q", "\"B(e)\""),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='921']",
                    "not(//doc/str[@name='id'][.='920'])");
            assertQ(req("q", "title:stars"),
                    "//doc/str[@name='id'][.='922']");
        } finally {
            assertU(delI("920"));
            assertU(delI("921"));
            assertU(delI("922"));
            assertU(commit());
        }
    }

    public void testStandaloneWildcardCombinedWithTerms() {
        assertU(adoc("id", "61", "bibcode", "b61", "title", "Unrelated paper"));
        assertU(adoc("id", "2", "bibcode", "b2", "abstract", "foo bar baz"));

        assertU(adoc("id", "62", "bibcode", "b62", "title", "MOND"));
        assertU(adoc("id", "63", "bibcode", "b63", "title", "Newtonian gravity"));
        assertU(commit("waitSearcher", "true"));
        // A standalone wildcard must remain a match-all clause when combined
        // with an unfielded term; otherwise the parser builds the pathological
        // wildcard pattern "* foo".
        assertQ(req("q", "* foo"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='2']",
                "not(//doc/str[@name='id'][.='61'])");
        assertQ(req("q", "* -MOND"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='61']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='63']",
                "not(//doc/str[@name='id'][.='62'])");
    }

    public void testQuotedTitleContainingColon() {
        indexProtostellarTitle();
        assertQ(req("q",
                        "title:\"A Change of Rotation Profile in the Envelope in the HH 111 Protostellar System: A Transition to a Disk\""),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='61']");
    }

    public void testLoneDollarMatchesNothing() {
        assertU(adoc("id", "1", "bibcode", "dollar-control", "title", "Control paper"));
        assertU(commit());
        assertQ(req("defType", "aqp", "q", "$"), "//*[@numFound='0']");
    }

    public void testNearIgnoresTermOrder() {
        indexProtostellarTitle();
        assertQ(req("q", "title:(rotation NEAR2 profile)"), "//*[@numFound='1']", "//doc/str[@name='id'][.='61']");
        assertQ(req("q", "title:(profile NEAR2 rotation)"), "//*[@numFound='1']", "//doc/str[@name='id'][.='61']");
    }

    private void indexProtostellarTitle() {
        assertU(
                adoc(
                        "id",
                        "61",
                        "bibcode",
                        "b61",
                        "title",
                        "A Change of Rotation Profile in the Envelope in the HH 111 Protostellar System: A Transition to a Disk?"));
        assertU(commit());
    }

    public void testMalformedFirstAuthorQuoteIsRejected() {
        assertQEx("INVALID_SYNTAX", req("q", "author:\"^\"de marco year:2015"), 400);
    }

    public void testUnquotedFirstAuthorKeepsFollowingField() {
        // The second title is a decoy; the suffix must remain a year filter.
        assertU(adoc("id", "1041", "bibcode", "b1041", "author", "Montez, R.", "year", "2017", "title", "hello"));
        assertU(adoc("id", "1042", "bibcode", "b1042", "author", "Montez, R.", "year", "2018", "title", "2017"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("defType", "aqp", "q", "^montez, r. year:2017"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1041']",
                "//doc[not(str[@name='id']='1042')]");
        assertQ(req("defType", "aqp", "q", "^montez, r. title:hello"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1041']",
                "//doc[not(str[@name='id']='1042')]");
    }

    private void indexSimilaritySource() {
        assertU(
                adoc(
                        "id",
                        "2",
                        "bibcode",
                        "XXX",
                        "abstract",
                        "foo bar baz",
                        "title",
                        "title bitle"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testSimilarityOfInputTextAndFrequencyThresholds() throws Exception {
        indexSimilaritySource();
        assertQ(req("q", "similar(foo bar baz title bitle, input abstract title, 100, 100, 1, 1)"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='2']");

        // similar()
        // default docfreq=2, termfreq=2
        assertQ(req("q", "similar(foo bar baz, input abstract, 100, 100, 2, 2)"), "//*[@numFound='0']");
        // change defaults
        assertQ(req("q", "similar(foo bar baz, input abstract, 100, 100, 1, 1)"), "//*[@numFound='1']",
                "//doc/str[@name='id'][.='2']");
        // Multi-field similarity must retain the field associated with each term.
        // The title-only target would not match if all source text were assigned
        // to the first field (abstract).
        assertU(adoc("id", "1621", "bibcode", "sim162source",
                "abstract", "sim162abstractterm", "title", "sim162titleterm"));
        assertU(adoc("id", "1622", "bibcode", "sim162target",
                "title", "sim162titleterm"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("q", "similar(id:1621, abstract title, 100, 100, 1, 1)"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='1622']");
        assertQ(req("q", "similar(\"sim162abstractterm sim162titleterm\", input abstract title, 100, 100, 1, 1)"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1621']", "//doc/str[@name='id'][.='1622']");
    }

    public void testSimilarityForMissingSourceReturnsNoDocs() throws Exception {




        assertQueryEquals(req("defType", "aqp", "q", "similar(bibcode:XX)"), "MatchNoDocsQuery(\"\")",
                MatchNoDocsQuery.class);



    }

    public void testSimilarityFromTopNSubqueryExcludesItsSourceDocument() throws Exception {
        indexSimilaritySource();
        assertU(
                adoc(
                        "id",
                        "3",
                        "bibcode",
                        "similarity-neighbor",
                        "abstract",
                        "other",
                        "title",
                        "title bitle foo"));
        assertU(commit("waitSearcher", "true"));

        String similar = "similar(topn(200, abstract:foo), title abstract)";
        for (String query : List.of(similar, similar + " foo")) {
            assertQ(
                    req("defType", "aqp", "q", query, "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='3']");
        }
    }

    public void testSimilarityUsesTitleWhenAbstractIsMissing() throws Exception {
        assertU(adoc("id", "1210", "bibcode", "sim121source",
                "title", "sim121xenovalue quorlin"));
        assertU(adoc("id", "1211", "bibcode", "sim121target",
                "title", "sim121xenovalue quorlin"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("defType", "aqp", "q", "similar(bibcode:sim121source)"),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='1211']");
    }

    public void testTopNClassicScoringUsesRankingScore() throws Exception {
        assertU(adoc("id", "1850", "bibcode", "s185source",
                "abstract", "rankingfixture alpha beta gamma", "cite_read_boost", "0.0"));
        assertU(adoc("id", "1851", "bibcode", "s185low",
                "abstract", "rankingfixture alpha beta gamma", "cite_read_boost", "0.1"));
        assertU(adoc("id", "1852", "bibcode", "s185high",
                "abstract", "rankingfixture alpha beta", "cite_read_boost", "0.9",
                "date", "2015-01-01T00:00:00Z"));
        assertU(adoc("id", "1853", "bibcode", "s185tie",
                "abstract", "rankingfixture alpha beta", "cite_read_boost", "0.9",
                "date", "2015-01-01T00:00:00Z"));
        assertU(adoc("id", "1860", "bibcode", "s186source",
                "abstract", "targetsource citation seed",
                "citation", "s186low", "citation", "s186high",
                "cite_read_boost", "0.0"));
        assertU(adoc("id", "1861", "bibcode", "s186low",
                "cite_read_boost", "0.1"));
        assertU(adoc("id", "1862", "bibcode", "s186high",
                "cite_read_boost", "0.9"));
        assertU(adoc("id", "1870", "bibcode", "s187source",
                "abstract", "scoretiebreak orbit sample", "cite_read_boost", "0.0"));
        assertU(adoc("id", "1871", "bibcode", "s187low",
                "abstract", "scoretiebreak orbit sample", "cite_read_boost", "0.1",
                "date", "2015-01-01T00:00:00Z"));
        assertU(adoc("id", "1872", "bibcode", "s187high",
                "abstract", "scoretiebreak orbit sample", "cite_read_boost", "0.9",
                "date", "2015-01-01T00:00:00Z"));
        assertU(commit("waitSearcher", "true"));
        String similar185 = "similar(bibcode:s185source, abstract, 100, 200, 1, 1)";
        String similar187 = "similar(bibcode:s187source, abstract, 100, 200, 1, 1)";
        assertQ(req("defType", "aqp", "q", similar185,
                        "aqp.classic_scoring.modifier", "0.6",
                        "sort", "score desc,bibcode desc", "rows", "2",
                        "fl", "id,bibcode,score,cite_read_boost"),
                "//*[@numFound='3']",
                "//result/doc[1]/str[@name='id'][.='1853']",
                "//result/doc[2]/str[@name='id'][.='1852']",
                "//result/doc[1]/float[@name='cite_read_boost'][.='0.9']",
                "//result/doc[2]/float[@name='cite_read_boost'][.='0.9']",
                "//result/doc[1]/float[@name='score'][not(.='NaN')]",
                "//result/doc[2]/float[@name='score'][not(.='NaN')]");
        assertQ(req("defType", "aqp", "q",
                        "topn(2, " + similar185 + ", \"score desc,bibcode desc\")",
                        "aqp.classic_scoring.modifier", "0.6",
                        "sort", "score desc,bibcode desc", "rows", "2",
                        "fl", "id,bibcode,score,cite_read_boost"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='id'][.='1853']",
                "//result/doc[2]/str[@name='id'][.='1852']",
                "//result/doc[1]/float[@name='cite_read_boost'][.='0.9']",
                "//result/doc[2]/float[@name='cite_read_boost'][.='0.9']",
                "//result/doc[1]/float[@name='score'][not(.='NaN')]",
                "//result/doc[2]/float[@name='score'][not(.='NaN')]");
        assertQ(req("defType", "aqp", "q",
                        "topn(1, " + similar187 + ", \"date desc,score desc\")",
                        "aqp.classic_scoring.modifier", "0.6",
                        "sort", "date desc,score desc", "rows", "1",
                        "fl", "id,bibcode,score,cite_read_boost"),
                "//*[@numFound='1']",
                "//result/doc[1]/str[@name='id'][.='1872']",
                "//result/doc[1]/float[@name='cite_read_boost'][.='0.9']");
        String directScoreResponse = h.query(req("defType", "aqp", "q", similar185,
                "aqp.classic_scoring.modifier", "0.6",
                "sort", "score desc,bibcode desc", "rows", "2",
                "fl", "id,bibcode,score,cite_read_boost", "wt", "json"));
        String topnScoreResponse = h.query(req("defType", "aqp", "q",
                "topn(2, " + similar185 + ", \"score desc,bibcode desc\")",
                "aqp.classic_scoring.modifier", "0.6",
                "sort", "score desc,bibcode desc", "rows", "2",
                "fl", "id,bibcode,score,cite_read_boost", "wt", "json"));
        String nestedTopnScoreResponse = h.query(req("defType", "aqp", "q",
                "topn(2, topn(3, " + similar185 + ", \"score desc,bibcode desc\"), \"score desc,bibcode desc\")",
                "aqp.classic_scoring.modifier", "0.6",
                "sort", "score desc,bibcode desc", "rows", "2",
                "fl", "id,bibcode,score,cite_read_boost", "wt", "json"));
        Map<String, Float> directScores = responseScores(directScoreResponse);
        Map<String, Float> topnScores = responseScores(topnScoreResponse);
        Map<String, Float> nestedTopnScores = responseScores(nestedTopnScoreResponse);
        assertEquals(2, directScores.size());
        List<String> directIds = new ArrayList<>(directScores.keySet());
        assertEquals(directIds, new ArrayList<>(topnScores.keySet()));
        assertEquals(directIds, new ArrayList<>(nestedTopnScores.keySet()));
        for (Map.Entry<String, Float> direct : directScores.entrySet()) {
            assertEquals(direct.getValue(), topnScores.get(direct.getKey()), 1.0e-5f);
            assertEquals(direct.getValue(), nestedTopnScores.get(direct.getKey()), 1.0e-5f);
        }
        assertQ(req("defType", "aqp", "q",
                        "topn(1, topn(2, " + similar185 + ", \"score desc,bibcode desc\"), \"bibcode desc\")",
                        "aqp.classic_scoring.modifier", "0.6",
                        "sort", "bibcode desc", "rows", "1",
                        "fl", "id,bibcode,score,cite_read_boost"),
                "//*[@numFound='1']",
                "//result/doc[1]/str[@name='id'][.='1853']",
                "//result/doc[1]/float[@name='cite_read_boost'][.='0.9']");
        String citedTargets = "citations(topn(1, bibcode:s186source, \"score desc,bibcode desc\"))";
        assertQ(req("defType", "aqp", "q", citedTargets,
                        "aqp.classic_scoring.modifier", "0.6",
                        "sort", "score desc,bibcode desc", "rows", "2",
                        "fl", "id,bibcode,score,cite_read_boost"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='id'][.='1862']",
                "//result/doc[1]/float[@name='cite_read_boost'][.='0.9']");
        assertQ(req("defType", "aqp", "q",
                        "topn(1, " + citedTargets + ", \"score desc,bibcode desc\")",
                        "aqp.classic_scoring.modifier", "0.6",
                        "sort", "score desc,bibcode desc", "rows", "1",
                        "fl", "id,bibcode,score,cite_read_boost"),
                "//*[@numFound='1']",
                "//result/doc[1]/str[@name='id'][.='1862']",
                "//result/doc[1]/float[@name='cite_read_boost'][.='0.9']");
        Map<String, Float> citedDirectScores = responseScores(h.query(req("defType", "aqp", "q",
                citedTargets, "aqp.classic_scoring.modifier", "0.6",
                "sort", "score desc,bibcode desc", "rows", "2",
                "fl", "id,bibcode,score,cite_read_boost", "wt", "json")));
        Map<String, Float> citedTopnScores = responseScores(h.query(req("defType", "aqp", "q",
                "topn(1, " + citedTargets + ", \"score desc,bibcode desc\")",
                "aqp.classic_scoring.modifier", "0.6",
                "sort", "score desc,bibcode desc", "rows", "1",
                "fl", "id,bibcode,score,cite_read_boost", "wt", "json")));
        assertEquals("1862", new ArrayList<>(citedDirectScores.keySet()).get(0));
        assertEquals(List.of("1862"), new ArrayList<>(citedTopnScores.keySet()));
        assertEquals(citedDirectScores.get("1862"), citedTopnScores.get("1862"), 1.0e-5f);

    }

    public void testQueryHashDistinguishesAdditionalAuthorClause() throws Exception {
        Query aq = assertQueryEquals(req("defType", "aqp", "q", "author:\"Accomazzi, A\" abs:\"ADS\" year:2000-2015"),
                "+(author:accomazzi, a | author:accomazzi, a* | author:accomazzi,) +(abstract:acr::ads title:acr::ads keyword:acr::ads) +year:[2000 TO 2015]",
                BooleanQuery.class);
        Query bq = assertQueryEquals(req("defType", "aqp", "q", "abs:\"ADS\" year:2000-2015"),
                "+(abstract:acr::ads title:acr::ads keyword:acr::ads) +year:[2000 TO 2015]", BooleanQuery.class);
        Query cq = assertQueryEquals(req("defType", "aqp", "q", "author:\"Accomazzi, A\" abs:\"ADS\" year:2000-2015"),
                "+(author:accomazzi, a | author:accomazzi, a* | author:accomazzi,) +(abstract:acr::ads title:acr::ads keyword:acr::ads) +year:[2000 TO 2015]",
                BooleanQuery.class);

        assertNotSame(aq, bq);
        assertNotSame(aq, cq);

        assertTrue(aq.hashCode() != bq.hashCode());
        assertEquals(aq.hashCode(), cq.hashCode());
    }

    public void testConstantScoreFunctionWrapsBoostedQuery() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "constant(title:foo)"), "ConstantScore(title:foo)",
                ConstantScoreQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "constant(title:foo^2)"), "ConstantScore((title:foo)^2.0)",
                ConstantScoreQuery.class);
    }

    public void testAuthorPrefixRewriteMethods() throws Exception {
        BooleanQuery q = (BooleanQuery) assertQueryEquals(
                req("defType", "aqp", "q", "author:riess", "aqp.qprefix.scoring.author", "boolean"),
                "author:riess, author:riess,*", BooleanQuery.class);
        assertEquals(((PrefixQuery) q.clauses().get(1).getQuery()).getRewriteMethod(),
                MultiTermQuery.SCORING_BOOLEAN_REWRITE);

        q = (BooleanQuery) assertQueryEquals(
                req("defType", "aqp", "q", "author:riess", "aqp.qprefix.scoring.author", "constant_boolean"),
                "author:riess, author:riess,*", BooleanQuery.class);
        assertEquals(((PrefixQuery) q.clauses().get(1).getQuery()).getRewriteMethod(),
                MultiTermQuery.CONSTANT_SCORE_BOOLEAN_REWRITE);

        q = (BooleanQuery) assertQueryEquals(
                req("defType", "aqp", "q", "author:riess", "aqp.qprefix.scoring.author", "constant"),
                "author:riess, author:riess,*", BooleanQuery.class);
        assertEquals(((PrefixQuery) q.clauses().get(1).getQuery()).getRewriteMethod(),
                MultiTermQuery.CONSTANT_SCORE_BLENDED_REWRITE);

        q = (BooleanQuery) assertQueryEquals(
                req("defType", "aqp", "q", "author:riess", "aqp.qprefix.scoring.author", "topterms"),
                "author:riess, author:riess,*", BooleanQuery.class);
        assertEquals(((PrefixQuery) q.clauses().get(1).getQuery()).getRewriteMethod().getClass(),
                MultiTermQuery.TopTermsScoringBooleanQueryRewrite.class);
    }

    public void testSynonymExpansionInsideVirtualFieldDisjunction() throws Exception {
        // verification for https://github.com/romanchyla/montysolr/issues/45
        // expansion of synonyms inside a virtual field together with nested boolean
        // query
        // VLBA doesn't have a synonym, VLA has multi-synonym; VLA must be the same
        assertQueryEquals(req("defType", "aqp", "q", "full:(VLBA OR Chandra)"),
                "(ack:acr::vlba (abstract:acr::vlba)^2.0 (title:acr::vlba)^2.0 body:acr::vlba keyword:acr::vlba) "
                        + "(ack:chandra (abstract:chandra)^2.0 (title:chandra)^2.0 body:chandra keyword:chandra)",
                BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "full:(\"Very Large Array\" OR \"Very Long Baseline Array\")"),
                "((ack:\"very large array\" | Synonym(ack:acr::vla ack:syn::very large array ack:syn::vla)) ((abstract:\"very large array\" | Synonym(abstract:acr::vla abstract:syn::very large array abstract:syn::vla)))^2.0 ((title:\"very large array\" | Synonym(title:acr::vla title:syn::very large array title:syn::vla)))^2.0 (body:\"very large array\" | Synonym(body:acr::vla body:syn::very large array body:syn::vla)) (keyword:\"very large array\" | Synonym(keyword:acr::vla keyword:syn::very large array keyword:syn::vla))) (ack:\"very long baseline array\" (abstract:\"very long baseline array\")^2.0 (title:\"very long baseline array\")^2.0 body:\"very long baseline array\" keyword:\"very long baseline array\")",
                BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "full:(VLA OR \"Very Long Baseline Array\")"),
                "(Synonym(ack:acr::vla ack:syn::very large array ack:syn::vla) "
                        + "(Synonym(abstract:acr::vla abstract:syn::very large array abstract:syn::vla))^2.0 "
                        + "(Synonym(title:acr::vla title:syn::very large array title:syn::vla))^2.0 "
                        + "Synonym(body:acr::vla body:syn::very large array body:syn::vla) "
                        + "Synonym(keyword:acr::vla keyword:syn::very large array keyword:syn::vla)) "
                        + "(ack:\"very long baseline array\" " + "(abstract:\"very long baseline array\")^2.0 "
                        + "(title:\"very long baseline array\")^2.0 " + "body:\"very long baseline array\" "
                        + "keyword:\"very long baseline array\")",
                BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "full:(HST OR Chandra)"),
                "(Synonym(ack:acr::hst ack:syn::hst ack:syn::hubble space telescope) "
                        + "(Synonym(abstract:acr::hst abstract:syn::hst abstract:syn::hubble space telescope))^2.0 "
                        + "(Synonym(title:acr::hst title:syn::hst title:syn::hubble space telescope))^2.0 "
                        + "Synonym(body:acr::hst body:syn::hst body:syn::hubble space telescope) "
                        + "Synonym(keyword:acr::hst keyword:syn::hst keyword:syn::hubble space telescope)) "
                        + "(ack:chandra (abstract:chandra)^2.0 (title:chandra)^2.0 body:chandra keyword:chandra)",
                BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "abs:(HST OR baz)"),
                "(Synonym(abstract:acr::hst abstract:syn::hst abstract:syn::hubble space telescope) "
                        + "Synonym(title:acr::hst title:syn::hst title:syn::hubble space telescope) "
                        + "Synonym(keyword:acr::hst keyword:syn::hst keyword:syn::hubble space telescope)) "
                        + "(abstract:baz title:baz keyword:baz)",
                BooleanQuery.class);
    }

    public void testNearProjectsOntoVirtualFieldBranches() throws Exception {
        // https://github.com/romanchyla/montysolr/issues/78
        // make proximity operators work with virtual fields
        assertQueryEquals(req("defType", "aqp", "q", " full:\"frew\" NEAR2 full:\"j\""),
                "spanNear([ack:frew, ack:j], 2, false) spanNear([(abstract:frew)^2.0, (abstract:j)^2.0], 2, false) spanNear([(title:frew)^2.0, (title:j)^2.0], 2, false) spanNear([body:frew, body:j], 2, false) spanNear([keyword:frew, keyword:j], 2, false)",
                BooleanQuery.class);
    }

    public void testFuzzyAuthorNames() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "author:kurtz~2"), "author:kurtz,~2", FuzzyQuery.class);

        // levenshtein automata only considers distances (and max is 2)

        assertQueryEquals(req("defType", "aqp", "q", "author:\"Hoffmann, W.\"~2"), "author:hoffmann, w~2",
                FuzzyQuery.class);
    }

    public void testExactMarkerPreservesAsciiFoldingButDisablesSynonyms() throws Exception {
        // inconsistency disabling synonyms: #39
        assertQueryEquals(req("defType", "aqp", "q", "full:bremßtrahlung"),
                "Synonym(ack:bremsstrahlung ack:bremßtrahlung ack:syn::brehmen) "
                        + "(Synonym(abstract:bremsstrahlung abstract:bremßtrahlung abstract:syn::brehmen))^2.0 "
                        + "(Synonym(title:bremsstrahlung title:bremßtrahlung title:syn::brehmen))^2.0 "
                        + "Synonym(body:bremsstrahlung body:bremßtrahlung body:syn::brehmen) "
                        + "Synonym(keyword:bremsstrahlung keyword:bremßtrahlung keyword:syn::brehmen)",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "=full:bremßtrahlung"),
                "Synonym(ack:bremsstrahlung ack:bremßtrahlung) "
                        + "(Synonym(abstract:bremsstrahlung abstract:bremßtrahlung))^2.0 "
                        + "(Synonym(title:bremsstrahlung title:bremßtrahlung))^2.0 "
                        + "Synonym(body:bremsstrahlung body:bremßtrahlung) "
                        + "Synonym(keyword:bremsstrahlung keyword:bremßtrahlung)",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "body:bremßtrahlung"),
                "Synonym(body:bremsstrahlung body:bremßtrahlung body:syn::brehmen)", SynonymQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "=body:bremßtrahlung"),
                "Synonym(body:bremsstrahlung body:bremßtrahlung)", SynonymQuery.class);
    }

    public void testExactMarkerScopesVirtualFieldSynonymSuppression() throws Exception {
        // #36
        assertQueryEquals(
                req("defType", "aqp", "q", "abs:\"dark energy\""),
                "(abstract:\"dark energy\" | Synonym(abstract:acr::de abstract:syn::dark energy abstract:syn::de)) (title:\"dark energy\" | Synonym(title:acr::de title:syn::dark energy title:syn::de)) (keyword:\"dark energy\" | Synonym(keyword:acr::de keyword:syn::dark energy keyword:syn::de))",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "=abs:\"dark energy\""),
                "abstract:\"dark energy\" title:\"dark energy\" keyword:\"dark energy\"", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "=abs:(\"dark energy\")"),
                "abstract:\"dark energy\" title:\"dark energy\" keyword:\"dark energy\"", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "abs:(weak)"),
                "Synonym(abstract:syn::lightweak abstract:weak) Synonym(title:syn::lightweak title:weak) Synonym(keyword:syn::lightweak keyword:weak)",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "=abs:(weak)"), "abstract:weak title:weak keyword:weak",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "abs:(=weak weak)"),
                "+(abstract:weak title:weak keyword:weak) +(Synonym(abstract:syn::lightweak abstract:weak) Synonym(title:syn::lightweak title:weak) Synonym(keyword:syn::lightweak keyword:weak))",
                BooleanQuery.class);
    }

    public void testVirtualFieldTreatsMalformedDatesAsText() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "full:(\"15-52-15050\" OR \"15-32-21062\")"),
                "((ack:155215050 | ack:\"15 52 15050\") ((abstract:155215050 | abstract:\"15 52 15050\"))^2.0 ((title:155215050 | title:\"15 52 15050\"))^2.0 (body:155215050 | body:\"15 52 15050\") (keyword:155215050 | keyword:\"15 52 15050\")) ((ack:153221062 | ack:\"15 32 21062\") ((abstract:153221062 | abstract:\"15 32 21062\"))^2.0 ((title:153221062 | title:\"15 32 21062\"))^2.0 (body:153221062 | body:\"15 32 21062\") (keyword:153221062 | keyword:\"15 32 21062\"))",
                BooleanQuery.class);
    }

    public void testNestedCitationFunctionsWithPositionalAuthor() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "citations(author:\"^kurtz\")"),
                "SecondOrderQuery(spanPosRange(spanOr([author:kurtz,, SpanMultiTermQueryWrapper(author:kurtz,*)]), 0, 1), collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                SecondOrderQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "citations(citations(author:\"^kurtz\"))"),
                "SecondOrderQuery(SecondOrderQuery(spanPosRange(spanOr([author:kurtz,, SpanMultiTermQueryWrapper(author:kurtz,*)]), 0, 1), collector=SecondOrderCollectorCitedBy(cache:citations-cache)), collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                SecondOrderQuery.class);
    }

    public void testFirstAuthorFieldExpandsNameVariations() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "first_author:\"kurtz, m j\""),
                "(first_author:kurtz, m j | first_author:kurtz, m j* | first_author:/kurtz, m[^ ]*/ | first_author:/kurtz, m[^ ]* j.*/ | first_author:kurtz, m | first_author:kurtz,)",
                DisjunctionMaxQuery.class);
        // TODO: Re-enable this after fixing SpanOr query string comparison
        //        assertQueryEquals(req("defType", "aqp", "q", "author:\"^kurtz, m j\""),
        //                "spanPosRange(spanOr([author:kurtz, m j,
        // SpanMultiTermQueryWrapper(author:kurtz, m j*), SpanMultiTermQueryWrapper(author:/kurtz,
        // m[^ ]*/), SpanMultiTermQueryWrapper(author:/kurtz, m[^ ]* j.*/), author:kurtz, m,
        // author:kurtz,]), 0, 1)",
        //                SpanPositionRangeQuery.class);

    }

    public void testMultiplyUnfieldedTokensInsideParentheses() throws Exception {
        // strange effect of paranthesis - github #23; we want to see this even (inside
        // brackets)
        // +(
        // (
        // (
        // DisjunctionMaxQuery((((author:stephen, author:stephen,*)) | ((title:stephen
        // title:syn::stephen))))
        // DisjunctionMaxQuery((((author:murray, author:murray, margaret a
        // author:murray, m a author:hanson, m m author:hanson, margaret m
        // author:murray,*)) | title:murray))
        // )~2
        // )
        // DisjunctionMaxQuery((
        // ((author:stephen murray, author:stephen murray,* author:murray, stephen
        // author:murray, stephen * author:murray, stephen * author:murray, s
        // author:murray, s * author:murray, s * author:murray, author:murray,*))
        // |title:\"(stephen syn::stephen) murray\"
        // ))
        // )
        // +author_facet_hier:0/Murray, S

        assertQueryEquals(
                req("defType", "aqp", "q", "stephen murray author_facet_hier:\"0/Murray, S\"", "qf", "abstract title",
                        "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type", "simple",
                        "aqp.unfielded.tokens.function.name", "edismax_combined_aqp"),
                "+(((Synonym(abstract:stephen abstract:syn::stephen) | Synonym(title:stephen title:syn::stephen)) (abstract:murray | title:murray)) (abstract:\"(stephen syn::stephen) murray\" | title:\"(stephen syn::stephen) murray\")) +author_facet_hier:0/murray, s",
                BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "((stephen murray)) author_facet_hier:\"0/Murray, S\"", "qf",
                        "title abstract", "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type",
                        "simple", "aqp.unfielded.tokens.function.name", "edismax_combined_aqp"),
                "+(((Synonym(abstract:stephen abstract:syn::stephen) | Synonym(title:stephen title:syn::stephen)) (abstract:murray | title:murray)) (abstract:\"(stephen syn::stephen) murray\" | title:\"(stephen syn::stephen) murray\")) +author_facet_hier:0/murray, s",
                BooleanQuery.class);
        assertQueryEquals(
                req("defType", "aqp", "q", "=(stephen murray) author_facet_hier:\"0/Murray, S\"", "qf",
                        "title abstract", "aqp.unfielded.tokens.strategy", "multiply", "aqp.unfielded.tokens.new.type",
                        "simple", "aqp.unfielded.tokens.function.name", "edismax_combined_aqp"),
                "+(+(abstract:stephen | title:stephen) +(abstract:murray | title:murray)) +author_facet_hier:0/murray, s",
                BooleanQuery.class);
    }

    public void testVirtualFieldExpansionAndBoosts() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "full:foo"),
                "ack:foo (abstract:foo)^2.0 (title:foo)^2.0 body:foo keyword:foo", BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "full:\"foo phrase\""),
                "ack:\"foo phrase\" (abstract:\"foo phrase\")^2.0 (title:\"foo phrase\")^2.0 body:\"foo phrase\" keyword:\"foo phrase\"",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "abs:foo"), "abstract:foo title:foo keyword:foo",
                BooleanQuery.class);
    }

    public void testTweakParsesCitationCollectorConfiguration() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "tweak(collector_final_value=ARITHM_MEAN, citations(author:foo))"),
                "SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                SecondOrderQuery.class);
    }

    public void testTopNDateSortParserShapes() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "topn(200, title:foo, date desc)"),
                "FunctionScoreQuery(SecondOrderQuery(title:foo, collector=SecondOrderCollectorTopN(200, info=date desc)), scored by boost(sum(float(cite_read_boost),const(0.5))))",
                FunctionScoreQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "topn(200, (title:foo), date desc)"),
                "FunctionScoreQuery(SecondOrderQuery(title:foo, collector=SecondOrderCollectorTopN(200, info=date desc)), scored by boost(sum(float(cite_read_boost),const(0.5))))",
                FunctionScoreQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "topn(200, \"foo bar\", \"date desc\")"),
                "FunctionScoreQuery(SecondOrderQuery(all:\"foo bar\", collector=SecondOrderCollectorTopN(200, info=date desc)), scored by boost(sum(float(cite_read_boost),const(0.5))))",
                FunctionScoreQuery.class);
    }

    public void testTrendingUsesIndexedReaderValues() throws Exception {
        assertU(addDocs("author", "muller", "reader", "bibcode1", "reader", "bibcode2"));
        assertU(addDocs("author", "muller", "reader", "bibcode2", "reader", "bibcode4"));
        assertU(addDocs("author", "muller", "reader", "bibcode5", "reader", "bibcode2"));
        assertU(addDocs("id", "1461", "bibcode", "b1461", "author", "other, a", "first_author", "chyla, a",
                "reader", "caret-reader"));
        assertU(addDocs("id", "1462", "bibcode", "b1462", "author", "other, b", "first_author", "chyla, b",
                "reader", "caret-reader"));
        assertU(addDocs("id", "1463", "bibcode", "b1463", "author", "other, target", "first_author", "other, target",
                "reader", "caret-reader"));
        assertU(addDocs("id", "1464", "bibcode", "b1464", "author", "other, negative", "first_author", "other, negative",
                "reader", "other-reader"));
        assertU(addDocs("id", "1465", "bibcode", "b1465",
                "author", "other, target", "author", "chyla, b",
                "first_author", "other, target", "reader", "caret-reader"));
        assertU(commit());
        assertQ(req("defType", "aqp", "q", "author:chyla", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1465']");

        assertQueryEquals(req("defType", "aqp", "q", "trending(author:muller)"),
                "(like:bibcode1 bibcode2 bibcode2 bibcode4 bibcode5 bibcode2)^2.0", BoostQuery.class);
        assertQ(req("defType", "aqp", "q", "trending(^chyla)", "fl", "id"),
                "//*[@numFound='4']",
                "//doc/str[@name='id'][.='1461']",
                "//doc/str[@name='id'][.='1462']",
                "//doc/str[@name='id'][.='1463']",
                "//doc/str[@name='id'][.='1465']",
                "not(//doc/str[@name='id'][.='1464'])");
        assertQ(req("defType", "aqp", "q", "trending((^chyla))", "fl", "id"),
                "//*[@numFound='4']",
                "//doc/str[@name='id'][.='1461']",
                "//doc/str[@name='id'][.='1462']",
                "//doc/str[@name='id'][.='1463']",
                "//doc/str[@name='id'][.='1465']",
                "not(//doc/str[@name='id'][.='1464'])");
        assertQ(req("defType", "aqp", "q", "trending(author:(^chyla))", "fl", "id"),
                "//*[@numFound='0']");
        assertQ(req("defType", "aqp", "q", "coreads(author:(^chyla))", "fl", "id"),
                "//*[@numFound='0']");
    }

    public void testPosRejectsWrongArityAndTrailingPositionSyntax() throws Exception {
        // pos() operator
//        assertQueryEquals(req("defType", "aqp", "q", "pos(author:\"Accomazzi, A\", 1, 100)"),
//                "spanPosRange(spanOr([author:accomazzi, a, SpanMultiTermQueryWrapper(author:accomazzi, a*), author:accomazzi,]), 0, 100)",
//                SpanPositionRangeQuery.class);

//        assertQueryEquals(req("defType", "aqp", "q", "pos(+author:\"Accomazzi, A\", 1, 1)"),
//                "spanPosRange(spanOr([author:accomazzi, a, SpanMultiTermQueryWrapper(author:accomazzi, a*), author:accomazzi,]), 0, 1)",
//                SpanPositionRangeQuery.class);

        assertQueryParseException(req("defType", "aqp", "q", "pos(author:\"Accomazzi, A\", 1, 1, 1)"));
        assertQueryParseException(req("defType", "aqp", "q", "pos(author:\"Accomazzi, A\")"));
        assertQueryParseException(req("defType", "aqp", "q", "^two$"));
        assertQueryParseException(req("defType", "aqp", "q", "two$"));
        assertQueryParseException(req("defType", "aqp", "q", "\"two phrase$\""));

        // old positional search
        // TODO: check for the generated warnings

        //        assertQueryEquals(req("defType", "aqp", "q", "^two"),
        //                "spanPosRange(spanOr([author:two,,
        // SpanMultiTermQueryWrapper(author:two,*)]), 0, 1)",
        //                SpanPositionRangeQuery.class);
        //        assertQueryEquals(req("defType", "aqp", "q", "one ^two, j k"),
        //                "+all:one +spanPosRange(spanOr([author:two, j k,
        // SpanMultiTermQueryWrapper(author:two, j k*), SpanMultiTermQueryWrapper(author:/two, j[^
        // ]*/), SpanMultiTermQueryWrapper(author:/two, j[^ ]* k.*/), author:two, j, author:two,]),
        // 0, 1)",
        //                BooleanQuery.class);
        //        assertQueryEquals(req("defType", "aqp", "q", "one \"^phrase, author\"", "qf",
        // "title author"),
        //                "+(((author:one, author:one,*)) | title:one)
        // +spanPosRange(spanOr([author:phrase, author, SpanMultiTermQueryWrapper(author:phrase,
        // author *), author:phrase, a, SpanMultiTermQueryWrapper(author:phrase, a *),
        // author:phrase,]), 0, 1)",
        //                BooleanQuery.class);

        // author expansion can generate regexes, so we should deal with them (actually
        // we ignore them)
        //        assertQueryEquals(req("defType", "aqp", "q", "pos(author:\"Accomazzi, A. K. B.\",
        // 1)"),
        //                "spanPosRange(spanOr([author:accomazzi, a k b,
        // SpanMultiTermQueryWrapper(author:accomazzi, a k b*),
        // SpanMultiTermQueryWrapper(author:/accomazzi, a[^ ]*/),
        // SpanMultiTermQueryWrapper(author:/accomazzi, a[^ ]* k[^ ]*/),
        // SpanMultiTermQueryWrapper(author:/accomazzi, a[^ ]* k[^ ]* b.*/), author:accomazzi, a,
        // author:accomazzi,]), 0, 1)",
        //                SpanPositionRangeQuery.class);

    }

    public void testCommaAfterQuotedFirstAuthor() throws Exception {
        // #322 - trailing comma
        assertQueryEquals(req("defType", "aqp", "q", "author:\"^roberts\", author:\"ables\""),
                "+spanPosRange(spanOr([author:roberts,, SpanMultiTermQueryWrapper(author:roberts,*)]), 0, 1) +(author:ables, author:ables,*)",
                BooleanQuery.class);
    }

    public void testTopNSortedParserShapes() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "topn(5, *:*, date desc)"),
                "FunctionScoreQuery(SecondOrderQuery(*:*, collector=SecondOrderCollectorTopN(5, info=date desc)), scored by boost(sum(float(cite_read_boost),const(0.5))))",
                FunctionScoreQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "topn(5, author:civano, \"date desc\")"),
                "FunctionScoreQuery(SecondOrderQuery(author:civano, author:civano,*, collector=SecondOrderCollectorTopN(5, info=date desc)), scored by boost(sum(float(cite_read_boost),const(0.5))))",
                FunctionScoreQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "topn(5, author:civano, \"date desc,citation_count desc\")"),
                "FunctionScoreQuery(SecondOrderQuery(author:civano, author:civano,*, collector=SecondOrderCollectorTopN(5, info=date desc,citation_count desc)), scored by boost(sum(float(cite_read_boost),const(0.5))))",
                FunctionScoreQuery.class);
    }

    public void testAqpAndEdismaxBooleanOperators() throws Exception {
        /*
         * It is different if Aqp handles the boolean operations or if edismax() does
         * it.
         *
         * Aqp has more control, see: https://issues.apache.org/jira/browse/SOLR-4141
         */

        assertQueryEquals(req("defType", "aqp", "q", "edismax(dog OR cat)", "qf", "title^1 abstract^0.5"), // edismax
                "((abstract:dog)^0.5 | title:dog) ((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "dog OR cat", "qf", "title^1 abstract^0.5"), // aqp
                "((abstract:dog)^0.5 | title:dog) ((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "edismax(dog AND cat)", "qf", "title^1 abstract^0.5"), // edismax
                "+((abstract:dog)^0.5 | title:dog) +((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "dog AND cat", "qf", "title^1 abstract^0.5"), // aqp
                "+((abstract:dog)^0.5 | title:dog) +((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "edismax(dog OR cat)", "qf", "title^1 abstract^0.5"), // edismax
                "((abstract:dog)^0.5 | title:dog) ((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "dog OR cat", "qf", "title^1 abstract^0.5"), // aqp
                "((abstract:dog)^0.5 | title:dog) ((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "edismax(dog cat)", "qf", "title^1 abstract^0.5"), // edismax
                "((abstract:dog)^0.5 | title:dog) ((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "dog cat", "qf", "title^1 abstract^0.5", "q.op", "OR"), // aqp
                "((abstract:dog)^0.5 | title:dog) ((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "dog cat", "qf", "title^1 abstract^0.5", "q.op", "AND"), // aqp
                "+(+((abstract:dog)^0.5 | title:dog)) +(+((abstract:cat)^0.5 | title:cat))", BooleanQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "dog cat", "qf", "title^1 abstract^0.5"), // aqp
                "+((abstract:dog)^0.5 | title:dog) +((abstract:cat)^0.5 | title:cat)", BooleanQuery.class);
    }

    public void testMatchAllBypassesEdismax() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "*", "qf", "author^2.3 title abstract^0.4"), "*:*",
                MatchAllDocsQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "*:*", "qf", "author^2.3 title abstract^0.4"), "*:*",
                MatchAllDocsQuery.class);
    }

    public void testRawFunctionRejectsMissingLocalParameters() throws Exception {

        // TODO: #234
        // need to add a processor which puts these local values into a request object
        // {!raw f=myfield}Foo Bar creates TermQuery(Term("myfield","Foo Bar"))
        // <astLOCAL_PARAMS value="{!f=myfield}" start="4" end="15" name="LOCAL_PARAMS"
        // type="27" />
        // assertQueryEquals(req("defType", "aqp", "f", "myfield", "q",
        // "raw({!f=myfield}Foo Bar)"), "myfield:Foo Bar", TermQuery.class);
        // assertQueryEquals(req("defType", "aqp", "f", "myfield", "q", "raw({!f=x}\"Foo
        // Bar\")"), "x:\"Foo Bar\"", TermQuery.class);

        assertQueryParseException(req("defType", "aqp", "f", "myfield", "q", "raw(Foo Bar)"));
    }

    public void testDelegatedQueryRespectsFieldStopwords() throws Exception {
        // if we use the solr analyzer to parse the query, all is configured to remove
        // stopwords
        assertQueryEquals(req("defType", "aqp", "q", "edismax(dog OR cat) OR title:bat all:but", "df", "all"),
                "((all:dog) (all:cat)) title:bat", BooleanQuery.class);

        // but pub is normalized_string with a different analyzer and should retain
        // 'but'
        assertQueryEquals(req("defType", "aqp", "q", "edismax(dog OR cat) OR title:bat OR pub:but", "df", "all"),
                "((all:dog) (all:cat)) title:bat pub:but", BooleanQuery.class);
    }

    public void testReferencesAndCitationsInBooleanQueries() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "references(author:foo)"),
                "SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorCitesRAM(cache:citations-cache))",
                SecondOrderQuery.class);

        // various searches
        assertQueryEquals(req("defType", "aqp", "q", "all:x OR all:z references(author:foo OR title:body)"),
                "+(all:x all:z) +SecondOrderQuery((author:foo, author:foo,*) title:body, collector=SecondOrderCollectorCitesRAM(cache:citations-cache))",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "citations((title:(lectures physics) and author:Feynman))"),
                "SecondOrderQuery(+(+title:lectures +title:physics) +(author:feynman, author:feynman,*), collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                SecondOrderQuery.class);

        // citations()
        assertQueryEquals(req("defType", "aqp", "q", "citations(author:foo)"),
                "SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                SecondOrderQuery.class);
    }

    public void testUsefulOperatorsBuildReferenceCollectors() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "useful(author:foo)"),
                "SecondOrderQuery(SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorCitesRAM(cache:citations-cache))",
                SecondOrderQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "all:(x OR z) useful(author:foo OR title:body)"),
                "+(all:x all:z) +SecondOrderQuery(SecondOrderQuery((author:foo, author:foo,*) title:body, collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorCitesRAM(cache:citations-cache))",
                BooleanQuery.class);

        // useful2() - original implementation
        assertQueryEquals(req("defType", "aqp", "q", "useful2(author:foo)"),
                "SecondOrderQuery(SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorOperatorExpertsCiting(cache=citations-cache, boost=float[] cite_read_boost))",
                SecondOrderQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "all:(x OR z) useful2(author:foo OR title:body)"),
                "+(all:x all:z) +SecondOrderQuery(SecondOrderQuery((author:foo, author:foo,*) title:body, collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorOperatorExpertsCiting(cache=citations-cache, boost=float[] cite_read_boost))",
                BooleanQuery.class);
    }

    public void testReviewsOperatorsBuildCitationCollectors() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "reviews(author:foo)"),
                // "SecondOrderQuery(SecondOrderQuery(author:foo, author:foo,*,
                // collector=SecondOrderCollectorTopN(200)),
                // collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                "SecondOrderQuery(SecondOrderQuery(SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorAdsClassicScoringFormula(cache=citations-cache, boost=float[] citation_count, lucene=0.0, adsPart=1.0)), collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                SecondOrderQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "all:(x OR z) reviews(author:foo OR title:body)"),
                // "+(all:x all:z) +SecondOrderQuery(SecondOrderQuery((author:foo, author:foo,*)
                // title:body, collector=SecondOrderCollectorTopN(200)),
                // collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                "+(all:x all:z) +SecondOrderQuery(SecondOrderQuery(SecondOrderQuery((author:foo, author:foo,*) title:body, collector=SecondOrderCollectorAdsClassicScoringFormula(cache=citations-cache, boost=float[] citation_count, lucene=0.0, adsPart=1.0)), collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorCitedBy(cache:citations-cache))",
                BooleanQuery.class);

        // reviews2() - original impl
        assertQueryEquals(req("defType", "aqp", "q", "reviews2(author:foo)"),
                // "SecondOrderQuery(author:foo, author:foo,*,
                // collector=SecondOrderCollectorCitingTheMostCited(cache=citations-cache,
                // boost=float[] cite_read_boost))",
                "SecondOrderQuery(SecondOrderQuery(author:foo, author:foo,*, collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorCitingTheMostCited(cache=citations-cache, boost=float[] cite_read_boost))",
                SecondOrderQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "all:(x OR z) reviews2(author:foo OR title:body)"),
                // "+(all:x all:z) +SecondOrderQuery((author:foo, author:foo,*) title:body,
                // collector=SecondOrderCollectorCitingTheMostCited(cache=citations-cache,
                // boost=float[] cite_read_boost))",
                "+(all:x all:z) +SecondOrderQuery(SecondOrderQuery((author:foo, author:foo,*) title:body, collector=SecondOrderCollectorTopN(200)), collector=SecondOrderCollectorCitingTheMostCited(cache=citations-cache, boost=float[] cite_read_boost))",
                BooleanQuery.class);
    }

    public void testClassicRelevanceDefaultsAndExplicitWeight() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "classic_relevance(title:foo)"),
                "SecondOrderQuery(title:foo, collector=SecondOrderCollectorAdsClassicScoringFormula(cache=citations-cache, boost=float[] cite_read_boost, lucene=0.5, adsPart=0.5))",
                SecondOrderQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "cr(title:foo)"),
                "SecondOrderQuery(title:foo, collector=SecondOrderCollectorAdsClassicScoringFormula(cache=citations-cache, boost=float[] cite_read_boost, lucene=0.5, adsPart=0.5))",
                SecondOrderQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "cr(title:foo, 0.4)"),
                "SecondOrderQuery(title:foo, collector=SecondOrderCollectorAdsClassicScoringFormula(cache=citations-cache, boost=float[] cite_read_boost, lucene=0.4, adsPart=0.6))",
                SecondOrderQuery.class);

    }

    public void testSynonymPhraseNearPreservesOrderAndDistance() throws Exception {
        assertU(adoc("id", "9881", "bibcode", "span9881", "ack",
                "hubble space telescope proposal"));
        assertU(adoc("id", "9882", "bibcode", "span9882", "ack",
                "hubble space telescope quartz granite proposal"));
        assertU(adoc("id", "9883", "bibcode", "span9883", "ack",
                "telescope space hubble proposal"));
        assertU(adoc("id", "9884", "bibcode", "span9884", "ack",
                "hubble quartz space telescope proposal"));
        assertU(adoc("id", "9885", "bibcode", "span9885", "ack",
                "hubble space telescope quartz granite basalt proposal"));
        assertU(commit("waitSearcher", "true"));

        // The alias itself stays ordered and contiguous; only the outer NEAR
        // permits a gap. The boundary hit requires the full raw alias span.
        assertQ(req("defType", "aqp", "q", "full:\"HST\" NEAR2 full:\"proposal\"",
                        "fq", "{!terms f=id}9881,9882,9883,9884,9885"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='9881']",
                "//doc/str[@name='id'][.='9882']");
    }

    public void testCoreadsDoesNotTruncateReaderTerms() throws Exception {
        List<String> seed = new ArrayList<String>();
        List<String> seedReaders = new ArrayList<String>();
        seed.add("id");
        seed.add("10000");
        seed.add("author");
        seed.add("coreadsseed");
        for (int i = 0; i < 1025; i++) {
            String reader = String.format("coreads-reader-%04d", i);
            seedReaders.add(reader);
            seed.add("reader");
            seed.add(reader);
        }
        assertU(addDocs(seed.toArray(new String[0])));

        assertU(addDocs("id", "10001", "reader", seedReaders.get(0),
                "reader", seedReaders.get(1)));
        for (int i = 2; i < 1025; i++) {
            assertU(addDocs("id", Integer.toString(10002 + i), "reader",
                    String.format("coreads-reader-%04d", i)));
        }
        assertU(addDocs("id", "12000", "reader", "coreads-reader-unshared"));
        assertU(commit());

        // More than Lucene's default Boolean clause limit is represented as
        // postings, not BooleanQuery clauses.  The seed has 1025 overlaps,
        // the double candidate has two, and each single candidate has one.
        assertQ(req("defType", "aqp", "q", "coreads(author:coreadsseed)"),
                "//*[@numFound='1025']",
                "//doc[1]/str[@name='id'][.='10000']",
                "//doc[2]/str[@name='id'][.='10001']");
    }
    public void testWildcardOnlyFieldQueries() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "title:*", "aqp.allow.leading_wildcard", "true"), "title:*",
                PrefixQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "title:?", "aqp.allow.leading_wildcard", "true"), "title:?",
                WildcardQuery.class);
    }

    public void testNearWithWildcardBooleanGroups() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "(consult* or advis*) NEAR4 (fee or retainer or salary or bonus)"),
                "spanNear([spanOr([SpanMultiTermQueryWrapper(all:consult*), SpanMultiTermQueryWrapper(all:advis*)]), spanOr([all:fee, all:retainer, all:salary, all:bonus])], 4, false)",
                SpanNearQuery.class);
        assertQueryEquals(
                req("defType", "aqp", "q", "(consult* and advis*) NEAR4 (fee or retainer or salary or bonus)"),
                "spanNear([spanNear([SpanMultiTermQueryWrapper(all:consult*), SpanMultiTermQueryWrapper(all:advis*)], 4, false), spanOr([all:fee, all:retainer, all:salary, all:bonus])], 4, false)",
                SpanNearQuery.class);
    }

    public void testModifiersOnGroupedDisjunctions() throws Exception {
        // #375
        assertQueryEquals(
                req("defType", "aqp", "q",
                        "author:\"Civano, F\" -author_facet_hier:(\"Civano, Fa\" OR \"Civano, Da\")"),
                "+(author:civano, f | author:civano, f* | author:civano,) -(author_facet_hier:civano, fa author_facet_hier:civano, da)",
                BooleanQuery.class);
        assertQueryEquals(
                req("defType", "aqp", "q",
                        "author:\"Civano, F\" +author_facet_hier:(\"Civano, Fa\" OR \"Civano, Da\")"),
                "+(author:civano, f | author:civano, f* | author:civano,) +(author_facet_hier:civano, fa author_facet_hier:civano, da)",
                BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "title:xxx -title:(foo OR bar)"),
                "+title:xxx -(title:foo title:bar)", BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "title:xxx +title:(foo OR bar)"),
                "+title:xxx +(title:foo title:bar)", BooleanQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "title:xxx +title:(-foo OR bar)"),
                "+title:xxx +(-title:foo title:bar)", BooleanQuery.class);

        // TO FINISH, it will cause build failure
        //		assertQueryEquals(req("defType", "aqp", "q", "title:xxx -title:(foo bar)"),
        //        "+title:xxx -title:foo -title:bar",
        //        BooleanQuery.class);
        //		assertQueryEquals(req("defType", "aqp", "q", "title:xxx +title:(foo bar)"),
        //        "+title:xxx +title:foo +title:bar",
        //        BooleanQuery.class);
        //		assertQueryEquals(req("defType", "aqp", "q", "title:xxx +title:(-foo bar)"),
        //        "+title:xxx -title:foo +title:bar",
        //        BooleanQuery.class);

    }

    public void testAuthorRegularExpressionsMatchWholeNormalizedName() {
        assertU(adoc("id", "57", "bibcode", "b57", "author", "Kurtz, M.", "author", "Foo, Bar"));
        assertU(adoc("id", "58", "bibcode", "b58", "author", "Kurtz, M J", "author", "Foo, Bar"));
        assertU(adoc("id", "59", "bibcode", "b59", "author", "Mason, James Paul"));
        assertU(commit("waitSearcher", "true"));

        // regex
        assertQ(req("q", "author:/kurtz, [^ ]+/"), "//*[@numFound='1']", "//doc/str[@name='id'][.='57']");
        assertQ(req("q", "author:/kurtz,[^ ]+/"), "//*[@numFound='0']");

        assertQ(req("q", "author:/kurtz, [^ ]+ [^ ]+/"), "//*[@numFound='1']", "//doc/str[@name='id'][.='58']");
        assertQ(req("q", "author:/mason, j[^ ]+ p[^ ]+/"), "//*[@numFound='1']");
        assertQ(req("q", "author:/mason, james p[^ ]+/"), "//*[@numFound='1']");
        assertQ(req("q", "author:/mason, james paul/"), "//*[@numFound='1']");
        assertQ(req("q", "author:/mason, j[^ ]+/"), "//*[@numFound='0']");
        assertQ(req("q", "author:/mason, p[^ ]+/"), "//*[@numFound='0']");
    }

    public void testRegularExpressionFieldSelection() throws Exception {
        // this is treated as regex, but because it is unfielded search
        // it ends up in the unfielded_search field. Feature or a bug?
        assertQueryEquals(req("defType", "aqp", "q", "/^Kurtz, M./"), "unfielded_search:/^Kurtz, M./",
                RegexpQuery.class);
        // regex ignores unfielded queries even when qf is set
        assertQueryEquals(req("defType", "aqp", "q", "/^Kurtz, M./", "qf", "title^0.5 author^0.8"),
                "unfielded_search:/^Kurtz, M./", RegexpQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "author:/kurtz, m.*/"), "author:/kurtz, m.*/", RegexpQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "author:(/kurtz, m.*/)"), "author:/kurtz, m.*/",
                RegexpQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "abstract:/nas[^ ]+/"), "abstract:/nas[^ ]+/", RegexpQuery.class);
    }

    public void testNearSupportsAuthorVariantsAndBoostedPhrases() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "author:(accomazzi NEAR5 kurtz)"),
                "spanNear([spanOr([author:accomazzi,, SpanMultiTermQueryWrapper(author:accomazzi,*)]), "
                        + "spanOr([author:kurtz,, SpanMultiTermQueryWrapper(author:kurtz,*)])], 5, false)",
                SpanNearQuery.class);

        assertQueryEquals(req("defType", "aqp", "q", "\"NASA grant\"~3 NEAR N*"),
                "spanNear([spanNear([all:acr::nasa, all:grant], 3, true), SpanMultiTermQueryWrapper(all:n*)], 5, false)",
                SpanNearQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "\"NASA grant\"~3^0.9 NEAR N*"),
                "spanNear([PayloadScoreQuery(spanNear([all:acr::nasa, all:grant], 3, true), function: ConstantPayloadFunction, includeSpanScore: true), SpanMultiTermQueryWrapper(all:n*)], 5, false)",
                SpanNearQuery.class);
    }

    public void testIdentifierEllipsisNormalization() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "identifier:2011A&A...536A..89G"),
                "identifier:2011a&a...536a..89g", TermQuery.class);
        assertQueryEquals(req("defType", "aqp", "q", "identifier:2011A&A" + "\u2026" + "536A..89G"),
                "identifier:2011a&a...536a..89g", TermQuery.class);
    }

    public void testArxivFieldAlias() throws Exception {
        assertQueryEquals(req("defType", "aqp", "q", "arxiv:1002.1524"), "identifier:1002.1524", TermQuery.class);
        assertQueryParseException(req("defType", "aqp", "q", "arxivvvv:1002.1524"));

    }

    public void testSubquery() throws Exception {
        // fixedbitset has to be one bit larger; also we need to round up num of bits
        int size = ((100 + 8) / 8) * 8;
        BitSet bitSet = new FixedBitSet(size);
        bitSet.set(1);
        bitSet.set(2);

        BitSetQParserPlugin bqp = new BitSetQParserPlugin();
        bqp.init(new NamedList() {
        });

        String stream1 = bqp.encodeBase64(bqp.toByteArray(bitSet));
        bitSet.set(5);
        String stream2 = bqp.encodeBase64(bqp.toByteArray(bitSet));

        assertU(addDocs("id", "0", "bibcode", "b0"));
        assertU(addDocs("id", "1", "bibcode", "b1"));
        assertU(addDocs("id", "2", "bibcode", "b2"));
        assertU(commit("waitSearcher", "true"));
        assertU(addDocs("id", "3", "bibcode", "b3"));
        assertU(addDocs("id", "4", "bibcode", "b4"));
        assertU(addDocs("id", "5", "bibcode", "b5"));
        assertU(commit("waitSearcher", "true"));

        assertQueryEquals(
                req("defType", "aqp", "q", "*:* AND docs(fq_foo)", "fq_foo", "{!bitset compression=none} " + stream1),
                "+*:* +BitSetQuery(2)", BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "docs(foo) OR docs(bar)", "foo", "{!bitset compression=none} " + stream1,
                        "bar", "{!bitset compression=none} " + stream2),
                "BitSetQuery(2) BitSetQuery(3)", BooleanQuery.class);

        assertQueryEquals(
                req("defType", "aqp", "q", "docs(foo) AND docs(bar)", "foo", "{!bitset compression=none} " + stream1,
                        "bar", "{!bitset compression=none} " + stream2),
                "+BitSetQuery(2) +BitSetQuery(3)", BooleanQuery.class);

        assertQ(req("defType", "aqp", "q", "docs(foo) OR docs(bar)", "foo", "{!bitset compression=none} " + stream1,
                        "bar", "{!bitset compression=none} " + stream2), "//*[@numFound='3']", "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']", "//doc/str[@name='id'][.='5']");

        assertQ(req("defType", "aqp", "q", "docs(foo) AND docs(bar)", "foo", "{!bitset compression=none} " + stream1,
                        "bar", "{!bitset compression=none} " + stream2), "//*[@numFound='2']", "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']");

        assertQ(req("defType", "aqp", "q", "docs(bar) bibcode:b1", "foo", "{!bitset compression=none} " + stream1,
                "bar", "{!bitset compression=none} " + stream2), "//*[@numFound='1']", "//doc/str[@name='id'][.='1']");

        // sending bibcodes as a stream
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("bibcode\nb0\nb1\nb3");
        cs.setName("fq_foo");
        cs.setContentType("big-query/csv");
        streams.add(cs);

        cs = new ContentStreamBase.StringStream("bibcode\nb0\nb2\nb4");
        cs.setName("fq_bar");
        cs.setContentType("big-query/csv");
        streams.add(cs);

        SolrQueryRequestBase req = (SolrQueryRequestBase) req("qt", "/bigquery", "q",
                "(docs(fq_foo) OR docs(fq_bar)) AND bibcode:b4");
        req.setContentStreams(streams);

        assertQ(req, "//*[@numFound='1']", "//doc/str[@name='bibcode'][.='b4']");

        req = (SolrQueryRequestBase) req("qt", "/bigquery", "q", "(docs(fq_foo) AND docs(fq_bar)) AND bibcode:b4");
        req.setContentStreams(streams);
        assertQ(req, "//*[@numFound='0']");

        req = (SolrQueryRequestBase) req("qt", "/bigquery", "q", "(docs(fq_foo) AND docs(fq_bar)) OR bibcode:b4");
        req.setContentStreams(streams);
        assertQ(req, "//*[@numFound='2']", "//doc/str[@name='bibcode'][.='b0']", "//doc/str[@name='bibcode'][.='b4']");

    }

    public void testLongUppercaseTitlePhrase() throws Exception {
        assertU(adoc("id", "223001", "bibcode", "2020ApJ...902..231A", "title",
                "INFERNO-peat v1. 0.0 a representation of northern high-latitude peat fires in the JULES-INFERNO global fire model"));
        assertU(adoc("id", "223002", "bibcode", "2020ApJ...902..232A", "title",
                "INFERNO-peat v1. 0.0 a representation of northern high-latitude peat fires in quasar JULES-INFERNO global fire model"));
        assertU(commit("waitSearcher", "true"));

        assertQ(req("defType", "aqp", "q",
                        "title:\"INFERNO-peat v1. 0.0 a representation of northern high-latitude peat fires in the JULES-INFERNO global fire model\""),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='223001']",
                "//doc[not(str[@name='id'][.='223002'])]");
        assertQ(req("defType", "aqp", "q",
                        "title:\"INFERNO-peat v1. 0.0 a representation of northern high-latitude peat fires in the jules-inferno global fire model\""),
                "//*[@numFound='1']", "//doc/str[@name='id'][.='223001']");
    }

    public void testCustomScoring() throws Exception {

        assertQueryEquals(req("defType", "aqp", "q", "abs:\"dark energy\""),
                "(abstract:\"dark energy\" | Synonym(abstract:acr::de abstract:syn::dark energy abstract:syn::de)) "
                        + "(title:\"dark energy\" | Synonym(title:acr::de title:syn::dark energy title:syn::de)) "
                        + "(keyword:\"dark energy\" | Synonym(keyword:acr::de keyword:syn::dark energy keyword:syn::de))",
                BooleanQuery.class);


        // when used in conjunction with constant scoring, custom modifies constant (but
        // it won't replace it)
        assertQueryEquals(
                req("defType", "aqp", "q", "^accomazzi", "aqp.constant_scoring", "author^5", "qf", "author title"),
                "(ConstantScore(spanPosRange(spanOr([author:accomazzi,, SpanMultiTermQueryWrapper(author:accomazzi,*)]), 0, 1)))^5.0",
                BoostQuery.class);

    }

    public void testExactMarkerAfterField() throws Exception {
        assertU(adoc("id", "3601", "bibcode", "issue36-positive",
                "abstract", "dark energy", "title", "dark energy"));
        assertU(adoc("id", "3602", "bibcode", "issue36-negative",
                "abstract", "dark matter energy", "title", "dark matter energy"));
        assertU(commit("waitSearcher", "true"));

        String[] exactDarkEnergyQueries = {
                "=abs:\"dark energy\"",
                "=abs:(\"dark energy\")",
                "abs:=\"dark energy\"",
                "abs:(=\"dark energy\")"
        };
        for (String query : exactDarkEnergyQueries) {
            assertQ(req("defType", "aqp", "q", query, "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='3601']",
                    "not(//doc/str[@name='id'][.='3602'])");
        }
    }

    public static junit.framework.Test suite() {
        return new junit.framework.JUnit4TestAdapter(TestAqpAdsabsSolrSearch.class);
    }

    public void testWildcardAgainstReaderStringField() throws Exception {
        assertU(adoc("id", "1761", "bibcode", "1761", "reader", "X02f794aca"));
        assertU(adoc("id", "1762", "bibcode", "1762", "reader", "X02f795aca"));
        assertU(commit());

        assertQ(req("defType", "aqp", "q", "reader:X02f794ac*"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1761']",
                "not(//doc/str[@name='id'][.='1762'])"
        );
    }

    public void testForbiddenLineNamesRemainLiteral() throws Exception {
        try {
            assertU(adoc("id", "15901", "bibcode", "line-oxygen",
                    "title", "[O III] emission"));
            assertU(adoc("id", "15902", "bibcode", "line-carbon",
                    "title", "C[II] emission"));
            assertU(commit("waitSearcher", "true"));
            String filter = "id:(15901 OR 15902)";
            for (String query : new String[]{"title:[O III]", "title:\\[O\\ III\\]"}) {
                assertQ(req("q", query, "fq", filter, "fl", "id"),
                        "//*[@numFound='1']", "//doc/str[@name='id'][.='15901']");
            }
            for (String query : new String[]{"title:C[II]", "title:C\\[II\\]"}) {
                assertQ(req("q", query, "fq", filter, "fl", "id"),
                        "//*[@numFound='1']", "//doc/str[@name='id'][.='15902']");
            }
            assertQ(req("q", "title:/.*emission/", "fq", filter),
                    "//*[@numFound='2']");
        } finally {
            assertU(delI("15901"));
            assertU(delI("15902"));
            assertU(commit("waitSearcher", "true"));
        }
    }


}
