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
import org.apache.lucene.search.Query;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public class TestDismaxLegacyOperators extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initLegacyVersionFixture() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path source = Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "solrconfig.xml")).toURI());
        Path fixture = createTempDir().resolve("solrconfig.xml");
        Files.writeString(
                fixture,
                Files.readString(source)
                        .replace(
                                "<luceneMatchVersion>9.0</luceneMatchVersion>",
                                "<luceneMatchVersion>6.0</luceneMatchVersion>"));
        SolrTestSetup.initCore(fixture.toString(), conf + "schema.xml");

        assertU(
                adoc(
                        "id",
                        "93301",
                        "bibcode",
                        "legacy-operator-both",
                        "keyword_facet",
                        "casecomet",
                        "keyword_facet",
                        "casenebula"));
        assertU(
                adoc(
                        "id",
                        "93302",
                        "bibcode",
                        "legacy-operator-comet-only",
                        "keyword_facet",
                        "casecomet"));
        assertU(
                adoc(
                        "id",
                        "93303",
                        "bibcode",
                        "legacy-operator-nebula-only",
                        "keyword_facet",
                        "casenebula"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testLegacyVersionDefaultsToRecognizingLowercaseOperators() throws Exception {
        String query = "casecomet or casenebula";
        try (var request = req("q", query, "qf", "keyword_facet", "q.op", "AND", "sow", "true")) {
            assertEquals(
                    Set.of(
                            "legacy-operator-both",
                            "legacy-operator-comet-only",
                            "legacy-operator-nebula-only"),
                    hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        query,
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "false",
                        "sow",
                        "true")) {
            assertEquals(Set.of("legacy-operator-both"), hits(request, parser(request).getQuery()));
        }
    }

    private static AqpExtendedDismaxQParser parser(SolrQueryRequest request) {
        return new AqpExtendedDismaxQParser(
                request.getParams().get("q"), null, request.getParams(), request);
    }

    private static Set<String> hits(SolrQueryRequest request, Query query) throws Exception {
        var searcher = request.getSearcher();
        Set<String> matches = new HashSet<>();
        for (var hit : searcher.search(query, 20).scoreDocs) {
            matches.add(searcher.storedFields().document(hit.doc).get("bibcode"));
        }
        return matches;
    }
}
