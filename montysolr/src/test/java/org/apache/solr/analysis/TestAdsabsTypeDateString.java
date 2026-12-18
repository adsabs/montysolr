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

package org.apache.solr.analysis;


import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.search.BooleanQuery;
import org.junit.BeforeClass;

/**
 * Test for the date_string type
 */
public class TestAdsabsTypeDateString extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "schema.xml";

        configString = "solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        try {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        } finally {
            super.tearDown();
        }
    }

    private void indexDateFixture() throws Exception {
        assertU(addDocs("date", "2012-10-01T00:00:00Z"));
        assertU(addDocs("date", "2012-10-01T00:30:00Z"));
        assertU(addDocs("date", "2012-10-01T00:31:00Z"));
        assertU(addDocs("date", "2012-11-01T00:00:00Z"));
        assertU(addDocs("date", "2012-12-01T00:00:00Z"));

        assertU(addDocs("date", "2013-10-01T00:00:00Z"));
        assertU(addDocs("date", "2013-10-01T00:30:00Z"));
        assertU(addDocs("date", "2013-10-01T00:31:00Z"));
        assertU(addDocs("date", "2013-11-01T00:00:00Z"));
        assertU(addDocs("date", "2013-12-01T00:00:00Z"));

        assertU(addDocs("date", "1976-01-01T00:30:00Z", "title", "foo"));
        assertU(addDocs("date", "1976-01-02T00:30:00Z"));
        assertU(addDocs("date", "1976-02-01T00:30:00Z"));
        assertU(addDocs("date", "1976-01-02T00:30:00Z"));
        assertU(addDocs("date", "1976-12-30T00:30:00Z"));
        assertU(addDocs("date", "1977-01-01T00:30:00Z"));
        assertU(commit());
    }

    private void indexYearFixture() throws Exception {
        for (int i = 1900; i < 2025; i++) {
            assertU(addDocs("year", Integer.toString(i)));
        }
        assertU(commit());
    }

    private void indexDateAndYearFixture() throws Exception {
        indexDateFixture();
        indexYearFixture();
    }

    public void testDateFixtureDocumentCount() throws Exception {
        indexDateFixture();
        assertQ(req("q", "*:*"), "//*[@numFound='16']");
    }

    public void testSymbolicDateMathBounds() throws Exception {
        // test the query parser does the right thing
        //setDebug(true);


        // added symbolic date math parsing
        assertQueryEquals(req("defType", "aqp", "q", "date:[\"1976-12-30T00:30:00Z\" TO \"1977-12-30T00:30:00Z\"]"),
                "date:[220753800000 TO 252289800000]",
                null);
        assertQueryEquals(req("defType", "aqp", "q", "date:[\"1976-12-30T00:30:00Z\" TO \"1976-12-30T00:30:00Z+1YEAR\"]"),
                "date:[220753800000 TO 252289800000]",
                null);

        // will become: 1972-05-21T17:33:18.772Z
        assertQueryEquals(req("defType", "aqp", "q", "date:\"1972-05-20T17:33:18.772Z+1DAY\""),
                "date:[75317598000 TO 75317598000]",
                null);
        assertQueryEquals(req("defType", "aqp", "q", "date:\"1972-05-21T17:33:18.772Z\""),
                "date:[75317598000 TO 75317598000]",
                null);
    }

    public void testPartialDateRangeQueryParsing() throws Exception {
        // 2012-01-01T00:00:00 - 2012-02-01T00:00:00 ((excl - in solr 7.x last "1" gets removed before execution
        // (i.e. during query creation)
        assertQueryEquals(req("q", "pubdate:2012-01", "defType", "aqp"),
                "date:[1325376000000 TO 1328054399999]",
                null);
        assertQueryEquals(req("q", "pubdate:2012-00", "defType", "aqp"),
                "date:[1325376000000 TO 1328054399999]",
                null);

        // 2012-01-01T00:00:00 - 2013-01-01T00:00:00 (excl)
        assertQueryEquals(req("q", "pubdate:2012", "defType", "aqp"),
                "date:[1325376000000 TO 1356998399999]",
                null);
        // 2012-01-01T00:00:00 - 2012-01-01T23:59:59
        assertQueryEquals(req("q", "pubdate:[2012]", "defType", "aqp"),
                "date:[1325376000000 TO 1325462399000]",
                null);

        // 2012-01-01T00:00:00 - 2013-12-31T23:59:59
        assertQueryEquals(req("q", "pubdate:[2012 TO 2013]", "defType", "aqp"),
                "date:[1325376000000 TO 1388534399000]",
                null);

        // 2012-01-01T00:00:00 - 2013-01-31T23:59:59
        assertQueryEquals(req("q", "pubdate:[2012-01 TO 2013-01]", "defType", "aqp"),
                "date:[1325376000000 TO 1359676799000]",
                null);

        // 2012-01-01T00:30:00 - 2013-01-01T23:59:59
        assertQueryEquals(req("q", "pubdate:[2012-01-01 TO 2013-01-1]", "defType", "aqp"),
                "date:[1325377800000 TO 1357084799000]",
                null);
    }

    public void testPubdateCalendarDateMatching() throws Exception {
        indexDateAndYearFixture();
        assertQ(req("q", "pubdate:2012"), "//*[@numFound='5']",
                "//doc/str[@name='id'][.='0']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='3']",
                "//doc/str[@name='id'][.='4']"
        );


        // notice, if doc contains values "2012-10-00" "2012-10-01" without
        // specifying the seconds, it will be indexed into 00:00 of a day
        // but when you search for "2012-10-01" you will search everything
        // *after* the first 30mins of a day! If you want to get also the
        // 'zero' hour docs, you must search for '2012-01' or specify the
        // hour precisely
        assertQueryEquals(req("q", "pubdate:2012-10-01", "defType", "aqp"),
                "date:[1349051400000 TO 1349135999999]", null);
        assertQ(req("q", "pubdate:2012-10-01"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']"
        );

        assertQueryEquals(req("q", "pubdate:2012-11", "defType", "aqp"), "date:[1351728000000 TO 1354319999999]", null);
        assertQ(req("q", "pubdate:2012-11"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='3']");

        // notice, the pubdate search fails, but when we use date it works
        assertQueryEquals(req("q", "pubdate:2012-12-02", "defType", "aqp"),
                "date:[1354408200000 TO 1354492799999]", null);
        assertQ(req("q", "pubdate:2012-12-02"), "//*[@numFound='0']");

        assertQ(req("q", "date:2012-12-01T00\\:00\\:00Z"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='4']"
        );


        assertQueryEquals(req("q", "pubdate:[2012-10-00 TO 2012-12-02]", "defType", "aqp"),
                "date:[1349049600000 TO 1354492799000]", null);


        // search for any article from the 10th month
        assertQ(req("q", "pubdate:[2012-10-00 TO 2012-12-02]"), "//*[@numFound='5']",
                "//doc/str[@name='id'][.='0']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='3']",
                "//doc/str[@name='id'][.='4']"
        );

        // here we skip the the articles that were indexed with 2012-10-00 pubdate
        assertQ(req("q", "pubdate:[2012-10-01 TO 2012-12-02]"), "//*[@numFound='4']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='3']",
                "//doc/str[@name='id'][.='4']"
        );
    }

    public void testPubdateZeroComponentMatching() throws Exception {
        indexDateAndYearFixture();
        assertQ(req("q", "pubdate:1976"),
                "//*[@numFound='5']"
        );
        assertQ(req("q", "pubdate:1976-00"),  // 00 gets automatically translated into 1976-01-01 (includes 1976-01-00)
                "//*[@numFound='3']"
        );
        assertQ(req("q", "pubdate:1976-00-00"), // gets automatically translated into 01-01
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='10']"
        );
        assertQ(req("q", "pubdate:1976-00-32"), // nonsense, but should be parsed properly into 01-01
                "//*[@numFound='0']"
        );
        assertQ(req("q", "pubdate:1976-01-00"), // i refuse to parse '00' as 'search for whole month'
                "//*[@numFound='1']"
        );
        assertQ(req("q", "pubdate:1976-01-01"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='10']"
        );
        assertQ(req("q", "pubdate:1976-01-04"),
                "//*[@numFound='0']"
        );
    }

    public void testDateFieldRangeAndPubdateTextMatching() throws Exception {
        indexDateAndYearFixture();
        // and using the real date
        // TODO: this should work too: assertQ(req("q", "date:[\"2012-10-01T00:00:00\" TO \"2012-11-01T00:00:00Z\"]", "indent", "true"),
        assertQ(req("q", "date:[\"2012-10-01T00:00:00\" TO \"2012-12-01T00:00:00Z\"]", "indent", "true"),
                "//*[@numFound='5']",
                "//doc/str[@name='id'][.='0']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='3']",
                "//doc/str[@name='id'][.='4']"
        );

        assertQueryEquals(req("q", "pubdate:1976", "defType", "aqp"),
                "date:[189302400000 TO 220924799999]", null);
        // github#19 - 'pubdate:2013 foobarbaz' doesn't play nicely in range queries
        assertQ(req("q", "pubdate:1976 foo", "qf", "title keyword"),
                "//*[@numFound='1']"
        );
        assertQueryEquals(req("q", "pubdate:2013 foo",
                        "defType", "aqp", "qf", "title keyword"),
                "+date:[1356998400000 TO 1388534399999] +(keyword:foo | title:foo)",
                BooleanQuery.class);
        assertQueryEquals(req("q", "pubdate:2013 title:foo",
                        "defType", "aqp", "qf", "title keyword"),
                "+date:[1356998400000 TO 1388534399999] +title:foo",
                BooleanQuery.class);
    }

    public void testIndexstampRangeMatching() throws Exception {
        indexDateAndYearFixture();
        // indexstamp range queries were not properly parsed
        assertQueryEquals(req("q", "indexstamp:[\"2012-10-01T00:00:00.000Z\" TO \"2021-12-01T00:00:00.000Z\"]",
                        "defType", "aqp"),
                "indexstamp:[1349049600000 TO 1638316800000]",
                null);

        assertQ(req("q", "indexstamp:[\"2012-10-01T00:00:00.000\" TO \"2121-12-01T00:00:00.000Z\"]", "indent", "true"),
                "//*[@numFound='141']"
        );
    }

    public void testPubdateSearchWithTitleTerms() throws Exception {
        indexDateFixture();
        assertQ(req("q", "pubdate:1976 foo", "qf", "title keyword"),
                "//*[@numFound='1']"
        );
    }

    public void testYearFieldQueries() throws Exception {
        indexYearFixture();
        /**
         * year field
         */

        for (int i = 1900; i < 2025; i++) {
            // Test unfielded year queries
            assertQ(req("q", Integer.toString(i)),
                    "//*[@numFound='1']"
            );

            // Test fielded year queries
            assertQ(req("q", "year:" + i),
                    "//*[@numFound='1']"
            );
        }

        assertQ(req("q", "year:1900-1950"),
                "//*[@numFound='51']"
        );
        assertQ(req("q", "year:\"1900-1950\""),
                "//*[@numFound='51']"
        );
        assertQ(req("q", "1900-1950"),
                "//*[@numFound='51']"
        );

        assertQ(req("q", "year:[* TO 1950]"),
                "//*[@numFound='51']"
        );
        assertQ(req("q", "year:-1950"),
                "//*[@numFound='51']"
        );

        assertQ(req("q", "year:[1900 TO *]"),
                "//*[@numFound='125']"
        );
        assertQ(req("q", "year:1900-"),
                "//*[@numFound='125']"
        );
    }

    public void testRelativeDateMathQuery() throws Exception {
        indexDateFixture();
        /*
         * symbolic date math
         */

        assertQ(req("q", "pubdate:[NOW-60YEARS TO *] foo", "qf", "title keyword"),
                "//*[@numFound='1']"
        );

    }
    public void testDateComponentWidthQueries() throws Exception {
        String[] ids = {"9401", "9402", "9403", "9404", "9405", "9406", "9407"};
        String idsFilter = "{!terms f=id}9401,9402,9403,9404,9405,9406,9407";
        try {
            // Keep dates at the boundaries where zero padding changes the parsed
            // precision, and where a one-digit day must match its two-digit form.
            assertU(addDocs("id", "9401", "date", "2014-01-01T00:00:00Z"));
            assertU(addDocs("id", "9402", "date", "2014-01-01T00:30:00Z"));
            assertU(addDocs("id", "9403", "date", "2014-05-31T23:59:59Z"));
            assertU(addDocs("id", "9404", "date", "2014-06-01T00:00:00Z"));
            assertU(addDocs("id", "9405", "date", "2016-01-01T00:00:00Z"));
            assertU(addDocs("id", "9406", "date", "2016-01-01T00:30:00Z"));
            assertU(addDocs("id", "9407", "date", "2016-01-31T00:30:00Z"));
            assertU(commit());

            assertQ(req("q", "pubdate:[2014-00 TO 2014-06]", "fq", idsFilter),
                    "//*[@numFound='4']");
            assertQ(req("q", "pubdate:[2014-00-00 TO 2014-06-00]", "fq", idsFilter),
                    "//*[@numFound='4']");
            assertQ(req("q", "pubdate:[2014-00-0 TO 2014-06-0]", "fq", idsFilter),
                    "//*[@numFound='4']");

            assertQ(req("q", "pubdate:[2016-01-01 TO 2016-01-31]", "fq", idsFilter),
                    "//*[@numFound='2']");
            assertQ(req("q", "pubdate:[2016-01-1 TO 2016-01-31]", "fq", idsFilter),
                    "//*[@numFound='2']");
        } finally {
            for (String id : ids) {
                assertU(delI(id));
            }
            assertU(commit());
        }
    }


    public void testBareYearRangeBoundary() throws Exception {
        String[] ids = {"9301", "9302", "9303", "9304", "9305", "9306", "9307", "9308"};
        String idsFilter = "{!terms f=id}9301,9302,9303,9304,9305,9306,9307,9308";
        try {
            assertU(addDocs("id", "9303", "date", "1976-01-01T00:30:00Z", "title", "foo"));
            assertU(addDocs("id", "9304", "date", "1976-01-02T00:30:00Z"));
            assertU(addDocs("id", "9305", "date", "1976-02-01T00:30:00Z"));
            assertU(addDocs("id", "9306", "date", "1976-01-02T00:30:00Z"));
            assertU(addDocs("id", "9307", "date", "1976-12-30T00:30:00Z"));
            assertU(addDocs("id", "9308", "date", "1977-01-01T00:30:00Z"));
            assertU(addDocs("id", "9301", "date", "2000-12-31T23:59:59.999Z"));
            assertU(addDocs("id", "9302", "date", "2001-01-01T00:00:00Z"));
            assertU(commit());

            assertQ(req("q", "1000-2000", "fl", "id,date", "fq", idsFilter),
                    "//*[@numFound='7']",
                    "//doc/str[@name='id'][.='9301']"
            );
            assertQ(req("q", "2001-2001", "fl", "id,date", "fq", idsFilter),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9302']"
            );
        } finally {
            for (String id : ids) {
                assertU(delI(id));
            }
            assertU(commit());
        }
    }
}
