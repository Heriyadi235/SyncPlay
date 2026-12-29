package com.xigaigai.syncglance.sdl.rpc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** 每个注册会话一个调度器。初始暂停，所有发送适配器必须异步返回。 */
public final class RpcDispatcher<T> implements AutoCloseable {
    public enum Priority { INTERACTION, DISPLAY, BUTTONS, INITIALIZATION, VEHICLE_INFO, LIVE_DATA, DIAGNOSTIC, BACKGROUND }
    public enum Step { PENDING, IN_FLIGHT, CONFIRMED, FAILED, TIMEOUT, BLOCKED, CANCELLED }

    /** 请求顺序与提交列表一致。外部只能读取快照，不能修改调度游标。 */
    public static final class Progress {
        private final Step[] steps;

        private Progress(int size) {
            steps = new Step[size];
            java.util.Arrays.fill(steps, Step.PENDING);
        }

        private synchronized void mark(int index, Step state) { steps[index] = state; }
        private synchronized void remaining(int index, Step state) {
            java.util.Arrays.fill(steps, index, steps.length, state);
        }

        public synchronized List<Step> snapshot() {
            return java.util.Collections.unmodifiableList(java.util.Arrays.asList(steps.clone()));
        }
    }

    public enum Result { SUCCESS, FAILED, TIMEOUT, BLOCKED, CANCELLED }
    public interface Ticket {
        /** 交给 SDK 前领取。若期间失焦，未领取的步骤会留在队列。 */
        boolean claim();
        void finish(boolean success);
    }
    public interface Sender<T> { void post(T value, Ticket ticket); }

    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "SDL-RPC");
        t.setDaemon(true);
        return t;
    });
    private final Sender<T> sender;
    private final java.util.function.BiConsumer<T, Result> failure;
    private final long timeoutMs;
    private final List<Group> queue = new ArrayList<>();
    private long sequence;
    private int turns;
    private boolean running, closed;
    private Attempt active;

    public RpcDispatcher(long timeoutMs, Sender<T> sender) {
        this(timeoutMs, sender, (item, result) -> {});
    }

    public RpcDispatcher(long timeoutMs, Sender<T> sender, java.util.function.BiConsumer<T, Result> failure) {
        this.failure = failure;
        if (timeoutMs <= 0) throw new IllegalArgumentException();
        this.timeoutMs = timeoutMs;
        this.sender = sender;
        worker.setRemoveOnCancelPolicy(true);
    }

    private final class Group {
        final Progress progress;
        final Priority priority;
        final List<T> steps;
        final boolean requiresFirst;
        final Consumer<Result> done;
        final BooleanSupplier enabled;
        long order = sequence++;
        int index;
        Result result = Result.SUCCESS;

        Group(Priority priority, List<T> steps, boolean requiresFirst, BooleanSupplier enabled, Consumer<Result> done) {
            progress = new Progress(steps.size());
            this.enabled = enabled;
            this.priority = priority;
            this.steps = new ArrayList<>(steps);
            this.requiresFirst = requiresFirst;
            this.done = done;
        }
    }

    public synchronized Progress submit(Priority priority, List<T> steps, boolean requiresFirst,
                                    Consumer<Result> done) {
        return submit(priority, steps, requiresFirst, () -> true, done);
    }

    public synchronized Progress submit(Priority priority, List<T> steps, boolean requiresFirst,
                                    BooleanSupplier enabled, Consumer<Result> done) {
        if (closed) throw new IllegalStateException("调度器已关闭");
        if (steps.isEmpty()) throw new IllegalArgumentException("空请求组");
        Group group = new Group(priority, steps, requiresFirst, enabled, done);
        queue.add(group);
        schedule();
        return group.progress;
    }

    /** 必需依赖已终止且无法恢复，只结束尚未启动的从属组。 */
    public synchronized void block(Progress progress) {
        if (closed) return;
        for (java.util.Iterator<Group> it = queue.iterator(); it.hasNext();) {
            Group group = it.next();
            if (group.progress != progress || group.index != 0 || (active != null && active.group == group)) continue;
            it.remove();
            progress.remaining(0, Step.BLOCKED);
            worker.execute(() -> group.done.accept(Result.BLOCKED));
            schedule();
            return;
        }
    }

    /** 撤销未领取的投递，保留队列位置和已发送请求。 */
    public synchronized void refresh() {
        if (active != null && !active.claimed && !active.group.enabled.getAsBoolean()) {
            active.timer.cancel(false);
            active = null;
        }
        schedule();
    }

    public synchronized void resume() {
        running = true;
        schedule();
    }

    public synchronized void pause() {
        running = false;
        if (active != null && !active.claimed) {
            active.timer.cancel(false);
            active = null;
        }
    }

    private void schedule() {
        if (!closed && running && active == null && !queue.isEmpty()) worker.execute(this::pump);
    }

    private void pump() {
        Attempt attempt;
        T value;
        synchronized (this) {
            if (closed || !running || active != null || queue.isEmpty()) return;
            // 同级轮换，每八次给最早等待的组一次机会。
            Comparator<Group> age = Comparator.comparingLong(g -> g.order);
            Comparator<Group> rank = Comparator.comparing(g -> g.priority);
            List<Group> eligible = new ArrayList<>();
            for (Group candidate : queue) if (candidate.enabled.getAsBoolean()) eligible.add(candidate);
            if (eligible.isEmpty()) return;
            Group group = java.util.Collections.min(eligible, ++turns % 8 == 0 ? age : rank.thenComparing(age));
            value = group.steps.get(group.index);
            active = attempt = new Attempt(group);
            attempt.timer = worker.schedule(() -> complete(attempt, Result.TIMEOUT), timeoutMs, TimeUnit.MILLISECONDS);
        }
        try {
            sender.post(value, attempt);
        } catch (RuntimeException ex) {
            attempt.finish(false);
        }
    }

    private final class Attempt implements Ticket {
        final Group group;
        ScheduledFuture<?> timer;
        boolean claimed;
        Attempt(Group group) { this.group = group; }

        public boolean claim() {
            synchronized (RpcDispatcher.this) {
                if (active != this || claimed) return false;
                if (!group.enabled.getAsBoolean()) {
                    refresh();
                    return false;
                }
                group.progress.mark(group.index, Step.IN_FLIGHT);
                claimed = true;
                return true;
            }
        }

        public void finish(boolean success) {
            complete(this, success ? Result.SUCCESS : Result.FAILED);
        }
    }

    private synchronized void complete(Attempt attempt, Result result) {
        if (active != attempt) return;
        active = null;
        attempt.timer.cancel(false);
        Group group = attempt.group;
        if (result == Result.TIMEOUT || group.result == Result.SUCCESS) group.result = result;
        if (result != Result.SUCCESS) {
            T item = group.steps.get(group.index);
            worker.execute(() -> failure.accept(item, result));
        }
        boolean blocked = group.requiresFirst && group.index == 0 && result != Result.SUCCESS;
        group.progress.mark(group.index, result == Result.SUCCESS ? Step.CONFIRMED :
                result == Result.TIMEOUT ? Step.TIMEOUT : Step.FAILED);
        if (blocked) group.progress.remaining(group.index + 1, Step.BLOCKED);
        if (++group.index == group.steps.size() || blocked) {
            queue.remove(group);
            worker.execute(() -> group.done.accept(group.result));
        } else {
            group.order = sequence++;
        }
        schedule();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (active != null) active.timer.cancel(false);
        active = null;
        for (Group group : queue) {
            group.progress.remaining(group.index, Step.CANCELLED);
            worker.execute(() -> group.done.accept(Result.CANCELLED));
        }
        queue.clear();
        worker.shutdown();
    }
}
