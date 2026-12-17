package monty.solr.pit;

import org.pitest.bytecode.analysis.ClassTree;
import org.pitest.mutationtest.build.InterceptorParameters;
import org.pitest.mutationtest.build.InterceptorType;
import org.pitest.mutationtest.build.MutationInterceptor;
import org.pitest.mutationtest.build.MutationInterceptorFactory;
import org.pitest.mutationtest.engine.Mutater;
import org.pitest.mutationtest.engine.MutationDetails;
import org.pitest.plugin.Feature;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ChangedLinesFilter implements MutationInterceptorFactory {
    private record LineRange(int first, int last) {
        boolean contains(int line) {
            return first <= line && line <= last;
        }
    }

    @Override
    public String description() {
        return "Restrict mutations to added or modified Java source lines";
    }

    @Override
    public Feature provides() {
        return Feature.named("FCHANGEDLINES").withOnByDefault(false).withDescription(description());
    }

    @Override
    public MutationInterceptor createInterceptor(InterceptorParameters parameters) {
        var scope = new HashMap<String, List<LineRange>>();
        Path file = Path.of(System.getProperty("montysolr.pit.changedLines"));
        try (var lines = Files.lines(file)) {
            lines.forEach(
                    line -> {
                        String[] parts = line.split("\t");
                        scope.computeIfAbsent(parts[0], ignored -> new ArrayList<>())
                                .add(
                                        new LineRange(
                                                Integer.parseInt(parts[1]),
                                                Integer.parseInt(parts[2])));
                    });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Interceptor(scope);
    }

    private record Interceptor(Map<String, List<LineRange>> scope) implements MutationInterceptor {
        @Override
        public InterceptorType type() {
            return InterceptorType.PRE_SCAN_FILTER;
        }

        @Override
        public void begin(ClassTree tree) {}

        @Override
        public Collection<MutationDetails> intercept(
                Collection<MutationDetails> mutations, Mutater mutater) {
            var selected = new ArrayList<MutationDetails>();
            for (MutationDetails mutation : mutations) {
                String pkg = mutation.getClassName().getPackage().asInternalName();
                String source =
                        pkg.isEmpty() ? mutation.getFilename() : pkg + '/' + mutation.getFilename();
                List<LineRange> ranges = scope.get(source);
                if (ranges != null
                        && ranges.stream().anyMatch(r -> r.contains(mutation.getLineNumber()))) {
                    selected.add(mutation);
                }
            }
            return selected;
        }

        @Override
        public void end() {}
    }
}
