package org.apache.solr.handler.batch;

import org.adsabs.solr.AdsConfig.F;
import org.apache.solr.common.SolrException;
import org.apache.solr.request.SolrQueryRequest;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class TestBatchProviderFindWordGroups extends BatchProviderTest {

    public void testLowerLimitZero() throws Exception {
        String tmpDir = createFixture();
        runProvider(tmpDir, "2", "lowerLimit", "0.0");

        checkFile(tmpDir + "/00001",
                "blue|sky\t2",
                "high|seas\t1",
                "fo|race\t1",
                "past|race\t1",
                "race|past\t1",
                "race|peace\t1",
                "seas|low\t1",
                "wall|blue\t1"
        );
    }

    public void testLowerLimit() throws Exception {
        String tmpDir = createFixture();
        runProvider(tmpDir, "2", "lowerLimit", "0.5");

        checkFile(tmpDir + "/00001",
                "blue|sky\t2",
                "high|seas\t1",
                "fo|race\t1",
                "past|race\t1",
                "!race|past\t1",
                "!race|peace\t1",
                "!seas|low\t1",
                "!wall|blue\t1"
        );
    }

    public void testUpperAndLowerLimits() throws Exception {
        String tmpDir = createFixture();
        runProvider(tmpDir, "2", "upperLimit", "0.9", "lowerLimit", "0.4");

        checkFile(tmpDir + "/00001",
                "!blue|sky\t2",
                "high|seas\t1",
                "fo|race\t1",
                "past|race\t1",
                "race|past\t1",
                "!race|peace\t1",
                "!seas|low\t1",
                "!wall|blue\t1"
        );
    }

    public void testStopAfterReachingLimit() throws Exception {
        String tmpDir = createFixture();
        runProvider(tmpDir, "2", "lowerLimit", "0.0", "stopAfterReaching", "2");

        checkFile(tmpDir + "/00001",
                "blue|sky\t2",
                "sky|blues\t1",
                "wall|blue\t1",
                "!fo|race\t1",
                "!past|race\t1",
                "!race|past\t1",
                "!race|peace\t1",
                "!seas|low\t1"
        );
    }

    public void testWordGroupCapStopsBeforeTheNextClauseBatchOnceExceeded() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "71", F.BIBCODE, "xxxxxxxxxxxx71", "text_sw", "alpha north"));
        assertU(adoc(F.ID, "72", F.BIBCODE, "xxxxxxxxxxxx72", "text_sw", "beta south"));
        assertU(adoc(F.ID, "73", F.BIBCODE, "xxxxxxxxxxxx73", "text_sw", "gamma west"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "alpha\nbeta\ngamma\n");
        runProviderOnFields(
                tmpDir,
                "2",
                "text_sw",
                "maxClauses",
                "1",
                "stopAfterReaching",
                "1",
                "lowerLimit",
                "0.0");

        assertOutputLines(tmpDir + "/00001", "alpha|north\t1", "beta|south\t1");
    }

    public void testNegativeGroupCapSkipsTheSearchEvenWhenTheQueueIsStopped() throws Exception {
        String tmpDir = createFixture();
        writeData(tmpDir + "/00001.input", "blue\n");
        var queue = new BatchHandlerRequestQueue();
        queue.stop();

        try (var request =
                req(
                        "jobid",
                        "00001",
                        "#workdir",
                        tmpDir,
                        "fields",
                        "text_sw",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0",
                        "stopAfterReaching",
                        "-1")) {
            new BatchProviderFindWordGroups().run(request, queue);
        }

        assertOutputLines(tmpDir + "/00001");
    }

    public void testFullRankWindowDoesNotSkipGroupsAtFloatPrecisionBoundary() {
        assertEquals(0, BatchProviderFindWordGroups.firstGroupIndex((1 << 24) + 1, 1.0f));
        assertEquals(0, BatchProviderFindWordGroups.firstGroupIndex((1 << 24) + 3, 1.0f));
        assertEquals(3, BatchProviderFindWordGroups.firstGroupIndex(8, 0.625f));
    }

    public void testRankWindowEndingBeyondTheResultsWritesOnlyExistingGroups() throws IOException {
        var groups = List.of(Map.entry("one|two", 4), Map.entry("two|three", 2));
        var result = new StringWriter();
        try (var writer = new BufferedWriter(result)) {
            BatchProviderFindWordGroups.writeRankedGroups(groups, 0, 3, writer);
        }

        assertEquals("one|two\t4\ntwo|three\t2\n", result.toString());
    }

    public void testMaximumWordGroupLength() throws Exception {
        String tmpDir = createFixture();
        runProvider(tmpDir, "4", "lowerLimit", "0.0");

        assertOutputLines(
                tmpDir + "/00001",
                "blue|sky|blues|dye\t1",
                "fo|race|past|race\t1",
                "green|wall|blue|sky\t1",
                "race|past|race|peace\t1");
    }

    public void testSelectedStoredFieldProducesExactOrderedGroups() throws Exception {
        String tmpDir = createFixture();
        writeData(tmpDir + "/00001.input", "blue\n");
        runProviderOnFields(tmpDir, "2", "text", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "blue|sky\t2", "sky|no\t1", "the|blue\t1");
    }

    public void testMultipleFieldsFindTermsPresentInEitherField() throws Exception {
        String tmpDir = createFixture();
        writeData(tmpDir + "/00001.input", "the\n");
        runProviderOnFields(tmpDir, "2", "text_sw,text", "lowerLimit", "0.0");

        assertOutputLines(
                tmpDir + "/00001",
                "blue|sky\t1",
                "for|the\t1",
                "fo|the\t1",
                "of|the\t1",
                "race|past\t1",
                "the|blue\t1",
                "the|heroes\t1",
                "the|race\t1");
    }

    public void testMultipleFieldQueryIncludesMatchesFromEachField() throws Exception {
        clearIndex();
        assertU(
                adoc(
                        F.ID,
                        "65",
                        F.BIBCODE,
                        "xxxxxxxxxxxx65",
                        "text_sw",
                        "alpha left",
                        "text",
                        "left background"));
        assertU(
                adoc(
                        F.ID,
                        "66",
                        F.BIBCODE,
                        "xxxxxxxxxxxx66",
                        "text_sw",
                        "right background",
                        "text",
                        "alpha right"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "alpha\n");
        runProviderOnFields(tmpDir, "2", "text_sw,text", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "alpha|left\t1", "alpha|right\t1");
    }

    public void testEqualFrequencyGroupsAreSortedLexicographically() throws Exception {
        clearIndex();
        String[] neighbors = {
            "ant", "arch", "atom", "badge", "birch", "blue", "brisk", "cabin",
            "caper", "cedar", "cinder", "cobalt", "coral", "crane", "delta", "ember",
            "fable", "falcon", "fennel", "forest", "gale", "garnet", "glacier", "harbor",
            "hazel", "indigo", "ivory", "jasmine", "juniper", "kestrel", "lagoon", "marble"
        };
        String[] expected = new String[neighbors.length];
        for (int i = 0; i < neighbors.length; i++) {
            assertU(
                    adoc(
                            F.ID,
                            Integer.toString(i + 1),
                            F.BIBCODE,
                            "xxxxxxxxxxxx" + (i + 1),
                            "text_sw",
                            "anchor " + neighbors[i]));
            expected[i] = "anchor|" + neighbors[i] + "\t1";
        }
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProvider(tmpDir, "2", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", expected);
    }

    public void testClauseBatchesMatchTermsAcrossFieldsWithDifferentIndexAnalyzers()
            throws Exception {
        clearIndex();
        assertU(
                adoc(
                        F.ID,
                        "67",
                        F.BIBCODE,
                        "xxxxxxxxxxxx67",
                        "text_sw",
                        "alpha north",
                        "text",
                        "background only"));
        assertU(
                adoc(
                        F.ID,
                        "68",
                        F.BIBCODE,
                        "xxxxxxxxxxxx68",
                        "text_sw",
                        "quiet behind",
                        "text",
                        "the south"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "alpha\nthe\n");
        runProviderOnFields(tmpDir, "2", "text_sw,text", "lowerLimit", "0.0", "maxClauses", "1");

        assertOutputLines(tmpDir + "/00001", "alpha|north\t1", "the|south\t1");
    }

    public void testWhitespaceOnlyStoredValueDoesNotHideGroupFromAnotherValue() throws Exception {
        clearIndex();
        assertU(
                adoc(
                        F.ID,
                        "69",
                        F.BIBCODE,
                        "xxxxxxxxxxxx69",
                        "author",
                        "   ",
                        "author",
                        "anchor neighbor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProviderOnFields(tmpDir, "2", "author", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "anchor|neighbor\t1");
    }

    public void testPercentileRangeKeepsSortedMiddleGroups() throws Exception {
        String tmpDir = createFixture();
        writeData(tmpDir + "/00001.input", "blue\n");
        runProviderOnFields(tmpDir, "2", "text", "upperLimit", "0.75", "lowerLimit", "0.25");

        assertOutputLines(tmpDir + "/00001", "sky|no\t1");
    }

    public void testLowerPercentileExcludesTheFirstGroupBeyondItsBoundary() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "61", F.BIBCODE, "xxxxxxxxxxxx61", "text_sw", "alpha anchor"));
        assertU(adoc(F.ID, "62", F.BIBCODE, "xxxxxxxxxxxx62", "text_sw", "anchor bravo"));
        assertU(adoc(F.ID, "63", F.BIBCODE, "xxxxxxxxxxxx63", "text_sw", "charlie anchor"));
        assertU(adoc(F.ID, "64", F.BIBCODE, "xxxxxxxxxxxx64", "text_sw", "delta anchor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProviderOnFields(tmpDir, "2", "text_sw", "lowerLimit", "0.5");

        assertOutputLines(tmpDir + "/00001", "alpha|anchor\t1", "anchor|bravo\t1");
    }

    public void testMultiValuedFieldGroupsDoNotCrossValueBoundaries() throws Exception {
        String tmpDir = createFixture();
        assertU(
                adoc(
                        F.ID,
                        "9",
                        F.BIBCODE,
                        "xxxxxxxxxxxx9",
                        "author",
                        "blue green",
                        "author",
                        "sea blue"));
        assertU(commit());

        writeData(tmpDir + "/00001.input", "blue\n");
        runProviderOnFields(tmpDir, "2", "author", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "blue|green\t1", "sea|blue\t1");
    }

    public void testWindowsSpanRemovedStopwordsButNotSegmentBoundaries() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "43", F.BIBCODE, "xxxxxxxxxxxx43", "text_sw", "left anchor"));
        assertU(adoc(F.ID, "44", F.BIBCODE, "xxxxxxxxxxxx44", "text_sw", "anchor left right"));
        assertU(commit());

        assertU(
                adoc(
                        F.ID,
                        "45",
                        F.BIBCODE,
                        "xxxxxxxxxxxx45",
                        "text_sw",
                        "anchor the neighbor next"));
        assertU(adoc(F.ID, "49", F.BIBCODE, "xxxxxxxxxxxx49", "text_sw", "right finish"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProviderOnFields(tmpDir, "3", "text_sw", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "anchor|left|right\t1", "anchor|neighbor|next\t1");
    }

    public void testOnlyCompleteMaximumLengthWindowsAreExported() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "46", F.BIBCODE, "xxxxxxxxxxxx46", "text_sw", "copper anchor"));
        assertU(adoc(F.ID, "47", F.BIBCODE, "xxxxxxxxxxxx47", "text_sw", "north south anchor"));
        assertU(adoc(F.ID, "48", F.BIBCODE, "xxxxxxxxxxxx48", "text_sw", "anchor bronze"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProviderOnFields(tmpDir, "3", "text_sw", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "north|south|anchor\t1");
    }

    public void testNoMatchingTermsWriteNoGroups() throws Exception {
        String tmpDir = createFixture();
        writeData(tmpDir + "/00001.input", "not-in-index\n");
        runProvider(tmpDir, "2", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001");
    }

    public void testEmptyInputWritesNoGroups() throws Exception {
        String tmpDir = createFixture();
        writeData(tmpDir + "/00001.input", "");
        runProvider(tmpDir, "2", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001");
    }

    public void testMatchingTermWithoutFullWindowProducesNoGroups() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "41", F.BIBCODE, "xxxxxxxxxxxx41", "text_sw", "anchor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProvider(tmpDir, "2", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001");
    }

    public void testCandidateCollectsOnlyCompleteWindowsAtPositionBoundary() throws Exception {
        clearIndex();
        assertU(
                adoc(
                        F.ID,
                        "42",
                        F.BIBCODE,
                        "xxxxxxxxxxxx42",
                        "text_sw",
                        "before anchor after finish"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProvider(tmpDir, "2", "lowerLimit", "0.0");

        assertOutputLines(
                tmpDir + "/00001", "after|finish\t1", "anchor|after\t1", "before|anchor\t1");
    }

    public void testMatchingDocumentAfterSegmentBoundaryUsesLeafLocalDocIdAndCompleteWindows()
            throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "52", F.BIBCODE, "xxxxxxxxxxxx52", "text_sw", "background item"));
        assertU(commit());
        assertU(adoc(F.ID, "53", F.BIBCODE, "xxxxxxxxxxxx53", "text_sw", "north anchor east west"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProviderOnFields(tmpDir, "3", "text_sw", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "anchor|east|west\t1", "north|anchor|east\t1");
    }

    public void testStoppedQueueInterruptsWordGroupCollection() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "43", F.BIBCODE, "xxxxxxxxxxxx43", "text_sw", "anchor neighbor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        var queue = new BatchHandlerRequestQueue();
        queue.stop();
        try (var request =
                req(
                        "jobid",
                        "00001",
                        "#workdir",
                        tmpDir,
                        "fields",
                        "text_sw",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            var error =
                    expectThrows(
                            IOException.class,
                            () -> new BatchProviderFindWordGroups().run(request, queue));
            assertTrue(error.getMessage(), error.getMessage().contains("Collector interrupted"));
        }
    }

    public void testStoppedQueueIsCheckedAtTheTenThousandthHitBoundary() throws Exception {
        clearIndex();

        StringBuilder update = new StringBuilder("<add>");
        for (int i = 0; i <= 10000; i++) {
            update.append("<doc>")
                    .append("<field name=\"id\">")
                    .append(i + 1)
                    .append("</field>")
                    .append("<field name=\"bibcode\">batch-")
                    .append(i)
                    .append("</field>")
                    .append("<field name=\"text_sw\">anchor neighbor</field>")
                    .append("</doc>");
        }
        update.append("</add>");
        assertU(update.toString());
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        final int[] stopChecks = {0};
        BatchHandlerRequestQueue queue =
                new BatchHandlerRequestQueue() {
                    @Override
                    public boolean isStopped() {
                        return ++stopChecks[0] > 1;
                    }
                };
        try (var request =
                req(
                        "jobid",
                        "00001",
                        "#workdir",
                        tmpDir,
                        "fields",
                        "text_sw",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            var error =
                    expectThrows(
                            IOException.class,
                            () -> new BatchProviderFindWordGroups().run(request, queue));
            assertTrue(error.getMessage(), error.getMessage().contains("Collector interrupted"));
        }

        assertEquals(2, stopChecks[0]);
    }

    public void testStopwordGapMatchesOnlyMatchingDocuments() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "11", F.BIBCODE, "xxxxxxxxxxxx11", "text_sw", "anchor the neighbor"));
        assertU(adoc(F.ID, "12", F.BIBCODE, "xxxxxxxxxxxx12", "text_sw", "anchor neighbor"));
        assertU(adoc(F.ID, "13", F.BIBCODE, "xxxxxxxxxxxx13", "text_sw", "decoy neighbor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");
        runProviderOnFields(tmpDir, "2", "text_sw", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "anchor|neighbor\t2");
    }

    public void testContinuationAtCutoffAcrossClauseBatches() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "21", F.BIBCODE, "xxxxxxxxxxxx21", "text_sw", "alpha one"));
        assertU(adoc(F.ID, "22", F.BIBCODE, "xxxxxxxxxxxx22", "text_sw", "omega two"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "alpha\nomega\n");
        runProviderOnFields(
                tmpDir,
                "2",
                "text_sw",
                "lowerLimit",
                "0.0",
                "stopAfterReaching",
                "1",
                "maxClauses",
                "1");

        assertOutputLines(tmpDir + "/00001", "alpha|one\t1", "omega|two\t1");
    }

    public void testMaxClausesCapTheFirstQueryBeforeStopLimit() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "23", F.BIBCODE, "xxxxxxxxxxxx23", "text_sw", "omega neighbor"));
        assertU(adoc(F.ID, "24", F.BIBCODE, "xxxxxxxxxxxx24", "text_sw", "alpha neighbor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "alpha\nomega\n");
        runProviderOnFields(
                tmpDir,
                "2",
                "text_sw",
                "lowerLimit",
                "0.0",
                "stopAfterReaching",
                "0",
                "maxClauses",
                "1");

        assertOutputLines(tmpDir + "/00001", "alpha|neighbor\t1");
    }

    public void testReachedGroupBudgetPreventsStartingAnotherClauseBatch() throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "25", F.BIBCODE, "xxxxxxxxxxxx25", "text_sw", "alpha copper omega"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "alpha\nomega\n");
        final int[] stopChecks = {0};
        BatchHandlerRequestQueue queue =
                new BatchHandlerRequestQueue() {
                    @Override
                    public boolean isStopped() {
                        return ++stopChecks[0] > 1;
                    }
                };

        try (var request =
                req(
                        "jobid",
                        "00001",
                        "#workdir",
                        tmpDir,
                        "fields",
                        "text_sw",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0",
                        "stopAfterReaching",
                        "0",
                        "maxClauses",
                        "1")) {
            new BatchProviderFindWordGroups().run(request, queue);
        }

        assertEquals(1, stopChecks[0]);
        assertOutputLines(tmpDir + "/00001", "alpha|copper\t1", "copper|omega\t1");
    }

    public void testZeroPositionIncrementAlternativeMatchesAndContinuesGroups() throws Exception {
        clearIndex();
        assertU(
                adoc(
                        F.ID,
                        "31",
                        F.BIBCODE,
                        "xxxxxxxxxxxx31",
                        "text",
                        "lead anchor-neighbor tail finish beyond"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchorneighbor\n");
        runProviderOnFields(tmpDir, "3", "text", "lowerLimit", "0.0");

        assertOutputLines(
                tmpDir + "/00001",
                "anchorneighbor|neighbor|tail\t1",
                "lead|anchorneighbor|neighbor\t1",
                "neighbor|tail|finish\t1");
    }

    public void testMatchingZeroPositionAlternativeExportsAFullWindow() throws Exception {
        clearIndex();
        assertU(
                adoc(
                        F.ID,
                        "33",
                        F.BIBCODE,
                        "xxxxxxxxxxxx33",
                        "text",
                        "lead middle anchor-neighbor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchorneighbor\n");
        runProviderOnFields(tmpDir, "3", "text", "lowerLimit", "0.0");

        assertOutputLines(
                tmpDir + "/00001",
                "lead|middle|anchorneighbor\t1",
                "middle|anchorneighbor|neighbor\t1");
    }

    public void testNonmatchingZeroPositionAlternativePreservesRightBoundaryWindow()
            throws Exception {
        clearIndex();
        assertU(adoc(F.ID, "32", F.BIBCODE, "xxxxxxxxxxxx32", "text", "lead anchor-neighbor"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "neighbor\n");
        runProviderOnFields(tmpDir, "3", "text", "lowerLimit", "0.0");

        assertOutputLines(tmpDir + "/00001", "lead|anchor|neighbor\t1");
    }

    public void testDescriptionIsAvailableToBatchConsumers() {
        assertEquals(
                "Takes list of terms and find their complements",
                new BatchProviderFindWordGroups().getDescription());
    }

    public void testMissingInputFileIsBadRequest() throws Exception {
        String tmpDir = createTempDir().toAbsolutePath().toString();
        SolrQueryRequest request = req("jobid", "missing", "#workdir", tmpDir);
        try {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
            fail("A request without its input file must be rejected");
        } catch (SolrException e) {
            assertEquals(400, e.code());
        } finally {
            request.close();
        }
    }

    public void testNonStoredFieldIsRejected() throws Exception {
        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "anchor\n");

        try (var request =
                req("jobid", "00001", "#workdir", tmpDir, "fields", "author_collector")) {
            SolrException error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderFindWordGroups()
                                            .run(request, new BatchHandlerRequestQueue()));
            assertEquals(400, error.code());
        }
    }

    private String createFixture() throws Exception {
        clearIndex();
        assertU(commit());

        String field = "text_sw";
        String field2 = "text";

        // now index some data
        assertU(
                adoc(
                        F.ID,
                        "1",
                        F.BIBCODE,
                        "xxxxxxxxxxxx1",
                        field,
                        "green wall for the blue sky",
                        field2,
                        "green wall for the blue sky"));
        assertU(
                adoc(
                        F.ID,
                        "2",
                        F.BIBCODE,
                        "xxxxxxxxxxxx2",
                        field,
                        "of trees angels edens",
                        field2,
                        "of trees angels edens"));
        assertU(
                adoc(
                        F.ID,
                        "3",
                        F.BIBCODE,
                        "xxxxxxxxxxxx3",
                        field,
                        "blue sky no blues dye",
                        field2,
                        "blue sky no blues dye"));
        assertU(
                adoc(
                        F.ID,
                        "4",
                        F.BIBCODE,
                        "xxxxxxxxxxxx4",
                        field,
                        "of high seas and low",
                        field2,
                        "of high seas and low"));
        assertU(
                adoc(
                        F.ID,
                        "5",
                        F.BIBCODE,
                        "xxxxxxxxxxxx5",
                        field,
                        "flights of the heroes",
                        field2,
                        "flights of the heroes"));
        assertU(
                adoc(
                        F.ID,
                        "6",
                        F.BIBCODE,
                        "xxxxxxxxxxxx6",
                        field,
                        "fo the race past race for peace",
                        field2,
                        "fo the race past race for peace"));
        assertU(commit());
        // this creates another segment
        assertU(
                adoc(
                        F.ID,
                        "7",
                        F.BIBCODE,
                        "xxxxxxxxxxxx7",
                        field,
                        "no fight, no plight",
                        field2,
                        "no fight, no plight"));
        assertU(
                adoc(
                        F.ID,
                        "8",
                        F.BIBCODE,
                        "xxxxxxxxxxxx8",
                        field,
                        "no peace, think twice",
                        field2,
                        "no peace, think twice"));
        assertU(commit());

        String tmpDir = createTempDir().toAbsolutePath().toString();
        writeData(tmpDir + "/00001.input", "blue\nseas\nrace");
        return tmpDir;
    }

    private void runProvider(String tmpDir, String maxLength, String... options) throws Exception {
        runProviderOnFields(tmpDir, maxLength, "text_sw", options);
    }

    private void runProviderOnFields(
            String tmpDir, String maxLength, String fields, String... options) throws Exception {
        String[] requestParams = new String[8 + options.length];
        requestParams[0] = "jobid";
        requestParams[1] = "00001";
        requestParams[2] = "#workdir";
        requestParams[3] = tmpDir;
        requestParams[4] = "fields";
        requestParams[5] = fields;
        requestParams[6] = "maxlen";
        requestParams[7] = maxLength;
        System.arraycopy(options, 0, requestParams, 8, options.length);

        SolrQueryRequest request = req(requestParams);
        try {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
        } finally {
            request.close();
        }
    }

    private void assertOutputLines(String file, String... expected) throws IOException {
        assertEquals(Arrays.asList(expected), h.getCore().getResourceLoader().getLines(file));
    }

    private void writeData(String targetFile, String targetData) throws IOException {
        File fo = new File(targetFile);
        try (FileWriter fw = new FileWriter(fo)) {
            fw.write(targetData);
        }
    }


}
