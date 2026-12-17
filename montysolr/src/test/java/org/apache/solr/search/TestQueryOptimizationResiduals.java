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

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.junit.BeforeClass;

/** Consumer-visible coverage for query optimization and exact identifier parsing. */
public class TestQueryOptimizationResiduals extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "schema.xml";
        configString = "solrconfig.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        try {
            clearFixtureIndex();
        } finally {
            super.tearDown();
        }
    }

    private void clearFixtureIndex() throws Exception {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testRootPureNegativeQueryMatchesOnlyDocumentsOutsideItsExclusion()
            throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "99801",
                            "bibcode",
                            "optimization-negative-hit",
                            "title",
                            "quartzprobe"));
            assertU(
                    adoc(
                            "id",
                            "99802",
                            "bibcode",
                            "optimization-negative-control",
                            "title",
                            "galaxyprobe"));
            assertU(adoc("id", "99803", "bibcode", "optimization-negative-missing-field"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req("defType", "aqp", "q", "-title:quartzprobe", "fl", "id"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='99802']",
                    "//doc/str[@name='id'][.='99803']",
                    "//doc/str[@name='id'][not(.='99801')]");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testArxivPrefixSearchesTheExactIndexedIdentifier() throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "99811",
                            "bibcode",
                            "identifier-arxiv-match",
                            "identifier",
                            "arXiv:2301.01234"));
            assertU(
                    adoc(
                            "id",
                            "99812",
                            "bibcode",
                            "identifier-arxiv-longer-decoy",
                            "identifier",
                            "arXiv:2301.012345"));
            assertU(
                    adoc(
                            "id",
                            "99813",
                            "bibcode",
                            "identifier-arxiv-title-decoy",
                            "title",
                            "arXiv:2301.01234"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req("defType", "aqp", "q", "arXiv:2301.01234", "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='99811']",
                    "//doc/str[@name='id'][not(.='99812')]",
                    "//doc/str[@name='id'][not(.='99813')]");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testExplicitIdentifierFieldOverridesTheDoiPrefixDefault() throws Exception {
        assertU(
                adoc(
                        "id",
                        "99821",
                        "bibcode",
                        "qualified-identifier-match",
                        "identifier",
                        "10.1192/qualified"));
        assertU(adoc("id", "99822", "bibcode", "qualified-doi-decoy", "doi", "10.1192/qualified"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "identifier:doi:10.1192/qualified", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99821']");
    }

    public void testExplicitIdentifierFieldRetainsTheSciXPrefixOnTheIndexedTerm() throws Exception {
        assertU(
                adoc(
                        "id",
                        "99825",
                        "bibcode",
                        "qualified-scix-match",
                        "identifier",
                        "scix:kabc-dxyz-42mn"));
        assertU(
                adoc(
                        "id",
                        "99826",
                        "bibcode",
                        "unqualified-scix-lookalike",
                        "identifier",
                        "kabc-dxyz-42mn"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "identifier:scix:kabc-dxyz-42mn", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99825']");
    }

    public void testGroupedDoiQueryAppliesTheDoiFieldToBothAlternatives() throws Exception {
        assertU(adoc("id", "99831", "bibcode", "doi-group-first", "doi", "10.1191/first"));
        assertU(adoc("id", "99832", "bibcode", "doi-group-second", "doi", "10.1191/second"));
        assertU(adoc("id", "99833", "bibcode", "doi-group-other", "doi", "10.1191/other"));
        assertU(
                adoc(
                        "id",
                        "99834",
                        "bibcode",
                        "doi-group-wrong-field",
                        "identifier",
                        "10.1191/first"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "doi:(\"10.1191/first\" OR \"10.1191/second\")",
                        "fl",
                        "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='99831']",
                "//doc/str[@name='id'][.='99832']");
    }

    public void testDoiWildcardMatchesOnlyDocumentsWithADoiWhenEnabled() throws Exception {
        assertU(adoc("id", "99841", "bibcode", "doi-wildcard-first", "doi", "10.1191/first"));
        assertU(adoc("id", "99842", "bibcode", "doi-wildcard-second", "doi", "10.1191/second"));
        assertU(
                adoc(
                        "id",
                        "99843",
                        "bibcode",
                        "doi-wildcard-other-field",
                        "identifier",
                        "10.1191/first"));
        assertU(commit("waitSearcher", "true"));

        for (String query : new String[] {"doi:*", "doi:\\*"}) {
            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            query,
                            "fl",
                            "id",
                            "qt",
                            "/query",
                            "aqp.allow.leading_wildcard",
                            "true"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='99841']",
                    "//doc/str[@name='id'][.='99842']");
        }
    }

    public void testIdentifierPrefixWithoutAValueIsRejected() throws Exception {
        assertQEx(
                "An identifier prefix requires a value", req("defType", "aqp", "q", "arXiv:"), 400);
    }
}
