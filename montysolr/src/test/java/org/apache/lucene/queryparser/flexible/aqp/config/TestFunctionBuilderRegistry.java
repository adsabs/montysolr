package org.apache.lucene.queryparser.flexible.aqp.config;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queries.function.FunctionQuery;
import org.apache.lucene.queries.function.ValueSource;
import org.apache.lucene.queries.function.valuesource.LiteralValueSource;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryParser;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.AqpSyntaxParserLoadableImpl;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpFunctionQueryBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpFunctionQueryBuilderProvider;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpFunctionQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.OpaqueQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.AttributeSource;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.search.AqpFunctionQParser;
import org.apache.solr.search.FunctionQParser;
import org.apache.solr.search.ValueSourceParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

public class TestFunctionBuilderRegistry extends LuceneTestCase {
    public void testFunctionExtensionCanBuildItsQueryFromAnOperandNode() throws Exception {
        AqpFunctionQueryBuilder useOperand =
                node ->
                        ((AqpFunctionQueryNode) node)
                                .getChild()
                                .getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID);
        var function =
                new AqpFunctionQueryNode(
                        "useOperand", useOperand, List.of(new OriginalInput("lensing", 0, 7))) {
                    {
                        setLeaf(false);
                        add(new FieldQueryNode("title", "lensing", 0, 7));
                    }
                };

        assertEquals(
                new TermQuery(new Term("title", "lensing")),
                new AqpAdsabsQueryTreeBuilder().build(function));
    }

    public void testListBackedFunctionCanInstallAnOperandAtConstruction() throws Exception {
        assertBuildsDefaultOperand(
                new DefaultOperandFunction(List.of(new OriginalInput("lensing", 0, 7))));
    }

    public void testSyntaxBackedFunctionCanInstallAnOperandAtConstruction() throws Exception {
        assertBuildsDefaultOperand(
                new DefaultOperandFunction((AqpANTLRNode) parsedValue("lensing")));
    }

    public void testCapturedFunctionCanInstallAnOperandAtConstruction() throws Exception {
        var original = new OriginalInput("lensing", 0, 7);
        assertBuildsDefaultOperand(
                new DefaultOperandFunction(original, new ArrayList<>(List.of(original))));
    }

    private static void assertBuildsDefaultOperand(AqpFunctionQueryNode function)
            throws QueryNodeException {
        assertEquals(
                new TermQuery(new Term("title", "lensing")),
                new AqpAdsabsQueryTreeBuilder().build(function));
    }

    private static final class DefaultOperandFunction extends AqpFunctionQueryNode {
        private static final AqpFunctionQueryBuilder BUILD_OPERAND =
                node ->
                        ((AqpFunctionQueryNode) node)
                                .getChild()
                                .getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID);

        private DefaultOperandFunction(List<OriginalInput> arguments) throws ParseException {
            super("defaultOperand", BUILD_OPERAND, arguments);
        }

        private DefaultOperandFunction(AqpANTLRNode syntax) throws ParseException {
            super("defaultOperand", BUILD_OPERAND, syntax);
        }

        private DefaultOperandFunction(OriginalInput source, ArrayList<OriginalInput> arguments) {
            super("defaultOperand", BUILD_OPERAND, source, arguments);
        }

        @Override
        protected void setLeaf(boolean leaf) {
            // This extension materializes a searchable operand when the base function declares its
            // leaf.
            super.setLeaf(false);
            if (leaf) {
                add(new FieldQueryNode("title", "lensing", 0, 7));
            }
        }
    }

    public void testOpaqueValueSourceExtensionPreservesOperandCaseThroughAnalysis()
            throws Exception {
        var valueParser =
                new ValueSourceParser() {
                    @Override
                    public ValueSource parse(FunctionQParser parser) {
                        var function =
                                (AqpFunctionQueryNode) ((AqpFunctionQParser) parser).getQueryNode();
                        return new LiteralValueSource(
                                ((FieldQueryNode) function.getChild()).getTextAsString());
                    }
                };
        var builder =
                new AqpFunctionQueryTreeBuilder(
                        valueParser,
                        new AqpFunctionQParser("", null, new ModifiableSolrParams(), null));
        var literal =
                new AqpFunctionQueryNode(
                        "literalOperand", builder, List.of(new OriginalInput("XRAY", 0, 4))) {
                    {
                        setLeaf(false);
                        add(new FieldQueryNode("title", "XRAY", 0, 4));
                    }

                    @Override
                    public Boolean canBeAnalyzed() {
                        return builder.canBeAnalyzed();
                    }
                };

        try (var analyzer = new StandardAnalyzer()) {
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            var processor = new AqpAdsabsAnalyzerProcessor();
            processor.setQueryConfigHandler(config);
            var query =
                    (FunctionQuery)
                            new AqpAdsabsQueryTreeBuilder().build(processor.process(literal));

            assertEquals("XRAY", query.getValueSource().getValues(Map.of(), null).strVal(0));
        }
    }

    public void testLegacyValueFlatteningKeepsNestedFunctionArgumentsAvailable() throws Exception {
        var nested =
                new AqpFunctionQueryNode(
                        "inner", term("nested"), List.of(new OriginalInput("lens", 0, 4)));
        var values =
                new BooleanQueryNode(
                        List.of(parsedValue("red\\+shift"), nested, parsedValue("quasar")));
        var call = new BooleanQueryNode(List.of(parsedValue("outer"), values));

        AqpFunctionQueryTreeBuilder.XflattenChildren(call);

        assertEquals(
                List.of("red+shift", "#QFUNC", "quasar"),
                AqpFunctionQueryTreeBuilder.harvestInput(values));
        assertSame(nested, values.getChildren().get(1));
        assertEquals(
                new TermQuery(new Term("title", "nested")),
                new AqpAdsabsQueryTreeBuilder().build(nested));
    }

    public void testLegacyFlatteningReplacesLiteralsInLiveExtensionArguments() throws Exception {
        var nested =
                new AqpFunctionQueryNode(
                        "inner", term("nested"), List.of(new OriginalInput("lens", 0, 4)));
        var values =
                new ExtensionArguments(parsedValue("red\\+shift"), nested, parsedValue("quasar"));
        var call = new ExtensionArguments(parsedValue("outer"), values);

        AqpFunctionQueryTreeBuilder.XflattenChildren(call);

        assertEquals(
                "red+shift",
                ((OpaqueQueryNode) values.getChildren().getFirst()).getValue().toString());
        assertSame(nested, values.getChildren().get(1));
        assertEquals(
                "quasar", ((OpaqueQueryNode) values.getChildren().getLast()).getValue().toString());
    }

    public void testLegacySimplificationReplacesTheFunctionHeaderAndGroupWithItsArguments()
            throws Exception {
        var first = parsedValue("redshift");
        var last = parsedValue("quasar");
        var call =
                new ExtensionArguments(parsedValue("outer"), new ExtensionArguments(first, last));

        AqpFunctionQueryTreeBuilder.XsimplifyValueNode(call);

        assertEquals(List.of(first, last), call.getChildren());
    }

    // A plug-in QueryNode can expose live children without inheriting QueryNodeImpl's defensive
    // copy.
    private static final class ExtensionArguments implements QueryNode {
        private final List<QueryNode> arguments = new ArrayList<>();
        private final Map<String, Object> tags = new HashMap<>();
        private ExtensionArguments parent;

        private ExtensionArguments(QueryNode... arguments) {
            add(List.of(arguments));
        }

        @Override
        public List<QueryNode> getChildren() {
            return arguments;
        }

        @Override
        public boolean isLeaf() {
            return false;
        }

        @Override
        public void add(QueryNode node) {
            node.removeFromParent();
            arguments.add(node);
            if (node instanceof ExtensionArguments group) {
                group.parent = this;
            }
        }

        @Override
        public void add(List<QueryNode> nodes) {
            nodes.forEach(this::add);
        }

        @Override
        public void set(List<QueryNode> nodes) {
            List<QueryNode> replacement = List.copyOf(nodes);
            List.copyOf(arguments).forEach(this::removeChildren);
            add(replacement);
        }

        @Override
        public QueryNode getParent() {
            return parent;
        }

        @Override
        public void removeFromParent() {
            if (parent != null) {
                parent.removeChildren(this);
            }
        }

        @Override
        public void removeChildren(QueryNode node) {
            if (arguments.remove(node) && node instanceof ExtensionArguments group) {
                group.parent = null;
            }
        }

        @Override
        public QueryNode cloneTree() throws CloneNotSupportedException {
            var copy = new ExtensionArguments();
            for (var argument : arguments) {
                copy.add(argument.cloneTree());
            }
            return copy;
        }

        @Override
        public CharSequence toQueryString(EscapeQuerySyntax syntax) {
            return arguments.stream()
                    .map(node -> node.toQueryString(syntax))
                    .collect(Collectors.joining(", "));
        }

        @Override
        public String toString() {
            return arguments.toString();
        }

        @Override
        public boolean containsTag(String name) {
            return tags.containsKey(name.toLowerCase(Locale.ROOT));
        }

        @Override
        public Object getTag(String name) {
            return tags.get(name.toLowerCase(Locale.ROOT));
        }

        @Override
        public void setTag(String name, Object value) {
            tags.put(name.toLowerCase(Locale.ROOT), value);
        }

        @Override
        public void unsetTag(String name) {
            tags.remove(name.toLowerCase(Locale.ROOT));
        }

        @Override
        public Map<String, Object> getTagMap() {
            return new HashMap<>(tags);
        }
    }

    private static QueryNode parsedValue(String text) throws Exception {
        QueryNode node = new ADSSyntaxParser().parse(text, "");
        while (!node.isLeaf()) {
            node = node.getChildren().getLast();
        }
        return node;
    }

    public void testExplicitFunctionShadowsProviderUntilTheRegistryIsCleared() throws Exception {
        var registry = new AqpFunctionQueryBuilderConfigImpl();
        var fallback = provider("probe", "fallback");
        registry.addProvider(fallback);
        registry.setBuilder("probe", term("explicit"));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertFunctionMatches(registry, analyzer, "probe(planet)", "explicit", "fallback");
            registry.clear();
            expectThrows(
                    QueryNodeException.class,
                    () -> parser(registry, analyzer).parse("probe(planet)", "title"));
            registry.addProvider(fallback);
            assertFunctionMatches(registry, analyzer, "probe(planet)", "fallback", "explicit");
        }
    }

    public void testCopyPreservesProvidersAndExplicitBuildersIndependentlyOfSource()
            throws Exception {
        var source = new AqpFunctionQueryBuilderConfigImpl();
        source.addProvider(provider("probe", "provider"));
        source.setBuilder("skip", term("named"));
        var copy = new AqpFunctionQueryBuilderConfigImpl();
        source.copyTo(copy);
        source.clear();
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertFunctionMatches(copy, analyzer, "probe(planet)", "provider", "named");
            assertFunctionMatches(copy, analyzer, "skip(planet)", "named", "provider");
        }
    }

    public void testOneRegistrationPerProviderDuringFallback() throws Exception {
        var registry = new AqpFunctionQueryBuilderConfigImpl();
        var attempts = new AtomicInteger();
        AqpFunctionQueryBuilderProvider unrelated =
                (function, node, config) -> {
                    attempts.incrementAndGet();
                    return null;
                };
        registry.addProvider(unrelated);
        registry.addProvider(unrelated);
        registry.addProvider(provider("probe", "resolved"));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertFunctionMatches(registry, analyzer, "probe(planet)", "resolved", "planet");
        }
        assertEquals(1, attempts.get());
    }

    public void testDiagnosticsDistinguishExplicitBuildersFromFallbackProviders() {
        var registry = new AqpFunctionQueryBuilderConfigImpl();
        var fallback = provider("probe", "provider");
        var explicit = term("named");
        registry.addProvider(fallback);
        registry.setBuilder("probe", explicit);
        var source = new AttributeSource();
        source.addAttributeImpl(registry);
        var entries = new LinkedHashMap<String, Object>();
        source.reflectWith(
                (type, key, value) -> {
                    if (type == AqpFunctionQueryBuilderConfig.class) {
                        entries.put(key, value);
                    }
                });
        assertEquals(Map.of("provider", fallback, "builder:probe", explicit), entries);
    }

    private static AqpFunctionQueryBuilderProvider provider(String name, String token) {
        return (function, node, config) -> name.equals(function) ? term(token) : null;
    }

    private static AqpFunctionQueryBuilder term(String token) {
        return node -> new TermQuery(new Term("title", token));
    }

    private static AqpAdsabsQueryParser parser(
            AqpFunctionQueryBuilderConfig registry, WhitespaceAnalyzer analyzer) throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG,
                registry);
        var syntax = new AqpSyntaxParserLoadableImpl().initializeGrammar("ADS");
        var parser =
                new AqpAdsabsQueryParser(
                        config,
                        syntax,
                        new AqpAdsabsNodeProcessorPipeline(config),
                        new AqpAdsabsQueryTreeBuilder());
        parser.setAnalyzer(analyzer);
        return parser;
    }

    private static void assertFunctionMatches(
            AqpFunctionQueryBuilderConfig registry,
            WhitespaceAnalyzer analyzer,
            String input,
            String expected,
            String distractor)
            throws Exception {
        var query = parser(registry, analyzer).parse(input, "title");
        var matching = new MemoryIndex();
        matching.addField("title", expected, analyzer);
        var nonmatching = new MemoryIndex();
        nonmatching.addField("title", distractor, analyzer);
        assertTrue(matching.search(query) > 0f);
        assertEquals(0f, nonmatching.search(query), 0f);
    }
}
