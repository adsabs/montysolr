package org.apache.lucene.search;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.CorruptIndexException;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery.Builder;
import org.apache.lucene.util.BytesRefBuilder;
import org.apache.solr.legacy.LegacyNumericUtils;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.search.CitationCache;
import org.apache.solr.search.SolrIndexSearcher;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.*;
import java.util.Map.Entry;
import java.util.stream.Collectors;

@SuppressWarnings({"rawtypes", "unchecked"})
public class TestCitationsSearch extends MontySolrAbstractTestCase {

    private final boolean debug = false;
    private SolrQueryRequest tempReq;

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-citations-transformer.xml";

        configString = "solr/collection1/conf/citation-cache-solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }


    @Override
    public void setUp() throws Exception {
        if (debug) {
            // TODO: set the codec new File(TEMP_DIR,"index-citations")
        }
        super.setUp();
    }

    @Override
    public void tearDown() throws Exception {
        if (tempReq != null) {
            tempReq.close();
        }
        super.tearDown();
    }

    public HashMap<Integer, int[]> createRandomDocs(int start, int numDocs) throws IOException {
        Random randomSeed = new Random(42);

        int[] randData = new int[numDocs / 10];
        for (int i = 0; i < randData.length; i++) {
            randData[i] = Math.abs(randomSeed.nextInt(numDocs) - start);
        }


        int x = 0;
        int[][] randi = new int[numDocs - start][];
        for (int i = 0; i < numDocs - start; i++) {
            int howMany = randomSeed.nextInt(6);
            randi[i] = new int[howMany];
            for (int j = 0; j < howMany; j++) {
                if (x >= randData.length) {
                    x = 0;
                }
                randi[i][j] = randData[x++];
            }
        }

        HashMap<Integer, int[]> data = new HashMap<Integer, int[]>(randi.length);
        List<String> thisDoc = new ArrayList<String>();

        for (int k = 0; k < randi.length; k++) {
            thisDoc.clear();
            thisDoc.add("id");
            thisDoc.add(String.valueOf(k + start));
            thisDoc.add("bibcode");
            thisDoc.add("b" + (k + start));
            thisDoc.add("year");
            if (k % 2 == 0) {
                thisDoc.add("2000");
            } else {
                thisDoc.add("1995");
            }
            int[] row = new int[randi[k].length];

            x = 0;
            for (int v : randi[k]) {
                row[x] = v + start;
                thisDoc.add("reference");
                thisDoc.add("b" + (v + start));
                thisDoc.add("ireference");
                thisDoc.add(String.valueOf(v + start));
                x++;
            }
            assertU(adoc(thisDoc.toArray(new String[thisDoc.size()])));
            data.put(k + start, row);
            if (debug) System.out.println(thisDoc);
        }


        if (debug) System.out.println("Created random docs: " + start + " - " + numDocs);
        return data;
    }

    @Test
    public void testCitationCacheWrappersMatchIndex() throws Exception {
        SolrIndexSearcher searcher = createCitationTestSearcher();

        final CitationCache cache = (CitationCache) searcher.getCache("citations-cache-from-references");
        assert cache != null;

        @SuppressWarnings("rawtypes")
        SolrCacheWrapper citationsWrapper = new SolrCacheWrapper.CitationsCache(cache);

        @SuppressWarnings("rawtypes")
        SolrCacheWrapper referencesWrapper = new SolrCacheWrapper.ReferencesCache(cache);

        HashMap<Integer, int[]> references = reconstructCitationCache(searcher);
        HashMap<Integer, int[]> citations = invert(references);

        for (Entry<Integer, int[]> es : references.entrySet()) {
            int docid = es.getKey();
            int[] docids = es.getValue();
            for (int reference : docids) {
                List<Integer> a = Arrays.stream(citations.get(reference)).boxed().collect(Collectors.toList());
                List<Integer> b = Arrays.stream(citationsWrapper.getLuceneDocIds(reference)).boxed().collect(Collectors.toList());
                assertTrue(a.contains(docid));
                assertTrue(b.contains(docid));
                assertEquals(a, b);
            }
        }

        for (Entry<Integer, int[]> es : citations.entrySet()) {
            int docid = es.getKey();
            int[] docids = es.getValue();
            for (int reference : docids) {
                List<Integer> a = Arrays.stream(references.get(reference)).boxed().collect(Collectors.toList());
                List<Integer> b = Arrays.stream(referencesWrapper.getLuceneDocIds(reference)).boxed().collect(Collectors.toList());
                Collections.sort(a);
                Collections.sort(b);
                assertTrue(a.contains(docid));
                assertTrue(b.contains(docid));
                assertEquals(docid + " produced diff cache results", a, b);
            }
        }
    }

    @Test
    public void testCitesCollectorsMatchReferences() throws Exception {
        int maxHits = 1000;
        int maxHitsFound = Float.valueOf(maxHits * 0.3f).intValue();
        SolrIndexSearcher searcher = createCitationTestSearcher();

        final CitationCache cache =
                (CitationCache) searcher.getCache("citations-cache-from-references");
        assert cache != null;

        @SuppressWarnings("rawtypes")
        SolrCacheWrapper referencesWrapper = new SolrCacheWrapper.ReferencesCache(cache);
        HashMap<Integer, int[]> references = reconstructCitationCache(searcher);

        SecondOrderCollectorCites coll =
                new SecondOrderCollectorCites(referencesWrapper, new String[] {"reference"});
        coll.searcherInitialization(searcher, null);
        searcher.search(new SecondOrderQuery(new MatchAllDocsQuery(), coll), 10);

        for (Integer i = 0; i < maxHits; i++) {
            BytesRefBuilder br = numericId(i);
            ScoreDoc[] doc = searcher.search(new TermQuery(new Term("id", br.get().utf8ToString())), 1000).scoreDocs;

            if (doc.length == 0) continue;

            int docid = doc[0].doc;
            if (debug)
                System.out.println(i + " cites : " + join(references.get(docid)) + " -> " + join(referencesWrapper.getLuceneDocIds(docid)));

            ScoreDoc[] hits =
                    searcher.search(
                                    new SecondOrderQuery(
                                            new TermQuery(new Term("id", br.get().utf8ToString())),
                                            new SecondOrderCollectorCites(
                                                    referencesWrapper, new String[] {"reference"})),
                                    maxHitsFound)
                            .scoreDocs;
            hitsEquals(docid, references, hits);

            hits =
                    searcher.search(
                                    new SecondOrderQuery(
                                            new TermQuery(new Term("id", br.get().utf8ToString())),
                                            new SecondOrderCollectorCitesRAM(referencesWrapper),
                                            false),
                                    maxHitsFound)
                            .scoreDocs;
            hitsEquals(docid, references, hits);
        }
    }

    @Test
    public void testCitedByCollectorMatchesCitations() throws Exception {
        int maxHits = 1000;
        int maxHitsFound = Float.valueOf(maxHits * 0.3f).intValue();
        SolrIndexSearcher searcher = createCitationTestSearcher();

        final CitationCache cache =
                (CitationCache) searcher.getCache("citations-cache-from-references");
        assert cache != null;

        @SuppressWarnings("rawtypes")
        SolrCacheWrapper citationsWrapper = new SolrCacheWrapper.CitationsCache(cache);
        HashMap<Integer, int[]> references = reconstructCitationCache(searcher);
        HashMap<Integer, int[]> citations = invert(references);

        for (Integer i = 0; i < maxHits; i++) {
            BytesRefBuilder br = numericId(i);
            ScoreDoc[] doc =
                    searcher.search(new TermQuery(new Term("id", br.get().utf8ToString())), 1000)
                            .scoreDocs;

            if (doc.length == 0) continue;

            int docid = doc[0].doc;
            if (debug)
                System.out.println(i + " cited-by : " + join(citations.get(docid)) + " -> " + join(citationsWrapper.getLuceneDocIds(docid)));

            ScoreDoc[] hits =
                    searcher.search(
                                    new SecondOrderQuery(
                                            new TermQuery(new Term("id", br.get().utf8ToString())),
                                            new SecondOrderCollectorCitedBy(citationsWrapper),
                                            false),
                                    maxHitsFound)
                            .scoreDocs;
            hitsEquals(docid, citations, hits);
        }
    }

    @Test
    public void testCitedByQueryMatchesReferenceAndYearQuery() throws Exception {
        int maxHits = 1000;
        int maxHitsFound = Float.valueOf(maxHits * 0.3f).intValue();
        SolrIndexSearcher searcher = createCitationTestSearcher();

        final CitationCache cache =
                (CitationCache) searcher.getCache("citations-cache-from-references");
        assert cache != null;

        @SuppressWarnings("rawtypes")
        SolrCacheWrapper citationsWrapper = new SolrCacheWrapper.CitationsCache(cache);

        for (Integer i = 0; i < maxHits; i++) {
            BytesRefBuilder br = numericId(i);
            ScoreDoc[] doc =
                    searcher.search(new TermQuery(new Term("id", br.get().utf8ToString())), 1000)
                            .scoreDocs;

            if (doc.length == 0) continue;

            Document document = searcher.getIndexReader().document(doc[0].doc);
            assertEquals("Not found : " + i, 1, doc.length);

            Builder builder = new BooleanQuery.Builder();
            builder.add(new BooleanClause(new TermQuery(new Term("reference", document.get("bibcode"))), Occur.MUST));
            builder.add(new BooleanClause(new TermQuery(new Term("year", "1995")), Occur.MUST));
            Query expected = builder.build();

            builder = new BooleanQuery.Builder();
            builder.add(
                    new BooleanClause(
                            new SecondOrderQuery(
                                    new TermQuery(new Term("id", br.get().utf8ToString())),
                                    new SecondOrderCollectorCitedBy(citationsWrapper),
                                    false),
                            Occur.MUST));
            builder.add(new BooleanClause(new TermQuery(new Term("year", "1995")), Occur.MUST));
            Query seeked = builder.build();

            ScoreDoc[] hitsA = searcher.search(expected, maxHitsFound).scoreDocs;
            ScoreDoc[] hitsB = searcher.search(seeked, maxHitsFound).scoreDocs;

            if (debug) {
                System.out.print("hitsA: ");
                prn(hitsA);
                System.out.print("hitsB: ");
                prn(hitsB);
            }
            assertScoreDocsEqual(hitsA, hitsB);
        }
    }

    private SolrIndexSearcher createCitationTestSearcher() throws Exception {
        int maxHits = 1000;
        createRandomDocs(0, Float.valueOf(maxHits * 0.4f).intValue());
        assertU(commit("waitSearcher", "true"));

        createRandomDocs(
                Float.valueOf(maxHits * 0.3f).intValue(), Float.valueOf(maxHits * 0.7f).intValue());
        assertU(commit("waitSearcher", "true"));

        createRandomDocs(
                Float.valueOf(maxHits * 0.71f).intValue(),
                Float.valueOf(maxHits * 1.0f).intValue());
        assertU(commit("waitSearcher", "true"));

        createRandomDocs(0, Float.valueOf(maxHits * 0.2f).intValue());
        assertU(commit("waitSearcher", "true"));

        tempReq = req("test");
        return tempReq.getSearcher();
    }

    private BytesRefBuilder numericId(int id) {
        BytesRefBuilder br = new BytesRefBuilder();
        LegacyNumericUtils.intToPrefixCoded(id, 0, br);
        return br;
    }

    private void assertScoreDocsEqual(ScoreDoc[] a, ScoreDoc[] b) {
        ArrayList<Integer> hitsA = new ArrayList<Integer>();
        ArrayList<Integer> hitsB = new ArrayList<Integer>();
        for (ScoreDoc d : a) {
            hitsA.add(d.doc);
        }
        for (ScoreDoc d : b) {
            hitsB.add(d.doc);
        }
        assertEquals(hitsA, hitsB);
    }

    private void prn(ScoreDoc[] hits) {
        for (ScoreDoc doc : hits) {
            System.out.print(doc);
            System.out.print(", ");
        }
        System.out.println();
    }

    private String join(int[] l) {
        if (l == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int s : l) {
            if (sb.length() > 0) sb.append(",");
            sb.append(s);
        }
        return sb.toString();
    }


    private HashMap<Integer, int[]> reconstructCitationCache(SolrIndexSearcher searcher)
            throws IOException {
        Map<String, Integer> bibcodeToDocid = new HashMap<String, Integer>();
        Map<String, String[]> references = new HashMap<String, String[]>();

        searcher.search(new MatchAllDocsQuery(), new SimpleCollector() {

            private LeafReaderContext context;

            @Override
            public ScoreMode scoreMode() {
                return ScoreMode.COMPLETE_NO_SCORES;
            }

            @Override
            protected void doSetNextReader(LeafReaderContext context) throws IOException {
                this.context = context;
            }

            @Override
            public void collect(int doc) throws IOException {
                Document d = searcher.doc(doc + this.context.docBase);
                bibcodeToDocid.put(d.get("bibcode"), doc + this.context.docBase);
                references.put(d.get("bibcode"), d.getValues("reference"));
            }
        });
        HashMap<Integer, int[]> out = new HashMap<Integer, int[]>();
        for (Entry<String, String[]> es : references.entrySet()) {
            int docid = bibcodeToDocid.get(es.getKey());
            Set<Integer> docids = new HashSet<Integer>();
            String[] refs = es.getValue();
            for (int i = 0; i < refs.length; i++) {
                if (bibcodeToDocid.get(refs[i]) == null)
                    continue;
                docids.add(bibcodeToDocid.get(refs[i]));
            }
            out.put(docid, Arrays.stream(docids.toArray(new Integer[docids.size()])).mapToInt(Integer::intValue).toArray());
        }
        return out;
    }


    private HashMap<Integer, int[]> invert(HashMap<Integer, int[]> cites) {
        HashMap<Integer, List<Integer>> result = new HashMap<Integer, List<Integer>>(cites.size());
        for (Entry<Integer, int[]> e : cites.entrySet()) {
            for (int paperId : e.getValue()) {
                if (!result.containsKey(paperId)) {
                    result.put(paperId, new ArrayList<Integer>());
                }
                result.get(paperId).add(e.getKey());
            }
        }
        HashMap<Integer, int[]> out = new HashMap<Integer, int[]>();
        for (Entry<Integer, List<Integer>> e : result.entrySet()) {
            List<Integer> list = e.getValue();
            int[] ret = new int[list.size()];
            for (int i = 0; i < ret.length; i++)
                ret[i] = list.get(i);
            out.put(e.getKey(), ret);
        }
        return out;
    }

    private boolean hitsEquals(int docid, HashMap<Integer, int[]> cache, ScoreDoc[] hits) throws IOException {
        int[] links = cache.get(docid);

        ArrayList<Integer> result = new ArrayList<Integer>();
        for (ScoreDoc d : hits) {
            result.add(d.doc);
        }
        ArrayList<Integer> expected = new ArrayList<Integer>();
        if (links != null) {
            for (int r : links) {
                expected.add(r);
            }
        }
        Collections.sort(expected);
        Collections.sort(result);


        assertEquals(docid + " differs", expected, result);
        return true;
    }


    // Uniquely for Junit 3
    public static junit.framework.Test suite() {
        return new junit.framework.JUnit4TestAdapter(TestCitationsSearch.class);
    }
}