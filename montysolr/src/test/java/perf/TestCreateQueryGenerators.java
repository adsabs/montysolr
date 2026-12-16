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
package perf;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.tests.util.TestRuleLimitSysouts;
import org.apache.lucene.util.BytesRef;
import perf.CreateQueries.TermFreq;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

@TestRuleLimitSysouts.Limit(bytes = 65_536) // The CLI logs its selected fuzzy candidates.
public class TestCreateQueryGenerators extends LuceneTestCase {
    private static final int QUERY_COUNT = 500;

    public void testPrefixesSkipShortTermsAndDuplicatesBeforeTheCutoff() throws Exception {
        var output = new StringWriter();
        CreateQueries.makePrefixQueries(rankedTerms(), new BufferedWriter(output));

        List<String> expected = new ArrayList<>();
        for (int i = 0; i < QUERY_COUNT; i++) {
            expected.add("Prefix3: " + code(i) + "*");
        }
        assertEquals(expected, output.toString().lines().toList());
    }

    public void testWildcardsKeepTheFirstTwoAndLastCharactersAtTheCutoff() throws Exception {
        var output = new StringWriter();
        CreateQueries.makeWildcardQueries(rankedTerms(), new BufferedWriter(output));

        List<String> expected = new ArrayList<>();
        for (int i = 0; i < QUERY_COUNT; i++) {
            String code = code(i);
            expected.add("Wildcard: " + code.substring(0, 2) + "*" + code.charAt(2));
        }
        assertEquals(expected, output.toString().lines().toList());
    }

    public void testTooFewDistinctPrefixesReportsExhaustion() {
        var terms = new TermFreq[] {term("alpha", 2), term("alphabet", 1)};
        RuntimeException error =
                expectThrows(
                        RuntimeException.class,
                        () -> CreateQueries.makePrefixQueries(terms, new StringWriter()));
        assertEquals("not enough unique prefixes", error.getMessage());
    }

    public void testTooFewDistinctWildcardsReportsExhaustion() {
        var terms = new TermFreq[] {term("alternate", 2), term("alpine", 1)};
        RuntimeException error =
                expectThrows(
                        RuntimeException.class,
                        () -> CreateQueries.makeWildcardQueries(terms, new StringWriter()));
        assertEquals("not enough unique prefixes", error.getMessage());
    }

    public void testNumericRangesStayWithinOneDayAndSpanAtLeastThirtyThousandSeconds()
            throws Exception {
        var output = new StringWriter();
        var edgeDraws =
                new Random(0) {
                    private int draw;

                    @Override
                    public int nextInt(int bound) {
                        assertTrue("too many draws for 500 ranges", draw < 2 * QUERY_COUNT);
                        int current = draw++;
                        return current % 4 < 2 ? 0 : bound - 1;
                    }
                };
        CreateQueries.makeNRQs(edgeDraws, new BufferedWriter(output, 65_536));

        List<String> ranges = output.toString().lines().toList();
        assertEquals(QUERY_COUNT, ranges.size());
        assertEquals("IntNRQ: nrq//timesecnum 0 30000", ranges.get(0));
        assertEquals("IntNRQ: nrq//timesecnum 0 86399", ranges.get(1));
        for (String range : ranges) {
            assertTrue(range, range.startsWith("IntNRQ: nrq//timesecnum "));
            String[] fields = range.split(" ");
            assertEquals(4, fields.length);
            int start = Integer.parseInt(fields[2]);
            int end = Integer.parseInt(fields[3]);
            assertTrue(range, start >= 0 && end < 86_400 && end - start >= 30_000);
        }
    }

    public void testBooleanQueriesKeepTheirBucketsFrequenciesAndUniquePairs() throws Exception {
        TermFreq[] high = bucket("high", 33, 100);
        TermFreq[] medium = bucket("medium", 16, 50);
        TermFreq[] low = bucket("low", 16, 20);
        Map<String, Long> frequencies = new HashMap<>();
        for (var terms : List.of(high, medium, low)) {
            for (TermFreq term : terms) {
                frequencies.put(term.term.utf8ToString(), term.df);
            }
        }
        var output = new StringWriter();
        CreateQueries.makeAndOrQueries(
                new BoundedRandom(60_000), high, medium, low, new BufferedWriter(output));

        Map<String, Set<String>> groups = new HashMap<>();
        for (String line : output.toString().lines().toList()) {
            String[] header = line.split(": ", 2);
            String label = header[0];
            String[] entry = header[1].split(" # freq=", 2);
            assertTrue(
                    line, groups.computeIfAbsent(label, ignored -> new HashSet<>()).add(entry[0]));
            String[] pair = entry[0].split(" ");
            assertEquals(line, 2, pair.length);
            boolean required = label.startsWith("And");
            assertEquals(line, required, pair[0].startsWith("+") && pair[1].startsWith("+"));
            String first = required ? pair[0].substring(1) : pair[0];
            String second = required ? pair[1].substring(1) : pair[1];
            assertTrue(line, first.startsWith("high"));
            String suffix = label.substring(label.indexOf("High") + "High".length());
            switch (suffix) {
                case "High" ->
                        assertTrue(line, second.startsWith("high") && first.compareTo(second) < 0);
                case "Med" -> assertTrue(line, second.startsWith("medium"));
                case "Low" -> assertTrue(line, second.startsWith("low"));
                default -> fail("unexpected bucket in " + line);
            }
            String[] stats = entry[1].split(" ");
            assertEquals(line, frequencies.get(first).toString(), stats[0]);
            assertEquals(line, "freq=" + frequencies.get(second), stats[1]);
            if (label.equals("AndHighHigh")) {
                assertEquals(
                        line,
                        String.format(
                                "%.1f",
                                frequencies.get(first).floatValue() / frequencies.get(second)),
                        stats[2]);
            }
        }
        assertEquals(
                Set.of(
                        "AndHighHigh",
                        "AndHighMed",
                        "AndHighLow",
                        "OrHighHigh",
                        "OrHighMed",
                        "OrHighLow"),
                groups.keySet());
        for (Set<String> group : groups.values()) {
            assertEquals(QUERY_COUNT, group.size());
        }
    }

    public void testFuzzyAndRespellEmitThreeAlternativesForEachEligibleCandidate()
            throws Exception {
        var output = new StringWriter();
        Set<String> expected = new HashSet<>();
        var candidates = new TermFreq[QUERY_COUNT + 1];
        candidates[0] = term("kit0", 1); // Four characters, despite having nearby suggestions.
        for (int i = 0; i < QUERY_COUNT; i++) {
            String text = "kit" + (char) ('a' + i / 26) + (char) ('a' + i % 26);
            candidates[i + 1] = term(text, 1);
            expected.add(text);
        }

        try (var directory = new ByteBuffersDirectory();
                var writer = new IndexWriter(directory, new IndexWriterConfig())) {
            indexSpellings(writer, "kit0", 6, 2);
            try (var reader = DirectoryReader.open(writer)) {
                CreateQueries.makeFuzzyAndRespellQueries(
                        reader, "word", candidates, new BufferedWriter(output, 65_536));
            }
        }

        List<String> lines = output.toString().lines().toList();
        assertEquals(3 * QUERY_COUNT, lines.size());
        Set<String> respelled = new HashSet<>();
        for (int i = 0; i < lines.size(); i += 3) {
            assertTrue(lines.get(i + 2), lines.get(i + 2).startsWith("Respell: "));
            String term = lines.get(i + 2).substring("Respell: ".length());
            assertTrue("duplicate fuzzy candidate: " + term, respelled.add(term));
            assertEquals("Fuzzy1: " + term + "~1", lines.get(i));
            assertEquals("Fuzzy2: " + term + "~2", lines.get(i + 1));
        }
        assertEquals(expected, respelled);
    }

    public void testFuzzyRankDiscardsTheWeakestCandidateAndKeepsRelativePopularity()
            throws Exception {
        var output = new StringWriter();
        var candidates = new TermFreq[QUERY_COUNT + 1];
        Set<String> expected = new HashSet<>();
        for (int i = 0; i < QUERY_COUNT; i++) {
            String prefix = i % 2 == 0 ? "kit" : "sun";
            String text = prefix + (char) ('a' + i / 26) + (char) ('a' + i % 26);
            candidates[i] = term(text, 1);
            expected.add(text);
        }
        candidates[QUERY_COUNT] = term("owlaa", 1);

        try (var directory = new ByteBuffersDirectory();
                var writer = new IndexWriter(directory, new IndexWriterConfig())) {
            indexSpellings(writer, "kit0", 6, 4);
            indexSpellings(writer, "sun0", 6, 3);
            indexSpellings(writer, "owl0", 5, 2);
            try (var reader = DirectoryReader.open(writer)) {
                CreateQueries.makeFuzzyAndRespellQueries(reader, "word", candidates, output);
            }
        }

        List<String> selected =
                output.toString()
                        .lines()
                        .filter(line -> line.startsWith("Respell: "))
                        .map(line -> line.substring("Respell: ".length()))
                        .toList();
        assertEquals(QUERY_COUNT, selected.size());
        assertEquals(expected, new HashSet<>(selected));
        for (int i = 0; i < selected.size(); i++) {
            String candidate = selected.get(i);
            assertTrue(
                    "not ordered by suggestion popularity: " + candidate,
                    candidate.startsWith(i < QUERY_COUNT / 2 ? "sun" : "kit"));
        }
    }

    public void testFuzzyCountsCandidatesWithExactlyFivePopularSpellings() throws Exception {
        assertFuzzyCandidateCount(4, 2, 0);
        assertFuzzyCandidateCount(5, 2, 1);
    }

    public void testFuzzyDoesNotTreatSingleDocumentSpellingsAsPopular() throws Exception {
        assertFuzzyCandidateCount(6, 1, 0);
    }

    private static void assertFuzzyCandidateCount(
            int spellings, int documents, int expectedCandidates) throws IOException {
        try (var directory = new ByteBuffersDirectory();
                var writer = new IndexWriter(directory, new IndexWriterConfig())) {
            indexSpellings(writer, "kit0", spellings, documents);
            try (var reader = DirectoryReader.open(writer)) {
                var error =
                        expectThrows(
                                RuntimeException.class,
                                () ->
                                        CreateQueries.makeFuzzyAndRespellQueries(
                                                reader,
                                                "word",
                                                new TermFreq[] {term("kitaa", 1)},
                                                new StringWriter()));
                assertEquals(
                        "index is too small: only " + expectedCandidates + " top fuzzy terms",
                        error.getMessage());
            }
        }
    }

    private static void indexSpellings(IndexWriter writer, String prefix, int count, int documents)
            throws IOException {
        var document = new Document();
        for (int i = 0; i < count; i++) {
            document.add(new StringField("word", prefix + i, Field.Store.NO));
        }
        for (int i = 0; i < documents; i++) {
            writer.addDocument(document);
        }
    }

    public void testShingleQueriesIncludeThresholdsWithoutRepeatingPhrasesAcrossBuckets()
            throws Exception {
        var output = new StringWriter();
        var progress = new ByteArrayOutputStream();
        try (var directory = new ByteBuffersDirectory();
                var writer = new IndexWriter(directory, new IndexWriterConfig());
                var capture = new PrintStream(progress, true, StandardCharsets.UTF_8)) {
            indexShingleFixture(writer);

            try (var reader = DirectoryReader.open(writer)) {
                var previous = System.out;
                try {
                    System.setOut(capture);
                    CreateQueries.processShingles(reader, "word", new BufferedWriter(output));
                } finally {
                    System.setOut(previous);
                }
            }
        }

        String diagnostics = progress.toString(StandardCharsets.UTF_8);
        assertTrue(diagnostics, diagnostics.lines().anyMatch("Find phrase queries..."::equals));

        List<String> lines = output.toString().lines().toList();
        assertEquals(9 * QUERY_COUNT, lines.size());
        assertEquals("HighPhrase: \"headline peak\" # freq=2000|2000|2000", lines.getFirst());

        var phrases = new HashSet<String>();
        String[] labels = {"High", "Med", "Low"};
        int[] thresholds = {200, 20, 2};
        for (int bucket = 0; bucket < labels.length; bucket++) {
            String label = labels[bucket];
            int threshold = thresholds[bucket];
            boolean foundAtThreshold = false;
            for (int i = 0; i < QUERY_COUNT; i++) {
                int start = 3 * (bucket * QUERY_COUNT + i);
                String line = lines.get(start);
                String prefix = label + "Phrase: \"";
                assertTrue(line, line.startsWith(prefix));
                int end = line.indexOf("\" # freq=", prefix.length());
                assertTrue("missing frequency summary: " + line, end > prefix.length());
                String phrase = line.substring(prefix.length(), end);
                String frequencySummary = line.substring(end + 1);
                int firstBar = frequencySummary.indexOf('|');
                int frequency =
                        Integer.parseInt(frequencySummary.substring(" # freq=".length(), firstBar));
                assertTrue(line, frequency >= threshold);
                foundAtThreshold |= frequency == threshold;
                assertTrue("phrase appeared in two samples: " + phrase, phrases.add(phrase));
                assertEquals(
                        label + "SloppyPhrase: \"" + phrase + "\"~4" + frequencySummary,
                        lines.get(start + 1));
                assertEquals(
                        label + "SpanNear: near//" + phrase + frequencySummary,
                        lines.get(start + 2));
            }
            assertTrue(
                    label + " must include candidates at its frequency boundary", foundAtThreshold);
        }
    }

    public void testMalformedHighFrequencyShingleNamesTheOffendingTerm() throws Exception {
        assertRejectsMalformedShingle(200);
    }

    public void testMalformedMediumFrequencyShingleNamesTheOffendingTerm() throws Exception {
        assertRejectsMalformedShingle(20);
    }

    public void testMalformedLowFrequencyShingleNamesTheOffendingTerm() throws Exception {
        assertRejectsMalformedShingle(2);
    }

    private static void assertRejectsMalformedShingle(int frequency) throws Exception {
        String badTerm = "not a bigram";
        try (var directory = new ByteBuffersDirectory();
                var writer = new IndexWriter(directory, new IndexWriterConfig())) {
            var leading = new Document();
            leading.add(new StringField("word", "headline peak", Field.Store.NO));
            for (int i = 0; i < 2_000; i++) {
                writer.addDocument(leading);
            }
            var malformed = new Document();
            malformed.add(new StringField("word", badTerm, Field.Store.NO));
            for (int i = 0; i < frequency; i++) {
                writer.addDocument(malformed);
            }
            // Supply the required term count without moving any frequency boundary.
            indexShingles(writer, "filler", "unused", 49_998, 1);

            try (var reader = DirectoryReader.open(writer);
                    var output = new BufferedWriter(new StringWriter())) {
                var error =
                        expectThrows(
                                RuntimeException.class,
                                () -> CreateQueries.processShingles(reader, "word", output));
                assertEquals("expected two terms from " + badTerm, error.getMessage());
            }
        }
    }

    static void indexShingleFixture(IndexWriter writer) throws IOException {
        var leading = new Document();
        for (String term : List.of("headline peak", "headline", "peak")) {
            leading.add(new StringField("word", term, Field.Store.NO));
        }
        for (int i = 0; i < 2_000; i++) {
            writer.addDocument(leading);
        }
        indexShingles(writer, "common", "high", QUERY_COUNT, 200);
        indexShingles(writer, "regular", "medium", QUERY_COUNT, 20);
        indexShingles(writer, "rare", "low", QUERY_COUNT, 2);
        indexShingles(writer, "filler", "unused", 50_000 - 3 * QUERY_COUNT - 1, 1);
    }

    private static void indexShingles(
            IndexWriter writer, String first, String secondPrefix, int count, int documents)
            throws IOException {
        var document = new Document();
        for (int i = 0; i < count; i++) {
            document.add(new StringField("word", first + " " + secondPrefix + i, Field.Store.NO));
        }
        for (int i = 0; i < documents; i++) {
            writer.addDocument(document);
        }
    }

    private static TermFreq[] rankedTerms() {
        List<TermFreq> terms = new ArrayList<>();
        terms.add(term("ab", 1_000));
        for (int i = 0; i <= QUERY_COUNT; i++) {
            String code = code(i);
            terms.add(term(i == 0 ? code : code + "source" + code.charAt(2), 999 - i));
            if (i == 1) {
                terms.add(term("001duplicate1", 998));
            }
        }
        return terms.toArray(TermFreq[]::new);
    }

    private static TermFreq[] bucket(String prefix, int count, int initialFrequency) {
        var terms = new TermFreq[count];
        for (int i = 0; i < count; i++) {
            terms[i] = term(prefix + code(i), initialFrequency - i);
        }
        return terms;
    }

    private static String code(int value) {
        return Integer.toHexString(0x1000 + value).substring(1);
    }

    private static TermFreq term(String text, long frequency) {
        return new TermFreq(new BytesRef(text), frequency);
    }

    private static final class BoundedRandom extends Random {
        private int remaining;

        private BoundedRandom(int remaining) {
            super(1742);
            this.remaining = remaining;
        }

        @Override
        public int nextInt(int bound) {
            assertTrue("generator did not finish within its draw budget", remaining-- > 0);
            return super.nextInt(bound);
        }
    }
}
