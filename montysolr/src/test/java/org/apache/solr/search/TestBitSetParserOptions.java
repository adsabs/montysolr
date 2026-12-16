package org.apache.solr.search;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

public class TestBitSetParserOptions extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/bitset-solrconfig.xml",
                "solr/collection1/conf/schema-bitset.xml");
        for (String id : new String[] {"5", "6", "16"}) {
            assertU(adoc("id", id, "recid", id, "cachedRecid", id));
        }
        assertU(adoc("id", "below-zero", "recid", "-1", "cachedRecid", "-1"));
        assertU(adoc("id", "zero", "recid", "0", "cachedRecid", "0"));
        assertU(adoc("id", "last-bit", "recid", "7", "cachedRecid", "7"));
        assertU(adoc("id", "past-last-bit", "recid", "8", "cachedRecid", "8"));
        assertU(adoc("id", "no-number"));
        assertU(commit("waitSearcher", "true"));
    }

    @Test
    public void rejectsMalformedCacheMappingAtInitialization() {
        SolrException error =
                expectThrows(
                        SolrException.class, () -> configured("cache-mapping", "missing-colon"));
        assertTrue(error.getMessage(), error.getMessage().contains("Wrong mapping format"));
    }

    @Test
    public void rejectsFieldsOutsideConfiguredAllowlist() throws Exception {
        BitSetQParserPlugin plugin = configured("allowed-fields", "recid");
        try (SolrQueryRequest request = req()) {
            assertEquals(2, request.getSearcher().count(parse(plugin, request, "recid")));

            SolrException error =
                    expectThrows(SolrException.class, () -> parse(plugin, request, "id"));
            assertTrue(error.toString(), error.getMessage().contains("field forbidden"));
        }
    }

    @Test
    public void numericMaskRejectsAMultivaluedFieldBeforeTranslation() throws Exception {
        try (var request = req()) {
            var plugin = configured("allowed-fields", "strid");
            var error = expectThrows(SolrException.class, () -> parse(plugin, request, "strid"));

            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("can't use bitset with multi-valued fields"));
        }
    }

    @Test
    public void textualFieldWithoutAnIdentifierCacheCannotTranslateANumericMask() throws Exception {
        try (var request = req()) {
            var plugin = configured("allowed-fields", "uncached_text");
            var error =
                    expectThrows(
                            SolrException.class, () -> parse(plugin, request, "uncached_text"));

            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("uncached_text is not indexed as integer"));
        }
    }

    @Test
    public void numericFieldWithoutIndexOrDocValuesCannotBeUninverted() throws Exception {
        try (var request = req()) {
            var plugin = configured("allowed-fields", "uncached_int");
            var error =
                    expectThrows(SolrException.class, () -> parse(plugin, request, "uncached_int"));

            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("uncached_int is not indexed as integer"));
        }
    }

    @Test
    public void configuredInlineSizeLimitIncludesItsBoundary() throws Exception {
        try (SolrQueryRequest request = req()) {
            assertEquals(
                    2,
                    request.getSearcher()
                            .count(
                                    parse(
                                            configured("max-allowed-get-size", "4"),
                                            request,
                                            "recid")));

            SolrException error =
                    expectThrows(
                            SolrException.class,
                            () -> parse(configured("max-allowed-get-size", "3"), request, "recid"));
            assertTrue(error.toString(), error.getMessage().contains("Use data streams instead"));
        }
    }

    @Test
    public void translatesOnlyPositiveNumericIdsInsideTheInlineBitset() {
        // One byte selects 0, 5 and 7. Value 8 is exactly at the exclusive upper bound.
        assertQ(
                req("q", "*:*", "fq", "{!bitset field=recid} hQ==", "fl", "id", "sort", "id asc"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='id'][.='5']",
                "//result/doc[2]/str[@name='id'][.='last-bit']");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void cachedNumericTranslationSetsKnownDocAndSkipsUnknownIds() throws Exception {
        // Select cached ID 5 and unknown IDs 0 and 7, with trailing unset bits.
        try (var request = req("q", "*:*", "fq", "{!bitset field=cachedRecid} hQA=", "fl", "id")) {
            var searcher = request.getSearcher();
            var cache = (CitationCache<Object, Integer>) searcher.getCache("test-cache");
            int matchingDoc = searcher.getFirstMatch(new Term("id", "5"));
            assertTrue("fixture document must be in the reader", matchingDoc >= 0);
            cache.put(5, matchingDoc);

            assertQ(request, "//*[@numFound='1']", "//doc/str[@name='id'][.='5']");
        }
    }

    @Test
    public void cacheLookupSkipsAnUnknownIdentifierBetweenTwoKnownOnes() {
        // Bits 5, 7 and 16 select string keys in the ID cache, not Lucene doc positions.
        assertQ(
                req("q", "*:*", "fq", "{!bitset field=id} BQCA", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']");
    }

    @Test
    public void emptyDecodedSelectionRewritesToAMatchNoneQuery() throws Exception {
        try (var request = req()) {
            var plugin = configured("allowed-fields", "recid");
            var query =
                    plugin.createParser(
                                    null,
                                    params("v", "AA==", "field", "recid"),
                                    request.getParams(),
                                    request)
                            .parse();

            assertTrue(query.toString(), query instanceof MatchNoDocsQuery);
            assertEquals(0, request.getSearcher().count(query));
        }
    }

    private static BitSetQParserPlugin configured(String name, String value) {
        NamedList<String> defaults = new NamedList<>();
        defaults.add(name, value);
        NamedList<Object> args = new NamedList<>();
        args.add("defaults", defaults);
        BitSetQParserPlugin plugin = new BitSetQParserPlugin();
        plugin.init(args);
        return plugin;
    }

    private static Query parse(BitSetQParserPlugin plugin, SolrQueryRequest request, String field)
            throws SyntaxError {
        // Big-endian bits 5 and 16, plus a document with recid 6 as a nonmatching control.
        return plugin.createParser(
                        null, params("v", "BACA", "field", field), request.getParams(), request)
                .parse();
    }
}
