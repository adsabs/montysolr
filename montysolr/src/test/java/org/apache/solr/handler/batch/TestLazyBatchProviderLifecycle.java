package org.apache.solr.handler.batch;

import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class TestLazyBatchProviderLifecycle extends BatchProviderTest {
    public void testPackageRelativeProviderIsNamedAndDescribedAfterItsFirstJob() throws Exception {
        String fullName = ExportingProvider.class.getName();
        String configuredName = fullName.substring(fullName.lastIndexOf('.') + 1);
        var queue = new BatchHandlerRequestQueue();
        var loader = loader(configuredName, queue);
        var dir = createTempDir();
        assertTrue(loader.getDescription(), loader.getDescription().contains(configuredName));
        assertTrue(loader.getDescription(), loader.getDescription().contains("Lazy loader"));
        assertTrue(loader.toString(), loader.toString().contains(configuredName));

        try (var request = req("#workdir", dir.toString(), "jobid", "first")) {
            loader.run(request, queue);
        }
        assertEquals(configuredName + ":first", Files.readString(dir.resolve("first")));
        assertEquals("Export job metadata for " + configuredName, loader.getDescription());
    }

    public void testStandaloneLoaderResolvesAQualifiedProviderWithoutASolrCore() throws Exception {
        String configuredName = ExportingProvider.class.getName();
        var queue = new BatchHandlerRequestQueue();
        var loader = loader(configuredName, queue);
        var dir = createTempDir();
        var params =
                new ModifiableSolrParams().set("#workdir", dir.toString()).set("jobid", "local");
        try (var request = new LocalSolrQueryRequest(null, params)) {
            loader.run(request, queue);
        }
        assertEquals(configuredName + ":local", Files.readString(dir.resolve("local")));
    }

    public void testUnresolvableProviderReportsBothClassNames() {
        var queue = new BatchHandlerRequestQueue();
        var loader = loader("UnregisteredBatchExport", queue);
        try (var request = req()) {
            var error =
                    expectThrows(ClassNotFoundException.class, () -> loader.run(request, queue));
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("Unable to load UnregisteredBatchExport"));
            assertTrue(
                    error.getMessage(),
                    error.getMessage()
                            .contains(getClass().getPackageName() + ".UnregisteredBatchExport"));
        }
    }

    private static BatchHandler.BatchProviderLazyLoader loader(
            String name, BatchHandlerRequestQueue queue) {
        var provider = new BatchHandler().new BatchProviderLazyLoader();
        provider.setName(name);
        provider.setQueue(queue);
        return provider;
    }

    public static final class ExportingProvider extends BatchProvider {
        @Override
        public void run(SolrQueryRequest request, BatchHandlerRequestQueue queue)
                throws IOException {
            String job = request.getParams().get("jobid");
            Files.writeString(
                    Path.of(request.getParams().get("#workdir"), job), getName() + ":" + job);
        }

        @Override
        public String getDescription() {
            return "Export job metadata for " + getName();
        }
    }
}
