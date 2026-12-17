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
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.SlowFuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsCarefulAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.DeletedQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.file.Paths;

public class TestCarefulAnalyzerBoundaries extends SolrTestCaseJ4 {

    @BeforeClass
    public static void loadSchema() throws Exception {
        SolrTestSetup.initCore(
                SolrTestSetup.getRepoUrl(
                                Paths.get(
                                        "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml"))
                        .getFile(),
                TestAqpAdsabsSolrSearch.getSchemaFile());
    }

    @Test
    public void normalizesTextWithoutMovingTheWildcardOperator() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer = new StandardAnalyzer()) {
            AqpAdsabsCarefulAnalyzerProcessor processor = processor(request, analyzer);
            assertWildcard(processor, "title", "?GALAXY", "?galaxy");
            assertWildcard(processor, "title", "GALAXY?", "galaxy?");
            assertWildcard(processor, "title", "*GALAXY", "*galaxy");
            assertWildcard(processor, "title", "GALAXY*", "galaxy*");
        }
    }

    @Test
    public void defersComplexOrMultiTokenWildcardsRatherThanLosingTheirPattern() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer = new StandardAnalyzer()) {
            AqpAdsabsCarefulAnalyzerProcessor processor = processor(request, analyzer);
            assertWildcard(processor, "title", "GAL?AXY", "GAL?AXY");
            assertWildcard(processor, "title", "GAL*AXY", "GAL*AXY");
            assertWildcard(processor, "title", "*GALAXY?", "*GALAXY?");
            assertWildcard(processor, "title", "GALAXY/CLUSTER*", "GALAXY/CLUSTER*");
        }
    }

    @Test
    public void preservesCaseOnStringFields() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer = new StandardAnalyzer()) {
            assertWildcard(processor(request, analyzer), "id", "ABC*", "ABC*");
        }
    }

    @Test
    public void normalizesSlowFuzzyWithoutDiscardingItsSimilarityOrSourceSpan() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer = new StandardAnalyzer()) {
            var processor = processor(request, analyzer);
            var normalized =
                    (SlowFuzzyQueryNode)
                            processor.process(
                                    new SlowFuzzyQueryNode("title", "GALAXY", 0.6f, 8, 14));
            assertEquals("galaxy", normalized.getTextAsString());
            assertEquals(0.6f, normalized.getSimilarity(), 0f);
            assertEquals(8, normalized.getBegin());
            assertEquals(14, normalized.getEnd());
        }
    }

    @Test
    public void omitsFuzzyTermsWithNoAnalyzedTokens() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer = new StandardAnalyzer()) {
            assertTrue(
                    processor(request, analyzer)
                                    .process(new FuzzyQueryNode("title", "---", 1f, 0, 3))
                            instanceof DeletedQueryNode);
        }
    }

    @Test
    public void defersFuzzyTermsThatWouldSplitIntoMultipleAnalyzedTokens() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer = new StandardAnalyzer()) {
            String input = "GALAXY/CLUSTER";
            var normalized =
                    (FuzzyQueryNode)
                            processor(request, analyzer)
                                    .process(
                                            new FuzzyQueryNode(
                                                    "title", input, 1f, 6, 6 + input.length()));

            assertEquals(input, normalized.getTextAsString());
            assertEquals(1f, normalized.getSimilarity(), 0f);
            assertEquals(6, normalized.getBegin());
            assertEquals(6 + input.length(), normalized.getEnd());
        }
    }

    private static AqpAdsabsCarefulAnalyzerProcessor processor(
            SolrQueryRequest request, Analyzer analyzer) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(request);
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        var processor = new AqpAdsabsCarefulAnalyzerProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static void assertWildcard(
            AqpAdsabsCarefulAnalyzerProcessor processor,
            String field,
            String input,
            String expected)
            throws Exception {
        var rewritten =
                (WildcardQueryNode)
                        processor.process(
                                new WildcardQueryNode(field, input, 8, input.length() + 8));
        assertEquals(field, rewritten.getFieldAsString());
        assertEquals(expected, rewritten.getTextAsString());
        assertEquals(8, rewritten.getBegin());
        assertEquals(input.length() + 8, rewritten.getEnd());
    }
}
