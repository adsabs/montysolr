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

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queryparser.flexible.aqp.TestAnalyzerPositionPolicies;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.analysis.author.TestAuthorQueryProcessors;
import perf.TestCreateQueriesCli;

import java.io.File;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.concurrent.TimeUnit;

public class TestQueryWorkloadProgress extends LuceneTestCase {
    public void testPhraseScanningMakesProgressAcrossWordsSpacesAndPunctuation() throws Exception {
        assertCompletes(
                TestAnalyzerPositionPolicies.class,
                "testTrailingPunctuationDoesNotProduceAnOmittedWordOrRange");
    }

    public void testDismaxSplitMakesProgressAcrossEscapedWhitespace() throws Exception {
        assertCompletes(
                TestDismaxClauseBoundaries.class,
                "testSplitPreservesQuotedPhrasesAndEscapedWhitespace");
    }

    public void testCitationRebuildMakesProgressPastDeletedDocValuesRows() throws Exception {
        assertCompletes(
                TestCitationIncrementalWarm.class,
                "testRebuildAfterDeletionOnlyMapsLiveIndexIdentifiers");
    }

    public void testAuthorExpansionMakesProgressWhenAddingVariants() throws Exception {
        assertCompletes(
                TestAuthorQueryProcessors.class,
                "testTwoLetterAuthorPrefixesRespectBoundedRewriteSettings");
    }

    public void testBenchmarkGenerationMakesProgressWhenSamplingTermPairs() throws Exception {
        assertCompletes(
                TestCreateQueriesCli.class,
                "testCommandLineWritesEachQueryFamilyAndTheRankedTermBuckets");
    }

    private static void assertCompletes(Class<?> fixture, String method) throws Exception {
        var work = createTempDir();
        var log = work.resolve("worker.log");
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var child =
                new ProcessBuilder(
                                java.toString(),
                                "-ea",
                                "-esa",
                                "-Xmx512m",
                                "-XX:ActiveProcessorCount=2",
                                "-Djava.io.tmpdir=" + work,
                                "-Dmontysolr.repo.root="
                                        + Path.of(SolrTestSetup.getRepoUrl().toURI()),
                                "-Dtests.method=" + method,
                                "-cp",
                                childClasspath(),
                                "org.junit.runner.JUnitCore",
                                fixture.getName())
                        .directory(work.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        try {
            assertTrue(
                    fixture.getSimpleName()
                            + "."
                            + method
                            + " did not make progress within 20 seconds",
                    child.waitFor(20, TimeUnit.SECONDS));
            String output = Files.readString(log);
            assertEquals(output, 0, child.exitValue());
            assertTrue(output, output.contains("OK (1 test)"));
        } finally {
            if (child.isAlive()) {
                assertTrue(
                        "timed-out worker could not be stopped",
                        child.destroyForcibly().waitFor(5, TimeUnit.SECONDS));
            }
        }
    }

    private static String childClasspath() throws Exception {
        var entries = new LinkedHashSet<String>();
        // The optional path contains a single exact PIT-exported class for the forked check.
        String mutant = System.getProperty("montysolr.pit.progress.mutantClasspath");
        if (mutant != null) {
            entries.add(mutant);
        }
        for (ClassLoader loader = TestQueryWorkloadProgress.class.getClassLoader();
                loader != null;
                loader = loader.getParent()) {
            if (loader instanceof URLClassLoader urls) {
                for (var url : urls.getURLs()) {
                    if ("file".equals(url.getProtocol())) {
                        entries.add(Path.of(url.toURI()).toString());
                    }
                }
            }
        }
        Collections.addAll(
                entries, System.getProperty("java.class.path").split(File.pathSeparator));
        return String.join(File.pathSeparator, entries);
    }
}
