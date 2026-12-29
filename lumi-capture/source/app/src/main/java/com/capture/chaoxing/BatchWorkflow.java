package com.capture.chaoxing;

/** Controls the save-before-tap sequence independently of recognition results. */
public final class BatchWorkflow {
    private static final long MIN_SAVE_TIMEOUT_MS = 15_000;
    private static final long MIN_FRESH_FRAME_GRACE_MS = 5_000;
    private static final long MAX_FRESH_FRAME_GRACE_MS = 15_000;

    public enum Action { NONE, SAVE, TAP_NEXT }

    public enum State { WAITING_LOAD, SAVING, TAPPING, PAUSED, FINISHED, STOPPED }

    private final int limit;
    private final long timeoutMs;
    private State state = State.WAITING_LOAD;
    private long waitingSince;
    private int savedCount;
    private int forcedSaveCount;
    private int savingQuestion;
    private boolean savingLastQuestion;
    private boolean manualCapturePending;
    private boolean lastSaveWasForced;
    private String reason = "";

    public BatchWorkflow(int limit, long timeoutMs, long now) {
        if (limit < 1 || timeoutMs < 1) {
            throw new IllegalArgumentException("截图张数和等待时间必须为正数");
        }
        this.limit = limit;
        this.timeoutMs = timeoutMs;
        waitingSince = now;
    }

    /**
     * Observe a fresh frame from the intended screen. The optional counter is metadata.
     * Supply a trusted total for the last-question check, or zero if it is uncertain.
     */
    public Action observe(int question, int total, boolean canSave, boolean stable, long now) {
        tick(now);
        if (state != State.WAITING_LOAD || !canSave) {
            return Action.NONE;
        }
        if (!manualCapturePending && !stable && !isLoadDeadlineReached(now)) {
            return Action.NONE;
        }

        savingQuestion = question > 0 && (total == 0 || total >= question) ? question : 0;
        savingLastQuestion = savingQuestion > 0 && savingQuestion == total;
        lastSaveWasForced = !manualCapturePending && !stable;
        manualCapturePending = false;
        state = State.SAVING;
        waitingSince = now;
        return Action.SAVE;
    }

    /** Call only after the image has been successfully committed to local storage. */
    public Action saved(long now) {
        if (state != State.SAVING) {
            return Action.NONE;
        }
        savedCount++;
        if (lastSaveWasForced) {
            forcedSaveCount++;
        }
        if (savingLastQuestion || savedCount == limit) {
            state = State.FINISHED;
            reason = savingLastQuestion ? "已到最后一题" : "已保存设定张数";
            return Action.NONE;
        }

        state = State.TAPPING;
        waitingSince = now;
        return Action.TAP_NEXT;
    }

    /** A visibly disabled next button can end the batch after the current frame has been saved. */
    public void finishWithoutNext() {
        if (state == State.TAPPING) {
            state = State.FINISHED;
            reason = "「下一题」不可用，已结束批次";
        }
    }

    public void tapDispatched(boolean succeeded, long now) {
        tick(now);
        if (state != State.TAPPING) {
            return;
        }
        if (succeeded) {
            state = State.WAITING_LOAD;
            waitingSince = now;
        } else {
            pause("点击未确认，请核对当前页面");
        }
    }

    /** Advances timeouts even when the platform supplies no screenshot or callback. */
    public void tick(long now) {
        long elapsed = now - waitingSince;
        if (state == State.WAITING_LOAD) {
            long frameGrace = Math.max(MIN_FRESH_FRAME_GRACE_MS, Math.min(timeoutMs, MAX_FRESH_FRAME_GRACE_MS));
            if (elapsed >= timeoutMs && elapsed - timeoutMs >= frameGrace) {
                pause("等待超时，未取得当前页面的新截图");
            }
            return;
        }
        long allowedTime = state == State.SAVING ? Math.max(timeoutMs, MIN_SAVE_TIMEOUT_MS) : timeoutMs;
        if (elapsed < allowedTime) {
            return;
        }
        switch (state) {
            case SAVING -> pause("当前截图保存超时");
            case TAPPING -> pause("点击超时，请核对当前页面");
            default -> { }
        }
    }

    public boolean isLoadDeadlineReached(long now) {
        return state == State.WAITING_LOAD && now - waitingSince >= timeoutMs;
    }

    public void pause(String message) {
        if (isActive()) {
            state = State.PAUSED;
            manualCapturePending = false;
            reason = message;
        }
    }

    /** The user's explicit request to capture the first eligible current frame and continue. */
    public boolean resume(long now) {
        if (state != State.PAUSED) {
            return false;
        }
        state = State.WAITING_LOAD;
        waitingSince = now;
        manualCapturePending = true;
        reason = "";
        return true;
    }

    public void stop() {
        if (isActive() || state == State.PAUSED) {
            state = State.STOPPED;
            manualCapturePending = false;
            reason = "已停止";
        }
    }

    public boolean isActive() {
        return state == State.WAITING_LOAD || state == State.SAVING || state == State.TAPPING;
    }

    public State state() { return state; }
    public String reason() { return reason; }
    public int savedCount() { return savedCount; }
    public int forcedSaveCount() { return forcedSaveCount; }
    public boolean lastSaveWasForced() { return lastSaveWasForced; }
    public int limit() { return limit; }
    public int savingQuestion() { return state == State.SAVING ? savingQuestion : 0; }
    public int savingIndex() { return state == State.SAVING ? savedCount + 1 : 0; }
    public boolean isManualCapturePending() { return manualCapturePending; }
}
