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
package org.apache.solr.handler.batch;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.nio.file.Files;

public class TestBatchTemporaryDirectory extends LuceneTestCase {
    public void testLastAllowedSuffixAndExhaustionDoNotCreateAnExtraDirectory() throws Exception {
        var root = createTempDir();
        String prefix = "occupied-";
        for (int i = 0; i < 9_999; i++) {
            Files.createFile(root.resolve(prefix + i));
        }

        var last = BatchHandler.createTempDir(root.toFile(), prefix);
        assertEquals(prefix + "9999", last.getName());
        assertTrue(last.isDirectory());

        var rejected =
                expectThrows(
                        IllegalStateException.class,
                        () -> BatchHandler.createTempDir(root.toFile(), prefix));
        assertTrue(
                rejected.getMessage(),
                rejected.getMessage().endsWith("occupied-0 to occupied-9999)"));
        assertFalse(Files.exists(root.resolve(prefix + "10000")));
    }
}
