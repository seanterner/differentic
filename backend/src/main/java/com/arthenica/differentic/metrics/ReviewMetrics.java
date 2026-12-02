package com.arthenica.differentic.metrics;

import com.arthenica.differentic.diff.WordAlgorithm;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

@Component
public class ReviewMetrics {
    public enum Stage { parse, matching, diff }
    public enum Cache { matching, result }
    public enum Reuse { hit, miss, joined }

    private final MeterRegistry registry;

    public ReviewMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public <T> T time(Stage stage, WordAlgorithm algorithm, Supplier<T> work) {
        Timer.Sample sample = Timer.start(registry);
        boolean success = false;
        try {
            T result = work.get();
            success = true;
            return result;
        } finally {
            sample.stop(registry.timer("differentic.stage", "stage", stage.name(),
                    "algorithm", algorithm == null ? "none" : algorithm.name(), "outcome", success ? "success" : "failure"));
        }
    }

    public void inputBytes(long bytes) {
        registry.summary("differentic.input.bytes").record(bytes);
    }

    public void sections(int count) {
        registry.summary("differentic.input.sections").record(count);
    }

    public void reuse(Cache cache, Reuse reuse) {
        registry.counter("differentic.cache.requests", "cache", cache.name(), "reuse", reuse.name()).increment();
    }
}
