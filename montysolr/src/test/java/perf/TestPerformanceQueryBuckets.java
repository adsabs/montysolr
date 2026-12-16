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

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.BytesRef;
import perf.CreateQueries.TermFreq;

import java.util.Map;

public class TestPerformanceQueryBuckets extends LuceneTestCase {

    public void testExactHighAndMediumThresholdsRemainInTheHigherBucket() {
        TermFreq[] ranked = rankedTerms();
        assertEquals(
                Map.of(
                        "HighFreq", "alpha\\t=1000\nbeta\\t=100\n",
                        "MedFreq", "gamma\\t=99\ndelta\\t=10\n",
                        "LowFreq", "epsilon\\t=9\nzeta\\t=1\n"),
                new CreatePerformanceQueriesHandler().getTermQueries(ranked, ranked.length, 2));
    }

    public void testPerBucketLimitAllowsTheTopTermFromEachFrequencyRange() {
        TermFreq[] ranked = rankedTerms();
        assertEquals(
                Map.of(
                        "HighFreq", "alpha\\t=1000\n",
                        "MedFreq", "gamma\\t=99\n",
                        "LowFreq", "epsilon\\t=9\n"),
                new CreatePerformanceQueriesHandler().getTermQueries(ranked, ranked.length, 1));
    }

    private static TermFreq[] rankedTerms() {
        return new TermFreq[] {
            new TermFreq(new BytesRef("alpha"), 1000),
            new TermFreq(new BytesRef("beta"), 100),
            new TermFreq(new BytesRef("gamma"), 99),
            new TermFreq(new BytesRef("delta"), 10),
            new TermFreq(new BytesRef("epsilon"), 9),
            new TermFreq(new BytesRef("zeta"), 1)
        };
    }
}
