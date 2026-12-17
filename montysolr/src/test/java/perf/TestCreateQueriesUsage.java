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

import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.search.spell.DirectSpellChecker;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

public class TestCreateQueriesUsage extends LuceneTestCase {
    public void testWrongArityPrintsUsageAndExitsWithoutACrash() throws Exception {
        var work = createTempDir();
        var stdout = work.resolve("stdout");
        var stderr = work.resolve("stderr");
        String classpath =
                String.join(
                        File.pathSeparator,
                        classLocation(CreateQueries.class),
                        classLocation(DirectoryReader.class),
                        classLocation(DirectSpellChecker.class));
        // Put an exact PIT-exported class first when checking a mutant outside the PIT JVM.
        String exportedMutant = System.getProperty("montysolr.pit.cli.mutantClasspath");
        if (exportedMutant != null) {
            classpath = exportedMutant + File.pathSeparator + classpath;
        }
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process process =
                new ProcessBuilder(java.toString(), "-cp", classpath, CreateQueries.class.getName())
                        .directory(work.toFile())
                        .redirectOutput(stdout.toFile())
                        .redirectError(stderr.toFile())
                        .start();
        try {
            assertTrue("benchmark CLI did not exit", process.waitFor(10, TimeUnit.SECONDS));
            String errors = Files.readString(stderr);
            assertEquals(errors, 1, process.exitValue());
            assertEquals(
                    System.lineSeparator()
                            + "Usage: java perf.CreateQueries /path/to/shingled/index fieldName queriesFileOut"
                            + System.lineSeparator(),
                    Files.readString(stdout));
            assertFalse(errors, errors.contains("Exception in thread"));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
    }

    private static String classLocation(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }
}
