package io.github.community.gtp.hookprobe;

/**
 * Process-local lifecycle state machine. Only a pause observed after the initial resume
 * authorizes a later resume to represent a foreground/background recovery.
 */
final class LifecycleResumeState {
    enum Event {
        INITIAL_RESUME,
        PAUSE,
        PAUSE_DUPLICATE,
        PAUSE_BEFORE_INITIAL_RESUME,
        RESUME,
        RESUME_WITHOUT_PAUSE
    }

    record Transition(Event event, long ordinal) {}

    private boolean hasResumed;
    private boolean paused;
    private long resumeOrdinal;

    synchronized Transition onPause() {
        if (!hasResumed) {
            return new Transition(Event.PAUSE_BEFORE_INITIAL_RESUME, resumeOrdinal);
        }
        if (paused) {
            return new Transition(Event.PAUSE_DUPLICATE, resumeOrdinal);
        }
        paused = true;
        return new Transition(Event.PAUSE, resumeOrdinal);
    }

    synchronized Transition onResume() {
        if (!hasResumed) {
            hasResumed = true;
            return new Transition(Event.INITIAL_RESUME, resumeOrdinal);
        }
        if (!paused) {
            return new Transition(Event.RESUME_WITHOUT_PAUSE, resumeOrdinal);
        }
        paused = false;
        resumeOrdinal++;
        return new Transition(Event.RESUME, resumeOrdinal);
    }
}
