/**
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.solr.core;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.handler.AdsConfigHandler;
import org.apache.solr.security.PermissionNameProvider.Name;
import org.junit.BeforeClass;

import java.util.Set;

public class TestExtendedConfig extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-minimal.xml";

        configString = "solr/collection1/conf/extended-solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }

    public void testNamedAndScalarConfigurationSections() {
        AdsConfigHandler handler = handler();
        SolrParams defaults = handler.getParams("defaults");
        assertEquals("false", defaults.get("spellcheck.onlyMorePopular"));
        SolrParams test = handler.getParams("testVal");
        assertEquals("testValue", test.get("testVal"));
    }

    public void testListConfigurationPreservesValuesAndUnknownSectionsAreEmpty() {
        AdsConfigHandler handler = handler();
        assertTrue(handler.hasParams("query"));
        SolrParams query = handler.getParams("query");
        assertEquals(Set.of("all", "false"), Set.of(query.get("0"), query.get("1")));

        assertFalse(handler.hasParams("unconfigured"));
        assertFalse(handler.getParams("unconfigured").getParameterNamesIterator().hasNext());
    }

    public void testHandlerDefaultsReachTheRequest() {
        assertQ(
                req("qt", "/ads-config", "echoParams", "all"),
                "//lst[@name='params']/str[@name='spellcheck.count'][.='1']");
    }

    public void testDescriptionReportsInitializedConfigurationSections() {
        String description = handler().getDescription();
        assertTrue(description, description.startsWith("Current config: "));
        assertTrue(description, description.contains("spellcheck.count=1"));
        assertTrue(description, description.contains("testVal=testValue"));
    }

    public void testHandlerAdvertisesTheCoreEditPermission() {
        assertEquals(Name.CORE_EDIT_PERM, handler().getPermissionName(null));
    }

    private static AdsConfigHandler handler() {
        return (AdsConfigHandler) h.getCore().getRequestHandler("/ads-config");
    }
}