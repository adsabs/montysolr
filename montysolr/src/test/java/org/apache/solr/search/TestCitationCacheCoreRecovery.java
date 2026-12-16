/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.search;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestCitationCacheCoreRecovery extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        Path baseSchema =
                Path.of(
                        SolrTestSetup.getRepoUrl(
                                        Path.of(
                                                "montysolr/src/test/resources/solr/collection1/conf/schema-citation-cache-docvalues.xml"))
                                .toURI());
        Path schema = createTempDir("cache-recovery").resolve("schema-citation-cache-recovery.xml");
        Files.writeString(
                schema,
                Files.readString(baseSchema)
                        .replace(
                                "</fields>",
                                """
                <field name="legacyIdentifier" type="string" stored="true" indexed="false" docValues="false"/>
                </fields>
                """));
        schemaString = schema.toString();
        configString = "solr/collection1/conf/solrconfig-citation-cache-recovery.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        assertU(
                adoc(
                        "id",
                        "a",
                        "identifier",
                        "Alpha",
                        "numericIdentifier",
                        "101",
                        "legacyIdentifier",
                        "obsolete-alpha",
                        "reference",
                        "beta"));
        assertU(
                adoc(
                        "id",
                        "b",
                        "identifier",
                        "Beta",
                        "numericIdentifier",
                        "202",
                        "reference",
                        "alpha",
                        "citation",
                        "alpha"));
        assertU(commit("waitSearcher", "true"));
    }

    @Override
    public void tearDown() throws Exception {
        try {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        } finally {
            super.tearDown();
        }
    }

    @Test
    public void testSortedFieldAliasesResolveIdentifiersAndRelationships() throws Exception {
        try (SolrQueryRequest request = req("test")) {
            SolrIndexSearcher searcher = request.getSearcher();
            CitationLRUCache<String, Integer> cache = citationCache(searcher);
            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");

            assertEquals(Integer.valueOf(a), cache.get("alpha"));
            assertEquals(Integer.valueOf(a), cache.get("101"));
            assertEquals(Integer.valueOf(b), cache.get("beta"));
            assertArrayEquals(new int[] {b}, cache.getReferences(a));
            assertArrayEquals(new int[] {a}, cache.getReferences(b));
            assertArrayEquals(new int[] {a}, cache.getCitations(b));
            assertNull(cache.getCitations(a));
        }
    }

    @Test
    public void testLegacyFieldWithoutDocValuesDoesNotPreventWarmingModernIdentifiers()
            throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var restored = new CitationLRUCache<String, Integer>();
            restored.init(
                    Map.of(
                            "identifierFields",
                            "legacyIdentifier,identifier:sorted",
                            "autowarmCount",
                            "100%"),
                    null,
                    null);
            restored.warm(searcher, null);

            assertNull(restored.get("obsolete-alpha"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "a")), restored.get("alpha"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "b")), restored.get("beta"));
        }
    }

    @Test
    public void testCoreWarmRestoresMatchingDiskSnapshot() throws Exception {
        try (SolrQueryRequest request = req("test")) {
            SolrIndexSearcher searcher = request.getSearcher();
            Path configDir =
                    Files.createDirectories(
                            Path.of(searcher.getCore().getResourceLoader().getConfigDir()));
            long generation = CitationCacheReaderWriter.getIndexGeneration(searcher);
            var snapshots = new CitationCacheReaderWriter(configDir.toFile());
            var options =
                    Map.of(
                            "identifierFields",
                            "identifier:sorted,numericIdentifier",
                            "referenceFields",
                            "reference:sorted",
                            "citationFields",
                            "citation:sorted",
                            "autowarmCount",
                            "100%",
                            "dumpCache",
                            "true");
            var writer = new CitationLRUCache<String, Integer>();
            writer.init(options, null, null);
            writer.warm(searcher, null);

            assertEquals(
                    generation, CitationCacheReaderWriter.getCacheGeneration(configDir.toFile()));
            var metadata = snapshots.loadMetadata();
            assertEquals(generation, metadata.generation);
            assertEquals(searcher.maxDoc() - 1, metadata.maxDocs);

            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");
            writer.put("persisted-only-alias", a);
            snapshots.persist(writer, generation);

            var restored = new CitationLRUCache<String, Integer>();
            restored.init(
                    Map.of(
                            "identifierFields",
                            "identifier:sorted,numericIdentifier",
                            "referenceFields",
                            "reference:sorted",
                            "citationFields",
                            "citation:sorted",
                            "autowarmCount",
                            "100%",
                            "loadDumpedCache",
                            "true"),
                    null,
                    null);
            restored.warm(searcher, null);

            assertEquals(Integer.valueOf(a), restored.get("persisted-only-alias"));
            assertEquals(Integer.valueOf(a), restored.get("alpha"));
            assertEquals(Integer.valueOf(b), restored.get("beta"));
            assertArrayEquals(new int[] {b}, restored.getReferences(a));
            assertArrayEquals(new int[] {a}, restored.getReferences(b));
            assertArrayEquals(new int[] {a}, restored.getCitations(b));
        }
    }

    @Test
    public void testReadOnlySnapshotDirectoryDoesNotPreventWarmingCitations() throws Exception {
        try (SolrQueryRequest request = req("test")) {
            SolrIndexSearcher searcher = request.getSearcher();
            Path configDir =
                    Files.createDirectories(
                            Path.of(searcher.getCore().getResourceLoader().getConfigDir()));
            assumeTrue(
                    "requires POSIX directory permissions",
                    Files.getFileStore(configDir).supportsFileAttributeView("posix"));

            Path backup =
                    Files.createTempDirectory(configDir.getParent(), "citation-cache-config-");
            Files.delete(backup);
            Files.move(configDir, backup);
            try {
                Files.createDirectory(
                        configDir,
                        PosixFilePermissions.asFileAttribute(
                                PosixFilePermissions.fromString("r-x------")));
                assumeFalse(
                        "the test process must respect directory write permissions",
                        configDir.toFile().canWrite());

                try (var cache = new CitationLRUCache<String, Integer>()) {
                    cache.init(
                            Map.of(
                                    "identifierFields",
                                    "identifier:sorted,numericIdentifier",
                                    "referenceFields",
                                    "reference:sorted",
                                    "citationFields",
                                    "citation:sorted",
                                    "autowarmCount",
                                    "100%",
                                    "dumpCache",
                                    "true"),
                            null,
                            null);
                    cache.warm(searcher, null);

                    int a = luceneDocId(searcher, "a");
                    int b = luceneDocId(searcher, "b");
                    assertEquals(Integer.valueOf(a), cache.get("alpha"));
                    assertEquals(Integer.valueOf(b), cache.get("beta"));
                    assertArrayEquals(new int[] {b}, cache.getReferences(a));
                    try (var snapshots = Files.list(configDir)) {
                        assertEquals(0, snapshots.count());
                    }
                }
            } finally {
                Files.deleteIfExists(configDir);
                Files.move(backup, configDir);
            }
        }
    }

    @Test
    public void testMatchingHalfSnapshotFallsBackToRebuildingFromTheIndex() throws Exception {
        Path configDir;
        long nextGeneration;
        try (SolrQueryRequest request = req("test")) {
            SolrIndexSearcher searcher = request.getSearcher();
            CitationLRUCache<String, Integer> cache = citationCache(searcher);
            configDir = Path.of(searcher.getCore().getResourceLoader().getConfigDir());
            nextGeneration = CitationCacheReaderWriter.getIndexGeneration(searcher) + 1;
            new CitationCacheReaderWriter(configDir.toFile()).persist(cache, nextGeneration);
        }

        Files.delete(configDir.resolve("citation_cache.refs"));
        assertU(
                adoc(
                        "id",
                        "d",
                        "identifier",
                        "Delta",
                        "numericIdentifier",
                        "404",
                        "reference",
                        "beta"));
        assertU(commit("waitSearcher", "true"));

        try (SolrQueryRequest request = req("test")) {
            SolrIndexSearcher searcher = request.getSearcher();
            CitationLRUCache<String, Integer> cache = citationCache(searcher);
            int b = luceneDocId(searcher, "b");
            int d = luceneDocId(searcher, "d");

            assertEquals(nextGeneration, CitationCacheReaderWriter.getIndexGeneration(searcher));
            assertEquals(Integer.valueOf(d), cache.get("delta"));
            assertEquals(Integer.valueOf(d), cache.get("404"));
            assertArrayEquals(new int[] {b}, cache.getReferences(d));
            assertArrayEquals(new int[] {b}, cache.getReferences("delta"));
        }
    }

    private CitationLRUCache<String, Integer> citationCache(SolrIndexSearcher searcher) {
        return (CitationLRUCache<String, Integer>) searcher.getCache("citations-cache-recovery");
    }

    private int luceneDocId(SolrIndexSearcher searcher, String id) throws IOException {
        var hits = searcher.search(new TermQuery(new Term("id", id)), 1);
        assertEquals(1, hits.scoreDocs.length);
        return hits.scoreDocs[0].doc;
    }
}
