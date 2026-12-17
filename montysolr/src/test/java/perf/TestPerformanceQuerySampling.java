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
package perf;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.util.BytesRef;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.security.PermissionNameProvider;
import org.junit.BeforeClass;
import perf.CreatePerformanceQueriesHandler.FormattedQuery;
import perf.CreatePerformanceQueriesHandler.Formatter;
import perf.CreateQueries.TermFreq;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

public class TestPerformanceQuerySampling extends SolrTestCaseJ4 {
    @BeforeClass
    public static void beforeClass() throws Exception {
        String config = "solr/collection1/conf/";
        SolrTestSetup.initCore(config + "perf-solrconfig.xml", config + "schema-minimal.xml");
    }

    public void testQuerySamplingAdvertisesItsReadOnlyPurpose() {
        var handler = new CreatePerformanceQueriesHandler();
        assertEquals(PermissionNameProvider.Name.READ_PERM, handler.getPermissionName(null));
        assertTrue(handler.getDescription().contains("performance testing"));
    }

    public void testSampledQueriesDoNotAllContendForOneHashBucket() {
        var hashes = new HashSet<Integer>();
        for (int n = 0; n < 64; n++) {
            hashes.add(new FormattedQuery("title:survey" + n, 7).hashCode());
        }

        assertTrue(
                "64 distinct workload queries collapsed into " + hashes.size() + " hashes",
                hashes.size() >= 48);
    }

    public void testCompoundOutputsAreOmittedWhenTheLeftBucketIsEmpty() throws Exception {
        var sampler = new CreatePerformanceQueriesHandler();
        var output = new HashMap<String, String>();
        sampler.appendCompoundQueries(
                "title", output, new Random(1492), "HighFreq", terms(), "MedFreq", terms("galaxy"));

        assertEquals(Set.of(), output.keySet());
    }

    public void testCompoundOutputsAreOmittedWhenTheRightBucketIsEmpty() throws Exception {
        var sampler = new CreatePerformanceQueriesHandler();
        var output = new HashMap<String, String>();
        sampler.appendCompoundQueries(
                "title", output, new Random(1492), "HighFreq", terms("galaxy"), "MedFreq", terms());

        assertEquals(Set.of(), output.keySet());
    }

    public void testPairSamplerStopsAfterItsRequestedNumberOfQueries() throws Exception {
        var sampler = samplerWithLimit(2);
        var random =
                new Random(0) {
                    private int draws;

                    @Override
                    public int nextInt(int bound) {
                        assertTrue(
                                "sampler requested another pair after reaching its query limit",
                                draws < 4);
                        return draws++ / 2;
                    }
                };
        Set<FormattedQuery> entries =
                sampler.createEntries(
                        random, terms("alpha", "beta"), terms("gamma", "delta"), new Formatter());

        assertEquals(Set.of("alpha gamma\t#freq=7\n", "beta delta\t#freq=7\n"), rendered(entries));
    }

    public void testPairSamplerGivesUpWhenEveryCandidateIsRejected() throws Exception {
        var sampler = samplerWithLimit(1);
        var random =
                new Random(0) {
                    private int remaining = 20_000;

                    @Override
                    public int nextInt(int bound) {
                        assertTrue("sampler exhausted its retry budget", remaining-- > 0);
                        return 0;
                    }
                };
        var rejectAll =
                new Formatter() {
                    @Override
                    public FormattedQuery format(TermFreq first, TermFreq second) {
                        return null;
                    }
                };

        assertEquals(
                Set.of(), sampler.createEntries(random, terms("alpha"), terms("beta"), rejectAll));
    }

    public void testUnarySamplerAcceptsThreeCharacterTermsButNotShorterOnes() throws Exception {
        Set<FormattedQuery> entries =
                samplerWithLimit(4).createEntries(terms("at", "ion", "quasar"), new Formatter());

        assertEquals(Set.of("ion\t#freq=7\n", "quasar\t#freq=7\n"), rendered(entries));
    }

    public void testUnarySamplerIncludesTheRankedCandidateAtTheLegacyCutoff() throws Exception {
        Set<String> selected =
                rendered(
                        samplerWithLimit(1)
                                .createEntries(terms("alpha", "beta", "gamma"), new Formatter()));

        // The unary cutoff is inclusive, unlike the paired sampler's strict cap.
        assertEquals(Set.of("alpha\t#freq=7\n", "beta\t#freq=7\n"), selected);
    }

    private static CreatePerformanceQueriesHandler samplerWithLimit(int count) throws Exception {
        var sampler = new CreatePerformanceQueriesHandler();
        // Load the request's sampling settings without sampling any indexed field.
        try (var request =
                req(
                        "fields",
                        "not_a_benchmark_field",
                        "topN",
                        "1",
                        "numQueries",
                        Integer.toString(count))) {
            sampler.handleRequestBody(request, new SolrQueryResponse());
        }
        return sampler;
    }

    private static TermFreq[] terms(String... values) {
        TermFreq[] result = new TermFreq[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = new TermFreq(new BytesRef(values[i]), 7);
        }
        return result;
    }

    private static Set<String> rendered(Set<FormattedQuery> entries) {
        return entries.stream().map(FormattedQuery::toString).collect(Collectors.toSet());
    }
}
