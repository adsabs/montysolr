package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

public class TestDisabledCitationCache extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initIndexOnlyCore() throws Exception {
        String property = "montysolr.enable.citation_cache";
        String previous = System.getProperty(property);
        System.setProperty(property, "false");
        try {
            SolrTestSetup.initCore("solrconfig.xml", TestAqpAdsabsSolrSearch.getSchemaFile());
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
    }

    public void testIndexingAndWarmingWithoutCitationGraph() {
        assertU(adoc("id", "2261", "bibcode", "index-only", "title", "index only"));
        assertU(commit("waitSearcher", "true"));
        try (var request = req()) {
            assertNull(request.getSearcher().getCache("citations-cache"));
        }
        assertQ(req("q", "id:2261 OR warm_cache(index only)"), "//*[@numFound='1']");
        assertQ(req("q", "citations(id:2261)"), "//doc/str[@name='id'][.='2261']");
    }
}
