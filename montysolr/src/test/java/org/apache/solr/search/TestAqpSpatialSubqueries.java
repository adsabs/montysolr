package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

import java.util.HashSet;
import java.util.Set;

public class TestAqpSpatialSubqueries extends SolrTestCaseJ4 {
    @BeforeClass
    public static void indexLocations() throws Exception {
        String conf = "solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig-basic.xml", conf + "schema-aqp-spatial.xml");
        assertU(adoc("id", "center", "location", "0,0"));
        assertU(adoc("id", "inside-radius", "location", "0,0.5"));
        assertU(adoc("id", "inside-box-only", "location", "0.8,0.8"));
        assertU(adoc("id", "outside-box", "location", "0,1.2"));
        assertU(adoc("id", "no-location"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testGeofiltExcludesTheCornerThatIsOutsideTheCircle() throws Exception {
        assertEquals(Set.of("center", "inside-radius"), findIds("geofilt"));
    }

    public void testBboxIncludesTheCornerButExcludesPointsOutsideTheBox() throws Exception {
        assertEquals(Set.of("center", "inside-radius", "inside-box-only"), findIds("bbox"));
    }

    private static Set<String> findIds(String function) throws Exception {
        try (var request = req()) {
            var args =
                    new AqpFunctionQParser(
                            "{!sfield=location pt='0,0' d=100}",
                            null,
                            request.getParams(),
                            request);
            var query = AqpAdsabsSubQueryProvider.parsers.get(function).parse(args);
            var searcher = request.getSearcher();
            var stored = searcher.storedFields();
            var ids = new HashSet<String>();
            for (var hit : searcher.search(query, 10).scoreDocs) {
                ids.add(stored.document(hit.doc).get("id"));
            }
            return ids;
        }
    }
}
