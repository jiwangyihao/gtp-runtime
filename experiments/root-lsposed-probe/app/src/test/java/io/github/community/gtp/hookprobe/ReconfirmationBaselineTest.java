package io.github.community.gtp.hookprobe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public final class ReconfirmationBaselineTest {
    @Test
    public void incompleteSnapshotRefreshesWhenLibrariesBecomeReady() {
        Map<String, String> initial = Map.of(
                ReconfirmationBaseline.UNITY_LIBRARY, "unity-base");
        Map<String, String> stillIncomplete = Map.of(
                ReconfirmationBaseline.UNITY_LIBRARY, "unity-base");
        Map<String, String> complete = Map.of(
                ReconfirmationBaseline.UNITY_LIBRARY, "unity-base",
                ReconfirmationBaseline.IL2CPP_LIBRARY, "il2cpp-base");
        AtomicInteger refreshes = new AtomicInteger();

        ReconfirmationBaseline.Evaluation<String> deferred = ReconfirmationBaseline.evaluate(
                initial,
                complete,
                () -> {
                    refreshes.incrementAndGet();
                    return stillIncomplete;
                });
        assertEquals(ReconfirmationBaseline.Outcome.DEFERRED_BASELINE, deferred.outcome());
        assertFalse(ReconfirmationBaseline.isComplete(deferred.baseline()));

        ReconfirmationBaseline.Evaluation<String> confirmed = ReconfirmationBaseline.evaluate(
                deferred.baseline(),
                complete,
                () -> {
                    refreshes.incrementAndGet();
                    return complete;
                });
        assertEquals(ReconfirmationBaseline.Outcome.READY_RECONFIRMED, confirmed.outcome());
        assertTrue(ReconfirmationBaseline.isComplete(confirmed.baseline()));
        assertEquals(2, refreshes.get());
    }

    @Test
    public void completeBaselineIsReusedForMappingRetry() {
        Map<String, String> complete = Map.of(
                ReconfirmationBaseline.UNITY_LIBRARY, "unity-base",
                ReconfirmationBaseline.IL2CPP_LIBRARY, "il2cpp-base");
        Map<String, String> changed = Map.of(
                ReconfirmationBaseline.UNITY_LIBRARY, "changed-unity",
                ReconfirmationBaseline.IL2CPP_LIBRARY, "il2cpp-base");

        ReconfirmationBaseline.Evaluation<String> mismatch = ReconfirmationBaseline.evaluate(
                complete,
                changed,
                () -> {
                    throw new AssertionError("complete baseline must not refresh");
                });
        assertEquals(ReconfirmationBaseline.Outcome.MAPPING_MISMATCH, mismatch.outcome());
        assertEquals(complete, mismatch.baseline());
    }

    @Test
    public void baselineSnapshotIsImmutable() {
        Map<String, String> complete = Map.of(
                ReconfirmationBaseline.UNITY_LIBRARY, "unity-base",
                ReconfirmationBaseline.IL2CPP_LIBRARY, "il2cpp-base");
        ReconfirmationBaseline.Evaluation<String> evaluation = ReconfirmationBaseline.evaluate(
                complete, complete, Map::of);

        assertTrue(ReconfirmationBaseline.isComplete(evaluation.baseline()));
        try {
            evaluation.baseline().put("other.so", "value");
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("baseline must be immutable");
    }
}
