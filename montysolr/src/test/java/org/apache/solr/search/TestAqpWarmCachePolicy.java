package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

public class TestAqpWarmCachePolicy extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initColdCore() throws Exception {
        String conf = "solr/collection1/conf/";
        System.setProperty("solr.directoryFactory", "solr.MockDirectoryFactory");
        SolrTestSetup.initCore(
                conf + "solrconfig-dump-citation-cache.xml", conf + "schema-batch-provider.xml");
    }

    public void testWarmupKeepsAnExistingMappingUntilTheColdCacheIsEmpty() throws Exception {
        try (var request = req()) {
            @SuppressWarnings("unchecked")
            var cache =
                    (CitationCache<String, Integer>)
                            request.getSearcher().getCache("citations-cache");
            assertFalse(cache.isWarmingOrWarmed());

            cache.put("preloaded-bibcode", 17);
            try {
                assertEquals(0, executeWarmup(request));
                assertFalse(cache.isWarmingOrWarmed());
                assertEquals(Integer.valueOf(17), cache.get("preloaded-bibcode"));
            } finally {
                cache.clear();
            }

            assertEquals(0, executeWarmup(request));
            assertTrue(cache.isWarmingOrWarmed());
            assertNull(cache.get("preloaded-bibcode"));
        }
    }

    private static int executeWarmup(SolrQueryRequest request) throws Exception {
        var args = new FunctionQParser("", null, request.getParams(), request);
        var query = AqpAdsabsSubQueryProvider.parsers.get("warm_cache").parse(args);
        return request.getSearcher().count(query);
    }
}
