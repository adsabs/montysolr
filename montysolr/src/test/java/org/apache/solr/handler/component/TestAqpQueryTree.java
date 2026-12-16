/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.handler.component;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.common.util.Utils;
import org.junit.BeforeClass;

import java.util.List;
import java.util.Map;

public class TestAqpQueryTree extends MontySolrQueryTestCase {
    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-minimal.xml";
        configString = "solr/collection1/conf/solrconfig-qtree.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    public void testJsonTreeKeepsTheFieldAndBothTermsAtTheirSourceOffsets() throws Exception {
        var response =
                (Map<?, ?>)
                        Utils.fromJSONString(
                                h.query(req("qt", "/qtree", "q", "title:joe doe", "wt", "json")));
        var tree = (Map<?, ?>) Utils.fromJSONString((String) response.get("qtree"));
        assertEquals("DEFOP", tree.get("label"));
        assertEquals(2, ((List<?>) tree.get("children")).size());
        assertToken(tree, "title", 0, 4);
        assertToken(tree, "joe", 6, 8);
        assertToken(tree, "doe", 10, 12);
    }

    public void testXmlResponseContainsAnXmlTreeRatherThanJsonText() throws Exception {
        assertQ(
                req("qt", "/qtree", "q", "title:joe doe", "wt", "xml"),
                "//str[@name='qtree'][contains(., '<astOPERATOR label=\"DEFOP\"')]",
                "//str[@name='qtree'][contains(., 'value=\"joe\" start=\"6\" end=\"8\"')]");
    }

    public void testDisabledTreeDoesNotParseMalformedInput() throws Exception {
        assertQ(
                req("qt", "/qtree", "q", "title:(", "qtree", "false", "wt", "xml"),
                "not(/response/str[@name='qtree'])",
                "not(/response/str[@name='qtreeError'])");
    }

    public void testAdminMetadataDistinguishesAnUnspecifiedDescriptionFromAnEmptyLabel() {
        assertQ(
                req("qt", "/admin/mbeans", "cat", "OTHER", "key", "qtree", "wt", "xml"),
                "//lst[@name='solr-mbeans']/lst[@name='OTHER']/lst[@name='qtree']/null[@name='description']");
    }

    public void testNonAqpParserDoesNotReturnAnAqpTree() throws Exception {
        assertQ(
                req("qt", "/qtree", "q", "title:joe", "defType", "lucene", "wt", "xml"),
                "not(/response/str[@name='qtree'])",
                "not(/response/str[@name='qtreeError'])");
    }

    public void testMalformedAqpInputPublishesAnErrorInsteadOfATree() throws Exception {
        assertQ(
                req("qt", "/qtree", "q", "title:(", "wt", "xml"),
                "not(//str[@name='qtree'])",
                "//str[@name='qtreeError'][contains(., 'title:(')]");
    }

    public void testMalformedLocalParametersPublishAnErrorBeforeParserSelection() throws Exception {
        assertQ(
                req(
                        "qt",
                        "/qtree",
                        "q",
                        "{!term f=id v='unterminated",
                        "defType",
                        "lucene",
                        "wt",
                        "xml"),
                "not(//str[@name='qtree'])",
                "//str[@name='qtreeError'][string-length(normalize-space(.)) > 0]");
    }

    private static void assertToken(Map<?, ?> tree, String input, int start, int end) {
        var token = findToken(tree, input);
        assertNotNull(input, token);
        assertEquals(start, ((Number) token.get("start")).intValue());
        assertEquals(end, ((Number) token.get("end")).intValue());
    }

    private static Map<?, ?> findToken(Map<?, ?> tree, String input) {
        if (input.equals(tree.get("input"))) {
            return tree;
        }
        if (tree.get("children") instanceof List<?> children) {
            for (Object child : children) {
                var token = findToken((Map<?, ?>) child, input);
                if (token != null) {
                    return token;
                }
            }
        }
        return null;
    }
}
