package perf;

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

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.util.LogListener;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestCreateQueries extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        String configDirectory = "solr/collection1/conf/";
        Path original =
                Path.of(
                        TestCreateQueries.class
                                .getResource("/" + configDirectory + "schema-minimal.xml")
                                .toURI());
        Path fixture = createTempDir().resolve("schema.xml");
        Files.writeString(
                fixture,
                Files.readString(original)
                        .replace(
                                "</fields>",
                                """
                <field name="indexed_only" type="text_ws" indexed="true" stored="false"/>
                <field name="stored_only" type="text_ws" indexed="false" stored="true"/>
                <field name="workload_literal" type="string" indexed="true" stored="true"/>
                </fields>
                """));
        SolrTestSetup.initCore(configDirectory + "perf-solrconfig.xml", fixture.toString());
    }

    private void indexWorkloadTerms() {
        assertU(adoc("id", "1", "text", "who"));
        assertU(adoc("id", "2", "text", "is stopword giving some changes for collocations"));
        assertU(adoc("id", "3", "text", "able maple tree"));
        assertU(adoc("id", "4", "text", "to stopword or not to stop word"));
        assertU(adoc("id", "5", "text", "exchange change"));
        assertU(adoc("id", "16", "text", "liberty property"));
        assertU(adoc("id", "17", "text", "for stopword buzz word"));
        assertU(adoc("id", "18", "text", "safety gives you neither"));
        assertU(adoc("id", "19", "text", "deserves preserve deserters"));
        assertU(adoc("id", "20", "text", "neither"));
        assertU(commit());
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        clearIndex();
    }

    @Test
    public void testGeneratedWorkloadIncludesTermWildcardAndFuzzyQueries() throws Exception {
        indexWorkloadTerms();

        assertQ(req("qt", "/perf", "fields", "text,id", "topN", "10",
                        "numQueries", "5", "defType", "aqp"),
                "//lst[@name='text']/str[@name='termQueriesHighFreq'][contains(text(),'for\t#freq=2')]",
                "//lst[@name='text']/str[@name='wildcardQueriesBeginStarHighFreq'][contains(text(),'*rd\t#freq=2')]",
                "//lst[@name='text']/str[@name='wildcardQueriesEndStarHighFreq'][contains(text(),'wo*\t#freq=2')]",
                "//lst[@name='text']/str[@name='wildcardQueriesMidStarHighFreq'][contains(text(),'wo*d\t#freq=2')]",
                "//lst[@name='text']/str[@name='fuzzyQueries1HighFreq'][contains(text(),'\"stopword\"~1\t#freq=3')]",
                "//lst[@name='text']/str[@name='fuzzyQueries2HighFreq'][contains(text(),'\"stopword\"~2\t#freq=3')]"
        );


        assertQ(req("qt", "/perf", "fields", "text,nonfield", "topN", "10",
                        "numQueries", "5", "runTotalHitsResolution", "true", "defType", "aqp"),
                "//lst[@name='text']/str[@name='termQueriesHighFreq'][contains(text(),'for\t#freq=2')]",
                "//lst[@name='text']/str[@name='wildcardQueriesBeginStarHighFreq'][contains(text(),'*word\t#freq=3\t#numFound=3')]",
                "//lst[@name='text']/str[@name='wildcardQueriesEndStarHighFreq'][contains(text(),'wo*\t#freq=2\t#numFound=2')]",
                "//lst[@name='text']/str[@name='wildcardQueriesMidStarHighFreq'][contains(text(),'wo*d\t#freq=2\t#numFound=2')]",
                "//lst[@name='text']/str[@name='fuzzyQueries1HighFreq'][contains(text(),'\"stopword\"~1\t#freq=3\t#numFound=3')]",
                "//lst[@name='text']/str[@name='fuzzyQueries2HighFreq'][contains(text(),'\"stopword\"~2\t#freq=3\t#numFound=3')]",
                "//lst[@name='nonfield']/str[@name='error'][contains(text(),'does not exist')]"
        );

    }

    @Test
    public void testFrequencyBucketsUseNonoverlappingDocFreqRanges() throws Exception {
        for (int i = 0; i < 2000; i++) {
            String terms = "dominanttoken";
            if (i < 20) {
                terms += " mediumtoken";
            }
            if (i < 2) {
                terms += " cutofftoken";
            }
            if (i == 0) {
                terms += " raretoken";
            }
            assertU(adoc("id", "frequency-" + i, "bucket", terms));
        }
        assertU(commit());

        assertQ(
                req(
                        "qt",
                        "/perf",
                        "fields",
                        "bucket",
                        "topN",
                        "4",
                        "numQueries",
                        "1",
                        "defType",
                        "aqp",
                        "runTotalHitsResolution",
                        "true"),
                "//lst[@name='bucket']/str[@name='termQueriesHighFreq'][contains(text(),'dominanttoken\t#freq=2000')]",
                "//lst[@name='bucket']/str[@name='termQueriesMedFreq'][contains(text(),'mediumtoken\t#freq=20')]",
                "//lst[@name='bucket']/str[@name='wildcardQueriesBeginStarMedFreq'][contains(text(),'#numFound=20')]",
                "//lst[@name='bucket']/str[@name='wildcardQueriesEndStarMedFreq'][contains(text(),'#numFound=20')]",
                "//lst[@name='bucket']/str[@name='wildcardQueriesMidStarMedFreq'][contains(text(),'#numFound=20')]",
                "//lst[@name='bucket']/str[@name='fuzzyQueries1MedFreq'][contains(text(),'#numFound=20')]",
                "//lst[@name='bucket']/str[@name='fuzzyQueries2MedFreq'][contains(text(),'#numFound=20')]",
                "//lst[@name='bucket']/str[@name='termQueriesLowFreq'][contains(text(),'raretoken\t#freq=1')]",
                "//lst[@name='bucket']/str[@name='termQueriesLowFreq'][not(contains(text(),'cutofftoken'))]",
                "//lst[@name='bucket']/str[@name='booleanHighFreqOrMedFreq'][contains(text(),'#numFound=')]",
                "//lst[@name='bucket']/str[@name='booleanHighFreqAndLowFreq'][contains(text(),'#numFound=1')]");
    }

    @Test
    public void testDefaultFieldSelectionRequiresBothIndexingAndStorage() {
        assertU(
                adoc(
                        "id",
                        "perf-default-fields",
                        "indexed_only",
                        "spectrometer",
                        "stored_only",
                        "telescope"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("qt", "/perf", "topN", "1", "numQueries", "1", "defType", "aqp"),
                "/response/lst[@name='id']",
                "not(/response/lst[@name='indexed_only'])",
                "not(/response/lst[@name='stored_only'])");
        assertQ(
                req(
                        "qt",
                        "/perf",
                        "fields",
                        "indexed_only",
                        "topN",
                        "1",
                        "numQueries",
                        "1",
                        "defType",
                        "aqp"),
                "/response/lst[@name='indexed_only']/str[@name='termQueriesHighFreq'][contains(.,'spectrometer')]");
    }

    @Test
    public void testHighFrequencyBucketIncludesTheOneTenthBoundary() {
        for (int i = 0; i < 10; i++) {
            assertU(
                    adoc(
                            "id",
                            "perf-high-boundary-" + i,
                            "bucket",
                            i == 0 ? "dominanttoken boundarytoken" : "dominanttoken"));
        }
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req(
                        "qt",
                        "/perf",
                        "fields",
                        "bucket",
                        "topN",
                        "2",
                        "numQueries",
                        "2",
                        "defType",
                        "aqp"),
                "/response/lst[@name='bucket']/str[@name='termQueriesHighFreq'][contains(.,'dominanttoken\t#freq=10')]",
                "/response/lst[@name='bucket']/str[@name='termQueriesHighFreq'][contains(.,'boundarytoken\t#freq=1')]",
                "not(/response/lst[@name='bucket']/str[@name='termQueriesMedFreq'])");
    }

    @Test
    public void testGeneratedBooleanAndProximityQueriesReportResolvedHitCounts() {
        for (int i = 0; i < 3; i++) {
            assertU(
                    adoc(
                            "id",
                            "perf-pairs-" + i,
                            "bucket",
                            "alphaprobe betaprobe alphaprobe betaprobe"));
        }
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req(
                        "qt",
                        "/perf",
                        "fields",
                        "bucket",
                        "topN",
                        "2",
                        "numQueries",
                        "1",
                        "defType",
                        "aqp",
                        "runTotalHitsResolution",
                        "true"),
                "//lst[@name='bucket']/str[@name='booleanHighFreqOrHighFreq'][contains(.,'#numFound=3')]",
                "//lst[@name='bucket']/str[@name='booleanHighFreqAndHighFreq'][contains(.,'#numFound=3')]",
                "//lst[@name='bucket']/str[@name='booleanHighFreqNear5HighFreq'][contains(.,'#numFound=3')]",
                "//lst[@name='bucket']/str[@name='booleanHighFreqNear2HighFreq'][contains(.,'#numFound=3')]",
                "//lst[@name='bucket']/str[@name='booleanHighFreqNotHighFreq'][contains(.,'#numFound=0')]");
    }

    @Test
    public void testResolvedWorkloadReportsTheNumberOfCandidatesLeftAtTheHundredQueryBoundary() {
        assertU(
                adoc(
                        "id",
                        "perf-progress-boundary",
                        "bucket",
                        "alpine birch cedar delta elm fir ginkgo hazel iris juniper"));
        assertU(commit("waitSearcher", "true"));

        var prefix = "Resolving performance queries (total hits) to go: ";
        try (var progress =
                LogListener.info(CreatePerformanceQueriesHandler.class).substring(prefix)) {
            assertQ(
                    req(
                            "qt",
                            "/perf",
                            "fields",
                            "bucket",
                            "topN",
                            "10",
                            "numQueries",
                            "100",
                            "defType",
                            "aqp",
                            "runTotalHitsResolution",
                            "true"),
                    "//lst[@name='bucket']/str[@name='booleanHighFreqOrHighFreq'][contains(.,'#numFound=1')]");
            long completed =
                    progress.getQueue().stream()
                            .filter(
                                    event ->
                                            event.getMessage()
                                                    .getFormattedMessage()
                                                    .equals(prefix + "0"))
                            .count();
            progress.getQueue().clear();
            assertEquals(
                    "each of the five compound families has exactly 100 candidates", 5L, completed);
        }
    }

    @Test
    public void testValidationRemovesMalformedGeneratedQueriesAndPreservesRequestParameters()
            throws Exception {
        assertU(adoc("id", "perf-literal-bracket", "workload_literal", "aaaa["));
        assertU(commit("waitSearcher", "true"));

        try (var request =
                req(
                        "fields",
                        "workload_literal",
                        "topN",
                        "1",
                        "numQueries",
                        "1",
                        "defType",
                        "lucene",
                        "df",
                        "id",
                        "aqp.allow.leading_wildcard",
                        "false")) {
            var response = new SolrQueryResponse();
            new CreatePerformanceQueriesHandler().handleRequestBody(request, response);
            var workload = (Map<?, ?>) response.getValues().get("workload_literal");
            assertTrue(
                    workload.toString(),
                    workload.get("wildcardQueriesEndStarHighFreq").toString().contains("aa*"));
            assertEquals("", workload.get("wildcardQueriesBeginStarHighFreq"));
            assertEquals("id", request.getParams().get("df"));
            assertFalse(request.getParams().getBool("aqp.allow.leading_wildcard"));
        }
    }

    @Test
    public void testTopTermsExcludeColonAndShingleHoleTerms() throws Exception {
        try (ByteBuffersDirectory directory = new ByteBuffersDirectory()) {
            try (IndexWriter writer =
                    new IndexWriter(directory, new IndexWriterConfig(new KeywordAnalyzer()))) {
                addTermDocs(writer, "alpha", 3);
                addTermDocs(writer, "a:b", 9);
                addTermDocs(writer, "alpha beta", 4);
                addTermDocs(writer, "gamma delta", 2);
                addTermDocs(writer, "_ alpha", 10);
                addTermDocs(writer, "omega _", 11);
            }

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                CreateQueries.TermFreq[] terms =
                        CreateQueries.getTopTermsByDocFreq(reader, "f", 1, false);
                assertEquals(1, terms.length);
                assertEquals("alpha", terms[0].term.utf8ToString());
                assertEquals(3L, terms[0].df);

                try {
                    CreateQueries.getTopTermsByDocFreq(reader, "f", 2, false);
                    fail("Expected a clear error when fewer than topN plain terms exist");
                } catch (RuntimeException expected) {
                    assertTrue(expected.getMessage().startsWith("index is too small"));
                }

                CreateQueries.TermFreq[] shingles =
                        CreateQueries.getTopTermsByDocFreq(reader, "f", 2, true);
                assertEquals(2, shingles.length);
                assertEquals("alpha beta", shingles[0].term.utf8ToString());
                assertEquals(4L, shingles[0].df);
                assertEquals("gamma delta", shingles[1].term.utf8ToString());
                assertEquals(2L, shingles[1].df);
            }
        }
    }

    @Test
    public void testTopTermsAreLimitedAndSortedByDescendingDocumentFrequency() throws Exception {
        try (ByteBuffersDirectory directory = new ByteBuffersDirectory()) {
            try (IndexWriter writer =
                    new IndexWriter(directory, new IndexWriterConfig(new KeywordAnalyzer()))) {
                addTermDocs(writer, "alpha", 1);
                addTermDocs(writer, "beta", 4);
                addTermDocs(writer, "gamma", 2);
            }

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                CreateQueries.TermFreq[] terms =
                        CreateQueries.getTopTermsByDocFreq(reader, "f", 2, false);
                assertEquals(2, terms.length);
                assertEquals("beta", terms[0].term.utf8ToString());
                assertEquals(4L, terms[0].df);
                assertEquals("gamma", terms[1].term.utf8ToString());
                assertEquals(2L, terms[1].df);
            }
        }
    }

    @Test
    public void testTopTermQueueUsesStrictLongFrequencyOrdering() {
        var low = new CreateQueries.TermFreq(new BytesRef("alpha"), 1L);
        var high = new CreateQueries.TermFreq(new BytesRef("beta"), 1L << 32);
        var tied = new CreateQueries.TermFreq(new BytesRef("gamma"), 1L << 32);

        assertTrue(CreateQueries.hasLowerDocumentFrequency(low, high));
        assertFalse(CreateQueries.hasLowerDocumentFrequency(high, low));
        assertFalse(CreateQueries.hasLowerDocumentFrequency(high, tied));
        assertFalse(CreateQueries.hasLowerDocumentFrequency(tied, high));
        assertFalse(CreateQueries.hasLowerDocumentFrequency(high, high));
    }

    @Test
    public void testTopTermsKeepAllEqualFrequencyTermsWhenTheyFit() throws Exception {
        try (ByteBuffersDirectory directory = new ByteBuffersDirectory()) {
            try (IndexWriter writer =
                    new IndexWriter(directory, new IndexWriterConfig(new KeywordAnalyzer()))) {
                addTermDocs(writer, "alpha", 2);
                addTermDocs(writer, "beta", 2);
                addTermDocs(writer, "gamma", 2);
            }

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                CreateQueries.TermFreq[] terms =
                        CreateQueries.getTopTermsByDocFreq(reader, "f", 3, false);
                Set<String> actualTerms = new HashSet<>();
                for (CreateQueries.TermFreq term : terms) {
                    assertEquals(2L, term.df);
                    actualTerms.add(term.term.utf8ToString());
                }
                assertEquals(Set.of("alpha", "beta", "gamma"), actualTerms);
            }
        }
    }

    private void addTermDocs(IndexWriter writer, String term, int count) throws IOException {
        for (int i = 0; i < count; i++) {
            Document doc = new Document();
            doc.add(new StringField("f", term, Field.Store.NO));
            writer.addDocument(doc);
        }
    }
}


