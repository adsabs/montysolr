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
import monty.solr.util.ReadFailureDirectoryReader;
import monty.solr.util.ReadFailureDirectoryReader.Operation;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.search.Query;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BitSet;
import org.apache.lucene.util.FixedBitSet;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.util.ContentStream;
import org.apache.solr.common.util.ContentStreamBase;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.request.SolrQueryRequestBase;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

public class TestBitSetQParserPlugin extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-bitset.xml";

        configString = "solr/collection1/conf/bitset-solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }


    public void createIndex() {
        assertU(adoc("id", "1", "recid", "1", "strid", "a", "text", "who"));
        assertU(adoc("id", "2", "recid", "2", "strid", "b", "text", "is stopword"));
        assertU(adoc("id", "3", "recid", "3", "strid", "c", "text", "able"));
        assertU(adoc("id", "4", "recid", "4", "strid", "d", "text", "to stopword"));
        assertU(adoc("id", "5", "recid", "5", "strid", "e", "text", "exchange"));
        assertU(commit("waitSearcher", "true"));

        assertU(adoc("id", "16", "recid", "16", "strid", "f", "text", "liberty"));
        assertU(adoc("id", "17", "recid", "17", "strid", "g", "text", "for stopword"));
        assertU(adoc("id", "18", "recid", "18", "strid", "h", "text", "safety"));
        assertU(adoc("id", "19", "recid", "19", "strid", "i", "text", "deserves"));
        assertU(adoc("id", "20", "recid", "20", "strid", "j", "strid", "z", "text", "neither"));
        assertU(commit("waitSearcher", "true"));
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        createIndex();
    }

    @Test
    public void testStringID() throws Exception {
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("q", "text:*",
                "fq", "{!bitset compression=none}");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("strid\na");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req
                , "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1']"
        );
    }

    @Test
    public void testCsvLookupFailureDoesNotSelectTheFirstDocument() throws Exception {
        var csv = new ContentStreamBase.StringStream("strid\nb\n");
        csv.setContentType("big-query/csv");
        try (var original = req();
                var indexed =
                        DirectoryReader.open(original.getSearcher().getRawReader().directory())) {
            assertEquals(
                    0,
                    countWithReadFailure(
                            original,
                            indexed,
                            "{!bitset}",
                            List.of(csv),
                            "strid",
                            Operation.TERMS));
        }
    }

    @Test
    public void testConfiguredRequestHandlerAppliesItsNamedBitsetFilter() throws Exception {
        var core = h.getCore();
        var config = core.getSolrConfig();
        Path parameterSets =
                Path.of(core.getResourceLoader().getConfigDir()).resolve("params.json");
        Files.createDirectories(parameterSets.getParent());
        Files.writeString(
                parameterSets,
                """
                {"params":{"bitsetDefaults":{"fq":"{!bitset field=recid}IA=="}}}
                """,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE);
        try {
            config.refreshRequestParams();
            assertQ(req("q", "*:*", "fl", "id"), "//*[@numFound='10']");
            assertQ(
                    req("qt", "/bitset-defaults", "q", "*:*", "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='2']");
        } finally {
            Files.delete(parameterSets);
            config.refreshRequestParams();
        }
    }

    @Test
    public void testResolvedIdCacheRemainsIdentifiableAfterTheResolverIsClosed() throws Exception {
        try (var request = req()) {
            var processor = new BitSetQParserPlugin.DataProcessor(request);
            var resolver = processor.getCache("id");
            assertNotNull(resolver);

            var searcher = request.getSearcher();
            int record = resolver.getLuceneDocId(0, "2");
            assertEquals("2", searcher.storedFields().document(record).get("id"));
            resolver.close();

            assertTrue(resolver.toString(), resolver.toString().startsWith("test-cache"));
        }
    }

    @Test
    public void testDefaultUniqueIdsSeparateIdenticalFiltersInTheCache() throws Exception {
        var plugin = new BitSetQParserPlugin();
        try (var request = req()) {
            var searcher = request.getSearcher();
            var cache = searcher.getFilterCache();
            cache.clear();
            try {
                Query first = parseBits(plugin, request, "true", "IA==");
                var firstDocs = searcher.getDocSet(first);
                assertOneRecord(searcher, firstDocs);
                assertSame(firstDocs, cache.get(first));

                // Cache lookup uses the generated ID's hash. Allow for an incidental
                // hash collision without accepting an ID reused by every request.
                boolean foundSeparate = false;
                for (int i = 0; i < 3 && !foundSeparate; i++) {
                    Query next = parseBits(plugin, request, "true", "IA==");
                    foundSeparate = cache.get(next) == null;
                    assertOneRecord(searcher, searcher.getDocSet(next));
                }
                assertTrue(
                        "independent requests reused the first filter cache entry", foundSeparate);
            } finally {
                cache.clear();
            }
        }
    }

    @Test
    public void testUniqueCacheIdentityPartitionsIdenticalRecordSelections() throws Exception {
        var keys =
                List.of(
                                "00000000-0000-4000-8000-000000000001",
                                "00000000-0000-4000-8000-000000000002")
                        .iterator();
        var plugin =
                new BitSetQParserPlugin() {
                    @Override
                    String newRequestCacheId() {
                        return keys.next();
                    }
                };
        try (var request = req()) {
            var searcher = request.getSearcher();
            var cache = searcher.getFilterCache();
            cache.clear();
            try {
                Query shared = parseBits(plugin, request, null, "IA==");
                var sharedDocs = searcher.getDocSet(shared);
                assertOneRecord(searcher, sharedDocs);
                assertSame(sharedDocs, cache.get(parseBits(plugin, request, null, "IA==")));
                cache.clear();

                // This local parameter is presence-based, not a boolean toggle.
                Query first = parseBits(plugin, request, "true", "IA==");
                var firstDocs = searcher.getDocSet(first);
                assertOneRecord(searcher, firstDocs);
                assertSame(firstDocs, cache.get(first));

                Query second = parseBits(plugin, request, "false", "IA==");
                assertNull("the second request must not reuse the first filter", cache.get(second));
                var secondDocs = searcher.getDocSet(second);
                assertOneRecord(searcher, secondDocs);
                assertSame(secondDocs, cache.get(second));
                assertSame(firstDocs, cache.get(first));
            } finally {
                cache.clear();
            }
        }
    }

    @Test
    public void testExplicitBinaryRequestDoesNotReuseAnUnkeyedFilter() throws Exception {
        // Fixed collision-stress inputs for this one-byte mask, not expected numeric hash codes.
        var keys =
                List.of(
                        "00000000-0000-4000-8000-0001de198e56",
                        "00000000-0000-4000-8000-000019d42238");
        // Without a field, bit 2 is Lucene document 2 rather than external recid 2.
        String encoded = "IA==";
        var local = new ModifiableSolrParams().set(QueryParsing.V, encoded);
        try (var request = req()) {
            var searcher = request.getSearcher();
            var cache = searcher.getFilterCache();
            cache.clear();
            try {
                Query unkeyed =
                        new BitSetQParserPlugin()
                                .createParser(encoded, local, request.getParams(), request)
                                .getQuery();
                var shared = searcher.getDocSet(unkeyed);
                assertEquals(1, shared.size());
                assertEquals(2, shared.iterator().nextDoc());

                var unique = new ModifiableSolrParams(local).set("uniqueId", "true");
                for (String key : keys) {
                    var plugin =
                            new BitSetQParserPlugin() {
                                @Override
                                String newRequestCacheId() {
                                    return key;
                                }
                            };
                    Query keyed =
                            plugin.createParser(encoded, unique, request.getParams(), request)
                                    .getQuery();
                    assertNull(
                            "an explicit request must not reuse the existing shared filter",
                            cache.get(keyed));
                    var isolated = searcher.getDocSet(keyed);
                    assertEquals(1, isolated.size());
                    assertEquals(2, isolated.iterator().nextDoc());
                    assertSame(isolated, cache.get(keyed));
                    assertSame(shared, cache.get(unkeyed));
                }
            } finally {
                cache.clear();
            }
        }
    }

    @Test
    public void testEmptyBitsetDoesNotRequestACacheIdentity() throws Exception {
        var plugin =
                new BitSetQParserPlugin() {
                    @Override
                    String newRequestCacheId() {
                        throw new AssertionError("An empty bitset has no cache partition");
                    }
                };
        try (var request = req()) {
            var query = parseBits(plugin, request, "true", "AA==");
            assertEquals(0, request.getSearcher().count(query));
        }
    }

    private static Query parseBits(
            BitSetQParserPlugin plugin, SolrQueryRequest request, String uniqueId, String encoded)
            throws SyntaxError {
        var local = new ModifiableSolrParams().set("field", "recid").set(QueryParsing.V, encoded);
        if (uniqueId != null) {
            local.set("uniqueId", uniqueId);
        }
        return plugin.createParser(encoded, local, request.getParams(), request).getQuery();
    }

    private static void assertOneRecord(SolrIndexSearcher searcher, DocSet matches)
            throws Exception {
        assertEquals(1, matches.size());
        int doc = matches.iterator().nextDoc();
        assertEquals("2", searcher.storedFields().document(doc).get("id"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testBinaryCacheTranslationKeepsStringAndNumericKeysDistinct() throws Exception {
        try (var request = req()) {
            var cache =
                    (CitationCache<Object, Integer>) request.getSearcher().getCache("test-cache");
            // External record number 2 and textual identifier "2" resolve to different documents.
            var original = cache.put(2, cache.get("5"));
            try {
                assertQ(
                        req("q", "*:*", "fl", "id", "fq", "{!bitset field=cachedRecid}IA=="),
                        "//*[@numFound='1']",
                        "//doc/str[@name='id'][.='5']");
                assertQ(
                        req("q", "*:*", "fl", "id", "fq", "{!bitset field=id}IA=="),
                        "//*[@numFound='1']",
                        "//doc/str[@name='id'][.='2']");
            } finally {
                cache.put(2, original);
            }
        }
    }

    @Test
    public void testCachedCsvIdentifierIgnoresInputCaseAndSpacePadding() {
        assertU(adoc("id", "catalog-external", "text", "entry"));
        assertU(commit("waitSearcher", "true"));
        try {
            var request = (SolrQueryRequestBase) req("q", "*:*", "fl", "id", "fq", "{!bitset}");
            request.setContentStreams(List.of(csv("id\n\"  CaTalOg-External  \"\n")));
            assertQ(request, "//*[@numFound='1']", "//doc/str[@name='id'][.='catalog-external']");
        } finally {
            assertU(delI("catalog-external"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    @Test
    public void testNumericLookupFailureReturnsAnEmptySelection() throws Exception {
        // Big-endian bit 2 selects recid=2, not Lucene doc ID 2.
        String filter = "{!bitset field=recid}IA==";
        assertQ(
                req("q", "*:*", "fl", "id", "fq", filter),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='2']");

        // Open a separate single-segment index so DocValues fail during
        // acquisition rather than during the lazy multi-segment iteration.
        try (var original = req();
                var directory = new ByteBuffersDirectory()) {
            try (var writer = new IndexWriter(directory, new IndexWriterConfig())) {
                writer.addDocument(List.of(new NumericDocValuesField("recid", 2)));
            }
            try (var indexed = DirectoryReader.open(directory)) {
                assertEquals(
                        0,
                        countWithReadFailure(
                                original,
                                indexed,
                                filter,
                                List.of(),
                                "recid",
                                Operation.NUMERIC_DOC_VALUES));
            }
        }
    }

    private static int countWithReadFailure(
            SolrQueryRequest original,
            DirectoryReader indexed,
            String filter,
            List<ContentStream> streams,
            String field,
            Operation operation)
            throws Exception {
        var core = original.getCore();
        try (var reader = new ReadFailureDirectoryReader(indexed, field, operation);
                var searcher =
                        new SolrIndexSearcher(
                                core,
                                core.getIndexDir(),
                                original.getSchema(),
                                "bitset-read-fault",
                                reader,
                                false,
                                false,
                                false,
                                core.getDirectoryFactory());
                var faultyRequest =
                        new LocalSolrQueryRequest(core, original.getParams()) {
                            @Override
                            public SolrIndexSearcher getSearcher() {
                                return searcher;
                            }
                        }) {
            faultyRequest.setContentStreams(streams);
            return searcher.count(QParser.getParser(filter, faultyRequest).getQuery());
        }
    }

    @Test
    public void testAnalyzers() throws Exception {
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("q", "text:*",
                "fq", "{!bitset compression=none}");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("strid\nA");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req
                , "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1']"
        );
    }

    @Test
    public void testMultivaluedStringIDs() throws Exception {
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("q", "text:*",
                "fq", "{!bitset compression=none}");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("strid\na\nz\nj");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='20']"
        );
    }

    @Test
    public void testDuplicateStringIDs() throws Exception {
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("q", "text:*",
                "fq", "{!bitset compression=none}");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("strid\na\na");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req
                , "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1']"
        );
    }

    @Test
    public void testMissingStringIDs() throws Exception {
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("q", "text:*",
                "fq", "{!bitset compression=none}");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("strid\nabba\naaa\n1212");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req
                , "//*[@numFound='0']"
        );
    }

    @Test
    public void test() throws Exception {


        BitSetQParserPlugin bqp = new BitSetQParserPlugin();
        bqp.init(new NamedList() {
        });


        assertQ(req("q", "text:*", "indent", "true")
                , "//*[@numFound='10']"
        );

        BitSet data = convert(new int[]{5, 16});
        byte[] byteData = bqp.toByteArray(data);
        String base64string = bqp.encodeBase64(byteData);
        byte[] gzipData = bqp.doGZip(byteData);
        String gzipBase64string = bqp.encodeBase64(gzipData);

        assertEquals(base64string, "BACA");
        assertArrayEquals(byteData, bqp.decodeBase64(base64string));
        assertEquals(data, bqp.fromByteArray(bqp.decodeBase64(base64string)));

        // Don't test exact equality, as gzip compression may vary based on the platform's choice of algorithm
        assertArrayEquals(byteData, bqp.unGZip(gzipData));
        assertArrayEquals(byteData, bqp.unGZip(bqp.decodeBase64(gzipBase64string)));
        assertEquals(data, bqp.fromByteArray(bqp.unGZip(bqp.decodeBase64(gzipBase64string))));


        // sending lucene doc-ids (just a test)
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("q", "text:*",
                "fq", "{!bitset compression=none}");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("id\n5\n16");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']"
        );

        // sending lucene doc-ids (these will not be translated)
        assertQ(req("q", "text:*", "fq",
                        "{!bitset compression=none} " + bqp.encodeBase64(bqp.toByteArray(convert(new int[]{4, 5}))))
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']"
        );

        assertQ(req("q", "text:*", "fq", "{!bitset field=id} " + base64string)
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']"
        );

        assertQ(req("q", "text:*", "fq", "{!bitset compression=none field=id} " + base64string)
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']"
        );

        assertQ(req("q", "text:*", "fq", "{!bitset compression=gzip field=id} " + gzipBase64string)
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']"
        );

        // this is similar to the previous query, but the field is of type int
        // and will use a different cache
        assertQ(req("q", "text:*", "fq", "{!bitset field=recid} " + base64string)
                , "//*[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']"
        );

        // and finally non-sensical input
        // sending lucene doc-ids (these will not be translated)
        assertQ(req("q", "text:*", "fq",
                        "{!bitset compression=none} " + bqp.encodeBase64(bqp.toByteArray(convert(new int[]{40, 500}))))
                , "//*[@numFound='0']"
        );
        assertQ(req("q", "text:*", "fq",
                        "{!bitset field=id} " + bqp.encodeBase64(bqp.toByteArray(convert(new int[]{40, 500}))))
                , "//*[@numFound='0']"
        );
    }

    @Test
    public void testStreamIntersection() {
        assertStreamCombination("and", "2");
    }

    @Test
    public void testStreamUnion() {
        assertStreamCombination("or", "1", "2", "3", "16", "20");
    }

    @Test
    public void testStreamDifference() {
        assertStreamCombination("not", "1", "16");
    }

    @Test
    public void testStreamSymmetricDifference() {
        assertStreamCombination("xor", "1", "3", "16", "20");
    }

    @Test
    public void testStreamOperatorsAreAppliedInOrder() {
        assertStreamCombination(
                List.of(csv("id\n1\n2\n16"), csv("id\n2\n3\n20"), csv("id\n1\n3")),
                "not,or",
                "1",
                "3",
                "16");
    }

    @Test
    public void testLittleEndianBinaryIds() {
        // 0x20, 0x00, 0x01 encode bits 5 and 16, counting from each byte's low bit.
        assertQ(
                req("q", "text:*", "fq", "{!bitset field=id little_endian=true} IAAB"),
                "//result[@numFound='2']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='16']");
    }

    @Test
    public void testBitsetWithoutDataMatchesNoDocuments() {
        assertQ(req("q", "text:*", "fq", "{!bitset}"), "//result[@numFound='0']");
    }

    @Test
    public void testEmptyCsvStreamMatchesNoDocuments() {
        SolrQueryRequestBase request = (SolrQueryRequestBase) req("q", "text:*", "fq", "{!bitset}");
        request.setContentStreams(List.of(csv("id\n")));

        assertQ(request, "//result[@numFound='0']");
    }

    @Test
    public void testUnknownCsvIdsAcrossStreamsMatchNoDocuments() {
        assertStreamCombination(List.of(csv("id\nunknown-one"), csv("id\nunknown-two")), "or");
    }

    @Test
    public void testUnknownCsvIdsDoNotDiscardKnownMatches() {
        assertStreamCombination(
                List.of(csv("id\n1\nunknown\n2"), csv("id\n3\nalso-unknown")), "or", "1", "2", "3");
    }

    private void assertStreamCombination(String operator, String... ids) {
        assertStreamCombination(List.of(csv("id\n1\n2\n16"), csv("id\n2\n3\n20")), operator, ids);
    }

    private void assertStreamCombination(
            List<ContentStream> streams, String operator, String... ids) {
        SolrQueryRequestBase request =
                (SolrQueryRequestBase)
                        req("q", "text:*", "fq", "{!bitset operator=" + operator + "}");
        request.setContentStreams(streams);
        String[] checks = new String[ids.length + 1];
        checks[0] = "//result[@numFound='" + ids.length + "']";
        for (int i = 0; i < ids.length; i++) {
            checks[i + 1] = "//doc/str[@name='id'][.='" + ids[i] + "']";
        }
        assertQ(request, checks);
    }

    private static ContentStream csv(String data) {
        ContentStreamBase stream = new ContentStreamBase.StringStream(data);
        stream.setContentType("big-query/csv");
        return stream;
    }

    private BitSet convert(int[] numbers) {
        int m = 0;
        for (int n : numbers) {
            if (n > m)
                m = n;
        }
        // fixedbitset has to be one bit larger; also we need to round up num of bits
        int size = ((m + 8) / 8) * 8;
        BitSet bitSet = new FixedBitSet(size);
        for (int i : numbers) {
            bitSet.set(i);
        }
        return bitSet;
    }

}


