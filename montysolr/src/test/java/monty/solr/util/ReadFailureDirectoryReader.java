package monty.solr.util;

import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FilterDirectoryReader;
import org.apache.lucene.index.FilterLeafReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.util.BytesRef;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/** A real index reader that fails one low-level read operation on the test field. */
public final class ReadFailureDirectoryReader extends FilterDirectoryReader {
    public enum Operation {
        TERMS,
        SEEK_CEIL,
        NUMERIC_DOC_VALUES
    }

    private final String field;
    private final Operation operation;
    private final BooleanSupplier shouldFail;

    public ReadFailureDirectoryReader(DirectoryReader reader, String field, Operation operation)
            throws IOException {
        this(reader, field, operation, () -> true);
    }

    public ReadFailureDirectoryReader(
            DirectoryReader reader, String field, Operation operation, BooleanSupplier shouldFail)
            throws IOException {
        super(
                reader,
                new SubReaderWrapper() {
                    @Override
                    public LeafReader wrap(LeafReader leaf) {
                        return new FilterLeafReader(leaf) {
                            @Override
                            public Terms terms(String name) throws IOException {
                                if (field.equals(name)
                                        && operation == Operation.TERMS
                                        && shouldFail.getAsBoolean()) {
                                    throw new IOException(
                                            "test term dictionary read failure: " + name);
                                }
                                Terms terms = super.terms(name);
                                if (terms == null
                                        || operation != Operation.SEEK_CEIL
                                        || !field.equals(name)) {
                                    return terms;
                                }
                                return new FilterTerms(terms) {
                                    @Override
                                    public TermsEnum iterator() throws IOException {
                                        return new FilterTermsEnum(in.iterator()) {
                                            @Override
                                            public SeekStatus seekCeil(BytesRef text)
                                                    throws IOException {
                                                if (shouldFail.getAsBoolean()) {
                                                    throw new IOException(
                                                            "test term seek failure: " + name);
                                                }
                                                return in.seekCeil(text);
                                            }
                                        };
                                    }
                                };
                            }

                            @Override
                            public NumericDocValues getNumericDocValues(String name)
                                    throws IOException {
                                if (field.equals(name)
                                        && operation == Operation.NUMERIC_DOC_VALUES
                                        && shouldFail.getAsBoolean()) {
                                    throw new IOException(
                                            "test numeric DocValues read failure: " + name);
                                }
                                return super.getNumericDocValues(name);
                            }

                            @Override
                            public CacheHelper getCoreCacheHelper() {
                                return null;
                            }

                            @Override
                            public CacheHelper getReaderCacheHelper() {
                                return null;
                            }
                        };
                    }
                });
        this.field = field;
        this.operation = operation;
        this.shouldFail = shouldFail;
    }

    @Override
    protected DirectoryReader doWrapDirectoryReader(DirectoryReader reader) throws IOException {
        return new ReadFailureDirectoryReader(reader, field, operation, shouldFail);
    }

    @Override
    public CacheHelper getReaderCacheHelper() {
        return null;
    }
}
