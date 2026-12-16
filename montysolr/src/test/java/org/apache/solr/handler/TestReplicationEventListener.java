package org.apache.solr.handler;

import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FilterDirectoryReader;
import org.apache.lucene.index.IndexCommit;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.core.SolrCore;
import org.apache.solr.core.StandardIndexReaderFactory;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.security.PermissionNameProvider;
import org.junit.BeforeClass;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

public class TestReplicationEventListener extends SolrTestCaseJ4 {
    private static final ThreadLocal<Optional<IndexCommit>> COMMIT_VIEW = new ThreadLocal<>();

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-minimal.xml";

        configString = "solr/collection1/conf/solrconfig-replication.xml";

        System.setProperty("solr.disable.allowUrls", "true");

        SolrTestSetup.initCore(configString, schemaString);
    }


    public String getSolrHome() {
        return MontySolrSetup.getMontySolrHome();
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();

        assertU(adoc("id", "0", "bibcode", "b0"));
        assertU(adoc("id", "1", "bibcode", "b1"));
        assertU(adoc("id", "2", "bibcode", "b2"));
        assertU(adoc("id", "3", "bibcode", "b3"));
        assertU(adoc("id", "4", "bibcode", "b4"));
        assertU(commit());

        assertU(adoc("id", "5", "bibcode", "b5"));
        assertU(adoc("id", "6", "bibcode", "b6"));
        assertU(commit());
    }


    public void test() throws Exception {

        assertQ(req("q", "bibcode:b3"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='3']"
        );

        ReplicationCoordinatorHandler handler = new ReplicationCoordinatorHandler();
        NamedList<Object> defaults = new NamedList<Object>();
        handler.init(defaults);

        SolrQueryRequest req = req("event", "give-me-delay", "hostid", "foo");
        float[] answers = new float[10];
        for (int i = 0; i < answers.length; i++) {
            SolrQueryResponse rsp = getResponse(handler, req);
            answers[i] = (float) rsp.getValues().get("delay");
        }
        // run two full cycles
        assertArrayEquals(new float[]{900.0f, 0.0f, 0.0f, 300.0f, 600.0f, 900.0f, 0.0f, 0.0f, 300.0f, 600.0f}, answers, 0.1f);
    }

    public void testConfiguredDelayCycleStartsAtConfiguredPosition() throws Exception {
        ReplicationCoordinatorHandler handler = new ReplicationCoordinatorHandler();
        NamedList<Object> args = new NamedList<Object>();
        args.add("numInstances", "6");
        args.add("numTop", "2");
        args.add("numBottom", "1");
        args.add("maxDelay", "12");
        args.add("startingPosition", "5");
        handler.init(args);

        SolrQueryResponse info = getResponse(handler, req("event", "info", "hostid", "slave"));
        assertEquals("12.0 12.0 0.0 3.0 6.0 9.0 ", info.getValues().get("cycles"));
        assertEquals(6, info.getValues().get("numInstances"));
        assertEquals(12, info.getValues().get("maxDelay"));
        assertEquals(5, info.getValues().get("currentPosition"));
        SolrQueryResponse lastPosition =
                getResponse(handler, req("event", "give-me-delay", "hostid", "slave"));
        assertEquals(9.0f, (Float) lastPosition.getValues().get("delay"), 0.0f);
        SolrQueryResponse wrapped =
                getResponse(handler, req("event", "give-me-delay", "hostid", "slave"));
        assertEquals(12.0f, (Float) wrapped.getValues().get("delay"), 0.0f);
    }

    public void testCoordinatorHonorsTheConfiguredDefaultEventAndExplicitOverride()
            throws Exception {
        var handler = new ReplicationCoordinatorHandler();
        var defaults = new NamedList<Object>();
        defaults.add("event", "give-me-delay");
        var args = new NamedList<Object>();
        args.add("maxDelay", "30");
        args.add("defaults", defaults);
        handler.init(args);

        var scheduled = getResponse(handler, req("hostid", "slave"));
        assertNull(scheduled.getException());
        assertEquals(30.0f, (Float) scheduled.getValues().get("delay"), 0.0f);

        var info = getResponse(handler, req("hostid", "slave", "event", "info"));
        assertNull(info.getException());
        assertNull(info.getValues().get("delay"));
        assertEquals(30, info.getValues().get("maxDelay"));
    }

    public void testCoordinatorUsesReadPermissionForScheduleRequests() {
        var handler = new ReplicationCoordinatorHandler();
        assertEquals(PermissionNameProvider.Name.READ_PERM, handler.getPermissionName(null));
    }

    public void testCoordinatorLeavesUnspecifiedDescriptionAbsent() {
        assertNull(new ReplicationCoordinatorHandler().getDescription());
    }

    public void testHostIdIsRequired() throws Exception {
        ReplicationCoordinatorHandler handler = new ReplicationCoordinatorHandler();
        handler.init(new NamedList<>());

        SolrQueryResponse response = getResponse(handler, req("event", "info"));
        assertTrue(response.getException() instanceof SolrException);
        assertEquals(400, ((SolrException) response.getException()).code());
        assertEquals("slaveid is missing", response.getException().getMessage());
    }

    public void testCountersResetWhenIndexGenerationChanges() throws Exception {
        ReplicationCoordinatorHandler handler = new ReplicationCoordinatorHandler();
        handler.init(new NamedList<Object>());

        assertEquals(Integer.valueOf(0), instancesFor(handler, "slave").get("slave"));
        assertEquals(Integer.valueOf(1), instancesFor(handler, "slave").get("slave"));

        assertU(adoc("id", "8", "bibcode", "b8"));
        assertU(commit());

        assertEquals(Integer.valueOf(0), instancesFor(handler, "slave").get("slave"));
    }

    public void testUnreadableCommitResetsCountsWhenTheInitialNrtSnapshotBecomesReadable()
            throws Exception {
        var handler = new ReplicationCoordinatorHandler();
        handler.init(new NamedList<>());

        try (var directory = new ByteBuffersDirectory();
                var analyzer = new KeywordAnalyzer();
                var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer));
                var initialReader = DirectoryReader.open(writer)) {
            IndexCommit initialSnapshot = initialReader.getIndexCommit();
            assertEquals(
                    "an uncommitted NRT snapshot has generation zero",
                    0L,
                    initialSnapshot.getGeneration());

            COMMIT_VIEW.set(Optional.empty());
            assertEquals(Integer.valueOf(0), instancesFor(handler, "slave").get("slave"));
            assertEquals(Integer.valueOf(1), instancesFor(handler, "slave").get("slave"));

            COMMIT_VIEW.set(Optional.of(initialSnapshot));
            assertEquals(Integer.valueOf(0), instancesFor(handler, "slave").get("slave"));
            assertEquals(Integer.valueOf(1), instancesFor(handler, "slave").get("slave"));
        } finally {
            COMMIT_VIEW.remove();
        }
    }

    public static final class CommitViewReaderFactory extends StandardIndexReaderFactory {
        @Override
        public DirectoryReader newReader(Directory directory, SolrCore core) throws IOException {
            return new CommitViewReader(super.newReader(directory, core));
        }

        @Override
        public DirectoryReader newReader(IndexWriter writer, SolrCore core) throws IOException {
            return new CommitViewReader(super.newReader(writer, core));
        }
    }

    private static final class CommitViewReader extends FilterDirectoryReader {
        private final CacheHelper cacheHelper;

        private CommitViewReader(DirectoryReader reader) throws IOException {
            super(
                    reader,
                    new SubReaderWrapper() {
                        @Override
                        public LeafReader wrap(LeafReader leaf) {
                            return leaf;
                        }
                    });
            cacheHelper = new DelegatingCacheHelper(reader.getReaderCacheHelper()) {};
        }

        @Override
        protected DirectoryReader doWrapDirectoryReader(DirectoryReader reader) throws IOException {
            return new CommitViewReader(reader);
        }

        @Override
        public CacheHelper getReaderCacheHelper() {
            return cacheHelper;
        }

        @Override
        public IndexCommit getIndexCommit() throws IOException {
            var view = COMMIT_VIEW.get();
            return view == null
                    ? super.getIndexCommit()
                    : view.orElseThrow(() -> new IOException("commit metadata unavailable"));
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> instancesFor(ReplicationCoordinatorHandler handler, String hostid)
            throws IOException, InterruptedException {
        SolrQueryResponse response = getResponse(handler, req("hostid", hostid));
        return (Map<String, Integer>) response.getValues().get("instances");
    }

    private SolrQueryResponse getResponse(ReplicationCoordinatorHandler handler, SolrQueryRequest req) throws IOException, InterruptedException {
        SolrQueryResponse rsp = new SolrQueryResponse();
        try {
            h.getCore().execute(handler, req, rsp);
            return rsp;
        } finally {
            req.close();
        }
    }
}
