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
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.AlreadyClosedException;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.nio.file.Files;

public class TestCreateQueriesLifecycle extends LuceneTestCase {
    public void testQueryGenerationFlushesTheOutputAndReleasesTheIndexReaderAndDirectory()
            throws Exception {
        var output = createTempDir().resolve("queries.txt");
        try (var directory = new ByteBuffersDirectory();
                var report = Files.newBufferedWriter(output)) {
            try (var index = new IndexWriter(directory, new IndexWriterConfig())) {
                index.commit();
            }
            try (var reader = DirectoryReader.open(directory)) {
                report.write("Prefix3: ast*\n");
                CreateQueries.closeQueryFiles(report, reader, directory);

                assertEquals("Prefix3: ast*\n", Files.readString(output));
                expectThrows(IOException.class, () -> report.write("unexpected suffix"));
                assertEquals("index reader still has references", 0, reader.getRefCount());
                expectThrows(AlreadyClosedException.class, directory::listAll);
            }
        }
    }
}
