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
package org.apache.lucene.analysis.miscellaneous;

import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.ResourceLoader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public class TestAqpWordDelimiterFilterFactory extends BaseTokenStreamTestCase {

    public void testDefaultsSplitCaseNumbersAndPossessives() throws Exception {
        assertTokenStreamContents(
                whitespaceFilter(factory(Map.of()), "PowerShot500 O'Neil's"),
                new String[] {"Power", "Shot", "500", "O", "Neil"},
                new int[] {1, 1, 1, 1, 1});
    }

    public void testCanDisableCaseAndNumericSplitting() throws Exception {
        AqpWordDelimiterFilterFactory factory =
                factory(args("splitOnCaseChange", "0", "splitOnNumerics", "0"));
        assertTokenStreamContents(
                keywordFilter(factory, "PowerShot500"), new String[] {"PowerShot500"});
    }

    public void testCanDisableWordPartsWithoutDisablingNumberParts() throws Exception {
        AqpWordDelimiterFilterFactory factory = factory(args("generateWordParts", "0"));
        assertTokenStreamContents(keywordFilter(factory, "ab-12-cd"), new String[] {"12"});
    }

    public void testCanCatenateNumbersWithoutGeneratingTheirParts() throws Exception {
        AqpWordDelimiterFilterFactory factory =
                factory(args("generateNumberParts", "0", "catenateNumbers", "1"));
        assertTokenStreamContents(keywordFilter(factory, "12-34"), new String[] {"1234"});
    }

    public void testWordAndWholeCatenationOptionsEmitTheirParts() throws Exception {
        AqpWordDelimiterFilterFactory wordFactory = factory(args("catenateWords", "1"));
        assertTokenStreamContents(
                keywordFilter(wordFactory, "ab-cd"),
                new String[] {"ab", "abcd", "cd"},
                new int[] {1, 0, 1});

        AqpWordDelimiterFilterFactory allFactory = factory(args("catenateAll", "1"));
        assertTokenStreamContents(
                keywordFilter(allFactory, "ab-12-cd"),
                new String[] {"ab", "ab12cd", "12", "cd"},
                new int[] {1, 0, 1, 1});
    }

    public void testCanPreserveOriginalAlongsideItsParts() throws Exception {
        AqpWordDelimiterFilterFactory factory = factory(args("preserveOriginal", "1"));
        assertTokenStreamContents(
                keywordFilter(factory, "Wi-Fi"),
                new String[] {"Wi-Fi", "Wi", "Fi"},
                new int[] {1, 0, 1});
    }

    public void testCanLeaveEnglishPossessiveSuffixAsItsOwnPart() throws Exception {
        AqpWordDelimiterFilterFactory factory = factory(args("stemEnglishPossessive", "0"));
        assertTokenStreamContents(
                keywordFilter(factory, "O'Neil's"), new String[] {"O", "Neil", "s"});
    }

    public void testLoadsProtectedWordsFromTheConfiguredResource() throws Exception {
        AqpWordDelimiterFilterFactory factory = factory(args("protected", "protected.txt"));
        factory.inform(new StringRulesLoader(Map.of("protected.txt", "Wi-Fi\n")));

        assertTokenStreamContents(
                whitespaceFilter(factory, "Wi-Fi SD500"),
                new String[] {"Wi-Fi", "SD", "500"},
                new int[] {1, 1, 1});
    }

    public void testLoadsEscapedUnicodeAndAllSupportedCustomTypesAcrossFiles() throws Exception {
        AqpWordDelimiterFilterFactory factory = factory(args("types", "types-a.txt,types-b.txt"));
        factory.inform(
                new StringRulesLoader(
                        Map.of(
                                "types-a.txt", "\\u0023 => LOWER\n@ => UPPER\n% => ALPHA\n",
                                "types-b.txt",
                                        "^ => DIGIT\n& => ALPHANUM\n\\\\ => SUBWORD_DELIM\n\\u2603 => LOWER\n")));

        assertTokenStreamContents(keywordFilter(factory, "a#b"), new String[] {"a#b"});
        assertTokenStreamContents(keywordFilter(factory, "a@bc"), new String[] {"a", "@bc"});
        assertTokenStreamContents(keywordFilter(factory, "a%b"), new String[] {"a%b"});
        assertTokenStreamContents(keywordFilter(factory, "a^b"), new String[] {"a", "^", "b"});
        assertTokenStreamContents(keywordFilter(factory, "a&b"), new String[] {"a&b"});
        assertTokenStreamContents(keywordFilter(factory, "a\\b"), new String[] {"a", "b"});
        assertTokenStreamContents(keywordFilter(factory, "a☃b"), new String[] {"a☃b"});
    }

    public void testRejectsUnknownAndInvalidNumericArguments() {
        IllegalArgumentException unknown =
                expectThrows(
                        IllegalArgumentException.class, () -> factory(args("unrecognized", "1")));
        assertTrue(unknown.getMessage().contains("Unknown parameters"));

        expectThrows(
                IllegalArgumentException.class,
                () -> factory(args("splitOnNumerics", "sometimes")));
    }

    public void testRejectsMalformedCustomTypeRules() {
        assertTypeRuleFailure("not a mapping", "Invalid Mapping Rule : [not a mapping]");
        assertTypeRuleFailure(
                "ab => LOWER",
                "Invalid Mapping Rule : [ab => LOWER]. Only a single character is allowed.");
        assertTypeRuleFailure(
                "! => NOT_A_TYPE", "Invalid Mapping Rule : [! => NOT_A_TYPE]. Illegal type.");
        assertTypeRuleFailure("\\u123 => LOWER", "Invalid escaped char in [\\u123]");
        assertTypeRuleFailure("!\\ => LOWER", "Invalid escaped char in [!\\]");
    }

    private void assertTypeRuleFailure(String rule, String expectedMessage) {
        AqpWordDelimiterFilterFactory factory = factory(args("types", "types.txt"));
        IllegalArgumentException error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                factory.inform(
                                        new StringRulesLoader(Map.of("types.txt", rule + "\n"))));
        assertEquals(expectedMessage, error.getMessage());
    }

    private static AqpWordDelimiterFilterFactory factory(Map<String, String> arguments) {
        return new AqpWordDelimiterFilterFactory(new HashMap<>(arguments));
    }

    private static Map<String, String> args(String... entries) {
        Map<String, String> arguments = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            arguments.put(entries[i], entries[i + 1]);
        }
        return arguments;
    }

    private static TokenStream keywordFilter(AqpWordDelimiterFilterFactory factory, String text) {
        KeywordTokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(text));
        return factory.create(tokenizer);
    }

    private static TokenStream whitespaceFilter(
            AqpWordDelimiterFilterFactory factory, String text) {
        WhitespaceTokenizer tokenizer = new WhitespaceTokenizer();
        tokenizer.setReader(new StringReader(text));
        return factory.create(tokenizer);
    }

    private static final class StringRulesLoader implements ResourceLoader {
        private final Map<String, String> resources;

        private StringRulesLoader(Map<String, String> resources) {
            this.resources = resources;
        }

        @Override
        public <T> T newInstance(String className, Class<T> expectedType) {
            try {
                return Class.forName(className)
                        .asSubclass(expectedType)
                        .getDeclaredConstructor()
                        .newInstance();
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public InputStream openResource(String resource) throws IOException {
            String content = resources.get(resource);
            if (content == null) {
                throw new IOException("Missing test resource: " + resource);
            }
            return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public <T> Class<? extends T> findClass(String className, Class<T> expectedType) {
            try {
                return Class.forName(
                                className, true, Thread.currentThread().getContextClassLoader())
                        .asSubclass(expectedType);
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("Cannot load class: " + className, e);
            }
        }
    }
}
