package com.github.ghmxr.apkextractor.utils;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TransferCenterTest {
    private static final class Queue implements TransferCenter.Poster {
        final Deque<Runnable> pending = new ArrayDeque<>();

        @Override public void post(Runnable action) {
            pending.add(action);
        }

        void drain() {
            while (!pending.isEmpty()) pending.poll().run();
        }
    }

    private static final class Recorder implements TransferCenter.Observer {
        final List<TransferCenter.Snapshot> snapshots = new ArrayList<>();
        boolean alive = true;

        @Override public void onTransferChanged(TransferCenter.Snapshot snapshot) {
            snapshots.add(snapshot);
        }
    }

    @Test
    public void coalescesProgressAndAlwaysDeliversTheTerminalState() {
        Queue queue = new Queue();
        TransferCenter center = new TransferCenter(queue);
        Recorder recorder = new Recorder();
        center.observe("ui", () -> true, recorder);
        long id = center.begin(TransferCenter.Kind.EXPORT, "导出", "ui", () -> { });
        for (int i = 1; i <= 5; i++) center.update(id, i * 10, 100, null, "file" + i, i);
        queue.drain();
        assertEquals(1, recorder.snapshots.size());
        assertEquals(50, recorder.snapshots.get(0).progress);
        assertEquals("file5", recorder.snapshots.get(0).text);
        assertEquals(TransferCenter.State.RUNNING, recorder.snapshots.get(0).state);
        center.finish(id, new TransferCenter.Outcome(false, "", 1, 1, null, null));
        queue.drain();
        assertEquals(2, recorder.snapshots.size());
        TransferCenter.Snapshot last = recorder.snapshots.get(1);
        assertEquals(TransferCenter.State.FINISHED, last.state);
        assertEquals(1, last.outcome.completed);
        queue.drain();
        assertEquals("终态只送达一次", 2, recorder.snapshots.size());
        assertNull(center.current(TransferCenter.Kind.EXPORT));
    }

    @Test
    public void replacedOrUnsubscribedInterfacesReceiveNothing() {
        Queue queue = new Queue();
        TransferCenter center = new TransferCenter(queue);
        Recorder first = new Recorder();
        Recorder second = new Recorder();
        center.observe("old", () -> true, first);
        long id = center.begin(TransferCenter.Kind.IMPORT, "导入", "old", () -> { });
        center.observe("new", () -> true, second);
        assertEquals("新界面立即收到当前操作", 1, second.snapshots.size());
        center.update(id, 1, 2, null, "p", -1);
        queue.drain();
        assertTrue(first.snapshots.isEmpty());
        assertEquals(2, second.snapshots.size());
        center.unobserve("new");
        center.finish(id, new TransferCenter.Outcome(false, "", 0, 0, null, null));
        queue.drain();
        assertEquals(2, second.snapshots.size());
    }

    @Test
    public void aDeadInterfaceIsDroppedWithoutCallbacks() {
        Queue queue = new Queue();
        TransferCenter center = new TransferCenter(queue);
        Recorder recorder = new Recorder();
        center.observe("gone", () -> false, recorder);
        long id = center.begin(TransferCenter.Kind.EXPORT, "导出", "gone", () -> { });
        center.update(id, 1, 2, null, "p", -1);
        center.finish(id, new TransferCenter.Outcome(true, "", 0, 0, null, null));
        queue.drain();
        assertTrue(recorder.snapshots.isEmpty());
        // 终态仍保留到下一次订阅时展示一次。
        Recorder next = new Recorder();
        center.observe("next", () -> true, next);
        assertEquals(1, next.snapshots.size());
        assertEquals(TransferCenter.State.FINISHED, next.snapshots.get(0).state);
    }

    @Test
    public void cancelRunsTheTaskActionOnceAndTerminalWins() {
        Queue queue = new Queue();
        TransferCenter center = new TransferCenter(queue);
        int[] cancelled = {0};
        long id = center.begin(TransferCenter.Kind.IMPORT, "导入", "ui", () -> cancelled[0]++);
        center.cancel(id);
        center.cancel(id);
        assertEquals(1, cancelled[0]);
        center.finish(id, new TransferCenter.Outcome(true, "", 0, 0, null, null));
        // 终态之后的进度和第二次结果都不再生效。
        center.finish(id, new TransferCenter.Outcome(false, "late", 1, 1, null, null));
        center.update(id, 5, 10, null, "late", -1);
        queue.drain();
        TransferCenter.Snapshot snapshot = center.current(TransferCenter.Kind.IMPORT);
        assertEquals(TransferCenter.State.FINISHED, snapshot.state);
        assertTrue(snapshot.outcome.cancelled);
        assertEquals("", snapshot.outcome.errorText);
        assertEquals(0, snapshot.progress);
        assertNull(center.current(TransferCenter.Kind.EXPORT));
    }

    @Test
    public void startingTheSameKindCancelsTheRunningTaskAndKeepsTheOtherKind() {
        Queue queue = new Queue();
        TransferCenter center = new TransferCenter(queue);
        int[] exportCancelled = {0};
        int[] importCancelled = {0};
        long first = center.begin(TransferCenter.Kind.EXPORT, "导出", "ui", () -> exportCancelled[0]++);
        long importId = center.begin(TransferCenter.Kind.IMPORT, "导入", "ui", () -> importCancelled[0]++);
        long second = center.begin(TransferCenter.Kind.EXPORT, "导出", "ui", () -> { });
        assertEquals(1, exportCancelled[0]);
        assertEquals(0, importCancelled[0]);
        center.finish(first, new TransferCenter.Outcome(true, "", 0, 0, null, null));
        assertEquals(second, center.current(TransferCenter.Kind.EXPORT).id);
        assertEquals(importId, center.current(TransferCenter.Kind.IMPORT).id);
    }

    @Test
    public void keepsUnchangedValuesWhenFieldsAreOmitted() {
        Queue queue = new Queue();
        TransferCenter center = new TransferCenter(queue);
        Recorder recorder = new Recorder();
        center.observe("ui", () -> true, recorder);
        long id = center.begin(TransferCenter.Kind.EXPORT, "导出", "ui", () -> { });
        center.update(id, 10, 100, "标题", "文本", 7);
        center.update(id, -1, -1, null, null, -1);
        queue.drain();
        TransferCenter.Snapshot snapshot = recorder.snapshots.get(0);
        assertEquals(10, snapshot.progress);
        assertEquals(100, snapshot.total);
        assertEquals(7, snapshot.speed);
        assertEquals("标题", snapshot.title);
        assertEquals("文本", snapshot.text);
        assertSame("ui", snapshot.starter);
        assertFalse(snapshot.outcome != null);
    }
}
