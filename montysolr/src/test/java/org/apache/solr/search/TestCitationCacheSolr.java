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
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Iterator;

@SuppressWarnings({"rawtypes", "unchecked"})
public class TestCitationCacheSolr extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-citations-transformer.xml";

        configString = "solr/collection1/conf/citation-cache-solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }


    public void createIndex() throws Exception {
		
		/*
		 	0 refs: [3, 4, 2] cits: []
			1 refs: [2, 3, 4] cits: []
			2 refs: [2, 3, 4] cits: [0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10]
			3 refs: [2, 3, 4] cits: [0, 1, 2, 3, 4, 5, 6, 7, 9, 10]
			4 refs: [2, 3, 4] cits: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
			5 refs: [3, 4, 2] cits: []
			6 refs: [2, 3, 4] cits: []
			7 refs: [2, 3, 4] cits: []
			8 refs: [4, 2, 2] cits: []
			9 refs: [2, 3, 4] cits: []
			10 refs: [2, 3, 4] cits: []
		 */

        assertU(adoc("id", "0", "bibcode", "b0",
                "reference", "x2", "reference", "b3", "reference", "b4"
        ));
        assertU(adoc("id", "1", "bibcode", "b1",
                "reference", "b2", "reference", "b3", "reference", "b4"
        ));
        assertU(adoc("id", "2", "bibcode", "b2", "alternate_bibcode", "x2", "alternate_bibcode", "x22",
                "reference", "b2", "reference", "b3", "reference", "b4"
                , "citation", "b0", "citation", "b1", "citation", "x2"
                , "citation", "b3", "citation", "b4", "citation", "b5"
                , "citation", "b6", "citation", "b7", "citation", "b8", "citation", "x8"
                , "citation", "b9", "citation", "b10"
        ));
        assertU(adoc("id", "3", "bibcode", "b3",
                "reference", "b2", "reference", "b3", "reference", "b4"
                , "citation", "b0", "citation", "b1", "citation", "x2"
                , "citation", "b3", "citation", "b4", "citation", "b5"
                , "citation", "b6", "citation", "b7"
                , "citation", "b9", "citation", "b10"
        ));
        assertU(adoc("id", "4", "bibcode", "b4",
                "reference", "b2", "reference", "b3", "reference", "b4"
                , "citation", "b0", "citation", "b1", "citation", "x2"
                , "citation", "b3", "citation", "b4", "citation", "b5"
                , "citation", "b6", "citation", "b7", "citation", "b8"
                , "citation", "b9", "citation", "b10"
        ));

        assertU(commit("waitSearcher", "true")); // closes the writer, create a new segment

        assertU(adoc("id", "5", "bibcode", "b5", "alternate_bibcode", "x5",
                "reference", "x22", "reference", "b3", "reference", "b4"));
        assertU(adoc("id", "6", "bibcode", "b6",
                "reference", "b2", "reference", "b3", "reference", "b4"));
        assertU(adoc("id", "7", "bibcode", "b7",
                "reference", "b2", "reference", "b3", "reference", "b4"));
        assertU(adoc("id", "8", "bibcode", "b8", "alternate_bibcode", "x8",
                "reference", "x2", "reference", "x22", "reference", "b4"));

        assertU(commit("waitSearcher", "true")); // closes the writer, create a new segment


        assertU(adoc("id", "9", "bibcode", "b9",
                "reference", "b2", "reference", "b3", "reference", "b4"));
        assertU(adoc("id", "10", "bibcode", "b10",
                "reference", "b2", "reference", "b3", "reference", "b4"));


        assertU(commit("waitSearcher", "true"));
    }


    @Override
    public void setUp() throws Exception {
        super.setUp();
        clearIndex();
        assertU(commit("waitSearcher", "true"));
        createIndex();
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


    public abstract class TestCache {
        public int[] getLuceneDocIds(int sourceDocid) {
            return null;
        }

        public int getLuceneDocId(int sourceDocid, Object sourceValue) {
            return 0;
        }
    }

    /*quick test to compare speed of soft-references vs strong references */
    public void _testPerformance() {
        SolrQueryRequest r = req("test");
        SolrIndexSearcher searcher = r.getSearcher();
        int maxIter = 100000;

        String cacheName;

        if (random().nextInt(2) == 0) {
            cacheName = "citations-cache-from-citations";
        } else {
            cacheName = "citations-cache-from-references";
        }


        System.out.println("We are testing: " + cacheName);

        try {
            final CitationLRUCache cache = (CitationLRUCache) searcher.getCache(cacheName);


            TestCache realCache = new TestCache() {
                public int[] getLuceneDocIds(int sourceDocid) {
                    return cache.getReferences(sourceDocid);
                }

                public int getLuceneDocId(int sourceDocid, Object sourceValue) {
                    return (Integer) cache.get(sourceValue);
                }
            };

            final SoftReference<CitationLRUCache> softRef = new SoftReference<CitationLRUCache>(cache);

            TestCache softCache = new TestCache() {
                public int[] getLuceneDocIds(int sourceDocid) {
                    return softRef.get().getReferences(sourceDocid);
                }

                public int getLuceneDocId(int sourceDocid, Object sourceValue) {
                    return (Integer) softRef.get().get(sourceValue);
                }
            };

            final WeakReference<CitationLRUCache> weakRef = new WeakReference<CitationLRUCache>(cache);

            TestCache weakCache = new TestCache() {
                public int[] getLuceneDocIds(int sourceDocid) {
                    return softRef.get().getReferences(sourceDocid);
                }

                public int getLuceneDocId(int sourceDocid, Object sourceValue) {
                    return (Integer) softRef.get().get(sourceValue);
                }
            };


            long start = System.currentTimeMillis();

            for (int i = 0; i < maxIter; i++) {
                _retrieve(realCache);
            }

            long end = System.currentTimeMillis();
            System.out.println("Normal cache time=" + (end - start) + " items=" + maxIter);

            start = System.currentTimeMillis();

            for (int i = 0; i < maxIter; i++) {
                _retrieve(softCache);
            }

            end = System.currentTimeMillis();
            System.out.println("Soft cache time=" + (end - start) + " items=" + maxIter);

            start = System.currentTimeMillis();

            for (int i = 0; i < maxIter; i++) {
                _retrieve(softCache);
            }

            end = System.currentTimeMillis();
            System.out.println("Weak cache time=" + (end - start) + " items=" + maxIter);

        } finally {
            r.close();
        }
    }

    private void _retrieve(TestCache cache) {
        assert cache.getLuceneDocId(0, "b0") == 0;
        assert cache.getLuceneDocId(0, "b1") == 1;
        assert cache.getLuceneDocId(0, "b2") == 2;
        assert cache.getLuceneDocId(0, "b3") == 3;
        assert cache.getLuceneDocId(0, "b4") == 4;
        cache.getLuceneDocIds(0);
        cache.getLuceneDocIds(1);
        cache.getLuceneDocIds(2);
        cache.getLuceneDocIds(3);
        cache.getLuceneDocIds(4);
    }

    @Test
    public void testCacheIdentityAndBibcodeMapping() throws Exception {
        SolrQueryRequest request = req("test");
        try {
            SolrIndexSearcher searcher = request.getSearcher();
            String cacheName = randomCacheName();
            SolrCache cache2 = searcher.getCache(cacheName);
            CitationLRUCache cache = citationCache(searcher, cacheName);

            assertEquals(cache, cache2);
            assertSame(cache, cache2);

            assertEquals(CitationLRUCache.class.getName(), cache.getName());
            assertTrue(cache.getDescription().contains("maxSize=1024"));
            assertTrue(cache.getSource().contains("LRUCache.java"));
            String expectedIdentifierString =
                    cacheName.contains("from-references")
                            ? "CitationLRUCache(idfields:[bibcode, alternate_bibcode], valfields:[reference])"
                            : "CitationLRUCache(idfields:[bibcode, alternate_bibcode])";
            assertEquals(expectedIdentifierString, cache.identifierString());
            assertEquals(cache.size(), cache.getStatistics().get("size"));

            assertEquals(0, cache.get("b0"));
            assertEquals(1, cache.get("b1"));
            assertEquals(2, cache.get("b2"));
            assertEquals(2, cache.get("x2"));
            assertEquals(2, cache.get("x22"));
            assertEquals(3, cache.get("b3"));
            assertEquals(4, cache.get("b4"));
            assertEquals(5, cache.get("b5"));
            assertEquals(5, cache.get("x5"));
            assertEquals(6, cache.get("b6"));
            assertEquals(7, cache.get("b7"));
            assertEquals(8, cache.get("b8"));
            assertEquals(9, cache.get("b9"));
            assertEquals(10, cache.get("b10"));
        } finally {
            request.close();
        }
    }

    @Test
    public void testReferencesByDocIdAndBibcode() throws Exception {
        SolrQueryRequest request = req("test");
        try {
            CitationLRUCache cache = citationCache(request.getSearcher(), randomCacheName());

            compare("References", new int[] {3, 4, 2}, cache.getReferences(0));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(1));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(2));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(3));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(4));
            compare("References", new int[]{3, 4, 2}, cache.getReferences(5));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(6));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(7));
            compare("References", new int[] {4, 2, 2}, cache.getReferences(8));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(9));
            compare("References", new int[]{2, 3, 4}, cache.getReferences(10));

            compare("References", new int[] {3, 4, 2}, cache.getReferences("b0"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b1"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("x2"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("x22"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b3"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b4"));
            compare("References", new int[]{3, 4, 2}, cache.getReferences("b5"));
            compare("References", new int[]{3, 4, 2}, cache.getReferences("x5"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b6"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b7"));
            compare("References", new int[] {4, 2, 2}, cache.getReferences("b8"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b9"));
            compare("References", new int[]{2, 3, 4}, cache.getReferences("b10"));
        } finally {
            request.close();
        }
    }

    @Test
    public void testCitationsByDocIdAndBibcode() throws Exception {
        SolrQueryRequest request = req("test");
        try {
            CitationLRUCache cache = citationCache(request.getSearcher(), randomCacheName());

            compare("Citations", null, cache.getCitations(0));
            compare("Citations", null, cache.getCitations(1));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10},
                    cache.getCitations(2));
            compare("Citations", new int[]{0, 1, 2, 3, 4, 5, 6, 7, 9, 10}, cache.getCitations(3));
            compare("Citations", new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, cache.getCitations(4));
            compare("Citations", null, cache.getCitations(5));
            compare("Citations", null, cache.getCitations(6));
            compare("Citations", null, cache.getCitations(7));
            compare("Citations", null, cache.getCitations(8));
            compare("Citations", null, cache.getCitations(9));

            compare("Citations", null, cache.getCitations("b0"));
            compare("Citations", null, cache.getCitations("b1"));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10},
                    cache.getCitations("b2"));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10},
                    cache.getCitations("x2"));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10},
                    cache.getCitations("x22"));
            compare("Citations", new int[]{0, 1, 2, 3, 4, 5, 6, 7, 9, 10}, cache.getCitations("b3"));
            compare("Citations", new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, cache.getCitations("b4"));
            compare("Citations", null, cache.getCitations("b5"));
            compare("Citations", null, cache.getCitations("x5"));
            compare("Citations", null, cache.getCitations("b6"));
            compare("Citations", null, cache.getCitations("b7"));
            compare("Citations", null, cache.getCitations("b8"));
            compare("Citations", null, cache.getCitations("b9"));
            compare("Citations", null, cache.getCitations("b10"));
        } finally {
            request.close();
        }
    }

    @Test
    public void testBibcodeReplacementLifecycle() throws Exception {
        String cacheName = randomCacheName();
        SolrQueryRequest request = req("test");
        try {
            CitationLRUCache cache = citationCache(request.getSearcher(), cacheName);

            assertU(adoc("id", "10", "bibcode", "b10",
                    "reference", "b2", "reference", "b3", "reference", "b4", "reference", "b44"));
            assertU(commit());
            request.close();
            request = req("test");
            cache = citationCache(request.getSearcher(), cacheName);
            assertReplacedBibcodePresent(cache);

            assertU(
                    adoc(
                            "id",
                            "10",
                            "reference",
                            "b2",
                            "reference",
                            "b3",
                            "reference",
                            "b4",
                            "reference",
                            "b44"));
            assertU(commit());
            request.close();
            request = req("test");
            cache = citationCache(request.getSearcher(), cacheName);
            assertBibcodeRemoved(cache, cacheName);

            assertU(adoc("id", "10", "bibcode", "b10",
                    "reference", "b2", "reference", "b3", "reference", "b4", "reference", "b444"));
            assertU(commit());
            request.close();
            request = req("test");
            cache = citationCache(request.getSearcher(), cacheName);
            assertBibcodeRestored(cache);
        } finally {
            request.close();
        }
    }

    @Test
    public void testDeletedAndRestoredDocumentsWithReferenceCache() throws Exception {
        assertDeletedAndRestoredDocuments("citations-cache-from-references");
    }

    @Test
    public void testDeletedAndRestoredDocumentsWithCitationCache() throws Exception {
        assertDeletedAndRestoredDocuments("citations-cache-from-citations");
    }

    private void assertDeletedAndRestoredDocuments(String cacheName) throws Exception {
        // Move b10 out of b9's segment so deleting b9 removes that segment.
        assertU(
                adoc(
                        "id",
                        "10",
                        "bibcode",
                        "b10",
                        "reference",
                        "b2",
                        "reference",
                        "b3",
                        "reference",
                        "b4"));
        assertU(commit("waitSearcher", "true"));
        assertU(delQ("id:8 OR id:9"));
        assertU(commit("waitSearcher", "true"));

        SolrQueryRequest request = req("test");
        try {
            CitationLRUCache cache = citationCache(request.getSearcher(), cacheName);
            assertDocumentsDeleted(cache, cacheName);

            assertU(adoc("id", "8", "bibcode", "b8",
                    "reference", "x2", "reference", "x22", "reference", "b4"));
            assertU(adoc("id", "9", "bibcode", "b9",
                    "reference", "b2", "reference", "b3", "reference", "b4", "reference", "b44"));
            assertU(commit());
            request.close();
            request = req("test");
            cache = citationCache(request.getSearcher(), cacheName);
            assertDocumentsRestored(cache, cacheName);

            if (cacheName.contains("from-references")) {
                int[][][] expected = new int[][][]{
                        new int[][]{new int[]{3, 4, 2}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[]{0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 10, 11}},
                        new int[][]{new int[]{2, 3, 4}, new int[]{0, 1, 2, 3, 4, 5, 6, 7, 9, 11}},
                        new int[][]{new int[]{2, 3, 4}, new int[]{0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 11}},
                        new int[][]{new int[]{3, 4, 2}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[0], new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{4, 2, 2}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                };

                assertArrayEquals(expected, getCache(cache));
            } else if (cacheName.contains("from-citations")) {
                int[][][] expected = new int[][][]{
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[]{0, 1, 9, 3, 4, 5, 6, 7, 10, 11, 2}},
                        new int[][]{new int[]{2, 3, 4}, new int[]{0, 1, 9, 3, 4, 5, 6, 7, 11, 2}},
                        new int[][]{new int[]{2, 3, 4}, new int[]{0, 1, 9, 3, 4, 5, 6, 7, 10, 11, 2}},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[0], new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                        new int[][]{new int[]{2, 4}, new int[0]},
                        new int[][]{new int[]{2, 3, 4}, new int[0]},
                };

                assertArrayEquals(expected, getCache(cache));
            }
        } finally {
            request.close();
        }
    }

    private String randomCacheName() {
        return random().nextInt(2) == 0
                ? "citations-cache-from-citations"
                : "citations-cache-from-references";
    }

    private CitationLRUCache citationCache(SolrIndexSearcher searcher, String cacheName) {
        return (CitationLRUCache) searcher.getCache(cacheName);
    }

    private void assertReplacedBibcodePresent(CitationLRUCache cache) {
        assertNull(cache.get(10));
        assertEquals(11, cache.get("b10"));

        compare("References", new int[] {2, 3, 4}, cache.getReferences("b2"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences("b3"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences("b4"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences("b10"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences(11));

        compare(
                "Citations",
                new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 11},
                cache.getCitations("b2"));
        compare("Citations", new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9, 11}, cache.getCitations("b3"));
        compare(
                "Citations",
                new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11},
                cache.getCitations("b4"));
        compare("Citations", null, cache.getCitations("b10"));
        compare("Citations", null, cache.getCitations(11));
    }

    private void assertBibcodeRemoved(CitationLRUCache cache, String cacheName) {
        assertNull(cache.get(10));
        assertNull(cache.get(11));
        assertNull(cache.get("b10"));
        assertNull(cache.get("b11"));

        if (cacheName.contains("from-references")) {
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b2"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b3"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b4"));
            compare("References", null, cache.getReferences("b10"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences(11));

            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 11},
                    cache.getCitations("b2"));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9, 11},
                    cache.getCitations("b3"));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11},
                    cache.getCitations("b4"));
            compare("Citations", null, cache.getCitations("b10"));
            compare("Citations", null, cache.getCitations(11));
        } else if (cacheName.contains("from-citations")) {
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b2"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b3"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b4"));
            compare("References", null, cache.getReferences("b10"));

            compare(
                    "Citations",
                    new int[] {0, 1, 3, 4, 5, 6, 7, 8, 9, 2, 8},
                    cache.getCitations("b2"));
            compare("Citations", new int[] {0, 1, 3, 4, 5, 6, 7, 9, 2}, cache.getCitations("b3"));
            compare(
                    "Citations",
                    new int[] {0, 1, 3, 4, 5, 6, 7, 8, 9, 2},
                    cache.getCitations("b4"));
            compare("Citations", null, cache.getCitations("b10"));
            compare("Citations", null, cache.getReferences(11));
        }
    }

    private void assertBibcodeRestored(CitationLRUCache cache) {
        assertNull(cache.get(10));
        assertEquals(11, cache.get("b10"));

        compare("References", new int[] {2, 3, 4}, cache.getReferences("b2"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences("b3"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences("b4"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences("b10"));
        compare("References", new int[] {2, 3, 4}, cache.getReferences(11));

        compare(
                "Citations",
                new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 11},
                cache.getCitations("b2"));
        compare("Citations", new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9, 11}, cache.getCitations("b3"));
        compare(
                "Citations",
                new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11},
                cache.getCitations("b4"));
        compare("Citations", null, cache.getCitations("b10"));
        compare("Citations", null, cache.getCitations(11));
    }

    private void assertDocumentsDeleted(CitationLRUCache cache, String cacheName) {
        assertNull(cache.get("b8"));
        assertNull(cache.get("b9"));
        assertEquals(9, cache.get("b10"));

        if (cacheName.contains("from-references")) {
            compare("References", null, cache.getReferences("b8"));
            compare("References", null, cache.getReferences("b9"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b10"));

            compare("Citations", new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9}, cache.getCitations("b2"));
            compare("Citations", new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9}, cache.getCitations("b3"));
            compare("Citations", new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9}, cache.getCitations("b4"));
            compare("Citations", null, cache.getCitations("b10"));
        } else if (cacheName.contains("from-citations")) {
            compare("References", null, cache.getReferences("b8"));
            compare("References", null, cache.getReferences("b9"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b10"));

            compare("Citations", new int[] {0, 1, 9, 3, 4, 5, 6, 7, 2}, cache.getCitations("b2"));
            compare("Citations", new int[] {0, 1, 9, 3, 4, 5, 6, 7, 2}, cache.getCitations("b3"));
            compare("Citations", new int[] {0, 1, 9, 3, 4, 5, 6, 7, 2}, cache.getCitations("b4"));
            compare("Citations", null, cache.getCitations("b10"));
        }
    }

    private void assertDocumentsRestored(CitationLRUCache cache, String cacheName) {
        assertEquals(10, cache.get("b8"));
        assertEquals(11, cache.get("b9"));
        assertEquals(9, cache.get("b10"));

        if (cacheName.contains("from-references")) {
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b2"));
            compare("References", new int[] {4, 2, 2}, cache.getReferences("b8"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b9"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b10"));

            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 10, 11},
                    cache.getCitations("b2"));
            compare(
                    "Citations",
                    new int[] {0, 1, 2, 3, 4, 5, 6, 7, 9, 11},
                    cache.getCitations("b3"));
            compare("Citations", null, cache.getCitations("b8"));
            compare("Citations", null, cache.getCitations("b9"));
            compare("Citations", null, cache.getCitations("b10"));
        } else if (cacheName.contains("from-citations")) {
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b2"));
            compare("References", new int[] {2, 4}, cache.getReferences("b8"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b9"));
            compare("References", new int[] {2, 3, 4}, cache.getReferences("b10"));

            compare(
                    "Citations",
                    new int[] {0, 1, 9, 3, 4, 5, 6, 7, 10, 11, 2},
                    cache.getCitations("b2"));
            compare(
                    "Citations",
                    new int[] {0, 1, 9, 3, 4, 5, 6, 7, 11, 2},
                    cache.getCitations("b3"));
            compare("Citations", null, cache.getCitations("b8"));
            compare("Citations", null, cache.getCitations("b9"));
            compare("Citations", null, cache.getCitations("b10"));
        }
    }

    @Test
    public void testIncrementalAppendPreservesExistingGraph() throws Exception {
        SolrQueryRequest initialRequest = req("test");
        try {
            CitationLRUCache preIncrementalCache = (CitationLRUCache) initialRequest.getSearcher()
                    .getCache("citations-cache-from-references");
            assertEquals(2, preIncrementalCache.get("b2"));

            assertU(adoc("id", "11", "bibcode", "b11",
                    "reference", "b2", "reference", "b3", "reference", "b12"));
            assertU(commit("waitSearcher", "true"));

            SolrQueryRequest afterIncrementalRequest = req("test");
            try {
                CitationLRUCache oldSearcherCache = (CitationLRUCache) afterIncrementalRequest.getSearcher()
                        .getCache("citations-cache-from-references");
                assertEquals(11, oldSearcherCache.get("b11"));
                compare("References before target arrives", new int[]{2, 3}, oldSearcherCache.getReferences("b11"));

                assertEquals(null, preIncrementalCache.get("b11"));
                compare("Pre-incremental searcher remains unchanged", new int[]{2, 3, 4},
                        preIncrementalCache.getReferences("b2"));
                compare("Pre-incremental citations remain unchanged",
                        new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10},
                        preIncrementalCache.getCitations("b2"));
            } finally {
                afterIncrementalRequest.close();
            }
        } finally {
            initialRequest.close();
        }

        SolrQueryRequest oldSearcherRequest = req("test");
        try {
            CitationLRUCache oldSearcherCache = (CitationLRUCache) oldSearcherRequest.getSearcher()
                    .getCache("citations-cache-from-references");
            assertEquals(11, oldSearcherCache.get("b11"));
            compare("References before target arrives", new int[]{2, 3}, oldSearcherCache.getReferences("b11"));

            assertU(adoc("id", "12", "bibcode", "b12"));
            assertU(commit("waitSearcher", "true"));

            assertEquals(null, oldSearcherCache.get("b12"));
            compare("Old searcher remains unchanged", new int[]{2, 3},
                    oldSearcherCache.getReferences("b11"));
        } finally {
            oldSearcherRequest.close();
        }

        SolrQueryRequest currentRequest = req("test");
        try {
            CitationLRUCache cache = (CitationLRUCache) currentRequest.getSearcher()
                    .getCache("citations-cache-from-references");
            assertEquals(12, cache.get("b12"));
            compare("References after target arrives", new int[]{2, 3, 12}, cache.getReferences("b11"));
            compare("Citations for newly resolved target", new int[]{11}, cache.getCitations("b12"));
            compare("Citations", new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 9, 10, 11},
                    cache.getCitations("b2"));
        } finally {
            currentRequest.close();
        }
    }

    @Test
    public void testIncrementalAppendWithDuplicateIdentifierRebuildsGraph() throws Exception {
        SolrQueryRequest initialRequest = req("test");
        try {
            CitationLRUCache preIncrementalCache = (CitationLRUCache) initialRequest.getSearcher()
                    .getCache("citations-cache-from-references");
            compare("Initial references", new int[]{2, 3, 4}, preIncrementalCache.getReferences("b1"));

            assertU(adoc("id", "11", "bibcode", "b2", "reference", "b3"));
            assertU(commit("waitSearcher", "true"));

            SolrQueryRequest updatedRequest = req("test");
            try {
                CitationLRUCache updatedCache = (CitationLRUCache) updatedRequest.getSearcher()
                        .getCache("citations-cache-from-references");
                assertEquals(11, updatedCache.get("b2"));
                compare("References resolve to the appended identifier", new int[]{11, 3, 4},
                        updatedCache.getReferences("b1"));
                compare("Previous searcher remains unchanged", new int[]{2, 3, 4},
                        preIncrementalCache.getReferences("b1"));
            } finally {
                updatedRequest.close();
            }
        } finally {
            initialRequest.close();
        }
    }


    private int[][][] getCache(CitationLRUCache cache) {
        int[][][] results = new int[cache.getCitationsIteratorSize()][2][];
        Iterator<int[][]> it = cache.getCitationGraph();

        int j = 0;
        while (it.hasNext()) {
            int[][] data = it.next();
            results[j] = data;
            j += 1;
        }
        return results;
    }

    private void compare(String msg, int[] exp, int[] res) {
        if (exp != null)
            Arrays.sort(exp);
        if (res != null)
            Arrays.sort(res);

        assertArrayEquals(msg, exp, res);
    }

    private void printCache(CitationLRUCache cache) {
        Iterator cci = cache.getCitationGraph();
        int ii = 0;
        while (cci.hasNext()) {
            int[][] dta = (int[][]) cci.next();
            System.out.println(ii + " refs: " + Arrays.toString(dta[0]) + " cits: " + Arrays.toString(dta[1]));
            ii++;
        }
    }


}


