package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class TestPostAnalysisGraphDiagnostics extends LuceneTestCase {
    public void testGraphDiagnosticShowsTheOrderedNestedSourceRanges() {
        var processor = new AqpPostAnalysisProcessor();
        var graph = processor.new NodeOfQuery(-1, -1);
        graph.consume(new FieldQueryNode("title", "weak", 0, 4));
        graph.consume(new FieldQueryNode("title", "lensing", 5, 12));

        List<String> positions =
                graph.toString()
                        .lines()
                        .filter(line -> line.contains("<NodeOfQuery startPos=\""))
                        .toList();
        assertEquals(
                List.of(
                        "<NodeOfQuery startPos=\"-1\" endPos=\"-1\"/>",
                        "  <NodeOfQuery startPos=\"0\" endPos=\"4\"/>",
                        "    <NodeOfQuery startPos=\"5\" endPos=\"12\"/>"),
                positions);
    }

    public void testNormalizedDiagnosticWidthCountsOneSpacePerEdgeNotTheSourceGap() {
        var processor = new AqpPostAnalysisProcessor();
        var graph = processor.new NodeOfQuery(-1, -1);
        graph.consume(new FieldQueryNode("title", "weak", 3, 7));
        graph.consume(new FieldQueryNode("title", "lensing", 12, 19));
        graph.consume(new FieldQueryNode("title", "quasar", 3, 9));

        var paths = processor.new QueryPath();
        graph.drillDown(paths);

        assertArrayEquals(new int[] {12, 6}, graph.measurePaths(paths.getAllPaths()));
    }

    public void testExplicitGraphPrintReportsTheTokenPayloadAtItsRequestedIndent() {
        var processor = new AqpPostAnalysisProcessor();
        var leaf = processor.new NodeOfQuery(new FieldQueryNode("title", "quasar", 0, 6));
        var bytes = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (var console = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            System.setOut(console);
            String trace = leaf.prn(3);
            assertTrue(
                    trace,
                    trace.lines()
                            .anyMatch(
                                    line ->
                                            line.startsWith("   <payload>")
                                                    && line.contains("quasar")));
        } finally {
            System.setOut(previous);
        }
        String output = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(
                output,
                output.lines()
                        .anyMatch(
                                line ->
                                        line.startsWith("   <payload>")
                                                && line.contains("quasar")));
    }
}
