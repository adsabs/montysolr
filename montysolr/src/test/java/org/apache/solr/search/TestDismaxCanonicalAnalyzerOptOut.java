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
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.schema.StrField;
import org.junit.BeforeClass;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class TestDismaxCanonicalAnalyzerOptOut extends SolrTestCaseJ4 {
    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path source = Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        Path fixture = createTempDir().resolve("schema.xml");
        Files.writeString(
                fixture,
                Files.readString(source)
                        .replace(
                                "<field name=\"unfielded_search\" type=\"ads_text\"",
                                "<field name=\"unfielded_search\" type=\"canonical_no_analyzer\"")
                        .replace(
                                "</types>",
                                """
                        <fieldType name="canonical_no_analyzer" class="%s"/>
                        </types>
                        """
                                        .formatted(
                                                ExactFieldWithoutQueryAnalyzer.class.getName())));
        SolrTestSetup.initCore(conf + "solrconfig.xml", fixture.toString());
    }

    public void testCanonicalFieldWithoutAQueryAnalyzerUsesTheTargetField() throws Exception {
        try (var request = req("q", "series:galaxy", "qf", "series", "tie", "0.1")) {
            var parser = new TestDismaxAnalyzerFallback.UnfieldedClauseParser(request);
            var expected =
                    new DisjunctionMaxQuery(
                            List.of(new TermQuery(new Term("series", "the"))), 0.1f);
            assertEquals(expected, parser.unfieldedClause("the"));
        }
    }

    public static final class ExactFieldWithoutQueryAnalyzer extends StrField {
        @Override
        public Analyzer getQueryAnalyzer() {
            return null;
        }
    }
}
