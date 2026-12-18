/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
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

/** Consumer-visible regression coverage for AQP date range parsing and matching. */
public class TestDateQueryResiduals extends MontySolrQueryTestCase {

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

    private void addCalendarDate(String id, String date, String year) throws Exception {
        assertU(adoc("id", id, "bibcode", "date-query-residual-" + id, "date", date, "year", year));
    }

    private void addYear(String id, String year) throws Exception {
        assertU(adoc("id", id, "bibcode", "date-query-residual-" + id, "year", year));
    }

    private void indexCalendarFixture() throws Exception {
        addCalendarDate("98101", "1999-12-31T23:59:59Z", "1999");
        addCalendarDate("98102", "2000-01-01T00:00:00Z", "2000");
        addCalendarDate("98103", "2000-02-28T00:29:59Z", "2000");
        addCalendarDate("98104", "2000-02-29T00:29:59Z", "2000");
        addCalendarDate("98105", "2000-02-29T00:30:00Z", "2000");
        addCalendarDate("98106", "2000-02-29T23:59:59Z", "2000");
        addCalendarDate("98107", "2000-03-01T00:00:00Z", "2000");
        addCalendarDate("98108", "2001-01-01T00:00:00Z", "2001");
        addCalendarDate("98109", "2001-12-31T23:59:59Z", "2001");
        addCalendarDate("98110", "2002-01-01T00:00:00Z", "2002");
        addYear("98111", "2000");
        addYear("98112", "2001");
        addYear("98113", "2002");
        assertU(commit("waitSearcher", "true"));
    }

    public void testImplicitAndExplicitYearDateRangesRespectCalendarBoundaries() throws Exception {
        indexCalendarFixture();
        String fixtureIds =
                "{!terms f=id}98101,98102,98103,98104,98105,98106,98107,98108,98109,98110,98111,98112,98113";

        // Bare year ranges search both year-only records and the configured date field.
        assertQ(
                req("defType", "aqp", "q", "2000-2001", "fl", "id", "fq", fixtureIds),
                "//*[@numFound='10']",
                "//doc/str[@name='id'][.='98102']",
                "//doc/str[@name='id'][.='98103']",
                "//doc/str[@name='id'][.='98104']",
                "//doc/str[@name='id'][.='98105']",
                "//doc/str[@name='id'][.='98106']",
                "//doc/str[@name='id'][.='98107']",
                "//doc/str[@name='id'][.='98108']",
                "//doc/str[@name='id'][.='98109']",
                "//doc/str[@name='id'][.='98111']",
                "//doc/str[@name='id'][.='98112']");

        // An explicit date field stays on the date timeline and excludes year-only records.
        assertQ(
                req("defType", "aqp", "q", "date:(2000-2001)", "fl", "id", "fq", fixtureIds),
                "//*[@numFound='8']",
                "//doc/str[@name='id'][.='98102']",
                "//doc/str[@name='id'][.='98103']",
                "//doc/str[@name='id'][.='98104']",
                "//doc/str[@name='id'][.='98105']",
                "//doc/str[@name='id'][.='98106']",
                "//doc/str[@name='id'][.='98107']",
                "//doc/str[@name='id'][.='98108']",
                "//doc/str[@name='id'][.='98109']");

        // Quoted full year ranges remain ranges through the ADSABS pre-analysis stage.
        assertQ(
                req("defType", "aqp", "q", "year:\"2000-2001\"", "fl", "id", "fq", fixtureIds),
                "//*[@numFound='10']",
                "//doc/str[@name='id'][.='98102']",
                "//doc/str[@name='id'][.='98103']",
                "//doc/str[@name='id'][.='98104']",
                "//doc/str[@name='id'][.='98105']",
                "//doc/str[@name='id'][.='98106']",
                "//doc/str[@name='id'][.='98107']",
                "//doc/str[@name='id'][.='98108']",
                "//doc/str[@name='id'][.='98109']",
                "//doc/str[@name='id'][.='98111']",
                "//doc/str[@name='id'][.='98112']");
    }

    public void testShortYearRangeEdgesAndDescendingRangeError() throws Exception {
        addYear("98201", "2017");
        addYear("98202", "2018");
        addYear("98203", "2019");
        addYear("98204", "2020");
        addYear("98205", "2021");
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "year:2018-20", "fl", "id"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='98202']",
                "//doc/str[@name='id'][.='98203']",
                "//doc/str[@name='id'][.='98204']");
        assertQEx(
                "A descending abbreviated year range is rejected",
                req("defType", "aqp", "q", "year:1998-02"),
                400);
    }

    public void testHumanizedOpenRangesRemainOpenRatherThanBorrowingTheOtherDate()
            throws Exception {
        addCalendarDate("98301", "1990-01-01T00:00:00Z", "1990");
        addCalendarDate("98302", "2000-02-01T00:00:00Z", "2000");
        addCalendarDate("98303", "2000-02-29T23:59:59Z", "2000");
        addCalendarDate("98304", "2000-03-01T00:00:00Z", "2000");
        addCalendarDate("98305", "2010-01-01T00:00:00Z", "2010");
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "pubdate:[* TO 2000-02]", "fl", "id"),
                "//*[@numFound='3']",
                "//doc/str[@name='id'][.='98301']",
                "//doc/str[@name='id'][.='98302']",
                "//doc/str[@name='id'][.='98303']");
        assertQ(
                req("defType", "aqp", "q", "pubdate:[2000-02 TO *]", "fl", "id"),
                "//*[@numFound='4']",
                "//doc/str[@name='id'][.='98302']",
                "//doc/str[@name='id'][.='98303']",
                "//doc/str[@name='id'][.='98304']",
                "//doc/str[@name='id'][.='98305']");
    }

    public void testHumanizedMonthRangeDoesNotIncludeMarchMidnight() throws Exception {
        indexCalendarFixture();
        assertQ(
                req("defType", "aqp", "q", "pubdate:[2000-02 TO 2000-02]", "fl", "id"),
                "//*[@numFound='4']",
                "//doc/str[@name='id'][.='98103']",
                "//doc/str[@name='id'][.='98104']",
                "//doc/str[@name='id'][.='98105']",
                "//doc/str[@name='id'][.='98106']");
    }

    public void testDisjointHumanizedMonthsKeepTheirOwnCalendarAnchors() throws Exception {
        indexCalendarFixture();

        assertQ(
                req("defType", "aqp", "q", "pubdate:2000-02 OR pubdate:2001-01", "fl", "id"),
                "//*[@numFound='5']",
                "//doc/str[@name='id'][.='98103']",
                "//doc/str[@name='id'][.='98104']",
                "//doc/str[@name='id'][.='98105']",
                "//doc/str[@name='id'][.='98106']",
                "//doc/str[@name='id'][.='98108']");
    }

    public void testHumanizedLeapDayRangeUsesItsDayBounds() throws Exception {
        indexCalendarFixture();
        String fixtureIds =
                "{!terms f=id}98101,98102,98103,98104,98105,98106,98107,98108,98109,98110";

        // A known day uses the 30-minute lower bound, even when the year contains "00".
        for (String query : new String[]{"pubdate:2000-02-29", "pubdate:2000-2-29"}) {
            assertQ(
                    req("defType", "aqp", "q", query, "fl", "id", "fq", fixtureIds),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='98105']",
                    "//doc/str[@name='id'][.='98106']");
        }
    }
}
