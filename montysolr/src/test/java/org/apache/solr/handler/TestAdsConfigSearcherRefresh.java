package org.apache.solr.handler;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.response.SolrQueryResponse;
import org.junit.BeforeClass;

public class TestAdsConfigSearcherRefresh extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initRefreshCore() throws Exception {
        String conf = "solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig-basic.xml", conf + "schema-minimal.xml");
    }

    public void testOnlyTheReopenCommandMakesANewSearcherSeeTheCommittedDocument()
            throws Exception {
        var handler = new AdsConfigHandler();
        handler.init(new NamedList<>());
        assertU(commit("waitSearcher", "true"));

        try (var original = req()) {
            var originalSearcher = original.getSearcher();
            var indexed = new TermQuery(new Term("id", "committed-without-searcher"));
            assertU(adoc("id", "committed-without-searcher"));
            assertU(commit("openSearcher", "false", "waitSearcher", "true"));

            try (var info = req("command", "info")) {
                handler.handleRequestBody(info, new SolrQueryResponse());
            }
            assertEquals(0, newestMatches(indexed));

            try (var reopen = req("command", "reopenSearcher")) {
                handler.handleRequestBody(reopen, new SolrQueryResponse());
            }
            assertEquals(1, newestMatches(indexed));
            assertEquals(0, originalSearcher.count(indexed));
        }
    }

    private static int newestMatches(TermQuery query) throws Exception {
        var newest = h.getCore().getNewestSearcher(false);
        assertNotNull(newest);
        try {
            return newest.get().count(query);
        } finally {
            newest.decref();
        }
    }
}
