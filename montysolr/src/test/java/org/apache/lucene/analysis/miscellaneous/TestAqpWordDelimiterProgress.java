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

import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.FlagsAttributeImpl;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.IOException;
import java.io.StringReader;

import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.CATENATE_ALL;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.CATENATE_WORDS;

public class TestAqpWordDelimiterProgress extends BaseTokenStreamTestCase {
    public void testCatenationFinishesAfterEmittingEachRun() throws Exception {
        var tokenizer = new WhitespaceTokenizer();
        tokenizer.setReader(new StringReader("blue-green-7"));
        var input =
                new TokenFilter(tokenizer) {
                    private boolean exhausted;

                    @Override
                    public final boolean incrementToken() throws IOException {
                        assertFalse("delimiter filter read its input after exhaustion", exhausted);
                        exhausted = !input.incrementToken();
                        return !exhausted;
                    }

                    @Override
                    public void reset() throws IOException {
                        super.reset();
                        exhausted = false;
                    }
                };
        var stream = new AqpWordDelimiterFilter(input, CATENATE_WORDS | CATENATE_ALL, null);
        stream.addAttributeImpl(
                new FlagsAttributeImpl() {
                    private int captures;

                    @Override
                    public FlagsAttributeImpl clone() {
                        // Bound buffering even if an increment never returns an output token.
                        assertTrue("catenation did not advance", ++captures <= 8);
                        return (FlagsAttributeImpl) super.clone();
                    }
                });

        assertTokenStreamContents(stream, new String[] {"bluegreen", "bluegreen7"});
    }
}
