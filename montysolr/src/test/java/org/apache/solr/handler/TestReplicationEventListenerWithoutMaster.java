package org.apache.solr.handler;

import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.util.LogListener;
import org.junit.BeforeClass;

public class TestReplicationEventListenerWithoutMaster extends SolrTestCaseJ4 {
    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-minimal.xml";
        configString = "solr/collection1/conf/solrconfig-replication-listener-no-master.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    public void testMissingMasterDisablesTheCoordinatorBeforeClientSetup() {
        try (var log =
                LogListener.info(ReplicationEventListener.class)
                        .substring("Slave coordination is disabled")) {
            var listener = new ReplicationEventListener(h.getCore());
            listener.init(new NamedList<>());
            assertNotNull("the listener should report disabled coordination", log.pollMessage());
        }
    }

    public void testListenerWithoutSlaveMasterUrlAllowsSearcherActivation() {
        assertU(adoc("id", "listener-without-master", "bibcode", "listener-without-master"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("q", "bibcode:listener-without-master"), "//*[@numFound='1']");
    }
}
