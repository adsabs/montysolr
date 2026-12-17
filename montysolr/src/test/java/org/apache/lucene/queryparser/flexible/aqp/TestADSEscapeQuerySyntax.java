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
package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax;
import org.apache.lucene.queryparser.flexible.core.util.UnescapedCharSequence;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Locale;

public class TestADSEscapeQuerySyntax extends LuceneTestCase {

    private final ADSEscapeQuerySyntaxImpl escaper = new ADSEscapeQuerySyntaxImpl();

    public void testDecodesUnicodeHexDigitsInAllCases() throws Exception {
        String encoded =
                unicodeEscape("0009")
                        + unicodeEscape("00af")
                        + unicodeEscape("00AF")
                        + unicodeEscape("FfFf");

        UnescapedCharSequence decoded = ADSEscapeQuerySyntaxImpl.discardEscapeChar(encoded);

        assertEquals(
                new String(new char[] {(char) 0x0009, (char) 0x00af, (char) 0x00AF, (char) 0xFfFf}),
                decoded.toString());
    }

    public void testRejectsMalformedAndTruncatedEscapes() {
        assertInvalidEscape(unicodeEscape("000g"));
        assertInvalidEscape(unicodeEscape("00G0"));
        assertInvalidEscape(unicodeEscape("12"));
        assertInvalidEscape(unicodeEscape(""));
        assertInvalidEscape("trailing\\");
    }

    public void testDiscardEscapeCharRetainsEscapeProvenance() throws Exception {
        UnescapedCharSequence decoded =
                ADSEscapeQuerySyntaxImpl.discardEscapeChar("plus\\+ star\\* plain");

        assertEquals("plus+ star* plain", decoded.toString());
        assertTrue(UnescapedCharSequence.wasEscaped(decoded, 4));
        assertTrue(UnescapedCharSequence.wasEscaped(decoded, 10));
        assertFalse(UnescapedCharSequence.wasEscaped(decoded, 0));
        assertFalse(UnescapedCharSequence.wasEscaped(decoded, 8));

        UnescapedCharSequence escapedBackslash =
                ADSEscapeQuerySyntaxImpl.discardEscapeChar("slash\\\\ end");
        assertEquals("slash\\ end", escapedBackslash.toString());
        assertTrue(UnescapedCharSequence.wasEscaped(escapedBackslash, 5));

        assertEquals(
                "plus+\\ star\\*\\ plain",
                escaper.escape(decoded, Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString());
        assertEquals(
                "plus+\\ star*\\ plain",
                escaper.escape("plus+ star* plain", Locale.ROOT, EscapeQuerySyntax.Type.NORMAL)
                        .toString());
    }

    public void testEscapesQuotedAndNormalTerms() throws Exception {
        String quoted = "say \"hello\"";
        String escapedQuoted =
                escaper.escape(quoted, Locale.ROOT, EscapeQuerySyntax.Type.STRING).toString();
        assertEquals("say \\\"hello\\\"", escapedQuoted);
        assertEquals(quoted, ADSEscapeQuerySyntaxImpl.discardEscapeChar(escapedQuoted).toString());

        String term = "a:b c";
        String escapedTerm =
                escaper.escape(term, Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString();
        assertEquals("a\\:b\\ c", escapedTerm);
        assertEquals(term, ADSEscapeQuerySyntaxImpl.discardEscapeChar(escapedTerm).toString());
    }

    public void testRetainsWildcardOperatorsWhileDoublingLiteralBackslash() {
        assertEquals(
                "wild*?\\\\",
                escaper.escape("wild*?\\", Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString());
    }

    public void testNullAndEmptyInputArePreservedForBothEscapeModes() {
        for (var mode : EscapeQuerySyntax.Type.values()) {
            assertNull(escaper.escape(null, Locale.ROOT, mode));
            assertEquals("", escaper.escape("", Locale.ROOT, mode).toString());
        }
    }

    public void testMutableInputThatEmptiesDuringSnapshotEscapesAsEmpty() {
        for (var mode : EscapeQuerySyntax.Type.values()) {
            // Make the change at a deterministic read boundary rather than racing the snapshot.
            CharSequence input =
                    new CharSequence() {
                        private final StringBuilder text = new StringBuilder("x");

                        @Override
                        public int length() {
                            int length = text.length();
                            text.setLength(0);
                            return length;
                        }

                        @Override
                        public char charAt(int index) {
                            return text.charAt(index);
                        }

                        @Override
                        public CharSequence subSequence(int start, int end) {
                            return text.subSequence(start, end);
                        }

                        @Override
                        public String toString() {
                            return text.toString();
                        }
                    };

            assertEquals("", escaper.escape(input, null, mode).toString());
        }
    }

    public void testAdjacentReservedCharactersAreEscapedWithoutLosingTrailingText() {
        assertEquals(
                "\\:\\:\\:\\\"tail",
                escaper.escape(":::\"tail", Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString());
        assertEquals(
                "a\\\"\\\"b",
                escaper.escape("a\"\"b", Locale.ROOT, EscapeQuerySyntax.Type.STRING).toString());
    }

    public void testQuotedEscapeStopsAtTheOriginalLengthAfterCaseExpansion() {
        assertEquals(
                "\u0130\"\\\"",
                escaper.escape("\u0130\"\"", Locale.ROOT, EscapeQuerySyntax.Type.STRING)
                        .toString());
    }

    public void testQuotedEscapeUsesTheSuppliedLocaleForDottedI() {
        assertEquals(
                "\u0130\\\"",
                escaper.escape(
                                "\u0130\"",
                                Locale.forLanguageTag("tr"),
                                EscapeQuerySyntax.Type.STRING)
                        .toString());
    }

    public void testEscapesLeadingTermModifiers() {
        assertEquals(
                "\\+plus",
                escaper.escape("+plus", Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString());
        assertEquals(
                "\\-minus",
                escaper.escape("-minus", Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString());
        assertEquals(
                "\\@handle",
                escaper.escape("@handle", Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString());
    }

    public void testEscapesReservedOperatorWordsCaseInsensitively() throws Exception {
        for (String operator :
                new String[] {
                    "AND", "OR", "NOT", "TO", "WITHIN", "SENTENCE", "PARAGRAPH", "INORDER", "aNd"
                }) {
            String escaped =
                    escaper.escape(operator, Locale.ROOT, EscapeQuerySyntax.Type.NORMAL).toString();
            assertEquals("\\" + operator, escaped);
            assertEquals(operator, ADSEscapeQuerySyntaxImpl.discardEscapeChar(escaped).toString());
        }
    }

    private static String unicodeEscape(String digits) {
        return "\\" + "u" + digits;
    }

    private static void assertInvalidEscape(String input) {
        try {
            ADSEscapeQuerySyntaxImpl.discardEscapeChar(input);
            fail("Expected malformed query escape to be rejected");
        } catch (ParseException expected) {
            // The exception category is the contract; parser message text is not.
        }
    }
}
