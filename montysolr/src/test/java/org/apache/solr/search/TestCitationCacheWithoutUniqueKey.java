package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.SolrException;
import org.junit.BeforeClass;

import java.util.Map;

public class TestCitationCacheWithoutUniqueKey extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initCoreWithoutUniqueKey() throws Exception {
        String conf = "solr/collection1/conf/";
        SolrTestSetup.initCore(
                conf + "solrconfig-basic.xml", conf + "schema-citation-no-unique-key.xml");
    }

    public void testClassicCacheCannotBuildAnAmbiguousIdentifierMapping() throws Exception {
        try (var cache = new CitationLRUCache<String, Integer>()) {
            assertRejectsMissingUniqueKey(cache);
        }
    }

    public void testDocValuesCacheCannotBuildAnAmbiguousIdentifierMapping() throws Exception {
        try (var cache = new CitationLRUCacheDocValues<String, Integer>()) {
            assertRejectsMissingUniqueKey(cache);
        }
    }

    private static void assertRejectsMissingUniqueKey(CitationCache<String, Integer> cache)
            throws Exception {
        cache.init(Map.of("identifierFields", "bibcode", "autowarmCount", "1"), null, null);
        try (var request = req()) {
            var error =
                    expectThrows(
                            SolrException.class, () -> cache.warm(request.getSearcher(), null));
            assertEquals(403, error.code());
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("schema is missing unique key"));
        }
    }
}
