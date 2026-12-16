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

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.common.SolrException;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TestCitationCacheRequiresUniqueKey extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        Path sourceSchema =
                Path.of(
                        SolrTestSetup.getRepoUrl(
                                        Path.of(
                                                "montysolr/src/test/resources/solr/collection1/conf/schema-citation-cache-docvalues.xml"))
                                .toURI());
        Path isolatedSchema =
                createTempDir("citation-cache-no-unique-key")
                        .resolve("schema-citation-cache-no-unique-key.xml");
        Files.writeString(
                isolatedSchema,
                Files.readString(sourceSchema).replace("<uniqueKey>id</uniqueKey>", ""));
        schemaString = isolatedSchema.toString();
        configString = "solr/collection1/conf/solrconfig-basic.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Test
    public void testBothCacheImplementationsRejectSchemasWithoutUniqueKeyBeforeBuildingMappings()
            throws Exception {
        try (SolrQueryRequest request = req("test");
                var docValues = new CitationLRUCacheDocValues<String, Integer>();
                var inverted = new CitationLRUCache<String, Integer>()) {
            assertRejectsSchemaWithoutUniqueKey(request.getSearcher(), docValues);
            assertRejectsSchemaWithoutUniqueKey(request.getSearcher(), inverted);
        }
    }

    private void assertRejectsSchemaWithoutUniqueKey(
            SolrIndexSearcher searcher, CitationCache<String, Integer> cache) {
        cache.init(
                Map.of(
                        "identifierFields",
                        "identifier",
                        "referenceFields",
                        "",
                        "citationFields",
                        "",
                        "autowarmCount",
                        "1"),
                null,
                null);

        SolrException error = expectThrows(SolrException.class, () -> cache.warm(searcher, null));
        assertTrue(error.getMessage(), error.getMessage().contains("schema is missing unique key"));
        assertEquals(0, cache.size());
    }
}
