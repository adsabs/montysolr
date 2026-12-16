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

import com.sun.management.ThreadMXBean;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FilterLeafReader;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.index.StoredFieldVisitor;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.spans.SpanNotQuery;
import org.apache.lucene.queries.spans.SpanPositionRangeQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.FuzzyQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.LRUQueryCache;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryCachingPolicy;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.spans.SpanNegativeIndexRangeQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.RamUsageEstimator;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.schema.SchemaField;
import org.apache.solr.schema.StrField;
import org.apache.solr.util.RefCounted;
import org.junit.BeforeClass;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestAlignedQueryResiduals extends SolrTestCaseJ4 {
    private static final String LEFT = "aligned_residual_left";
    private static final String RIGHT = "aligned_residual_right";
    private static final String TEXT_LEFT = "aligned_residual_text_left";
    private static final String TEXT_NO_NORMS = "aligned_residual_text_no_norms";
    private static final String POINT = "aligned_residual_point";

    private int nextId;

    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path originalSchema =
                Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        Path originalConfig =
                Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "solrconfig.xml")).toURI());
        Path testSchema = createTempDir().resolve("schema.xml");
        Files.writeString(
                testSchema,
                Files.readString(originalSchema)
                        .replace(
                                "</types>",
                                """
                        <fieldType name="aligned_residual_text" class="solr.TextField" positionIncrementGap="1">
                            <analyzer><tokenizer class="solr.WhitespaceTokenizerFactory"/></analyzer>
                        </fieldType>
                        </types>
                        """)
                        .replace(
                                "</fields>",
                                """
                        <field name="aligned_residual_left" type="string" indexed="true" stored="true"
                            multiValued="true"/>
                        <field name="aligned_residual_right" type="string" indexed="true" stored="true"
                            multiValued="true"/>
                        <field name="aligned_residual_text_left" type="aligned_residual_text" indexed="true"
                            stored="true" multiValued="true"/>
                        <field name="aligned_residual_text_no_norms" type="aligned_residual_text" indexed="true"
                            stored="true" multiValued="true" omitNorms="true"/>
                        <field name="aligned_residual_point" type="int" indexed="true" stored="true"
                            multiValued="true"/>
                        </fields>
                        """));
        SolrTestSetup.initCore(originalConfig.toString(), testSchema.toString());
    }

    public void testSlopMapsMatchingStoredValuesByOrdinal() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "aligned",
                    new String[] {"pad", "needle", "needle"},
                    new String[] {"pad", "signal", "signal"});
            addDocument(
                    "right-after", new String[] {"needle", "pad"}, new String[] {"pad", "signal"});
            addDocument(
                    "right-before", new String[] {"pad", "needle"}, new String[] {"signal", "pad"});
            addDocument(
                    "two-away",
                    new String[] {"needle", "pad", "pad"},
                    new String[] {"pad", "pad", "signal"});
            assertU(commit());

            Query left = term(LEFT, "needle");
            Query right = term(RIGHT, "signal");
            assertIds(aligned(left, right, 0), "aligned");
            assertIds(aligned(left, right, 1), "aligned", "right-after", "right-before");
            assertIds(
                    aligned(left, right, 2), "aligned", "right-after", "right-before", "two-away");
        } finally {
            clearAndCommit();
        }
    }

    public void testRightValueExhaustionDoesNotCreateAnAlignedPair() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "right-values-exhausted",
                    new String[] {"pad", "needle", "needle"},
                    new String[] {"signal"});
            addDocument(
                    "right-value-aligned", new String[] {"needle", "pad"}, new String[] {"signal"});
            assertU(commit());

            assertIds(
                    aligned(term(LEFT, "needle"), term(RIGHT, "signal"), 0), "right-value-aligned");
        } finally {
            clearAndCommit();
        }
    }

    public void testBoundedFuzzyExpansionPrunesUnrelatedDocumentsBeforeReadingStoredSlots()
            throws Exception {
        Query fuzzy = new FuzzyQuery(new Term(LEFT, "ordinalprobe"), 1, 0, 1, true);
        assertAlignedVerificationBudget(fuzzy, "ordinalzrobe", 1);
    }

    public void testBooleanCandidatePrunesDocumentsMissingAllPositiveClauses() throws Exception {
        Query left =
                new BooleanQuery.Builder()
                        .add(term(LEFT, "needle"), BooleanClause.Occur.MUST)
                        .add(term(LEFT, "optional"), BooleanClause.Occur.SHOULD)
                        .add(term(LEFT, "blocked"), BooleanClause.Occur.MUST_NOT)
                        .build();
        assertAlignedVerificationBudget(left, "needle", 2);
    }

    public void testExhaustedRightOrdinalsDoNotDecodeUnreachableLeftValues() throws Exception {
        var left = schemaField(LEFT);
        var right = schemaField(RIGHT);
        int[] decoded = {0};
        var observed =
                new StrField() {
                    @Override
                    public Object toObject(IndexableField field) {
                        decoded[0]++;
                        return super.toObject(field);
                    }
                };
        var observedLeft = new SchemaField(LEFT, observed, left.getProperties(), null);
        try (var directory = new ByteBuffersDirectory();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(left.getType().getIndexAnalyzer()))) {
            addStoredSlots(writer, "no-aligned-pair", "padding", "needle", "needle");
            addStoredSlots(writer, "aligned", "needle");
            try (var reader = DirectoryReader.open(writer)) {
                var query =
                        new AlignedFieldQuery(
                                term(LEFT, "needle"),
                                term(RIGHT, "signal"),
                                observedLeft,
                                right,
                                0);
                assertEquals(Set.of("aligned"), matchingIds(new IndexSearcher(reader), query));
                assertTrue(
                        "decoded " + decoded[0] + " left slots after the right side ran out",
                        decoded[0] <= 2);
            }
        }
    }

    public void testManySharedFieldSlotsDoNotRequireASecondStoredValueArray() throws Exception {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        var counter = (ThreadMXBean) management;
        var field = schemaField(LEFT);
        int large = 4096;
        try (var directory = new ByteBuffersDirectory();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(field.getType().getIndexAnalyzer()))) {
            addStoredSlots(writer, "one-slot-document", "one-slot");
            var many = new String[large];
            java.util.Arrays.fill(many, "padding");
            many[0] = "many-slots";
            addStoredSlots(writer, "many-slot-document", many);
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                searcher.setQueryCache(null);
                long single = alignmentOverhead(counter, searcher, field, "one-slot", 0, 1);
                long multiple = alignmentOverhead(counter, searcher, field, "many-slots", 1, large);
                long budget = (long) large * RamUsageEstimator.NUM_BYTES_OBJECT_REF;
                assertTrue(
                        "slot verification added "
                                + (multiple - single)
                                + " bytes beyond loading the values",
                        multiple - single < budget);
            }
        }
    }

    private static long alignmentOverhead(
            ThreadMXBean counter,
            IndexSearcher searcher,
            SchemaField field,
            String needle,
            int documentId,
            int slotCount)
            throws IOException {
        Query operand = term(LEFT, needle);
        Query aligned = new AlignedFieldQuery(operand, operand, field, field, 0);
        var fields = Set.of(LEFT);
        long minimum = Long.MAX_VALUE;
        for (int sample = 0; sample < 5; sample++) {
            long before = counter.getCurrentThreadAllocatedBytes();
            var values = searcher.storedFields().document(documentId, fields).getFields(LEFT);
            long loading = counter.getCurrentThreadAllocatedBytes() - before;
            assertEquals(slotCount, values.length);
            assertEquals(needle, values[0].stringValue());

            before = counter.getCurrentThreadAllocatedBytes();
            int count = searcher.count(aligned);
            long verification = counter.getCurrentThreadAllocatedBytes() - before;
            assertEquals(1, count);
            minimum = Math.min(minimum, verification - loading);
        }
        return minimum;
    }

    private void assertAlignedVerificationBudget(Query left, String matchingValue, int maxReads)
            throws Exception {
        var schema = schemaField(LEFT);
        try (var directory = new ByteBuffersDirectory();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(schema.getType().getIndexAnalyzer()))) {
            addStoredSlots(writer, "aligned", matchingValue);
            for (int i = 0; i < 12; i++) {
                addStoredSlots(writer, "decoy-" + i, "unrelated");
            }
            try (var reader = DirectoryReader.open(writer)) {
                var source = reader.leaves().getFirst().reader();
                int[] reads = {0};
                assertEquals(1, reader.leaves().size());
                try (var counted =
                        new FilterLeafReader(source) {
                            @Override
                            public StoredFields storedFields() throws IOException {
                                var delegate = in.storedFields();
                                return new StoredFields() {
                                    @Override
                                    public void document(int docId, StoredFieldVisitor visitor)
                                            throws IOException {
                                        reads[0]++;
                                        delegate.document(docId, visitor);
                                    }
                                };
                            }

                            @Override
                            public CacheHelper getCoreCacheHelper() {
                                return null;
                            }

                            @Override
                            public CacheHelper getReaderCacheHelper() {
                                return null;
                            }

                            @Override
                            protected void doClose() {
                                // The directory reader owns the leaf.
                            }
                        }) {
                    var searcher = new IndexSearcher(counted);
                    var hits =
                            searcher.search(aligned(left, term(RIGHT, "signal"), 0), 2).scoreDocs;
                    assertTrue("verified " + reads[0] + " stored documents", reads[0] <= maxReads);
                    assertEquals(1, hits.length);
                    assertEquals("aligned", source.storedFields().document(hits[0].doc).get("id"));
                }
            }
        }
    }

    private static void addStoredSlots(IndexWriter writer, String id, String... leftValues)
            throws IOException {
        var document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new StringField(RIGHT, "signal", Field.Store.YES));
        for (String value : leftValues) {
            document.add(new StringField(LEFT, value, Field.Store.YES));
        }
        writer.addDocument(document);
    }

    public void testCandidateExpansionKeepsPerValueBooleanAndSpanMatches() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "boolean-match",
                    new String[] {"safe", "blocked"},
                    new String[] {"hit", "other"});
            addDocument(
                    "boolean-match-without-other-slot",
                    new String[] {"safe"},
                    new String[] {"hit"});
            addDocument(
                    "boolean-cross-only",
                    new String[] {"blocked", "safe"},
                    new String[] {"hit", "other"});
            addDocument(
                    "span-match",
                    TEXT_LEFT,
                    new String[] {"foo", "bar"},
                    RIGHT,
                    new String[] {"hit", "other"});
            assertU(commit());

            BooleanQuery scopedBoolean =
                    new BooleanQuery.Builder()
                            .add(new MatchAllDocsQuery(), BooleanClause.Occur.MUST)
                            .add(term(LEFT, "safe"), BooleanClause.Occur.MUST)
                            .add(term(LEFT, "blocked"), BooleanClause.Occur.MUST_NOT)
                            .build();
            Query booleanWithDisjunction = new DisjunctionMaxQuery(List.of(scopedBoolean), 0f);
            assertIds(
                    aligned(booleanWithDisjunction, term(RIGHT, "hit"), 0),
                    "boolean-match",
                    "boolean-match-without-other-slot");

            SpanQuery include = new SpanTermQuery(new Term(TEXT_LEFT, "foo"));
            SpanQuery exclude = new SpanTermQuery(new Term(TEXT_LEFT, "bar"));
            Query localSpan = new BoostQuery(new SpanNotQuery(include, exclude, 0, 10), 2f);
            assertIds(
                    new AlignedFieldQuery(
                            localSpan,
                            term(RIGHT, "hit"),
                            schemaField(TEXT_LEFT),
                            schemaField(RIGHT),
                            0),
                    "span-match");
        } finally {
            clearAndCommit();
        }
    }

    public void testSpanCandidatesKeepTermsBeyondTheWholeDocumentPositionWindow() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "last-slot-position-match",
                    TEXT_LEFT,
                    new String[] {"padding ".repeat(32), "needle"},
                    RIGHT,
                    new String[] {"padding", "signal"});
            addDocument(
                    "cross-slot-position-match",
                    TEXT_LEFT,
                    new String[] {"needle", "padding"},
                    RIGHT,
                    new String[] {"padding", "signal"});
            assertU(commit());

            SpanQuery firstPositionOnly =
                    new SpanPositionRangeQuery(
                            new SpanTermQuery(new Term(TEXT_LEFT, "needle")), 0, 1);
            assertIds(
                    new AlignedFieldQuery(
                            firstPositionOnly,
                            term(RIGHT, "signal"),
                            schemaField(TEXT_LEFT),
                            schemaField(RIGHT),
                            0),
                    "last-slot-position-match");
        } finally {
            clearAndCommit();
        }
    }

    public void testBooleanCandidatesIncludeRequiredAndOptionalBranches() throws Exception {
        clearAndCommit();
        try {
            addDocument("required-only", new String[] {"required"}, new String[] {"hit"});
            addDocument("optional-only", new String[] {"optional"}, new String[] {"hit"});
            addDocument(
                    "required-at-other-slot",
                    new String[] {"padding", "required"},
                    new String[] {"hit"});
            assertU(commit());

            BooleanQuery requiredWithOptional =
                    new BooleanQuery.Builder()
                            .add(term(LEFT, "required"), BooleanClause.Occur.MUST)
                            .add(term(LEFT, "optional"), BooleanClause.Occur.SHOULD)
                            .build();

            assertIds(aligned(requiredWithOptional, term(RIGHT, "hit"), 0), "required-only");
        } finally {
            clearAndCommit();
        }
    }

    public void testSharedFieldCandidatesMatchEdgeSlotsWithAndWithoutScores() throws Exception {
        clearAndCommit();
        try {
            String[] noRightValues = {};
            addDocument("shared-first-edge", new String[] {"signal", "needle"}, noRightValues);
            addDocument(
                    "shared-last-edge", new String[] {"pad", "needle", "signal"}, noRightValues);
            addDocument("shared-too-far", new String[] {"needle", "pad", "signal"}, noRightValues);
            addDocument(
                    "shared-reversed-too-far",
                    new String[] {"signal", "pad", "needle"},
                    noRightValues);
            assertU(commit());

            SchemaField field = schemaField(LEFT);
            Query aligned =
                    new BoostQuery(
                            new AlignedFieldQuery(
                                    term(LEFT, "needle"), term(LEFT, "signal"), field, field, 1),
                            3.5f);
            RefCounted<SolrIndexSearcher> reference = h.getCore().getSearcher();
            try {
                SolrIndexSearcher searcher = reference.get();
                Set<String> scoredIds = new HashSet<>();
                for (var hit :
                        searcher.search(aligned, searcher.getIndexReader().maxDoc()).scoreDocs) {
                    scoredIds.add(searcher.storedFields().document(hit.doc).get("bibcode"));
                    assertEquals(3.5f, hit.score, 0f);
                }
                assertEquals(Set.of("shared-first-edge", "shared-last-edge"), scoredIds);
                assertEquals(scoredIds.size(), searcher.count(aligned));
            } finally {
                reference.decref();
            }
        } finally {
            clearAndCommit();
        }
    }

    public void testTopTermsCandidateRewritesDoNotDropPerValueHits() throws Exception {
        clearAndCommit();
        try {
            addDocument("fuzzy-target", new String[] {"ordinalzrobe"}, new String[] {"hit"});
            for (char letter = 'a'; letter <= 'z'; letter++) {
                addDocument(
                        "fuzzy-a-" + letter,
                        new String[] {"ordinal" + letter + "robe"},
                        new String[0]);
                addDocument(
                        "fuzzy-p-" + letter,
                        new String[] {"ordinalp" + letter + "obe"},
                        new String[0]);
            }

            // The one-term rewrite keeps common variant-a and can omit the rare variant-z slot.
            addDocument("prefix-target", new String[] {"variant-a"}, new String[] {"prefix-hit"});
            for (int i = 0; i < 3; i++) {
                addDocument("prefix-decoy-" + i, new String[] {"variant-a"}, new String[0]);
            }
            addDocument(
                    "prefix-rare-target", new String[] {"variant-z"}, new String[] {"prefix-hit"});
            addDocument("prefix-rare-decoy", new String[] {"variant-z"}, new String[0]);
            assertU(commit());

            Query fuzzy =
                    new ConstantScoreQuery(
                            new FuzzyQuery(new Term(LEFT, "ordinalprobe"), 1, 0, 1, true));
            assertIds(aligned(fuzzy, term(RIGHT, "hit"), 0), "fuzzy-target");
            assertIds(
                    aligned(
                            new FuzzyQuery(new Term(LEFT, "ordinalprobe"), 1, 0, 1, true),
                            term(RIGHT, "hit"),
                            0),
                    "fuzzy-target");

            PrefixQuery prefix = new PrefixQuery(new Term(LEFT, "variant"));
            prefix.setRewriteMethod(new MultiTermQuery.TopTermsScoringBooleanQueryRewrite(1));
            assertIds(
                    aligned(prefix, term(RIGHT, "prefix-hit"), 0),
                    "prefix-target",
                    "prefix-rare-target");
        } finally {
            clearAndCommit();
        }
    }

    public void testNestedTopTermsCandidatesRetainRareSlotMatches() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "nested-prefix-match",
                    LEFT,
                    new String[] {"rare-variantz"},
                    RIGHT,
                    new String[] {"nested-hit"});
            addDocument(
                    "nested-prefix-cross-slot",
                    LEFT,
                    new String[] {"padding", "rare-variantz"},
                    RIGHT,
                    new String[] {"nested-hit", "padding"});
            for (int i = 0; i < 4; i++) {
                addDocument(
                        "nested-prefix-decoy-" + i,
                        LEFT,
                        new String[] {"rare-varianta"},
                        RIGHT,
                        new String[0]);
            }
            assertU(commit());

            PrefixQuery prefix = new PrefixQuery(new Term(LEFT, "rare-variant"));
            prefix.setRewriteMethod(new MultiTermQuery.TopTermsScoringBooleanQueryRewrite(1));
            BooleanQuery grouped =
                    new BooleanQuery.Builder()
                            .add(prefix, BooleanClause.Occur.MUST)
                            .add(term(LEFT, "optional"), BooleanClause.Occur.SHOULD)
                            .build();
            Query disjunction = new BoostQuery(new DisjunctionMaxQuery(List.of(grouped), 0f), 2f);

            assertIds(aligned(disjunction, term(RIGHT, "nested-hit"), 0), "nested-prefix-match");
        } finally {
            clearAndCommit();
        }
    }

    public void testTextFieldWithoutNormsReconstructsStoredSlotValues() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "without-norms-match",
                    TEXT_NO_NORMS,
                    new String[] {"padding needle"},
                    RIGHT,
                    new String[] {"signal"});
            addDocument(
                    "without-norms-cross-slot",
                    TEXT_NO_NORMS,
                    new String[] {"padding", "needle"},
                    RIGHT,
                    new String[] {"signal", "padding"});
            assertU(commit());

            Query text = term(TEXT_NO_NORMS, "needle");
            assertIds(
                    new AlignedFieldQuery(
                            text,
                            term(RIGHT, "signal"),
                            schemaField(TEXT_NO_NORMS),
                            schemaField(RIGHT),
                            0),
                    "without-norms-match");
        } finally {
            clearAndCommit();
        }
    }

    public void testSpanCandidatePushdownIsDisabledForNegativeStoredOrdinals() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "last-slot-span-match",
                    TEXT_LEFT,
                    new String[] {"padding", "needle"},
                    RIGHT,
                    new String[] {"padding", "signal"});
            addDocument(
                    "first-slot-span-match",
                    TEXT_LEFT,
                    new String[] {"needle", "padding"},
                    RIGHT,
                    new String[] {"signal", "padding"});
            addDocument(
                    "cross-slot-span",
                    TEXT_LEFT,
                    new String[] {"padding", "needle"},
                    RIGHT,
                    new String[] {"signal", "padding"});
            assertU(commit());

            SchemaField textField = schemaField(TEXT_LEFT);
            SpanQuery lastSlotTerm =
                    new SpanNegativeIndexRangeQuery(
                            new SpanTermQuery(new Term(TEXT_LEFT, "needle")),
                            TEXT_LEFT,
                            -1,
                            -1,
                            textField.getType().getIndexAnalyzer());
            // Each slot is evaluated as a one-value document, not constrained by its outer ordinal.
            assertIds(
                    new AlignedFieldQuery(
                            lastSlotTerm, term(RIGHT, "signal"), textField, schemaField(RIGHT), 0),
                    "last-slot-span-match",
                    "first-slot-span-match");
        } finally {
            clearAndCommit();
        }
    }

    public void testNestedNegativeSpanUsesStoredSlotRequirements() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "nested-negative-span-aligned",
                    TEXT_LEFT,
                    new String[] {"padding", "needle"},
                    RIGHT,
                    new String[] {"padding", "signal"});
            addDocument(
                    "nested-negative-span-crossed",
                    TEXT_LEFT,
                    new String[] {"needle", "padding"},
                    RIGHT,
                    new String[] {"padding", "signal"});
            assertU(commit());

            SchemaField textField = schemaField(TEXT_LEFT);
            SpanQuery lastSlot =
                    new SpanNegativeIndexRangeQuery(
                            new SpanTermQuery(new Term(TEXT_LEFT, "needle")),
                            TEXT_LEFT,
                            -1,
                            -1,
                            textField.getType().getIndexAnalyzer());
            Query wrappedLastSlot = new BoostQuery(lastSlot, 2f);
            assertIds(
                    new AlignedFieldQuery(
                            wrappedLastSlot,
                            term(RIGHT, "signal"),
                            textField,
                            schemaField(RIGHT),
                            0),
                    "nested-negative-span-aligned");
        } finally {
            clearAndCommit();
        }
    }

    public void testNegativeSpanOnTheRightOperandStillAlignsByStoredOrdinal() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "right-negative-aligned",
                    TEXT_LEFT,
                    new String[] {"padding", "needle"},
                    TEXT_NO_NORMS,
                    new String[] {"padding", "padding signal"});
            addDocument(
                    "right-negative-cross-slot",
                    TEXT_LEFT,
                    new String[] {"needle", "padding"},
                    TEXT_NO_NORMS,
                    new String[] {"padding", "padding signal"});
            assertU(commit());

            SchemaField textField = schemaField(TEXT_NO_NORMS);
            SpanQuery lastWord =
                    new SpanNegativeIndexRangeQuery(
                            new SpanTermQuery(new Term(TEXT_NO_NORMS, "signal")),
                            TEXT_NO_NORMS,
                            -1,
                            -1,
                            textField.getType().getIndexAnalyzer());
            assertIds(
                    new AlignedFieldQuery(
                            term(TEXT_LEFT, "needle"),
                            lastWord,
                            schemaField(TEXT_LEFT),
                            textField,
                            0),
                    "right-negative-aligned");
        } finally {
            clearAndCommit();
        }
    }

    public void testSameAcceptsAConstantWrappedSlotPredicate() throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "same-constant-aligned",
                    TEXT_LEFT,
                    new String[] {"needle"},
                    RIGHT,
                    new String[] {"signal"});
            addDocument(
                    "same-constant-cross-slot",
                    TEXT_LEFT,
                    new String[] {"needle", "padding"},
                    RIGHT,
                    new String[] {"padding", "signal"});
            assertU(commit());

            try (var request = req("defType", "aqp")) {
                Query query =
                        QParser.getParser(
                                        "same(constant("
                                                + TEXT_LEFT
                                                + ":needle), "
                                                + RIGHT
                                                + ":signal)",
                                        "aqp",
                                        request)
                                .getQuery();
                assertIds(query, "same-constant-aligned");
            }
        } finally {
            clearAndCommit();
        }
    }

    public void testAnalyzedTextAndNumericPointCandidatesStayAlignedByStoredOrdinal()
            throws Exception {
        clearAndCommit();
        try {
            addDocument(
                    "aligned-text-and-point",
                    TEXT_LEFT,
                    new String[] {"pad", "needle"},
                    POINT,
                    new String[] {"7", "42"});
            addDocument(
                    "text-and-point-cross-slot",
                    TEXT_LEFT,
                    new String[] {"needle", "pad"},
                    POINT,
                    new String[] {"7", "42"});
            addDocument(
                    "point-outside-range",
                    TEXT_LEFT,
                    new String[] {"needle"},
                    POINT,
                    new String[] {"9"});
            assertU(commit());

            Query text = term(TEXT_LEFT, "needle");
            Query point = IntPoint.newRangeQuery(POINT, 40, 43);
            assertIds(
                    new AlignedFieldQuery(
                            text, point, schemaField(TEXT_LEFT), schemaField(POINT), 0),
                    "aligned-text-and-point");
        } finally {
            clearAndCommit();
        }
    }

    public void testQueryEqualityTracksOperandsFieldsAndSlop() {
        SchemaField leftField = schemaField(LEFT);
        SchemaField rightField = schemaField(RIGHT);
        Query left = term(LEFT, "needle");
        Query right = term(RIGHT, "signal");
        AlignedFieldQuery query = new AlignedFieldQuery(left, right, leftField, rightField, 1);
        AlignedFieldQuery equivalent = new AlignedFieldQuery(left, right, leftField, rightField, 1);

        assertEquals(query, equivalent);
        assertEquals(equivalent, query);
        assertEquals(query.hashCode(), equivalent.hashCode());
        assertFalse(query.equals(null));
        assertFalse(query.equals(new MatchAllDocsQuery()));
        assertNotEquals(
                query, new AlignedFieldQuery(term(LEFT, "other"), right, leftField, rightField, 1));
        assertNotEquals(
                query, new AlignedFieldQuery(left, term(RIGHT, "other"), leftField, rightField, 1));
        assertNotEquals(query, new AlignedFieldQuery(left, right, rightField, rightField, 1));
        assertNotEquals(query, new AlignedFieldQuery(left, right, leftField, leftField, 1));
        assertNotEquals(query, new AlignedFieldQuery(left, right, leftField, rightField, 2));

        Set<Query> cacheKeys = new HashSet<>();
        cacheKeys.add(query);
        cacheKeys.add(equivalent);
        cacheKeys.add(new AlignedFieldQuery(left, right, leftField, rightField, 2));
        assertEquals(2, cacheKeys.size());
    }

    public void testChangingBothTheSpanScopeAndAlignmentSlopKeepsCacheKeysDistributed() {
        SchemaField left = schemaField(TEXT_LEFT);
        SchemaField right = schemaField(RIGHT);
        var term = new SpanTermQuery(new Term(TEXT_LEFT, "needle"));
        var analyzer = left.getType().getIndexAnalyzer();
        Query partner = term(RIGHT, "signal");
        Set<Integer> hashes = new HashSet<>();
        for (int end = -16; end < 0; end++) {
            Query span = new SpanNegativeIndexRangeQuery(term, TEXT_LEFT, -17, end, analyzer);
            for (int slop = 0; slop < 16; slop++) {
                hashes.add(new AlignedFieldQuery(span, partner, left, right, slop).hashCode());
            }
        }

        assertTrue(
                "256 different alignment scopes collapsed into " + hashes.size() + " hashes",
                hashes.size() >= 240);
    }

    public void testStoredOnlyHistoricalValuesDoNotBecomeSearchableThroughAlignment()
            throws Exception {
        SchemaField leftField = schemaField(LEFT);
        SchemaField rightField = schemaField(RIGHT);
        var analyzer = leftField.getType().getIndexAnalyzer();
        try (var directory = new ByteBuffersDirectory();
                var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            var indexed = new Document();
            indexed.add(new StringField("id", "current-indexed-value", Field.Store.YES));
            indexed.add(new StringField(LEFT, "needle", Field.Store.YES));
            indexed.add(new StringField(RIGHT, "signal", Field.Store.YES));
            writer.addDocument(indexed);

            // A migrated record retains its old display value without indexing it.
            var migrated = new Document();
            migrated.add(new StringField("id", "historical-display-value", Field.Store.YES));
            migrated.add(new StoredField(LEFT, "needle"));
            migrated.add(new StringField(LEFT, "replacement", Field.Store.NO));
            migrated.add(new StringField(RIGHT, "signal", Field.Store.YES));
            writer.addDocument(migrated);

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                Query query =
                        new AlignedFieldQuery(
                                term(LEFT, "needle"),
                                term(RIGHT, "signal"),
                                leftField,
                                rightField,
                                0);
                assertEquals(Set.of("current-indexed-value"), matchingIds(searcher, query));
            }
        }
    }

    public void testCachedPositionScopesKeepTheirDistinctMatches() throws Exception {
        SchemaField leftField = schemaField(TEXT_LEFT);
        SchemaField rightField = schemaField(RIGHT);
        SpanQuery firstToken =
                new SpanPositionRangeQuery(new SpanTermQuery(new Term(TEXT_LEFT, "needle")), 0, 1);
        SpanQuery secondToken =
                new SpanPositionRangeQuery(new SpanTermQuery(new Term(TEXT_LEFT, "needle")), 1, 2);

        Query rightSignal = term(RIGHT, "signal");
        Query firstScope = new AlignedFieldQuery(firstToken, rightSignal, leftField, rightField, 0);
        Query secondScope =
                new AlignedFieldQuery(secondToken, rightSignal, leftField, rightField, 0);
        assertNotEquals(firstScope, secondScope);

        var analyzer = leftField.getType().getIndexAnalyzer();
        try (var directory = new ByteBuffersDirectory();
                var writer =
                        new IndexWriter(
                                directory,
                                new IndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            addCachedPositionDocument(
                    writer,
                    "first-token-scope",
                    new String[] {"needle padding", "padding"},
                    new String[] {"signal", "noise"});
            addCachedPositionDocument(
                    writer,
                    "second-token-scope",
                    new String[] {"padding needle", "padding"},
                    new String[] {"signal", "noise"});
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var cache = new LRUQueryCache(16, 1 << 20, leaf -> true, 10f);
                searcher.setQueryCache(cache);
                searcher.setQueryCachingPolicy(
                        new QueryCachingPolicy() {
                            @Override
                            public void onUse(Query query) {}

                            @Override
                            public boolean shouldCache(Query query) {
                                return true;
                            }
                        });

                var firstMatches = matchingIds(searcher, firstScope);
                assertEquals(Set.of("first-token-scope"), firstMatches);
                long hitsBefore = cache.getHitCount();
                Query equivalentFirstScope =
                        new AlignedFieldQuery(firstToken, rightSignal, leftField, rightField, 0);
                assertEquals(
                        Set.of("first-token-scope"), matchingIds(searcher, equivalentFirstScope));
                assertTrue(
                        "the equivalent positional scope should reuse the candidate filter",
                        cache.getHitCount() > hitsBefore);

                var secondMatches = matchingIds(searcher, secondScope);
                assertEquals(Set.of("second-token-scope"), secondMatches);
                var verifiedByQuery = Map.of(firstScope, firstMatches, secondScope, secondMatches);
                assertEquals(firstMatches, verifiedByQuery.get(equivalentFirstScope));
                assertEquals(secondMatches, verifiedByQuery.get(secondScope));
            }
        }
    }

    public void testQueryVisitorReceivesAlignedQueryAsAnOpaqueLeaf() {
        Query query = aligned(term(LEFT, "needle"), term(RIGHT, "signal"), 1);
        List<Query> leaves = new ArrayList<>();
        query.visit(
                new QueryVisitor() {
                    @Override
                    public void visitLeaf(Query leaf) {
                        leaves.add(leaf);
                    }
                });

        assertEquals(List.of(query), leaves);
    }

    private static void addCachedPositionDocument(
            IndexWriter writer, String id, String[] leftValues, String[] rightValues)
            throws Exception {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        for (String value : leftValues) {
            document.add(new TextField(TEXT_LEFT, value, Field.Store.YES));
        }
        for (String value : rightValues) {
            document.add(new StringField(RIGHT, value, Field.Store.YES));
        }
        writer.addDocument(document);
    }

    private static Set<String> matchingIds(IndexSearcher searcher, Query query) throws Exception {
        Set<String> ids = new HashSet<>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            ids.add(searcher.storedFields().document(hit.doc).get("id"));
        }
        return ids;
    }

    private static Query term(String field, String value) {
        return new TermQuery(new Term(field, value));
    }

    private AlignedFieldQuery aligned(Query left, Query right, int slop) {
        return new AlignedFieldQuery(left, right, schemaField(LEFT), schemaField(RIGHT), slop);
    }

    private SchemaField schemaField(String field) {
        return h.getCore().getLatestSchema().getField(field);
    }

    private void addDocument(String id, String[] leftValues, String[] rightValues) {
        addDocument(id, LEFT, leftValues, RIGHT, rightValues);
    }

    private void addDocument(
            String id,
            String leftField,
            String[] leftValues,
            String rightField,
            String[] rightValues) {
        List<String> fields = new ArrayList<>();
        fields.add("id");
        fields.add(Integer.toString(++nextId));
        fields.add("bibcode");
        fields.add(id);
        addValues(fields, leftField, leftValues);
        addValues(fields, rightField, rightValues);
        assertU(adoc(fields.toArray(String[]::new)));
    }

    private static void addValues(List<String> fields, String field, String[] values) {
        for (String value : values) {
            fields.add(field);
            fields.add(value);
        }
    }

    private void assertIds(Query query, String... expected) throws Exception {
        RefCounted<SolrIndexSearcher> reference = h.getCore().getSearcher();
        try {
            SolrIndexSearcher searcher = reference.get();
            Set<String> actual = new HashSet<>();
            for (var hit :
                    searcher.search(query, Math.max(1, searcher.getIndexReader().maxDoc()))
                            .scoreDocs) {
                actual.add(searcher.storedFields().document(hit.doc).get("bibcode"));
            }
            assertEquals(Set.of(expected), actual);
        } finally {
            reference.decref();
        }
    }

    private void clearAndCommit() {
        assertU(delQ("*:*"));
        assertU(commit());
    }
}
