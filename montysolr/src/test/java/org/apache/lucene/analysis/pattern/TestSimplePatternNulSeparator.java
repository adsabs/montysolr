package org.apache.lucene.analysis.pattern;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.AttributeFactory;
import org.apache.lucene.util.automaton.Automata;

import java.io.StringReader;

public class TestSimplePatternNulSeparator extends BaseTokenStreamTestCase {
    public void testNulSeparatorPreservesAdjacentCodePoints() throws Exception {
        String input = "🔭ab\0tail";
        var tokenizer =
                new SimplePatternSplitTokenizer(
                        AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY, Automata.makeChar(0));
        tokenizer.setReader(new StringReader(input));
        assertTokenStreamContents(
                tokenizer,
                new String[] {"🔭ab", "tail"},
                new int[] {0, 5},
                new int[] {4, 9},
                input.length());
    }
}
