package org.apache.lucene.queryparser.flexible.aqp;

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

import org.apache.lucene.queryparser.flexible.core.messages.QueryParserMessages;
import org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax;
import org.apache.lucene.queryparser.flexible.core.util.UnescapedCharSequence;
import org.apache.lucene.queryparser.flexible.messages.MessageImpl;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;

import java.util.Locale;

/**
 * Implementation of {@link EscapeQuerySyntax} for the standard lucene
 * syntax.
 */
public class ADSEscapeQuerySyntaxImpl implements EscapeQuerySyntax {

    private static final char[] wildcardChars = {'*', '?'};

    private static final String[] escapableTermExtraFirstChars = {"+", "-", "@"};

    private static final String[] escapableTermChars = {"\"", "\u201C", "\u201D", "\u201E", "<", ">", "=",
            "(", ")", "^", "[", "{", ":", "]", "}", "~", "/", ","};

    // TODO: check what to do with these "*", "?", "\\"
    private static final String[] escapableQuotedChars = {"\""};
    private static final String[] escapableWhiteChars = {" ", "\t", "\n", "\r",
            "\f", "\b", "\u3000"};
    private static final String[] escapableWordTokens = {"AND", "OR", "NOT",
            "TO", "WITHIN", "SENTENCE", "PARAGRAPH", "INORDER"};

    private static final CharSequence escapeChar(CharSequence str, Locale locale) {
        if (str == null || str.length() == 0)
            return str;

        CharSequence buffer = str;

        // regular escapable Char for terms
        for (int i = 0; i < escapableTermChars.length; i++) {
            buffer =
                    escapeCharacter(
                            buffer, escapableTermChars[i].toLowerCase(locale).charAt(0), locale);
        }

        // First Character of a term as more escaping chars
        for (int i = 0; i < escapableTermExtraFirstChars.length; i++) {
            if (buffer.charAt(0) == escapableTermExtraFirstChars[i].charAt(0)) {
                buffer = "\\" + buffer.charAt(0)
                        + buffer.subSequence(1, buffer.length());
                break;
            }
        }

        return buffer;
    }

    private final CharSequence escapeQuoted(CharSequence str, Locale locale) {
        if (str == null || str.length() == 0)
            return str;

        CharSequence buffer = str;

        for (int i = 0; i < escapableQuotedChars.length; i++) {
            buffer =
                    escapeCharacter(
                            buffer, escapableTermChars[i].toLowerCase(locale).charAt(0), locale);
        }
        return buffer;
    }

    private static final CharSequence escapeTerm(CharSequence term, Locale locale) {
        // Escape single Chars
        term = escapeChar(term, locale);
        term = escapeWhiteChar(term, locale);

        // Escape Parser Words
        for (int i = 0; i < escapableWordTokens.length; i++) {
            if (escapableWordTokens[i].equalsIgnoreCase(term.toString()))
                return "\\" + term;
        }
        return term;
    }

    private static CharSequence escapeCharacter(CharSequence text, char ch, Locale locale) {
        int count = text.length();
        int start = 0;
        String value = text.toString();
        String lower = value.toLowerCase(locale);
        StringBuilder result = null;
        int index;
        while (start < count && (index = lower.indexOf(ch, start)) != -1) {
            if (result == null) {
                result = new StringBuilder();
            }
            result.append(value, start, index).append('\\').append(value, index, index + 1);
            start = index + 1;
        }
        return result == null ? text : result.append(value, start, value.length()).toString();
    }

    /**
     * escape all tokens that are part of the parser syntax on a given string
     *
     * @param str    string to get replaced
     * @param locale locale to be used when performing string compares
     * @return the new String
     */
    private static final CharSequence escapeWhiteChar(CharSequence str,
                                                      Locale locale) {
        if (str == null || str.length() == 0)
            return str;

        CharSequence buffer = str;

        for (int i = 0; i < escapableWhiteChars.length; i++) {
            buffer =
                    escapeCharacter(
                            buffer, escapableWhiteChars[i].toLowerCase(locale).charAt(0), locale);
        }
        return buffer;
    }

    public CharSequence escape(CharSequence text, Locale locale, Type type) {
        if (text == null || text.length() == 0)
            return text;

        // escape wildcards and the escape char (this has to be perform before
        // anything else)
        // since we need to preserve the UnescapedCharSequence and escape the
        // original escape chars
        if (text instanceof UnescapedCharSequence) {
            text = ((UnescapedCharSequence) text).toStringEscaped(wildcardChars);
        } else {
            text = new UnescapedCharSequence(text).toStringEscaped(wildcardChars);
        }

        if (type == Type.STRING) {
            return escapeQuoted(text, locale);
        } else {
            return escapeTerm(text, locale);
        }
    }

    /**
     * Returns a String where the escape char has been removed, or kept only once
     * if there was a double escape.
     * <p>
     * Supports escaped unicode characters, e. g. translates <code>A</code> to
     * <code>A</code>.
     */
    public static UnescapedCharSequence discardEscapeChar(CharSequence input)
            throws ParseException {
        // Create char array to hold unescaped char sequence
        char[] output = new char[input.length()];
        boolean[] wasEscaped = new boolean[input.length()];

        // The length of the output can be less than the input
        // due to discarded escape chars. This variable holds
        // the actual length of the output
        int length = 0;

        // We remember whether the last processed character was
        // an escape character
        boolean lastCharWasEscapeChar = false;

        // The multiplier the current unicode digit must be multiplied with.
        // E. g. the first digit must be multiplied with 16^3, the second with
        // 16^2...
        int codePointMultiplier = 0;

        // Used to calculate the codepoint of the escaped unicode character
        int codePoint = 0;

        for (int i = 0; i < input.length(); i++) {
            char curChar = input.charAt(i);
            if (codePointMultiplier > 0) {
                codePoint += hexToInt(curChar) * codePointMultiplier;
                codePointMultiplier >>>= 4;
                if (codePointMultiplier == 0) {
                    output[length++] = (char) codePoint;
                    codePoint = 0;
                }
            } else if (lastCharWasEscapeChar) {
                if (curChar == 'u') {
                    // found an escaped unicode character
                    codePointMultiplier = 16 * 16 * 16;
                } else {
                    // this character was escaped
                    output[length] = curChar;
                    wasEscaped[length] = true;
                    length++;
                }
                lastCharWasEscapeChar = false;
            } else {
                if (curChar == '\\') {
                    lastCharWasEscapeChar = true;
                } else {
                    output[length] = curChar;
                    length++;
                }
            }
        }

        if (codePointMultiplier > 0) {
            throw new ParseException(new MessageImpl(
                    QueryParserMessages.INVALID_SYNTAX_ESCAPE_UNICODE_TRUNCATION));
        }

        if (lastCharWasEscapeChar) {
            throw new ParseException(new MessageImpl(
                    QueryParserMessages.INVALID_SYNTAX_ESCAPE_CHARACTER));
        }

        return new UnescapedCharSequence(output, wasEscaped, 0, length);
    }

    /**
     * Returns the numeric value of the hexadecimal character
     */
    private static final int hexToInt(char c) throws ParseException {
        if ('0' <= c && c <= '9') {
            return c - '0';
        } else if ('a' <= c && c <= 'f') {
            return c - 'a' + 10;
        } else if ('A' <= c && c <= 'F') {
            return c - 'A' + 10;
        } else {
            throw new ParseException(new MessageImpl(
                    QueryParserMessages.INVALID_SYNTAX_ESCAPE_NONE_HEX_UNICODE, c));
        }
    }

}
