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

/** Consumer-visible routing coverage for indexed unfielded author names. */
public class TestUnfieldedAuthorRouting extends MontySolrQueryTestCase {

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

    public void testIndexedAuthorCanFollowScienceTermsInEitherNameOrder() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99801",
                        "bibcode",
                        "routing-author-after-science",
                        "author",
                        "Curie, Marie",
                        "abstract",
                        "quasar xray neutrino"));
        assertU(
                adoc(
                        "id",
                        "99802",
                        "bibcode",
                        "routing-author-science-decoy",
                        "author",
                        "Curie, Mark S",
                        "abstract",
                        "quasar xray neutrino"));
        assertU(commit("waitSearcher", "true"));

        // The indexed name is an exact term (without a trailing initial) and
        // follows two science tokens. Reversing the name words must select the
        // same author while the remaining science tokens are matched in abstract.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "quasar xray Marie Curie neutrino",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99801']");
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "quasar xray Curie Marie neutrino",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99801']");
    }

    public void testIndexedAuthorAtMaximumCandidatePositionRoutesBeforeOrdinaryFields()
            throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99821",
                        "bibcode",
                        "routing-author-at-max-position",
                        "author",
                        "Curie, Marie",
                        "abstract",
                        "quasar xray neutrino flare photon"));
        assertU(commit("waitSearcher", "true"));

        // The name's second word is at the configured maximum index. With qf
        // restricted to author, the abstract science terms can match only after
        // indexed author evidence selects the author-plus-keyword route.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "quasar xray neutrino flare Marie Curie",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99821']");

        // Moving the same indexed name one position later must not route it as
        // an author candidate; ordinary author-only matching has no such terms.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "quasar xray neutrino flare photon Marie Curie",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='0']");
    }

    public void testCompoundAuthorBoundaryAndUnderscoreControl() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99811",
                        "bibcode",
                        "routing-hyphenated-author-boundary",
                        "author",
                        "Smith, Jean-Luc",
                        "abstract",
                        "background neutrino"));
        assertU(commit("waitSearcher", "true"));

        // Hyphens normalize to spaces in author terms, making Jean a genuine
        // token boundary in Jean-Luc. The name follows a science token.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "background Jean Smith neutrino",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99811']");

        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99812",
                        "bibcode",
                        "routing-underscore-author-control",
                        "author",
                        "Smith_Jones, Jean",
                        "title",
                        "neutrino",
                        "abstract",
                        "background Jean Smith neutrino"));
        assertU(commit("waitSearcher", "true"));

        // Underscores are removed rather than becoming name-token boundaries:
        // Smith_Jones cannot supply the indexed prefix Smith. The abstract has
        // the apparent name and science terms, but a non-leading name has no
        // authorless fallback; title-only search must therefore remain empty.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "background Jean Smith neutrino",
                        "qf",
                        "title",
                        "fl",
                        "id"),
                "//*[@numFound='0']");
    }
}
