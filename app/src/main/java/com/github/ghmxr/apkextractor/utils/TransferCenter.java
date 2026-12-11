package com.github.ghmxr.apkextractor.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 后台导入导出任务的进程级登记。任务只发布状态，不持有界面；
 * 界面按操作订阅，离开或销毁后不再收到回调，重建后可接手当前操作。
 */
public final class TransferCenter {
    public enum Kind { EXPORT, IMPORT }

    public enum State { RUNNING, FINISHED }

    /** 任务结束时的结果；finishAction 只在发起任务的界面仍然存活并订阅时执行。 */
    public static final class Outcome {
        public final boolean cancelled;
        public final String errorText;
        public final int completed;
        public final int requested;
        public final Object files;
        public final Runnable finishAction;

        public Outcome(boolean cancelled, String errorText, int completed, int requested, Object files, Runnable finishAction) {
            this.cancelled = cancelled;
            this.errorText = errorText == null ? "" : errorText;
            this.completed = completed;
            this.requested = requested;
            this.files = files;
            this.finishAction = finishAction;
        }
    }

    public static final class Snapshot {
        public final long id;
        public final Kind kind;
        public final State state;
        public final long progress, total, speed;
        public final String title, text;
        public final Outcome outcome;
        public final Object starter;

        Snapshot(Operation operation) {
            id = operation.id;
            kind = operation.kind;
            state = operation.state;
            progress = operation.progress;
            total = operation.total;
            speed = operation.speed;
            title = operation.title;
            text = operation.text;
            outcome = operation.outcome;
            starter = operation.starter;
        }
    }

    public interface Observer {
        void onTransferChanged(Snapshot snapshot);
    }

    /** 订阅界面的存活判断；返回 false 时登记处直接丢弃该订阅。 */
    public interface Owner {
        boolean isTransferOwnerAlive();
    }

    public interface Poster {
        void post(Runnable action);
    }

    private static final AtomicLong IDS = new AtomicLong();
    private static volatile TransferCenter instance;

    public static TransferCenter get(Poster poster) {
        TransferCenter local = instance;
        if (local == null) {
            synchronized (TransferCenter.class) {
                local = instance;
                if (local == null) {
                    local = new TransferCenter(poster);
                    instance = local;
                }
            }
        }
        return local;
    }

    private static final class Operation {
        final long id;
        final Kind kind;
        final Object starter;
        final Runnable cancelAction;
        final AtomicBoolean cancelRequested = new AtomicBoolean();
        final AtomicBoolean dispatchScheduled = new AtomicBoolean();
        volatile State state = State.RUNNING;
        volatile long progress, total = -1, speed = -1;
        volatile String title, text = "";
        volatile Outcome outcome;
        volatile boolean terminalPending;

        Operation(long id, Kind kind, String title, Object starter, Runnable cancelAction) {
            this.id = id;
            this.kind = kind;
            this.title = title;
            this.starter = starter;
            this.cancelAction = cancelAction;
        }
    }

    private final Poster poster;
    private final Object lock = new Object();
    private Operation exportOperation, importOperation;
    private Object owner;
    private Owner ownerLiveness;
    private Observer observer;
    private long deliveredTerminalId = -1;

    public TransferCenter(Poster poster) {
        this.poster = poster;
    }

    /** 同类任务已有运行时先取消它；返回新操作 ID。 */
    public long begin(Kind kind, String title, Object starter, Runnable cancelAction) {
        Operation operation = new Operation(IDS.incrementAndGet(), kind, title, starter, cancelAction);
        Operation previous;
        synchronized (lock) {
            previous = kind == Kind.EXPORT ? exportOperation : importOperation;
            if (kind == Kind.EXPORT) exportOperation = operation;
            else importOperation = operation;
        }
        if (previous != null && previous.state == State.RUNNING) requestCancel(previous);
        return operation.id;
    }

    /** 负数或 null 表示保持上一次发布的值；进度更新会被合并为最新一次投递。 */
    public void update(long id, long progress, long total, String title, String text, long speed) {
        Operation operation = find(id);
        if (operation == null || operation.state != State.RUNNING) return;
        if (progress >= 0) operation.progress = progress;
        if (total >= 0) operation.total = total;
        if (speed >= 0) operation.speed = speed;
        if (title != null) operation.title = title;
        if (text != null) operation.text = text;
        if (operation.dispatchScheduled.compareAndSet(false, true)) {
            poster.post(() -> {
                operation.dispatchScheduled.set(false);
                deliver(operation);
            });
        }
    }

    /** 终态不受合并限制，订阅界面存活时一定收到一次。 */
    public void finish(long id, Outcome outcome) {
        Operation operation = find(id);
        if (operation == null || operation.state != State.RUNNING) return;
        operation.outcome = outcome;
        operation.state = State.FINISHED;
        operation.terminalPending = true;
        poster.post(() -> deliver(operation));
    }

    public void cancel(long id) {
        Operation operation = find(id);
        if (operation != null) requestCancel(operation);
    }

    private static void requestCancel(Operation operation) {
        if (operation.cancelRequested.compareAndSet(false, true) && operation.cancelAction != null) {
            operation.cancelAction.run();
        }
    }

    public Snapshot current(Kind kind) {
        Operation operation;
        synchronized (lock) {
            operation = kind == Kind.EXPORT ? exportOperation : importOperation;
        }
        if (operation == null || (operation.state == State.FINISHED && !operation.terminalPending)) return null;
        return new Snapshot(operation);
    }

    /** 新订阅替换旧订阅；当前仍在运行或尚未展示的终态会立即送达一次。 */
    public void observe(Object owner, Owner liveness, Observer observer) {
        synchronized (lock) {
            this.owner = owner;
            this.ownerLiveness = liveness;
            this.observer = observer;
            this.deliveredTerminalId = -1;
        }
        Operation operation;
        synchronized (lock) {
            operation = latest();
        }
        if (operation != null) deliver(operation);
    }

    public void unobserve(Object owner) {
        synchronized (lock) {
            if (this.owner == owner) {
                this.owner = null;
                this.ownerLiveness = null;
                this.observer = null;
            }
        }
    }

    private Operation latest() {
        return importOperation != null && (exportOperation == null || importOperation.id > exportOperation.id)
                ? importOperation : exportOperation;
    }

    private Operation find(long id) {
        synchronized (lock) {
            if (exportOperation != null && exportOperation.id == id) return exportOperation;
            if (importOperation != null && importOperation.id == id) return importOperation;
            return null;
        }
    }

    private void deliver(Operation operation) {
        Observer target;
        Owner liveness;
        synchronized (lock) {
            target = observer;
            liveness = ownerLiveness;
        }
        if (target == null) return;
        if (liveness == null || !liveness.isTransferOwnerAlive()) {
            // 界面已离开或销毁：解除订阅，不再回调。
            synchronized (lock) {
                if (observer == target) {
                    observer = null;
                    owner = null;
                    ownerLiveness = null;
                }
            }
            return;
        }
        if (operation.state == State.FINISHED) {
            synchronized (lock) {
                if (!operation.terminalPending || deliveredTerminalId == operation.id) return;
                deliveredTerminalId = operation.id;
                operation.terminalPending = false;
            }
        }
        target.onTransferChanged(new Snapshot(operation));
    }

    /** 供测试和诊断读取的错误文本列表。 */
    public static List<String> lines(String text) {
        List<String> lines = new ArrayList<>();
        if (text != null) for (String line : text.split("\n\n")) if (!line.trim().isEmpty()) lines.add(line);
        return Collections.unmodifiableList(lines);
    }
}
