package io.github.community.gtp.hookprobe;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class LifecycleResumeStateTest {
    @Test
    public void firstResumeIsInitialAndRequiresPauseBeforeRecovery() {
        LifecycleResumeState state = new LifecycleResumeState();

        assertEquals(LifecycleResumeState.Event.INITIAL_RESUME, state.onResume().event());
        assertEquals(LifecycleResumeState.Event.RESUME_WITHOUT_PAUSE, state.onResume().event());
        assertEquals(LifecycleResumeState.Event.PAUSE, state.onPause().event());
        LifecycleResumeState.Transition recovery = state.onResume();
        assertEquals(LifecycleResumeState.Event.RESUME, recovery.event());
        assertEquals(1L, recovery.ordinal());
    }

    @Test
    public void duplicatePauseDoesNotCreateAdditionalRecoveryBoundary() {
        LifecycleResumeState state = new LifecycleResumeState();

        state.onResume();
        assertEquals(LifecycleResumeState.Event.PAUSE, state.onPause().event());
        assertEquals(LifecycleResumeState.Event.PAUSE_DUPLICATE, state.onPause().event());
        assertEquals(LifecycleResumeState.Event.RESUME, state.onResume().event());
        assertEquals(LifecycleResumeState.Event.RESUME_WITHOUT_PAUSE, state.onResume().event());
    }

    @Test
    public void pauseBeforeInitialResumeIsNotARecoveryBoundary() {
        LifecycleResumeState state = new LifecycleResumeState();

        assertEquals(LifecycleResumeState.Event.PAUSE_BEFORE_INITIAL_RESUME, state.onPause().event());
        assertEquals(LifecycleResumeState.Event.INITIAL_RESUME, state.onResume().event());
        state.onPause();
        LifecycleResumeState.Transition recovery = state.onResume();
        assertEquals(LifecycleResumeState.Event.RESUME, recovery.event());
        assertEquals(1L, recovery.ordinal());
    }
}
