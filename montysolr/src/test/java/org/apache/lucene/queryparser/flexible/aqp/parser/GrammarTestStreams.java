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
package org.apache.lucene.queryparser.flexible.aqp.parser;

import org.antlr.runtime.ANTLRStringStream;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.Token;
import org.antlr.runtime.TokenSource;

final class GrammarTestStreams {
    private GrammarTestStreams() {}

    static ANTLRStringStream grammarInput(String input) {
        return new ANTLRStringStream(input) {
            private long remaining = operationBudget(input);

            @Override
            public int LA(int lookahead) {
                requireProgress();
                return super.LA(lookahead);
            }

            @Override
            public void consume() {
                requireProgress();
                super.consume();
            }

            private void requireProgress() {
                if (--remaining < 0) {
                    throw new AssertionError(
                            "Lexer exceeded its progress budget at character " + index());
                }
            }
        };
    }

    static CommonTokenStream parserTokens(TokenSource lexer, String input) {
        return new CommonTokenStream(lexer) {
            private long remaining = operationBudget(input);

            @Override
            public Token LT(int lookahead) {
                requireProgress();
                return super.LT(lookahead);
            }

            @Override
            public void consume() {
                requireProgress();
                super.consume();
            }

            private void requireProgress() {
                if (--remaining < 0) {
                    throw new AssertionError(
                            "Parser exceeded its progress budget at token " + index());
                }
            }
        };
    }

    private static long operationBudget(String input) {
        // Leave room for lexer lookahead and parser recovery without depending on machine speed.
        return 1024L + input.length() * 128L;
    }
}
