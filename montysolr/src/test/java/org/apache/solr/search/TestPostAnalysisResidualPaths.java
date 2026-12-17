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

import java.nio.file.Paths;

/** Observable phrase-match contracts for raw paths recovered by post-analysis. */
public class TestPostAnalysisResidualPaths extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString =
                SolrTestSetup.getRepoUrl(
                                Paths.get("deploy/adsabs/server/solr/collection1/conf/schema.xml"))
                        .getFile();
        configString =
                SolrTestSetup.getRepoUrl(
                                Paths.get(
                                        "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml"))
                        .getFile();
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
        super.tearDown();
    }

    public void testRawAliasAlternativesKeepExactAndOneGapPhraseBoundaries() throws Exception {
        assertU(
                adoc(
                        "id",
                        "96331",
                        "bibcode",
                        "raw-alias-adjacent",
                        "title",
                        "very large array proposal"));
        assertU(
                adoc(
                        "id",
                        "96332",
                        "bibcode",
                        "raw-alias-one-gap",
                        "title",
                        "very large array distant proposal"));
        assertU(
                adoc(
                        "id",
                        "96333",
                        "bibcode",
                        "raw-alias-two-gaps",
                        "title",
                        "very large array distant red proposal"));
        assertU(
                adoc(
                        "id",
                        "96334",
                        "bibcode",
                        "raw-alias-reordered",
                        "title",
                        "large very array proposal"));
        assertU(adoc("id", "96335", "bibcode", "raw-alias-acronym", "title", "VLA proposal"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "title:\"VLA proposal\"", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='96331']",
                "//doc/str[@name='id'][.='96335']",
                "not(//doc/str[@name='id'][.='96332'])",
                "not(//doc/str[@name='id'][.='96333'])",
                "not(//doc/str[@name='id'][.='96334'])");

        assertQ(
                req("defType", "aqp", "q", "title:\"VLA proposal\"~1", "fl", "id"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='96331']",
                "//doc/str[@name='id'][.='96332']",
                "//doc/str[@name='id'][.='96335']",
                "not(//doc/str[@name='id'][.='96333'])",
                "not(//doc/str[@name='id'][.='96334'])");
    }

    public void testMixedWidthRawAliasesKeepInternalAndOuterGaps() throws Exception {
        assertU(
                adoc(
                        "id",
                        "96336",
                        "bibcode",
                        "raw-alias-expanded",
                        "title",
                        "national aeronautics and space administration very large array proposal"));
        assertU(adoc("id", "96337", "bibcode", "raw-alias-native", "title", "NASA VLA proposal"));
        assertU(
                adoc(
                        "id",
                        "96338",
                        "bibcode",
                        "raw-alias-mixed-one",
                        "title",
                        "NASA very large array proposal"));
        assertU(
                adoc(
                        "id",
                        "96339",
                        "bibcode",
                        "raw-alias-mixed-two",
                        "title",
                        "national aeronautics and space administration VLA proposal"));
        assertU(
                adoc(
                        "id",
                        "96340",
                        "bibcode",
                        "raw-alias-one-inter-alias-gap",
                        "title",
                        "national aeronautics and space administration observatory very large array proposal"));
        assertU(
                adoc(
                        "id",
                        "96341",
                        "bibcode",
                        "raw-alias-two-inter-alias-gaps",
                        "title",
                        "national aeronautics and space administration observatory deep very large array proposal"));
        assertU(
                adoc(
                        "id",
                        "96343",
                        "bibcode",
                        "raw-alias-transposed",
                        "title",
                        "national aeronautics and space administration array large very proposal"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "title:\"NASA VLA proposal\"", "fl", "id"),
                "//*[@numFound='4']",
                "//doc/str[@name='id'][.='96336']",
                "//doc/str[@name='id'][.='96337']",
                "//doc/str[@name='id'][.='96338']",
                "//doc/str[@name='id'][.='96339']",
                "not(//doc/str[@name='id'][.='96340'])",
                "not(//doc/str[@name='id'][.='96341'])",
                "not(//doc/str[@name='id'][.='96343'])");

        assertQ(
                req("defType", "aqp", "q", "title:\"NASA VLA proposal\"~1", "fl", "id"),
                "//*[@numFound='5']",
                "//doc/str[@name='id'][.='96336']",
                "//doc/str[@name='id'][.='96337']",
                "//doc/str[@name='id'][.='96338']",
                "//doc/str[@name='id'][.='96339']",
                "//doc/str[@name='id'][.='96340']",
                "not(//doc/str[@name='id'][.='96341'])",
                "not(//doc/str[@name='id'][.='96343'])");
    }
}
