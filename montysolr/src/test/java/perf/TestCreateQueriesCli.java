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
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

public class TestCreateQueriesCli extends LuceneTestCase {
    public void testCommandLineWritesEachQueryFamilyAndTheRankedTermBuckets() throws Exception {
        var work = createTempDir();
        var index = Files.createDirectory(work.resolve("index"));
        try (var directory = FSDirectory.open(index);
                var writer = new IndexWriter(directory, new IndexWriterConfig())) {
            TestCreateQueryGenerators.indexShingleFixture(writer);
            indexTerms(writer, i -> "h" + digits(i, 3), 35, 201);
            indexTerms(writer, i -> "h" + digits(i + 35, 3), 475, 200);
            indexTerms(writer, i -> "m" + digits(i, 2) + "z", 510, 20);
            indexTerms(writer, i -> "kit0" + i, 6, 2);
            indexTerms(writer, i -> "kit" + (char) ('a' + i / 26) + (char) ('a' + i % 26), 500, 1);
            // Two shingle components above are also unigrams. Supply the rest with short,
            // unique terms that cannot also become fuzzy candidates.
            int shortTerms = 50_000 - 2 - 510 - 510 - 6 - 500;
            indexTerms(
                    writer, i -> (i < 46_656 ? "a" : "b") + digits(i % 46_656, 3), shortTerms, 1);
        }

        var output = work.resolve("queries.txt");
        PrintStream previous = System.out;
        var buffer = new ByteArrayOutputStream();
        try (var progress = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(progress);
            try {
                CreateQueries.main(new String[] {index.toString(), "word", output.toString()});
            } finally {
                System.setOut(previous);
            }
        }
        assertNoOpenOutputDescriptor(output);
        String progress = buffer.toString(StandardCharsets.UTF_8);
        for (String line :
                List.of(
                        "Find top df terms...",
                        "512 high freq terms",
                        "510 medium freq terms",
                        "48972 low freq terms",
                        "Find top fuzzy/respell terms...",
                        "1000 of 50000...")) {
            assertTrue(
                    "missing CLI progress: " + line,
                    progress.lines().anyMatch(s -> s.strip().equals(line)));
        }
        assertTrue("accepted fuzzy candidate was not reported", progress.contains("kitaa score="));
        assertTrue("exported fuzzy candidate was not reported", progress.contains("kitaa freq="));

        Map<String, Integer> counts = new HashMap<>();
        try (var lines = Files.lines(output)) {
            lines.forEach(
                    line -> {
                        String family = line.substring(0, line.indexOf(':'));
                        counts.merge(family, 1, Integer::sum);
                        switch (family) {
                            case "HighTerm" ->
                                    assertTrue(
                                            line,
                                            line.endsWith("freq=200")
                                                    || line.endsWith("freq=201")
                                                    || line.endsWith("freq=2000"));
                            case "MedTerm" -> assertTrue(line, line.endsWith("freq=20"));
                            case "LowTerm" ->
                                    assertTrue(
                                            line,
                                            line.endsWith("freq=1") || line.endsWith("freq=2"));
                        }
                    });
        }
        Map<String, Integer> expected = new HashMap<>();
        for (String family :
                List.of(
                        "HighTerm",
                        "MedTerm",
                        "LowTerm",
                        "Prefix3",
                        "IntNRQ",
                        "Wildcard",
                        "AndHighHigh",
                        "AndHighMed",
                        "AndHighLow",
                        "OrHighHigh",
                        "OrHighMed",
                        "OrHighLow",
                        "HighPhrase",
                        "HighSloppyPhrase",
                        "HighSpanNear",
                        "MedPhrase",
                        "MedSloppyPhrase",
                        "MedSpanNear",
                        "LowPhrase",
                        "LowSloppyPhrase",
                        "LowSpanNear",
                        "Fuzzy1",
                        "Fuzzy2",
                        "Respell")) {
            expected.put(family, 500);
        }
        assertEquals(expected, counts);
    }

    private static void assertNoOpenOutputDescriptor(Path output) throws IOException {
        var descriptors = Path.of("/proc/self/fd");
        if (Files.isReadable(descriptors)) {
            // Lucene can wrap the fixture path in a test filesystem; procfs uses the native
            // provider.
            Path nativeOutput = Path.of(output.toAbsolutePath().toString());
            try (var entries = Files.newDirectoryStream(descriptors)) {
                for (Path descriptor : entries) {
                    try {
                        assertFalse(
                                "CLI left the query output file open",
                                Files.isSameFile(nativeOutput, descriptor));
                    } catch (NoSuchFileException ignored) {
                        // Another thread may close a descriptor while the list is being read.
                    }
                }
            }
        }
    }

    private static void indexTerms(
            IndexWriter writer, IntFunction<String> termAt, int count, int documents)
            throws IOException {
        var document = new Document();
        for (int i = 0; i < count; i++) {
            document.add(new StringField("word", termAt.apply(i), Field.Store.NO));
        }
        for (int i = 0; i < documents; i++) {
            writer.addDocument(document);
        }
    }

    private static String digits(int ordinal, int width) {
        String text = Integer.toString(ordinal, 36);
        return "0".repeat(width - text.length()) + text;
    }
}
