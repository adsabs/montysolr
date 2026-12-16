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
package org.apache.solr.handler.component;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.tests.util.LuceneTestCase.SuppressCodecs;
import org.apache.solr.common.util.Utils;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;

@SuppressCodecs({"Lucene3x", "SimpleText"})
public class TestWordCloudComponent extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        var schema = createTempDir("wordcloud-schema").resolve("schema.xml");
        try (var source =
                TestWordCloudComponent.class.getResourceAsStream(
                        "/solr/collection1/conf/schema-minimal.xml")) {
            var contents = new String(source.readAllBytes(), StandardCharsets.UTF_8);
            Files.writeString(
                    schema,
                    contents.replace(
                            "<dynamicField name=\"*\"",
                            "<field name=\"indexed_only\" type=\"text_ws\" indexed=\"true\" stored=\"false\" />\n"
                                    + "   <dynamicField name=\"*\""));
        }
        schemaString = schema.toString();
        configString = "solr/collection1/conf/solrconfig-wordcloud.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }


    public void createIndex() {
        assertU(adoc("id", "1", "recid", "1", "text", "who"));
        assertU(adoc("id", "2", "recid", "2", "text", "is stopword"));
        assertU(adoc("id", "3", "recid", "3", "text", "able"));
        assertU(adoc("id", "4", "recid", "4", "text", "to stopword"));
        assertU(adoc("id", "5", "recid", "5", "text", "exchange"));
        assertU(commit("waitSearcher", "true"));

        assertU(adoc("id", "16", "recid", "16", "text", "liberty"));
        assertU(adoc("id", "17", "recid", "17", "text", "for stopword"));
        assertU(adoc("id", "18", "recid", "18", "text", "safety"));
        assertU(adoc("id", "19", "recid", "19", "text", "deserves"));
        assertU(
                adoc(
                        "id",
                        "20",
                        "recid",
                        "20",
                        "text",
                        "neither who",
                        "indexed_only",
                        "privateword"));
        assertU(commit("waitSearcher", "true"));
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        createIndex();
    }

    @Test
    public void testTermFrequencyUsesReturnedDocumentsAndIdfUsesTheWholeIndex() throws Exception {
        try (var request =
                req("q", "id:20", "wt", "json", "wordcloud", "true", "wordcloud.fl", "text")) {
            var result = (Map<?, ?>) Utils.fromJSONString(h.query(request));
            var cloud = (Map<?, ?>) result.get("wordcloud");
            var text = (Map<?, ?>) cloud.get("text");
            var tf = (Map<?, ?>) text.get("tf");
            var idf = (Map<?, ?>) text.get("idf");

            assertEquals(
                    Map.of("neither", 1, "who", 1),
                    Map.of(
                            "neither",
                            ((Number) tf.get("neither")).intValue(),
                            "who",
                            ((Number) tf.get("who")).intValue()));
            assertEquals(tf.keySet(), idf.keySet());
            assertEquals(2, tf.size());
            assertEquals(1d, ((Number) idf.get("neither")).doubleValue(), 1e-12);
            assertEquals(Math.log10(5), ((Number) idf.get("who")).doubleValue(), 1e-12);
        }
    }

    @Test
    public void testWordCloudOmitsAnIndexedFieldThatIsNotStored() throws Exception {
        try (var request =
                req(
                        "q",
                        "indexed_only:privateword",
                        "wt",
                        "json",
                        "wordcloud",
                        "true",
                        "wordcloud.fl",
                        "indexed_only,text")) {
            var result = (Map<?, ?>) Utils.fromJSONString(h.query(request));
            assertEquals(
                    1L,
                    ((Number) ((Map<?, ?>) result.get("response")).get("numFound")).longValue());
            var cloud = (Map<?, ?>) result.get("wordcloud");
            assertEquals(Set.of("text"), cloud.keySet());
            var tf = (Map<?, ?>) ((Map<?, ?>) cloud.get("text")).get("tf");
            assertEquals(1, ((Number) tf.get("neither")).intValue());
        }
    }

    @Test
    public void testDescriptionIdentifiesBothWordCloudStatistics() {
        var description = new WordCloudComponent().getDescription();
        assertTrue(description, description.contains("TF"));
        assertTrue(description, description.contains("IDF"));
    }

    @Test
    public void testWordCloudCanBeDisabledEvenWhenFieldsAreRequested() throws Exception {
        assertQ(
                req("q", "id:20", "wordcloud", "false", "wordcloud.fl", "text"),
                "//*[@numFound='1']",
                "count(//lst[@name='wordcloud'])=0");
    }
}


