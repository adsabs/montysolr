package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpFIELDProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQIDENTIFIERProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQPHRASEProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQPHRASETRUNCProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQRANGEINProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpShortYearRangeProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.MatchAllDocsQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestQuotedOperandOffsets extends LuceneTestCase {
    public void testBareIdentifierFromAnExtensionUsesTheConfiguredDefaultField() throws Exception {
        String input = "doi:10.1000/probe";
        var identifier = identifierNode(input);
        identifier.set(List.of(identifier.getChildren().getLast()));

        var term = (FieldQueryNode) identifierProcessor().process(identifier);

        assertEquals("catalog_id", term.getFieldAsString());
        assertSourceText(input, "10.1000/probe", term);
    }

    public void testPreprocessedBareIdentifierWildcardIsScopedToTheDefaultField() throws Exception {
        var identifier = identifierNode("doi:10.1000/probe");
        identifier.set(List.of(new MatchAllDocsQueryNode()));

        var wildcard = (PrefixWildcardQueryNode) identifierProcessor().process(identifier);
        assertEquals(
                new PrefixQuery(new Term("catalog_id", "")),
                new AqpAdsabsQueryTreeBuilder().build(wildcard));
    }

    public void testWildcardPhraseSpanSelectsOnlyTextInsideQuotes() throws Exception {
        String input = "seed AND title:\"old star*\" OR dust";
        QueryNode syntax = new ADSSyntaxParser().parse(input, "");
        var tree = new AqpQPHRASETRUNCProcessor().process(syntax);
        assertSourceText(input, "old star*", findOperand(tree, WildcardQueryNode.class));
    }

    public void testBothQuotedRangeEndpointsHaveTheirOwnUnquotedSourceSpan() throws Exception {
        String input = "seed AND title:[\"blue dwarf\" TO \"red giant\"] OR dust";
        QueryNode syntax = new ADSSyntaxParser().parse(input, "");
        var tree = new AqpQRANGEINProcessor().process(syntax);
        var range = findOperand(tree, TermRangeQueryNode.class);
        assertNotNull(range);
        assertSourceText(input, "blue dwarf", range.getLowerBound());
        assertSourceText(input, "red giant", range.getUpperBound());
    }

    public void testQuotedDoiPatternKeepsWildcardSemanticsAfterFieldAssignment() throws Exception {
        String input = "seed OR doi:\"10.1000/*\"";
        var syntax = new ADSSyntaxParser().parse(input, "");
        var identifier = new AqpQIDENTIFIERProcessor();
        identifier.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        var tree = identifier.process(new AqpQPHRASETRUNCProcessor().process(syntax));
        var wildcard = findOperand(tree, WildcardQueryNode.class);
        assertSourceText(input, "10.1000/*", wildcard);
        assertEquals("doi", wildcard.getFieldAsString());
    }

    public void testQuotedAbbreviatedLowerYearIsPaddedButKeepsItsOriginalSourceSpan()
            throws Exception {
        String input = "seed AND year:\"7-2005\"";
        var syntax = new ADSSyntaxParser().parse(input, "");
        var processor = new AqpShortYearRangeProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        var range = findOperand(processor.process(syntax), TermRangeQueryNode.class);
        assertNotNull(range);
        assertEquals("0007", range.getLowerBound().getTextAsString());
        assertEquals("2005", range.getUpperBound().getTextAsString());
        assertEquals(
                "7",
                input.substring(range.getLowerBound().getBegin(), range.getLowerBound().getEnd()));
    }

    public void testQuotedYearWithALetterInTheShortEndpointStaysALiteral() throws Exception {
        assertQuotedYearStaysLiteral("2018-9x");
    }

    public void testFiveDigitUpperEndpointIsNotTreatedAsAnAbbreviatedYear() throws Exception {
        assertQuotedYearStaysLiteral("2018-20201");
    }

    private static AqpANTLRNode identifierNode(String input) throws Exception {
        return ((AqpANTLRNode) new ADSSyntaxParser().parse(input, "")).findChild("QIDENTIFIER");
    }

    private static AqpQIDENTIFIERProcessor identifierProcessor() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.DEFAULT_IDENTIFIER_FIELD,
                "catalog_id");
        var processor = new AqpQIDENTIFIERProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static void assertQuotedYearStaysLiteral(String literal) throws Exception {
        String input = "seed AND year:\"" + literal + "\"";
        var syntax = new ADSSyntaxParser().parse(input, "");
        var config = new AqpAdsabsQueryConfigHandler();
        var ranges = new AqpShortYearRangeProcessor();
        ranges.setQueryConfigHandler(config);
        var phrases = new AqpQPHRASEProcessor();
        phrases.setQueryConfigHandler(config);

        var tree = new AqpFIELDProcessor().process(phrases.process(ranges.process(syntax)));
        var year = findOperand(tree, QuotedFieldQueryNode.class);
        assertNull(findOperand(tree, TermRangeQueryNode.class));
        assertSourceText(input, literal, year);
        assertEquals("year", year.getFieldAsString());
    }

    private static void assertSourceText(String input, String expected, FieldQueryNode operand) {
        assertNotNull(operand);
        assertEquals(expected, operand.getTextAsString());
        // The grammar records inclusive token ends.
        assertEquals(expected, input.substring(operand.getBegin(), operand.getEnd() + 1));
    }

    private static <T extends QueryNode> T findOperand(QueryNode tree, Class<T> type) {
        if (type.isInstance(tree)) {
            return type.cast(tree);
        }
        if (!tree.isLeaf()) {
            for (QueryNode child : tree.getChildren()) {
                T found = findOperand(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
