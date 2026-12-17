package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.document.FloatPoint;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

public class TestAqpOpenNumericRange extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initRangeCore() throws Exception {
        SolrTestSetup.initCore("solrconfig.xml", "schema.xml");
    }

    @Override
    public void tearDown() throws Exception {
        try {
            clearIndex();
            assertU(commit());
        } finally {
            super.tearDown();
        }
    }

    public void testEscapedRangeEndpointUsesTheConfiguredNumericMaximum() {
        assertU(
                adoc(
                        "id",
                        "92011",
                        "bibcode",
                        "one-below-max",
                        "read_count",
                        Integer.toString(Integer.MAX_VALUE - 1)));
        assertU(
                adoc(
                        "id",
                        "92012",
                        "bibcode",
                        "at-numeric-max",
                        "read_count",
                        Integer.toString(Integer.MAX_VALUE)));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "read_count:[2147483647 TO \\*]", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='92012']");
    }

    public void testEscapedFloatUpperBoundExcludesIndexedInfinity() throws Exception {
        assertU(
                adoc(
                        "id",
                        "92021",
                        "bibcode",
                        "finite-bound",
                        "citation_count_norm",
                        Float.toString(Float.MAX_VALUE)));
        assertU(
                adoc(
                        "id",
                        "92022",
                        "bibcode",
                        "infinite-bound",
                        "citation_count_norm",
                        "Infinity"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req()) {
            var infinity = FloatPoint.newExactQuery("citation_count_norm", Float.POSITIVE_INFINITY);
            assertEquals(1, request.getSearcher().count(infinity));
        }
        assertQ(
                req("defType", "aqp", "q", "citation_count_norm:[0 TO \\*]", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='92021']");
    }

    public void testOpenUpperBoundMatchesTheLargestIntegerButNotAMissingField() {
        assertU(adoc("id", "92001", "bibcode", "below-lower-bound", "read_count", "1"));
        assertU(adoc("id", "92002", "bibcode", "at-lower-bound", "read_count", "2"));
        assertU(
                adoc(
                        "id",
                        "92003",
                        "bibcode",
                        "largest-read-count",
                        "read_count",
                        Integer.toString(Integer.MAX_VALUE)));
        assertU(adoc("id", "92004", "bibcode", "without-read-count"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "read_count:[2 TO *]", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='92002']",
                "//doc/str[@name='id'][.='92003']");
    }
}
