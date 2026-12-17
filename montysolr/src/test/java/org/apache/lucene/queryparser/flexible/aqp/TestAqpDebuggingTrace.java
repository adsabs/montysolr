package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParamsImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpDEFOPMarkPlainNodes;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpDEFOPUnfieldedTokens;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpDebuggingQueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

public class TestAqpDebuggingTrace extends LuceneTestCase {
    public void testTraceIdentifiesTagOnlyChangeBeforeStructuralRewrite() throws Exception {
        var diagnostics = pipeline();
        diagnostics.add(new AqpDEFOPUnfieldedTokens());
        diagnostics.add(new AqpDEFOPMarkPlainNodes(true, List.of("+", "-"), List.of("")));

        var result = trace(diagnostics, "alpha  beta");
        String output = result.output();
        int first = output.indexOf("1. step");
        int second = output.indexOf("2. step");
        int end = output.indexOf("final result:");
        assertTrue(output, first >= 0 && second > first && end > second);

        String tagged = output.substring(first, second);
        assertTrue(tagged, tagged.contains("AqpDEFOPUnfieldedTokens"));
        assertTrue(tagged, tagged.contains("Tree changed: NO"));
        assertTrue(tagged, tagged.contains("Tags changed: YES"));
        assertTrue(
                tagged,
                tagged.contains(
                        AqpDEFOPUnfieldedTokens.PLAIN_TOKEN_CONCATENATED.toLowerCase(Locale.ROOT)));
        assertTrue(tagged, tagged.contains("alpha  beta"));
        assertTrue(
                "a tag-only change still needs its AST context", tagged.contains("<astOPERATOR"));
        assertFalse(
                "a tag dump must omit nodes without tags",
                tagged.lines().anyMatch(line -> line.endsWith(" : {}")));
        assertEquals(
                "the tag block opens and closes before the AST",
                2,
                tagged.lines()
                        .takeWhile(line -> !line.contains("<astOPERATOR"))
                        .filter(line -> line.matches("\\s+-{3,}"))
                        .count());

        String rewritten = output.substring(second, end);
        assertTrue(rewritten, rewritten.contains("AqpDEFOPMarkPlainNodes"));
        assertTrue(rewritten, rewritten.contains("Tree changed: YES"));
        assertEquals(1, result.tree().getChildren().size());
        assertEquals("alpha  beta", token(result.tree().getChildren().getFirst()));
        assertTrue(output.substring(end), output.substring(end).contains("alpha  beta"));
    }

    public void testTraceShowsInputAndOutputWithoutRepeatingAnUnchangedIntermediateTree()
            throws Exception {
        var diagnostics = pipeline();
        diagnostics.add(new AqpDEFOPMarkPlainNodes());
        var result = trace(diagnostics, "diagnosticcheckpoint");
        String output = result.output();
        int starting = output.indexOf("0. starting");
        int stage = output.indexOf("1. step");
        int end = output.indexOf("final result:");
        assertTrue(output, starting >= 0 && stage > starting && end > stage);
        String input = output.substring(starting, stage);
        String intermediate = output.substring(stage, end);
        String finalResult = output.substring(end);
        assertTrue(
                output.substring(0, starting)
                        .contains(AqpDebuggingQueryNodeProcessorPipeline.class.getName()));
        assertTrue(input.contains("diagnosticcheckpoint"));
        assertFalse(intermediate.contains("diagnosticcheckpoint"));
        assertTrue(finalResult.contains("diagnosticcheckpoint"));
        assertEquals(1, traceSeparators(input));
        assertEquals(1, traceSeparators(intermediate));
        assertEquals(1, traceSeparators(finalResult));
        assertTrue(
                "the final result is visually distinct from the intermediate trace",
                intermediate.endsWith(System.lineSeparator() + System.lineSeparator()));
    }

    public void testUnchangedStageDoesNotReportSpuriousTagChanges() throws Exception {
        var diagnostics = pipeline();
        diagnostics.add(new AqpDEFOPMarkPlainNodes());

        var result = trace(diagnostics, "alpha");
        assertTrue(result.output(), result.output().contains("Tree changed: NO"));
        assertFalse(result.output(), result.output().contains("Tags changed:"));
        assertEquals("alpha", token(result.tree()));
    }

    public void testTraceShowsTheLongestAnalysisPathEvenOnTheContractedBranch() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        var diagnostics =
                new AqpDebuggingQueryNodeProcessorPipeline(
                        config, AqpStandardQueryNodeProcessorPipeline.class);
        diagnostics.add(new AqpPostAnalysisProcessor());

        var terms =
                List.<QueryNode>of(
                        new FieldQueryNode("title", "red", 0, 3),
                        new FieldQueryNode("title", "rg", 0, 9),
                        new FieldQueryNode("title", "giant", 4, 9),
                        new FieldQueryNode("title", "star", 10, 14));
        for (var term : terms) {
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT, "red giant star");
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START, 0);
        }
        var analyzed = new GroupQueryNode(new BooleanQueryNode(terms));
        analyzed.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        String output = trace(diagnostics, analyzed).output();
        assertTrue(
                output,
                output.lines()
                        .anyMatch(
                                line ->
                                        line.startsWith("title:rg : ")
                                                && line.contains("max_branch_size=3")));
        assertTrue(
                output,
                output.lines()
                        .anyMatch(
                                line ->
                                        line.startsWith("title:giant : ")
                                                && line.contains("max_branch_size=3")));
    }

    public void testTraceShowsRawPathPolicyOnFactoredShortHead() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        var diagnostics =
                new AqpDebuggingQueryNodeProcessorPipeline(
                        config, AqpStandardQueryNodeProcessorPipeline.class);

        var head = new FieldQueryNode("title", "red", 0, 3);
        var aliasFirst = new FieldQueryNode("title", "ruby", 0, 4);
        aliasFirst.setPositionIncrement(0);
        aliasFirst.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var aliasSecond = new FieldQueryNode("title", "giant", 5, 10);
        aliasSecond.setPositionIncrement(1);
        aliasSecond.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        var aliasPhrase = new MultiPhraseQueryNode();
        aliasPhrase.add(aliasFirst);
        aliasPhrase.add(aliasSecond);
        var aliasPath = new SlopQueryNode(aliasPhrase, 0);
        aliasPath.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);

        var processor = new FixedPathProcessor(List.of(List.of(List.of(head), List.of(aliasPath))));
        processor.setQueryConfigHandler(config);
        diagnostics.add(processor);

        var input = new MultiPhraseQueryNode();
        input.add(new FieldQueryNode("title", "input", 0, 5));
        input.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        String output = trace(diagnostics, input).output();
        assertTrue(
                output,
                output.lines()
                        .anyMatch(
                                line ->
                                        line.startsWith("title:red : ")
                                                && line.contains("raw_positional_path=true")));
    }

    private static long traceSeparators(String section) {
        return section.lines().filter(line -> line.matches("-{3,}")).count();
    }

    private static AqpDebuggingQueryNodeProcessorPipeline pipeline() {
        return new AqpDebuggingQueryNodeProcessorPipeline(
                new AqpAdsabsQueryConfigHandler(), AqpStandardQueryNodeProcessorPipeline.class);
    }

    private static Trace trace(AqpDebuggingQueryNodeProcessorPipeline pipeline, String query)
            throws Exception {
        return trace(pipeline, new ADSSyntaxParser().parse(query, ""));
    }

    private static Trace trace(AqpDebuggingQueryNodeProcessorPipeline pipeline, QueryNode parsed)
            throws Exception {
        var output = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (var stream = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(stream);
            var processed = pipeline.process(parsed);
            return new Trace(processed, output.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(previous);
        }
    }

    private static String token(QueryNode node) {
        return ((AqpANTLRNode) AqpQProcessor.getTerminalNode(node)).getTokenInput();
    }

    private static final class FixedPathProcessor extends AqpPostAnalysisProcessor {
        private final List<List<List<QueryNode>>> paths;

        private FixedPathProcessor(List<List<List<QueryNode>>> paths) {
            this.paths = paths;
        }

        @Override
        protected List<List<List<QueryNode>>> extractQueries(QueryNode node) {
            return paths;
        }
    }

    private record Trace(QueryNode tree, String output) {}
}
