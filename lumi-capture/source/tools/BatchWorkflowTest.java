package com.capture.chaoxing;

import java.util.ArrayList;
import java.util.List;

public final class BatchWorkflowTest {
    private static final long TIMEOUT = 100;

    public static void main(String[] args) {
        savesTwentyFramesWithNineteenTaps();
        firstStableFrameRequiresNoNumberOrVisualTransition();
        differentOrRepeatedCountersDoNotStopCapture();
        usesCounterOnlyAsBestAvailableMetadata();
        takesTimedFrameWhenNotStable();
        measuresDeadlineFromCompletedTap();
        finishedLastQuestionNeverTaps();
        disabledNextEndsOnlyAfterWrite();
        requiresFreshEligibleFrame();
        pausesWhenSaveDoesNotReturn();
        pausesWhenTapDoesNotReturn();
        manualResumeBypassesStabilityOnce();
        manualResumeCanCaptureAfterFailedTap();
        manualResumeCanCaptureAfterFailedSave();
        stopCancelsFutureActions();
        System.out.println("Passed 15 batch workflow scenarios");
    }

    private static void savesTwentyFramesWithNineteenTaps() {
        BatchWorkflow batch = new BatchWorkflow(20, TIMEOUT, 0);
        List<Integer> questions = new ArrayList<>();
        int taps = 0;
        long now = 0;
        for (int question = 353; question <= 372; question++) {
            now += 10;
            check(BatchWorkflow.Action.SAVE, batch.observe(question, 500, true, true, now));
            check(BatchWorkflow.Action.NONE, batch.observe(question, 500, true, true, now));
            questions.add(batch.savingQuestion());
            check(questions.size(), batch.savingIndex());
            if (batch.saved(now) == BatchWorkflow.Action.TAP_NEXT) {
                taps++;
                check(BatchWorkflow.Action.NONE, batch.saved(now));
                batch.tapDispatched(true, now);
            }
        }
        check(20, batch.savedCount());
        for (int index = 0; index < questions.size(); index++) {
            check(353 + index, questions.get(index));
        }
        check(19, taps);
        check(BatchWorkflow.State.FINISHED, batch.state());
    }

    private static void firstStableFrameRequiresNoNumberOrVisualTransition() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.NONE, batch.observe(0, 0, true, false, 1));
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, true, 2));
        check(0, batch.savingQuestion());
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(3));
        batch.tapDispatched(true, 4);
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, true, 5));
        check(2, batch.savingIndex());
        check(BatchWorkflow.Action.NONE, batch.saved(6));
        check(BatchWorkflow.State.FINISHED, batch.state());
        check(0, batch.forcedSaveCount());
    }

    private static void differentOrRepeatedCountersDoNotStopCapture() {
        BatchWorkflow batch = new BatchWorkflow(4, TIMEOUT, 0);
        int[] questionNumbers = {353, 353, 356, 351};
        for (int index = 0; index < questionNumbers.length; index++) {
            long time = index * 10;
            int number = questionNumbers[index];
            check(BatchWorkflow.Action.SAVE, batch.observe(number, 500 + index, true, true, time));
            check(number, batch.savingQuestion());
            check(index == 3 ? BatchWorkflow.Action.NONE : BatchWorkflow.Action.TAP_NEXT, batch.saved(time + 1));
            batch.tapDispatched(true, time + 2);
        }
        check(4, batch.savedCount());
        check(BatchWorkflow.State.FINISHED, batch.state());
    }

    private static void usesCounterOnlyAsBestAvailableMetadata() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.SAVE, batch.observe(500, 0, true, true, 1));
        check(500, batch.savingQuestion());
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(2));
        batch.tapDispatched(true, 3);
        check(BatchWorkflow.Action.SAVE, batch.observe(400, 300, true, true, 4));
        check(0, batch.savingQuestion());
        check(BatchWorkflow.Action.NONE, batch.saved(5));
        check("已保存设定张数", batch.reason());
    }

    private static void takesTimedFrameWhenNotStable() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.NONE, batch.observe(353, 500, true, false, 99));
        check(false, batch.isLoadDeadlineReached(99));
        check(true, batch.isLoadDeadlineReached(100));
        check(BatchWorkflow.Action.SAVE, batch.observe(353, 500, true, false, 100));
        check(true, batch.lastSaveWasForced());
        check(0, batch.savedCount());
        check(0, batch.forcedSaveCount());
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(101));
        check(1, batch.savedCount());
        check(1, batch.forcedSaveCount());
    }

    private static void measuresDeadlineFromCompletedTap() {
        BatchWorkflow batch = waitingForTap();
        batch.tapDispatched(true, 70);
        check(BatchWorkflow.Action.NONE, batch.observe(0, 0, true, false, 102));
        check(BatchWorkflow.Action.NONE, batch.observe(0, 0, true, false, 169));
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, false, 170));
        check(BatchWorkflow.Action.NONE, batch.saved(171));
        check(2, batch.savedCount());
        check(1, batch.forcedSaveCount());
    }

    private static void finishedLastQuestionNeverTaps() {
        BatchWorkflow batch = new BatchWorkflow(20, TIMEOUT, 0);
        check(BatchWorkflow.Action.SAVE, batch.observe(500, 500, true, true, 1));
        check(BatchWorkflow.State.SAVING, batch.state());
        check(BatchWorkflow.Action.NONE, batch.saved(2));
        check(BatchWorkflow.State.FINISHED, batch.state());
        check("已到最后一题", batch.reason());
    }

    private static void disabledNextEndsOnlyAfterWrite() {
        BatchWorkflow batch = new BatchWorkflow(20, TIMEOUT, 0);
        batch.finishWithoutNext();
        check(BatchWorkflow.State.WAITING_LOAD, batch.state());
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, true, 1));
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(2));
        batch.finishWithoutNext();
        batch.tapDispatched(true, 3);
        check(BatchWorkflow.State.FINISHED, batch.state());
        check("「下一题」不可用，已结束批次", batch.reason());
        check(1, batch.savedCount());
    }

    private static void requiresFreshEligibleFrame() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.NONE, batch.observe(500, 500, false, true, 1));
        check(BatchWorkflow.Action.NONE, batch.observe(0, 0, false, false, TIMEOUT));
        batch.tick(5100);
        check(BatchWorkflow.State.PAUSED, batch.state());
        check("等待超时，未取得当前页面的新截图", batch.reason());
        check(0, batch.savedCount());
    }

    private static void pausesWhenSaveDoesNotReturn() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.SAVE, batch.observe(353, 500, true, true, 20));
        batch.tick(15019);
        check(BatchWorkflow.State.SAVING, batch.state());
        batch.tick(15020);
        check(BatchWorkflow.State.PAUSED, batch.state());
        check(BatchWorkflow.Action.NONE, batch.saved(15021));
        check(0, batch.savedCount());
    }

    private static void pausesWhenTapDoesNotReturn() {
        BatchWorkflow batch = waitingForTap();
        batch.tick(102);
        batch.tapDispatched(true, 103);
        check(BatchWorkflow.State.PAUSED, batch.state());
        check(1, batch.savedCount());
    }

    private static void manualResumeBypassesStabilityOnce() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(false, batch.resume(1));
        batch.pause("页面已变化");
        check(true, batch.resume(2));
        check(true, batch.isManualCapturePending());
        check(BatchWorkflow.Action.NONE, batch.observe(0, 0, false, true, 3));
        check(true, batch.isManualCapturePending());
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, false, 4));
        check(false, batch.isManualCapturePending());
        check(false, batch.lastSaveWasForced());
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(5));
        batch.tapDispatched(true, 6);
        check(BatchWorkflow.Action.NONE, batch.observe(0, 0, true, false, 7));
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, true, 8));
        check(BatchWorkflow.Action.NONE, batch.saved(9));
        check(0, batch.forcedSaveCount());
        check(BatchWorkflow.State.FINISHED, batch.state());
    }

    private static void manualResumeCanCaptureAfterFailedTap() {
        BatchWorkflow batch = waitingForTap();
        batch.tapDispatched(false, 3);
        check(BatchWorkflow.State.PAUSED, batch.state());
        check(true, batch.resume(4));
        check(BatchWorkflow.Action.SAVE, batch.observe(353, 500, true, false, 5));
        check(BatchWorkflow.Action.NONE, batch.saved(6));
        check(2, batch.savedCount());
        check(0, batch.forcedSaveCount());
    }

    private static void manualResumeCanCaptureAfterFailedSave() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, false, 100));
        batch.pause("保存失败");
        check(BatchWorkflow.Action.NONE, batch.saved(101));
        check(0, batch.savedCount());
        check(0, batch.forcedSaveCount());
        check(true, batch.resume(102));
        check(BatchWorkflow.Action.SAVE, batch.observe(0, 0, true, false, 103));
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(104));
        check(0, batch.forcedSaveCount());
    }

    private static void stopCancelsFutureActions() {
        BatchWorkflow batch = waitingForTap();
        batch.pause("页面已变化");
        check(true, batch.resume(3));
        batch.stop();
        check(false, batch.isManualCapturePending());
        check(BatchWorkflow.Action.NONE, batch.observe(354, 500, true, true, 4));
        check(BatchWorkflow.Action.NONE, batch.saved(5));
        check(BatchWorkflow.State.STOPPED, batch.state());
        check(1, batch.savedCount());
    }

    private static BatchWorkflow waitingForTap() {
        BatchWorkflow batch = new BatchWorkflow(2, TIMEOUT, 0);
        check(BatchWorkflow.Action.SAVE, batch.observe(353, 500, true, true, 1));
        check(BatchWorkflow.Action.TAP_NEXT, batch.saved(2));
        return batch;
    }

    private static void check(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but was " + actual);
        }
    }
}
