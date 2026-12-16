package org.apache.solr.core;

import org.apache.lucene.search.Query;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.handler.batch.BatchHandler;
import org.apache.solr.handler.batch.BatchHandlerRequestQueue;
import org.apache.solr.handler.batch.BatchProvider;
import org.apache.solr.handler.batch.BatchProviderTest;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class TestConfiguredBatchProviderClasspath extends BatchProviderTest {
    private static final String PROVIDER = "CoreLibraryBatchProvider";
    private static final String QUALIFIED = "org.apache.solr.handler.batch." + PROVIDER;

    @BeforeClass
    public static void installCoreLibrary() throws Exception {
        var classes = createTempDir("batch-provider-library");
        var source = createTempDir("batch-provider-source").resolve(PROVIDER + ".java");
        Files.writeString(
                source,
                """
                package org.apache.solr.handler.batch;

                import java.nio.file.Files;
                import java.nio.file.Path;
                import org.apache.solr.request.SolrQueryRequest;

                public final class CoreLibraryBatchProvider extends BatchProvider {
                    @Override
                    public void run(SolrQueryRequest request, BatchHandlerRequestQueue queue) throws Exception {
                        var params = request.getParams();
                        Files.writeString(Path.of(params.get("#workdir"), params.get("jobid")), getName());
                    }

                    @Override
                    public String getDescription() {
                        return "Export fixture from the core's local class path";
                    }
                }
                """);
        var classpath =
                String.join(
                        File.pathSeparator,
                        location(BatchProvider.class),
                        location(SolrQueryRequest.class),
                        location(SolrParams.class),
                        location(Query.class));
        var diagnostics = new ByteArrayOutputStream();
        int result =
                ToolProvider.getSystemJavaCompiler()
                        .run(
                                null,
                                diagnostics,
                                diagnostics,
                                "-proc:none",
                                "-classpath",
                                classpath,
                                "-d",
                                classes.toString(),
                                source.toString());
        assertEquals(diagnostics.toString(StandardCharsets.UTF_8), 0, result);
        h.getCore().getResourceLoader().addToClassLoader(List.of(classes.toUri().toURL()));
    }

    public void testCoreLibraryProviderLoadsUnderItsQualifiedName() throws Exception {
        assertExportsJob(QUALIFIED);
    }

    public void testCoreLibraryProviderLoadsUnderItsPackageRelativeName() throws Exception {
        assertExportsJob(PROVIDER);
    }

    private static void assertExportsJob(String configuredName) throws Exception {
        expectThrows(ClassNotFoundException.class, () -> Class.forName(QUALIFIED));
        var queue = new BatchHandlerRequestQueue();
        var loader = new BatchHandler().new BatchProviderLazyLoader();
        loader.setName(configuredName);
        loader.setQueue(queue);
        var work = createTempDir("batch-provider-output");
        try (var request = req("#workdir", work.toString(), "jobid", "run")) {
            loader.run(request, queue);
        }
        assertEquals(configuredName, Files.readString(work.resolve("run")));
    }

    private static String location(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }
}
