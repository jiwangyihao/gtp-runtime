package io.github.community.gtp.hookprobe;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Pure baseline-selection and mapping-comparison rules for resume re-confirmation.
 */
final class ReconfirmationBaseline {
    static final String UNITY_LIBRARY = "libunity.so";
    static final String IL2CPP_LIBRARY = "libil2cpp.so";
    static final Set<String> REQUIRED_LIBRARIES = Set.of(UNITY_LIBRARY, IL2CPP_LIBRARY);

    enum Outcome {
        DEFERRED_BASELINE,
        READY_RECONFIRMED,
        MAPPING_MISMATCH
    }

    record Evaluation<T>(Map<String, T> baseline, Outcome outcome) {}

    private ReconfirmationBaseline() {}

    static <T> Evaluation<T> evaluate(
            Map<String, T> submittedBaseline,
            Map<String, T> currentMappings,
            Supplier<Map<String, T>> baselineRefresher) {
        Map<String, T> candidate = immutable(submittedBaseline);
        if (!isComplete(candidate)) {
            candidate = immutable(baselineRefresher.get());
        }
        if (!isComplete(candidate)) {
            return new Evaluation<>(candidate, Outcome.DEFERRED_BASELINE);
        }
        Outcome outcome = matches(candidate, currentMappings)
                ? Outcome.READY_RECONFIRMED
                : Outcome.MAPPING_MISMATCH;
        return new Evaluation<>(candidate, outcome);
    }

    static boolean isComplete(Map<?, ?> mappings) {
        if (mappings == null) {
            return false;
        }
        return REQUIRED_LIBRARIES.stream().allMatch(library -> mappings.get(library) != null);
    }

    static <T> boolean matches(Map<String, T> baseline, Map<String, T> currentMappings) {
        if (!isComplete(baseline) || !isComplete(currentMappings)) {
            return false;
        }
        return REQUIRED_LIBRARIES.stream()
                .allMatch(library -> Objects.equals(baseline.get(library), currentMappings.get(library)));
    }

    private static <T> Map<String, T> immutable(Map<String, T> mappings) {
        return mappings == null ? Map.of() : Map.copyOf(mappings);
    }
}
