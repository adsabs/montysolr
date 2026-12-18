package org.apache.solr.search;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryParser;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointRangeQueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.queries.spans.SpanPositionRangeQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SynonymQuery;
import org.apache.lucene.search.spans.SpanNegativeIndexRangeQuery;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.query.SolrRangeQuery;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.schema.SchemaField;
import org.apache.solr.schema.StrField;
import org.apache.solr.util.RefCounted;
import org.junit.BeforeClass;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class TestAlignedFieldQuery extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path originalSchema =
                Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        Path originalConfig =
                Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "solrconfig.xml")).toURI());
        Path fixture = createTempDir();
        Path testSchema = fixture.resolve("schema.xml");
        Path testConfig = fixture.resolve("solrconfig.xml");
        Files.writeString(
                testConfig,
                Files.readString(originalConfig)
                        .replace(
                                "</config>",
                                """
                <queryParser name="slotfields" class="%s"/>
                <queryParser name="slotrange" class="%s"/>
                <queryParser name="slotmultiphrase" class="%s"/>
                <queryParser name="slotsynonym" class="%s"/>
                </config>
                """
                                        .formatted(
                                                TwoFieldQueryPlugin.class.getName(),
                                                SlotRangeQueryPlugin.class.getName(),
                                                MultiPhraseSlotQueryPlugin.class.getName(),
                                                SynonymSlotQueryPlugin.class.getName())));
        Files.writeString(
                testSchema,
                Files.readString(originalSchema)
                        .replaceAll(
                                "<field name=\"doi\"\\s+[^>]*/>",
                                """
                        <field name="doi" type="prefixed_doi" indexed="false" stored="true"
                            multiValued="true" docValues="true"/>
                        """)
                        .replace(
                                "</types>",
                                """
                        <fieldType name="preanalyzed" class="solr.PreAnalyzedField"/>
                        <fieldType name="prefixed_doi" class="%s"/>
                        <fieldType name="payload_text" class="solr.TextField">
                            <analyzer type="index">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.DelimitedPayloadTokenFilterFactory" encoder="integer"/>
                            </analyzer>
                            <analyzer type="query"><tokenizer class="solr.WhitespaceTokenizerFactory"/></analyzer>
                        </fieldType>
                        </types>
                        """
                                        .formatted(PrefixedDoiField.class.getName()))
                        .replace(
                                "</fields>",
                                """
                        <field name="slot_numbers" type="int" indexed="false" stored="true"
                            multiValued="true" docValues="true"/>
                        <field name="slot_indexed_numbers" type="int" indexed="true" stored="true"
                            multiValued="true" docValues="true"/>
                        <field name="slot_labels" type="string" indexed="false" stored="true"
                            multiValued="true" docValues="true"/>
                        <field name="slot_longs" type="long" indexed="true" stored="true" multiValued="true"/>
                        <field name="slot_doubles" type="double" indexed="false" stored="true"
                            multiValued="true" docValues="true"/>
                        <field name="slot_dates" type="date" indexed="false" stored="true"
                            multiValued="true" docValues="true"/>
                        <field name="slot_payloads" type="payload_text" indexed="true" stored="true"
                            multiValued="true"/>
                        <field name="slot_preanalyzed" type="preanalyzed" indexed="true" stored="true"
                            multiValued="true"/>
                        <field name="slot_stored_only" type="string" indexed="false" stored="true"
                            multiValued="true" docValues="false"/>
                        <field name="slot_stored_text" type="payload_text" indexed="false" stored="true"
                            multiValued="true" docValues="false"/>
                        </fields>
                        """));
        SolrTestSetup.initCore(testConfig.toString(), testSchema.toString());
    }

    public void testSameAuthorAffiliationSlot() throws Exception {
        try {
            assertU(delQ("*:*"));
            assertU(adoc("id", "6001", "bibcode", "b6001", "title", "exoplanet",
                    "author", "Alice, A", "author", "Bob, B",
                    "aff", "NASA Research Center", "aff", "ESA"));
            assertU(adoc("id", "6002", "bibcode", "b6002",
                    "author", "Alice, A", "author", "Bob, B",
                    "aff", "ESA Research", "aff", "NASA"));
            assertU(commit("waitSearcher", "true"));

            Query reusableQuery = parseQuery("same(author:Alice, aff:NASA)");
            Query phraseQuery = parseQuery("same(author:Alice, aff:\"NASA Research Center\")");
            Query multiPhraseQuery = parseQuery("same(author:Alice, aff:\"NASA Research-Center\")");
            Query groupedRangeQuery =
                    parseQuery("same((aff:[nasa TO nasz] AND aff:NASA), author:Alice)");
            Query groupedPhraseQuery =
                    parseQuery("same((aff:\"NASA Research Center\" AND aff:NASA), author:Alice)");
            Query zeroBoostQuery = parseQuery("same(author:Alice^0, aff:NASA)");
            Query requestBoostQuery = parseQuery("same(author:Alice, aff:NASA)", "boost", "1");
            Query requestBqQuery = parseQuery("same(author:Alice, aff:NASA)",
                    "bq", "{!term f=title}exoplanet", "bf", "1");
            Query unmatchedAuthorQuery = parseQuery("same(author:NoSuchAuthor, aff:NASA)");

            RefCounted<SolrIndexSearcher> firstSearcher = h.getCore().getSearcher();
            try {
                assertSameSlotHits(firstSearcher.get(), reusableQuery);
                assertSameSlotHits(firstSearcher.get(), phraseQuery);
                assertSameSlotHits(firstSearcher.get(), multiPhraseQuery);
                assertSameSlotHits(firstSearcher.get(), groupedRangeQuery);
                assertSameSlotHits(firstSearcher.get(), groupedPhraseQuery);
                assertSameSlotHits(firstSearcher.get(), zeroBoostQuery);
                assertSameSlotHits(firstSearcher.get(), requestBoostQuery);
                assertSameSlotHits(firstSearcher.get(), requestBqQuery);
                assertEquals(0L, firstSearcher.get().search(unmatchedAuthorQuery, 10).totalHits.value);
                assertTrue(firstSearcher.get().search(requestBqQuery, 10).scoreDocs[0].score
                        > firstSearcher.get().search(reusableQuery, 10).scoreDocs[0].score);
            } finally {
                firstSearcher.decref();
            }

            assertU(adoc("id", "6003", "bibcode", "b6003",
                    "author", "Alice, A", "author", "Bob, B", "author", "Carol, C",
                    "aff", "ESA", "aff", "NASA", "aff", "-"));
            assertU(commit("waitSearcher", "true"));
            Query negativeOnlyQuery = parseQuery("same(author:Alice, -aff:ESA)");
            SolrQueryRequest negativeRequest = req(
                    "defType", "aqp",
                    "q", "same((author:Alice AND -author:Bob), (aff:NASA AND -aff:ESA))");
            Query nestedNegativeQuery;
            try {
                nestedNegativeQuery = getParser(negativeRequest).getQuery();
            } finally {
                negativeRequest.close();
            }
            RefCounted<SolrIndexSearcher> secondSearcher = h.getCore().getSearcher();
            try {
                assertSameSlotHits(secondSearcher.get(), reusableQuery);
                assertSameSlotHits(secondSearcher.get(), nestedNegativeQuery);
                assertSameSlotHits(secondSearcher.get(), negativeOnlyQuery);
            } finally {
                secondSearcher.decref();
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameSlopAcrossStoredFieldTypes() throws Exception {
        try {
            assertU(adoc("id", "6101", "bibcode", "b6101", "title", "rotation profile interferometry",
                    "keyword_facet", "Target", "slot_indexed_numbers", "42", "slot_numbers", "42", "slot_numbers", "9",
                    "slot_labels", "Target", "slot_labels", "Other", "slot_longs", "4294967297",
                    "slot_doubles", "16777217.25", "slot_dates", "2020-10-01T12:00:00Z",
                    "slot_payloads", "indicator|7"));
            assertU(adoc("id", "6102", "bibcode", "b6102", "title", "interferometry",
                    "keyword_facet", "Other", "keyword_facet", "Target",
                    "slot_indexed_numbers", "9", "slot_indexed_numbers", "42", "slot_numbers", "9", "slot_numbers", "42",
                    "slot_labels", "Other", "slot_labels", "Target", "slot_longs", "1",
                    "slot_doubles", "16777218.0", "slot_dates", "2020-10-02T12:00:00Z",
                    "slot_payloads", "indicator|8"));
            assertU(adoc("id", "6103", "bibcode", "b6103", "title", "rotation",
                    "title", "profile interferometry", "keyword_facet", "Target", "slot_indexed_numbers", "42"));
            assertU(adoc("id", "6104", "bibcode", "b6104", "title", "filler", "title", "interferometry",
                    "keyword_facet", "Other", "keyword_facet", "-", "keyword_facet", "Other",
                    "keyword_facet", "Target", "slot_indexed_numbers", "9", "slot_indexed_numbers", "9", "slot_indexed_numbers", "9", "slot_indexed_numbers", "42"));
            assertU(adoc("id", "6105", "bibcode", "b6105", "title", "interferometry", "keyword_facet", "target"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds("same(title:interferometry, keyword_facet:Target)", "6101");
            assertSameIds("same(title:interferometry, keyword_facet:Target, 0)", "6101");
            assertSameIds("same(title:interferometry, keyword_facet:Target, 1)", "6101", "6102", "6103");
            assertSameIds("same(keyword_facet:Target, title:interferometry, 1)", "6101", "6102", "6103");
            assertSameIds("same(title:interferometry, keyword_facet:Target, 2)", "6101", "6102", "6103", "6104");
            assertSameIds("same(title:interferometry, keyword_facet:Target, 2147483647)",
                    "6101", "6102", "6103", "6104");
            assertSameIds("same(title:interferometry, slot_indexed_numbers:42)", "6101");
            assertSameIds("same(title:interferometry, slot_indexed_numbers:[40 TO 43], 1)", "6101", "6102", "6103");
            assertSameIds("same(title:interferometry, slot_numbers:42)", "6101");
            assertSameIds("same(title:interferometry, slot_numbers:[40 TO 43], 1)", "6101", "6102");
            assertSameIds("same(title:interferometry, slot_numbers:[42 TO *])", "6101");
            assertSameIds("same(title:interferometry, slot_numbers:[* TO 9])", "6102");
            assertSameIds("same(title:interferometry, slot_numbers:*)", "6101", "6102");
            assertSameIds("same(title:interferometry, slot_labels:Target)", "6101");
            assertSameIds("same(title:interferometry, slot_labels:[T TO *])", "6101");
            assertSameIds("same(title:interferometry, slot_labels:Tar*)", "6101");
            assertSameIds("same(title:interferometry, slot_longs:4294967297)", "6101");
            assertSameIds("same(title:interferometry, slot_doubles:16777217.25)", "6101");
            assertSameIds(req("defType", "aqp", "q", "id:610*", "sort", "id asc", "aqp.dateFields", "slot_dates",
                    "fq", "same(title:interferometry, slot_dates:[\"2020-10-01T00:00:00\" TO \"2020-10-02T00:00:00\"])"),
                    "6101");
            assertSameIds("same(title:interferometry, slot_dates:[* TO *])", "6101", "6102");
            assertSameIds("same(title:rotation, title:interferometry)", "6101");
            assertSameIds("same(title:rotation, title:interferometry, 1)", "6101", "6103");
            assertSameIds("same(title:(rotation NEAR2 profile), keyword_facet:Target, 1)", "6101");
            assertSameIds("same(constant(pos(title:interferometry,-1)), keyword_facet:Target)", "6101");
            assertSameIds("same(title:interferometry, raw({!payload_check f=slot_payloads payloads=7}indicator))",
                    "6101");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testScoredAlignedHitsUseGlobalDocIdsAcrossReaderLeaves() throws Exception {
        var schema = h.getCore().getLatestSchema();
        Query aligned =
                new BoostQuery(
                        new AlignedFieldQuery(
                                new TermQuery(new Term("title", "needle")),
                                new TermQuery(new Term("keyword_facet", "signal")),
                                schema.getField("title"),
                                schema.getField("keyword_facet"),
                                0),
                        2.75f);

        try (var directory = new ByteBuffersDirectory();
                var analyzer = new KeywordAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            addAlignedLuceneDocument(
                    writer,
                    "cross-slot-first",
                    new String[] {"needle", "pad"},
                    new String[] {"pad", "signal"});
            addAlignedLuceneDocument(
                    writer,
                    "match-first-leaf",
                    new String[] {"pad", "needle"},
                    new String[] {"pad", "signal"});
            writer.commit();

            addAlignedLuceneDocument(
                    writer,
                    "cross-slot-middle",
                    new String[] {"needle", "pad"},
                    new String[] {"pad", "signal"});
            addAlignedLuceneDocument(
                    writer,
                    "right-list-exhausted",
                    new String[] {"needle", "pad", "pad"},
                    new String[] {"pad", "signal"});
            addAlignedLuceneDocument(
                    writer,
                    "match-middle-leaf",
                    new String[] {"needle", "pad"},
                    new String[] {"signal", "pad"});
            writer.commit();

            addAlignedLuceneDocument(
                    writer,
                    "match-last-leaf",
                    new String[] {"pad", "needle"},
                    new String[] {"pad", "signal"});
            addAlignedLuceneDocument(
                    writer,
                    "cross-slot-last",
                    new String[] {"needle", "pad"},
                    new String[] {"pad", "signal"});
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(3, reader.leaves().size());
                var searcher = new IndexSearcher(reader);
                Set<String> actual = new HashSet<>();
                for (var hit : searcher.search(aligned, 10).scoreDocs) {
                    actual.add(searcher.storedFields().document(hit.doc).get("id"));
                    assertEquals(2.75f, hit.score, 0f);
                }

                assertEquals(
                        Set.of("match-first-leaf", "match-middle-leaf", "match-last-leaf"), actual);
                assertEquals(actual.size(), searcher.count(aligned));
            }
        }
    }

    public void testTopTermsAndSpanCandidatesPreserveMatchesAcrossReaderLeaves() throws Exception {
        var schema = h.getCore().getLatestSchema();
        var titleField = schema.getField("title");
        var rightField = schema.getField("keyword_facet");
        PrefixQuery prefix = new PrefixQuery(new Term("title", "variant"));
        prefix.setRewriteMethod(new MultiTermQuery.TopTermsScoringBooleanQueryRewrite(1));
        Query aligned =
                new BoostQuery(
                        new AlignedFieldQuery(
                                prefix,
                                new TermQuery(new Term("keyword_facet", "signal")),
                                titleField,
                                rightField,
                                0),
                        1.75f);
        SpanQuery lastStoredValue =
                new SpanNegativeIndexRangeQuery(
                        new SpanTermQuery(new Term("title", "variantz")),
                        "title",
                        -1,
                        -1,
                        titleField.getType().getIndexAnalyzer());
        Query spanAligned =
                new AlignedFieldQuery(
                        lastStoredValue,
                        new TermQuery(new Term("keyword_facet", "signal")),
                        titleField,
                        rightField,
                        0);
        var analyzer = titleField.getType().getIndexAnalyzer();

        try (var directory = new ByteBuffersDirectory();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            addAlignedTextLuceneDocument(
                    writer,
                    "first-target",
                    new String[] {"variantz", "padding"},
                    new String[] {"signal"});
            writer.commit();

            for (int i = 0; i < 4; i++) {
                addAlignedTextLuceneDocument(
                        writer,
                        "rewrite-decoy-" + i,
                        new String[] {"varianta"},
                        new String[] {"unrelated"});
            }
            addAlignedTextLuceneDocument(
                    writer,
                    "cross-slot-target",
                    new String[] {"variantz", "padding"},
                    new String[] {"padding", "signal"});
            writer.commit();

            addAlignedTextLuceneDocument(
                    writer,
                    "last-target",
                    new String[] {"variantz", "padding"},
                    new String[] {"signal"});
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(3, reader.leaves().size());
                var searcher = new IndexSearcher(reader);
                Set<String> actual = new HashSet<>();
                for (var hit : searcher.search(aligned, 10).scoreDocs) {
                    actual.add(searcher.storedFields().document(hit.doc).get("id"));
                    assertEquals(1.75f, hit.score, 0f);
                }

                assertEquals(Set.of("first-target", "last-target"), actual);
                assertEquals(actual.size(), searcher.count(aligned));

                Set<String> spanActual = new HashSet<>();
                for (var hit : searcher.search(spanAligned, 10).scoreDocs) {
                    spanActual.add(searcher.storedFields().document(hit.doc).get("id"));
                }
                assertEquals(Set.of("first-target", "last-target"), spanActual);
                assertEquals(spanActual.size(), searcher.count(spanAligned));
            }
        }
    }

    public void testTopTermsCandidateDoesNotDropAStoredValueHit() throws Exception {
        var schema = h.getCore().getLatestSchema();
        var titleField = schema.getField("title");
        var rightField = schema.getField("keyword_facet");
        PrefixQuery prefix = new PrefixQuery(new Term("title", "variant"));
        prefix.setRewriteMethod(new MultiTermQuery.TopTermsScoringBooleanQueryRewrite(1));
        Query aligned =
                new AlignedFieldQuery(
                        prefix,
                        new TermQuery(new Term("keyword_facet", "signal")),
                        titleField,
                        rightField,
                        0);
        var analyzer = titleField.getType().getIndexAnalyzer();

        try (var directory = new ByteBuffersDirectory();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            addAlignedTextLuceneDocument(
                    writer,
                    "top-term-decoy-1",
                    new String[] {"varianta"},
                    new String[] {"unrelated"});
            addAlignedTextLuceneDocument(
                    writer,
                    "top-term-decoy-2",
                    new String[] {"varianta"},
                    new String[] {"unrelated"});
            addAlignedTextLuceneDocument(
                    writer, "top-term-target", new String[] {"variantz"}, new String[] {"signal"});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                Set<String> actual = new HashSet<>();
                for (var hit : searcher.search(aligned, 10).scoreDocs) {
                    actual.add(searcher.storedFields().document(hit.doc).get("id"));
                }

                assertEquals(Set.of("top-term-target"), actual);
                assertEquals(actual.size(), searcher.count(aligned));
            }
        }
    }

    public void testSpanCandidateIsWidenedBeforePerValuePositionMatching() throws Exception {
        try {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
            assertU(
                    adoc(
                            "id",
                            "6431",
                            "bibcode",
                            "span-candidate-last-slot",
                            "title",
                            "padding",
                            "title",
                            "needle",
                            "keyword_facet",
                            "padding",
                            "keyword_facet",
                            "signal"));
            assertU(
                    adoc(
                            "id",
                            "6432",
                            "bibcode",
                            "span-candidate-cross-slot",
                            "title",
                            "needle",
                            "title",
                            "padding",
                            "keyword_facet",
                            "padding",
                            "keyword_facet",
                            "signal"));
            assertU(commit("waitSearcher", "true"));

            SchemaField titleField = h.getCore().getLatestSchema().getField("title");
            SchemaField keywordField = h.getCore().getLatestSchema().getField("keyword_facet");
            SpanQuery firstPositionOnly =
                    new SpanPositionRangeQuery(
                            new SpanTermQuery(new Term("title", "needle")), 0, 1);
            Query aligned =
                    new AlignedFieldQuery(
                            firstPositionOnly,
                            new TermQuery(new Term("keyword_facet", "signal")),
                            titleField,
                            keywordField,
                            0);

            try (SolrQueryRequest request = req("q.op", "AND")) {
                assertEquals(Set.of("6431"), matchingIds(request, aligned));
                Query boostedAligned =
                        new AlignedFieldQuery(
                                new BoostQuery(firstPositionOnly, 1.5f),
                                new TermQuery(new Term("keyword_facet", "signal")),
                                titleField,
                                keywordField,
                                0);
                assertEquals(Set.of("6431"), matchingIds(request, boostedAligned));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSpanSlotMatcherReconstructsStoredFieldValues() throws Exception {
        var schema = h.getCore().getLatestSchema();
        var leftField = schema.getField("slot_payloads");
        var rightField = schema.getField("keyword_facet");
        SpanQuery lastSlotValue =
                new SpanNegativeIndexRangeQuery(
                        new SpanTermQuery(new Term("slot_payloads", "indicator")),
                        "slot_payloads",
                        -1,
                        -1,
                        leftField.getType().getIndexAnalyzer());
        Query aligned =
                new AlignedFieldQuery(
                        lastSlotValue,
                        new TermQuery(new Term("keyword_facet", "signal")),
                        leftField,
                        rightField,
                        0);

        try {
            assertU(
                    adoc(
                            "id",
                            "6421",
                            "bibcode",
                            "stored-slot-span-hit",
                            "slot_payloads",
                            "padding",
                            "slot_payloads",
                            "indicator|7",
                            "keyword_facet",
                            "noise",
                            "keyword_facet",
                            "signal"));
            assertU(
                    adoc(
                            "id",
                            "6422",
                            "bibcode",
                            "stored-slot-span-crossed",
                            "slot_payloads",
                            "indicator|7",
                            "slot_payloads",
                            "padding",
                            "keyword_facet",
                            "noise",
                            "keyword_facet",
                            "signal"));
            assertU(commit("waitSearcher", "true"));

            RefCounted<SolrIndexSearcher> searcher = h.getCore().getSearcher();
            try {
                TopDocs hits = searcher.get().search(aligned, 10);
                assertEquals(1L, hits.totalHits.value);
                assertEquals("6421", searcher.get().doc(hits.scoreDocs[0].doc).get("id"));
                assertEquals(1L, searcher.get().count(aligned));
            } finally {
                searcher.decref();
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testAlignedSpanCanAnalyzeStoredTextThatWasNotIndexed() throws Exception {
        var schema = h.getCore().getLatestSchema();
        var storedText = schema.getField("slot_stored_text");
        var label = schema.getField("keyword_facet");
        var slotStartsWithQuasar =
                new SpanPositionRangeQuery(
                        new SpanTermQuery(new Term(storedText.getName(), "quasar")), 0, 1);
        var aligned =
                new AlignedFieldQuery(
                        slotStartsWithQuasar,
                        new TermQuery(new Term(label.getName(), "signal")),
                        storedText,
                        label,
                        0);

        try {
            assertU(
                    adoc(
                            "id",
                            "6441",
                            "bibcode",
                            "stored-text-aligned",
                            storedText.getName(),
                            "noise",
                            storedText.getName(),
                            "quasar spectrum",
                            label.getName(),
                            "padding",
                            label.getName(),
                            "signal"));
            assertU(
                    adoc(
                            "id",
                            "6442",
                            "bibcode",
                            "stored-text-crossed",
                            storedText.getName(),
                            "quasar spectrum",
                            storedText.getName(),
                            "noise",
                            label.getName(),
                            "padding",
                            label.getName(),
                            "signal"));
            assertU(
                    adoc(
                            "id",
                            "6443",
                            "bibcode",
                            "stored-text-late-position",
                            storedText.getName(),
                            "noise",
                            storedText.getName(),
                            "faint quasar",
                            label.getName(),
                            "padding",
                            label.getName(),
                            "signal"));
            assertU(commit("waitSearcher", "true"));

            try (var request = req()) {
                // Programmatic callers can search this stored value in the slot index,
                // independently of the main index's term dictionary.
                assertEquals(Set.of("6441"), matchingIds(request, aligned));
                assertEquals(
                        0,
                        request.getSearcher()
                                .count(new TermQuery(new Term(storedText.getName(), "quasar"))));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testAlignedFilterCacheKeysSpreadCorrelatedOperandBoostsAcrossHashes() {
        var schema = h.getCore().getLatestSchema();
        var title = schema.getField("title");
        var keyword = schema.getField("keyword_facet");
        var leftTerm = new TermQuery(new Term(title.getName(), "needle"));
        var rightTerm = new TermQuery(new Term(keyword.getName(), "signal"));
        var hashes = new HashSet<Integer>();

        int unitBoost = Float.floatToIntBits(1f);
        for (int step = 0; step < 32; step++) {
            var left = new BoostQuery(leftTerm, Float.intBitsToFloat(unitBoost + step));
            var right = new BoostQuery(rightTerm, Float.intBitsToFloat(unitBoost + 31 * step));
            hashes.add(new AlignedFieldQuery(left, right, title, keyword, 0).hashCode());
        }

        assertEquals(
                "nearby correlated boosts should not concentrate this whole filter family in one bucket",
                32,
                hashes.size());
    }

    public void testAlignedFilterCacheKeysSpreadCorrespondinglyNamedFieldsAcrossHashes() {
        var template = h.getCore().getLatestSchema().getField("slot_labels");
        var presentSlot = new MatchAllDocsQuery();
        var hashes = new HashSet<Integer>();
        for (char suffix = 'a'; suffix <= 'z'; suffix++) {
            var left = new SchemaField(template, "left_slot_" + suffix);
            var right = new SchemaField(template, "right_slot_" + suffix + "_");
            hashes.add(new AlignedFieldQuery(presentSlot, presentSlot, left, right, 0).hashCode());
        }

        assertEquals(
                "renaming both sides of a slot filter should not collapse all its cache keys",
                26,
                hashes.size());
    }

    public void testStringRepresentationDistinguishesZeroSlopFromAWindow() {
        var schema = h.getCore().getLatestSchema();
        Query left = new TermQuery(new Term("title", "needle"));
        Query right = new TermQuery(new Term("keyword_facet", "signal"));

        assertEquals(
                "same(title:needle, keyword_facet:signal)",
                new AlignedFieldQuery(
                                left,
                                right,
                                schema.getField("title"),
                                schema.getField("keyword_facet"),
                                0)
                        .toString(""));
        assertEquals(
                "same(title:needle, keyword_facet:signal, 1)",
                new AlignedFieldQuery(
                                left,
                                right,
                                schema.getField("title"),
                                schema.getField("keyword_facet"),
                                1)
                        .toString(""));
    }

    public void testIndexedStringRangeUsesTheTermRangeBuilderAndStoredOrdinals() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6161",
                            "bibcode",
                            "indexed-range-aligned",
                            "title",
                            "interferometry",
                            "title",
                            "rotation",
                            "keyword_facet",
                            "Alpha",
                            "keyword_facet",
                            "Zulu"));
            assertU(
                    adoc(
                            "id",
                            "6162",
                            "bibcode",
                            "indexed-range-cross-slot",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "keyword_facet",
                            "Alpha",
                            "keyword_facet",
                            "Zulu"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:616*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(title:interferometry, keyword_facet:[Alpha TO Beta])"),
                    "6161");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameSolrRangeQueryPreservesStoredOrdinals() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6171",
                            "bibcode",
                            "solr-range-aligned",
                            "title",
                            "interferometry",
                            "title",
                            "rotation",
                            "keyword_facet",
                            "Alpha",
                            "keyword_facet",
                            "Zulu"));
            assertU(
                    adoc(
                            "id",
                            "6172",
                            "bibcode",
                            "solr-range-cross-slot",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "keyword_facet",
                            "Alpha",
                            "keyword_facet",
                            "Zulu"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:617*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(raw({!slotrange}probe), title:interferometry)"),
                    "6171");
            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:617*",
                            "sort",
                            "id asc",
                            "fq",
                            "same({!slotrange}probe, title:interferometry)"),
                    "6171");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameRejectsAStopwordOnlyPredicateAsFieldless() {
        assertSameQueryError(
                "same(title:the, keyword_facet:Alpha)",
                "same() requires a physical field in each clause");
    }

    public void testDocValuesExistenceDoesNotMatchAMissingOrdinal() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6101",
                            "bibcode",
                            "slot-exists-aligned",
                            "title",
                            "interferometry",
                            "title",
                            "rotation",
                            "slot_numbers",
                            "0",
                            "slot_labels",
                            "Target"));
            assertU(
                    adoc(
                            "id",
                            "6102",
                            "bibcode",
                            "slot-exists-other-ordinal",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "slot_numbers",
                            "42",
                            "slot_labels",
                            "Target"));
            assertU(
                    adoc(
                            "id",
                            "6103",
                            "bibcode",
                            "slot-exists-missing-field",
                            "title",
                            "interferometry"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds("same(title:interferometry, slot_numbers:*)", "6101");
            assertSameIds("same(title:interferometry, slot_labels:*)", "6101");
            assertSameIds("same(title:interferometry, slot_numbers:[* TO *])", "6101");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testDebugTraceSerializesSlotExistencePredicates() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (PrintStream diagnostics = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(diagnostics);
            Query query =
                    parseQuery("same(+slot_numbers:*, title:interferometry)", "debugQuery", "true");
            assertTrue(query instanceof AlignedFieldQuery);
        } finally {
            System.setOut(previous);
        }

        String trace = output.toString(StandardCharsets.UTF_8);
        assertTrue(
                trace,
                trace.lines()
                        .anyMatch(
                                line ->
                                        line.contains("slot_numbers:*")
                                                && line.contains("aqp.explicit.modifier")));
        // Earlier steps print the authored wildcard, before the slot parser
        // replaces it with an existence node. That text alone isn't enough.
        assertFalse(
                trace,
                trace.lines()
                        .anyMatch(
                                line ->
                                        line.contains("+null")
                                                && line.contains("aqp.explicit.modifier")));
    }

    public void testIndexedDocValuesPointRangeAndExistenceRespectStoredOrdinals() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6131",
                            "bibcode",
                            "indexed-dv-aligned",
                            "title",
                            "interferometry",
                            "slot_indexed_numbers",
                            "42"));
            assertU(
                    adoc(
                            "id",
                            "6132",
                            "bibcode",
                            "indexed-dv-other-ordinal",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "slot_indexed_numbers",
                            "42"));
            assertU(
                    adoc(
                            "id",
                            "6133",
                            "bibcode",
                            "indexed-dv-outside-range",
                            "title",
                            "interferometry",
                            "slot_indexed_numbers",
                            "9"));
            assertU(adoc("id", "6134", "bibcode", "indexed-dv-missing", "title", "interferometry"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:613*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(title:interferometry, slot_indexed_numbers:[40 TO *])"),
                    "6131");
            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:613*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(title:interferometry, slot_indexed_numbers:*)"),
                    "6131",
                    "6133");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testOpenDoubleRangeRetainsPrecisionAndStoredOrdinals() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6101",
                            "bibcode",
                            "double-aligned",
                            "title",
                            "interferometry",
                            "slot_doubles",
                            "16777217.25"));
            assertU(
                    adoc(
                            "id",
                            "6102",
                            "bibcode",
                            "double-outside-range",
                            "title",
                            "interferometry",
                            "slot_doubles",
                            "16777217.0"));
            assertU(
                    adoc(
                            "id",
                            "6103",
                            "bibcode",
                            "double-different-ordinal",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "slot_doubles",
                            "16777217.25",
                            "slot_doubles",
                            "16777217.0"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds("same(title:interferometry, slot_doubles:[16777217.125 TO *])", "6101");
            assertSameIds(
                    "same(title:interferometry, slot_doubles:[* TO 16777217.125])", "6102", "6103");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameAcceptsOpenBoundsFromAnExtensionProducingTypedPointNodes()
            throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "6401",
                            "bibcode",
                            "range-low",
                            "title",
                            "probe",
                            "title",
                            "other",
                            "slot_numbers",
                            "2",
                            "slot_numbers",
                            "9"));
            assertU(
                    adoc(
                            "id",
                            "6402",
                            "bibcode",
                            "range-high",
                            "title",
                            "other",
                            "title",
                            "probe",
                            "slot_numbers",
                            "2",
                            "slot_numbers",
                            "9"));
            assertU(
                    adoc(
                            "id",
                            "6403",
                            "bibcode",
                            "range-boundary",
                            "title",
                            "probe",
                            "slot_numbers",
                            "5"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q.op", "AND")) {
                assertEquals(
                        Set.of("6401"),
                        matchingIds(request, sameWithPointNode(request, "slot_numbers", null, 5)));
                assertEquals(
                        Set.of("6402"),
                        matchingIds(request, sameWithPointNode(request, "slot_numbers", 5, null)));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameRejectsAnUnknownFieldInAnExtensionPointNode() throws Exception {
        try (SolrQueryRequest request = req("q.op", "AND")) {
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () -> sameWithPointNode(request, "unregistered_point_slot", 2, 9));
            assertEquals(
                    "same() requires stored multi-valued fields: unregistered_point_slot",
                    error.getMessage());
        }
    }

    public void testSameDoesNotReinterpretAnExtensionPointNodeAsATextRange() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "6404",
                            "bibcode",
                            "numeric-looking-label",
                            "title",
                            "probe",
                            "slot_labels",
                            "5"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q.op", "AND")) {
                assertEquals(
                        Set.of("6404"),
                        matchingIds(
                                request,
                                QParser.getParser(
                                                "same(title:probe, slot_labels:[2 TO 9])",
                                                "aqp",
                                                request)
                                        .getQuery()));
                assertEquals(
                        Set.of(),
                        matchingIds(request, sameWithPointNode(request, "slot_labels", 2, 9)));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    private static void addAlignedLuceneDocument(
            IndexWriter writer, String id, String[] leftValues, String[] rightValues)
            throws Exception {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        for (String value : leftValues) {
            document.add(new StringField("title", value, Field.Store.YES));
        }
        for (String value : rightValues) {
            document.add(new StringField("keyword_facet", value, Field.Store.YES));
        }
        writer.addDocument(document);
    }

    private static void addAlignedTextLuceneDocument(
            IndexWriter writer, String id, String[] titleValues, String[] keywordValues)
            throws Exception {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        for (String value : titleValues) {
            document.add(new TextField("title", value, Field.Store.YES));
        }
        for (String value : keywordValues) {
            document.add(new StringField("keyword_facet", value, Field.Store.YES));
        }
        writer.addDocument(document);
    }

    private static Set<String> matchingIds(SolrQueryRequest request, Query query) throws Exception {
        var searcher = request.getSearcher();
        var ids = new HashSet<String>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            ids.add(searcher.doc(hit.doc).get("id"));
        }
        return ids;
    }

    private static Query sameWithPointNode(
            SolrQueryRequest request, String field, Integer lower, Integer upper) throws Exception {
        var format = NumberFormat.getIntegerInstance(Locale.ROOT);
        var point =
                new PointRangeQueryNode(
                        new PointQueryNode(field, lower, format),
                        new PointQueryNode(field, upper, format),
                        lower == null,
                        upper == null,
                        new PointsConfig(format, Integer.class));
        var config = new AqpAdsabsQueryConfigHandler();
        // This extension supplies an already-typed AST, without the stock normalization pipeline.
        var grammar =
                new AqpAdsabsQueryParser(
                        config,
                        new ADSSyntaxParser() {
                            @Override
                            public QueryNode parse(CharSequence query, CharSequence defaultField) {
                                return point;
                            }
                        },
                        new QueryNodeProcessorPipeline(config),
                        new AqpAdsabsQueryTreeBuilder());
        var pointParser =
                new AqpAdsabsQParser(
                        grammar,
                        "point_range",
                        null,
                        request.getParams(),
                        request,
                        new SolrParserConfigParams());
        var sameArguments =
                new FunctionQParser(
                        "title:probe,point_range)", null, request.getParams(), request) {
                    @Override
                    public QParser subQuery(String query, String defaultType) throws SyntaxError {
                        return "point_range".equals(query)
                                ? pointParser
                                : super.subQuery(query, defaultType);
                    }
                };
        return AqpAdsabsSubQueryProvider.parsers.get("same").parse(sameArguments);
    }

    public void testOpenDateBoundsStillRequireMatchingStoredFieldOrdinals() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6121",
                            "bibcode",
                            "open-date-1",
                            "title",
                            "interferometry",
                            "slot_dates",
                            "2020-10-01T12:00:00Z",
                            "slot_dates",
                            "2020-10-03T12:00:00Z"));
            assertU(
                    adoc(
                            "id",
                            "6122",
                            "bibcode",
                            "open-date-2",
                            "title",
                            "filler",
                            "title",
                            "interferometry",
                            "slot_dates",
                            "2020-10-01T12:00:00Z",
                            "slot_dates",
                            "2020-10-03T12:00:00Z"));
            assertU(
                    adoc(
                            "id",
                            "6123",
                            "bibcode",
                            "open-date-3",
                            "title",
                            "interferometry",
                            "slot_dates",
                            "2020-10-02T12:00:00Z"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:612*",
                            "sort",
                            "id asc",
                            "aqp.dateFields",
                            "slot_dates",
                            "fq",
                            "same(title:interferometry, slot_dates:[* TO \"2020-10-02T12:00:00\"])"),
                    "6121",
                    "6123");
            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:612*",
                            "sort",
                            "id asc",
                            "aqp.dateFields",
                            "slot_dates",
                            "fq",
                            "same(title:interferometry, slot_dates:[\"2020-10-03T12:00:00\" TO *])"),
                    "6122");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameExactDocValuesTermRespectsStoredFieldOrdinals() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6110",
                            "bibcode",
                            "exact-slots-match",
                            "title",
                            "polarimeter",
                            "title",
                            "telescope",
                            "slot_labels",
                            "Target",
                            "slot_labels",
                            "Other"));
            assertU(
                    adoc(
                            "id",
                            "6111",
                            "bibcode",
                            "exact-slots-mismatch",
                            "title",
                            "telescope",
                            "title",
                            "polarimeter",
                            "slot_labels",
                            "Target",
                            "slot_labels",
                            "Other"));
            assertU(
                    adoc(
                            "id",
                            "6112",
                            "bibcode",
                            "exact-slots-case",
                            "title",
                            "polarimeter",
                            "slot_labels",
                            "target"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:611*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(title:polarimeter, slot_labels:=Target)"),
                    "6110");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testDoiOperandUsesTheSchemaFieldsOwnIdentifierConversion() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6151",
                            "bibcode",
                            "doi-aligned",
                            "title",
                            "polarimeter",
                            "title",
                            "telescope",
                            "doi",
                            "doi:10.1000/target",
                            "doi",
                            "doi:10.1000/other"));
            assertU(
                    adoc(
                            "id",
                            "6152",
                            "bibcode",
                            "doi-different-ordinal",
                            "title",
                            "telescope",
                            "title",
                            "polarimeter",
                            "doi",
                            "doi:10.1000/target",
                            "doi",
                            "doi:10.1000/other"));
            assertU(
                    adoc(
                            "id",
                            "6153",
                            "bibcode",
                            "doi-different-value",
                            "title",
                            "polarimeter",
                            "doi",
                            "doi:10.1000/targeted"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:615*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(title:polarimeter, doi:10.1000/TARGET)"),
                    "6151");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public static final class PrefixedDoiField extends StrField {
        @Override
        public Query getFieldQuery(QParser parser, SchemaField field, String value) {
            String normalized = value.toLowerCase(Locale.ROOT);
            return super.getFieldQuery(
                    parser,
                    field,
                    normalized.startsWith("doi:") ? normalized : "doi:" + normalized);
        }
    }

    public void testExactNumericDocValuesOperandKeepsItsNumericMeaning() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6141",
                            "bibcode",
                            "exact-number-aligned",
                            "title",
                            "polarimeter",
                            "title",
                            "telescope",
                            "slot_numbers",
                            "42",
                            "slot_numbers",
                            "9"));
            assertU(
                    adoc(
                            "id",
                            "6142",
                            "bibcode",
                            "exact-number-different-ordinal",
                            "title",
                            "telescope",
                            "title",
                            "polarimeter",
                            "slot_numbers",
                            "42",
                            "slot_numbers",
                            "9"));
            assertU(
                    adoc(
                            "id",
                            "6143",
                            "bibcode",
                            "exact-number-different-value",
                            "title",
                            "polarimeter",
                            "slot_numbers",
                            "420"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:614*",
                            "sort",
                            "id asc",
                            "fq",
                            "same(title:polarimeter, slot_numbers:=00042)"),
                    "6141");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testNumericRangeDoesNotCarryMatchesBetweenStoredSlots() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6100",
                            "bibcode",
                            "range-aligned",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "slot_numbers",
                            "9",
                            "slot_numbers",
                            "42"));
            // The number matches only at ordinal 0; the text matches only at ordinal 1.
            assertU(
                    adoc(
                            "id",
                            "6109",
                            "bibcode",
                            "range-cross-slot",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "slot_numbers",
                            "42",
                            "slot_numbers",
                            "9"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds("same(title:interferometry, slot_numbers:[40 TO 43])", "6100");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testFuzzyMembershipDoesNotDependOnOtherDocuments() {
        try {
            assertU(adoc("id", "6106", "bibcode", "b6106", "title", "interferometry",
                    "keyword_facet", "ordinalzrobe"));
            assertU(commit("waitSearcher", "true"));
            String query = "same(title:interferometry, keyword_facet:ordinalprobe~1)";
            assertSameIds(query, "6106");

            // Add more than 50 equally good or better variants that sort before ordinalzrobe.
            for (char letter = 'a'; letter <= 'z'; letter++) {
                assertU(adoc("id", Integer.toString(6200 + letter), "bibcode", "f" + letter,
                        "keyword_facet", "ordinal" + letter + "robe",
                        "keyword_facet", "ordinalp" + letter + "obe"));
            }
            assertU(commit("waitSearcher", "true"));
            assertSameIds(query, "6106");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameAllowsAnAllDocumentsClauseInsideAPhysicalFieldPredicate() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6107",
                            "bibcode",
                            "mixed-slot-boolean-yes",
                            "title",
                            "interferometry",
                            "title",
                            "rotation",
                            "slot_labels",
                            "Target",
                            "slot_labels",
                            "Other"));
            assertU(
                    adoc(
                            "id",
                            "6108",
                            "bibcode",
                            "mixed-slot-boolean-no",
                            "title",
                            "rotation",
                            "title",
                            "interferometry",
                            "slot_labels",
                            "Target",
                            "slot_labels",
                            "Other"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds("same((title:interferometry AND *:*), slot_labels:Target)", "6107");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameInfersFieldsFromMultiPhraseAndSynonymLeaves() {
        try {
            assertU(
                    adoc(
                            "id",
                            "6411",
                            "bibcode",
                            "same-parser-leaf-inference",
                            "title",
                            "rotation interferometry",
                            "keyword_facet",
                            "Target"));
            assertU(commit("waitSearcher", "true"));

            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:6411",
                            "sort",
                            "id asc",
                            "fq",
                            "same(raw({!slotmultiphrase}probe), keyword_facet:Target)"),
                    "6411");
            assertSameIds(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "id:6411",
                            "sort",
                            "id asc",
                            "fq",
                            "same(raw({!slotsynonym}probe), keyword_facet:Target)"),
                    "6411");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSameExplainsWhyASecondOrderQueryIsNotASlotPredicate() {
        assertSameQueryError(
                "same(topn(1, title:interferometry), keyword_facet:Target)",
                "same() requires single-field predicates");
    }

    public void testSameExplainsWhyAStoredOnlyFieldIsIneligible() {
        assertSameQueryError(
                "same(slot_stored_only:profile, title:interferometry)",
                "same() requires searchable fields: slot_stored_only");
    }

    public void testSameReportsAnUndefinedFieldInAnAnalyzedClause() {
        assertSameQueryError(
                "same(slot_missing_for_same:profile, title:interferometry)",
                "undefined field slot_missing_for_same");
    }

    public void testSameRejectsAnUnknownFieldInARawClause() {
        assertSameQueryError(
                "same(raw({!term f=slot_missing_for_same}profile), title:interferometry)",
                "same() requires stored multi-valued fields: slot_missing_for_same");
    }

    public void testSameExplainsWhyMatchAllIsNotASlotPredicate() {
        assertSameQueryError(
                "same(*:*, title:interferometry)",
                "same() requires a physical field in each clause");
    }

    public void testSameDistinguishesMixedFieldPredicatesFromUnstoredFields() {
        assertSameQueryError(
                "same((title:interferometry OR aff:nasa), keyword_facet:Target)",
                "same() does not support virtual or multi-field queries");
    }

    public void testSameRejectsACustomLeafThatSearchesTwoPhysicalFields() {
        assertSameQueryError(
                "same(raw({!slotfields}target), keyword_facet:Target)",
                "same() requires single-field predicates");
    }

    public void testReportingOneHighlightSeedDoesNotMakeACompositeASlotPredicate() {
        assertSameQueryError(
                "same(raw({!slotfields seedOnly=true}target), keyword_facet:Target)",
                "same() requires single-field predicates");
    }

    public static final class MultiPhraseSlotQueryPlugin extends QParserPlugin {
        @Override
        public QParser createParser(
                String query, SolrParams localParams, SolrParams params, SolrQueryRequest request) {
            return new QParser(query, localParams, params, request) {
                @Override
                public Query parse() {
                    return new MultiPhraseQuery.Builder()
                            .add(new Term[] {new Term("title", "rotation")}, 0)
                            .add(new Term[] {new Term("title", "interferometry")}, 1)
                            .build();
                }
            };
        }
    }

    public static final class SynonymSlotQueryPlugin extends QParserPlugin {
        @Override
        public QParser createParser(
                String query, SolrParams localParams, SolrParams params, SolrQueryRequest request) {
            return new QParser(query, localParams, params, request) {
                @Override
                public Query parse() {
                    return new SynonymQuery.Builder("title")
                            .addTerm(new Term("title", "interferometry"))
                            .addTerm(new Term("title", "polarimeter"))
                            .build();
                }
            };
        }
    }

    public static final class SlotRangeQueryPlugin extends QParserPlugin {
        @Override
        public QParser createParser(
                String query, SolrParams localParams, SolrParams params, SolrQueryRequest request) {
            return new QParser(query, localParams, params, request) {
                @Override
                public Query parse() {
                    return new SolrRangeQuery(
                            "keyword_facet",
                            new BytesRef("Alpha"),
                            new BytesRef("Beta"),
                            true,
                            true);
                }
            };
        }
    }

    public static final class TwoFieldQueryPlugin extends QParserPlugin {
        @Override
        public QParser createParser(
                String query, SolrParams localParams, SolrParams params, SolrQueryRequest request) {
            return new QParser(query, localParams, params, request) {
                @Override
                public Query parse() {
                    return new TwoFieldQuery(getString(), localParams.getBool("seedOnly", false));
                }
            };
        }
    }

    private static final class TwoFieldQuery extends Query {
        private final Term title;
        private final Term affiliation;
        private final boolean seedOnly;

        private TwoFieldQuery(String term, boolean seedOnly) {
            title = new Term("title", term);
            affiliation = new Term("aff", term);
            this.seedOnly = seedOnly;
        }

        @Override
        public Query rewrite(IndexSearcher searcher) {
            return new DisjunctionMaxQuery(
                    List.of(new TermQuery(title), new TermQuery(affiliation)), 0f);
        }

        @Override
        public void visit(QueryVisitor visitor) {
            if (seedOnly) {
                if (visitor.acceptField(title.field())) {
                    visitor.getSubVisitor(BooleanClause.Occur.SHOULD, this)
                            .consumeTerms(this, title);
                }
                return;
            }
            for (Term term : List.of(title, affiliation)) {
                if (visitor.acceptField(term.field())) {
                    visitor.consumeTerms(this, term);
                }
            }
        }

        @Override
        public String toString(String field) {
            return "slotfields(" + title.text() + ")";
        }

        @Override
        public boolean equals(Object other) {
            return sameClassAs(other) && title.equals(((TwoFieldQuery) other).title);
        }

        @Override
        public int hashCode() {
            return 31 * classHash() + title.hashCode();
        }
    }

    public void testSameRejectsARawTermAgainstAnUnreconstructableField() {
        assertSameQueryError(
                "same(raw({!term f=slot_preanalyzed}profile), title:interferometry)",
                "same() cannot reconstruct pre-analyzed field values: slot_preanalyzed");
    }

    private void assertSameQueryError(String query, String diagnostic) {
        SyntaxError error = expectThrows(SyntaxError.class, () -> parseQuery(query));
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(diagnostic)) {
                return;
            }
        }
        fail("Expected diagnostic '" + diagnostic + "' for " + query + "; got " + error);
    }

    public void testSameRejectsInvalidFieldsAndSlop() {
        for (String query : new String[]{
                "same(id:6101, title:interferometry)",
                "same(all:interferometry, title:interferometry)",
                "same(slot_preanalyzed:profile, title:interferometry)",
                "same(links_data:profile, title:interferometry)",
                "same((title:interferometry OR keyword:spectroscopy), keyword_facet:Target)",
                "same(topn(1, title:interferometry), keyword_facet:Target)",
                "same(title:interferometry)",
                "same(title:interferometry, keyword_facet:Target, -1)",
                "same(title:interferometry, keyword_facet:Target, 1.5)",
                "same(title:interferometry, keyword_facet:Target, 1, 2)"}) {
            assertQEx("Invalid same() query: " + query, req("defType", "aqp", "q", query), 400);
        }
    }

    private void assertSameIds(String filter, String... expected) {
        assertSameIds(req("defType", "aqp", "q", "id:610*", "fq", filter, "sort", "id asc"), expected);
    }

    private void assertSameIds(SolrQueryRequest request, String... expected) {
        String[] checks = new String[expected.length + 1];
        checks[0] = "//result[@numFound='" + expected.length + "']";
        for (int i = 0; i < expected.length; i++) {
            checks[i + 1] = "//result/doc[" + (i + 1) + "]/str[@name='id'][.='" + expected[i] + "']";
        }
        assertQ(request, checks);
    }

    private Query parseQuery(String queryString, String... additionalParams) throws Exception {
        String[] params = new String[4 + additionalParams.length];
        params[0] = "defType";
        params[1] = "aqp";
        params[2] = "q";
        params[3] = queryString;
        System.arraycopy(additionalParams, 0, params, 4, additionalParams.length);
        SolrQueryRequest queryRequest = req(params);
        try {
            return getParser(queryRequest).getQuery();
        } finally {
            queryRequest.close();
        }
    }

    private void assertSameSlotHits(SolrIndexSearcher searcher, Query query) throws Exception {
        TopDocs hits = searcher.search(query, 10);
        assertEquals(1L, hits.totalHits.value);
        assertEquals("6001", searcher.doc(hits.scoreDocs[0].doc).get("id"));
    }
}
