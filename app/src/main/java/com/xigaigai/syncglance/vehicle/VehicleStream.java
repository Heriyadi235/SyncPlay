package com.xigaigai.syncglance.vehicle;

import com.xigaigai.syncglance.vehicle.api.*;
import java.util.*;
import java.util.concurrent.*;

import java.util.function.LongSupplier;

/** 采集端串行写入，订阅端各自消费。锁内只更新状态和投递不可变对象。 */
final class VehicleStream implements VehicleDataProvider {
    private final Map<String, FieldState> fields = new LinkedHashMap<>();
    private final Set<Client> clients = new LinkedHashSet<>();
    private final Map<String, Gap> gaps = new LinkedHashMap<>();
    private final LongSupplier clock;
    private final Runnable changed;
    private Session session = new Session(null, null, "NONE", Connection.DISCONNECTED, Reason.OFFLINE, 0, 0);
    private long seq;
    private volatile Set<String> wanted = Collections.emptySet();

    VehicleStream(LongSupplier clock, Runnable changed) {
        this.clock = clock; this.changed = changed;
        reset();
    }

    // 只统计相邻有效样本，不创建额外需求。负数表示还没有第二个样本。
    private final Map<String,Long> spacing = new HashMap<>();
    synchronized long spacingNanos(Sample sample) {
        return sample == null || fields.get(sample.fieldId).last != sample ? -1 :
                spacing.getOrDefault(sample.fieldId,-1L);
    }

    private void reset() {
        spacing.clear();
        for (String id : Catalog.FIELDS.keySet())
            fields.put(id, new FieldState(Capability.UNKNOWN, Quality.UNAVAILABLE, Reason.WAITING, null));
    }
    @Override public synchronized Snapshot snapshot() { return new Snapshot(session, fields, seq); }
    synchronized FieldState field(String id) { return fields.get(id); }
    synchronized Session session() { return session; }
    Set<String> wanted() { return wanted; }

    @Override public synchronized Subscription subscribe(Demand demand, Listener listener) {
        Client client = new Client(demand, listener);
        clients.add(client);
        client.enqueue(snapshot());
        merge();
        return client;
    }

    private final Set<Once> reads = new LinkedHashSet<>();
    private static final class Timer {
        static final ScheduledThreadPoolExecutor INSTANCE = new ScheduledThreadPoolExecutor(1,r -> {
            Thread t = new Thread(r,"vehicle-deadline");
            t.setDaemon(true);
            return t;
        });
        static { INSTANCE.setRemoveOnCancelPolicy(true); }
    }
    synchronized boolean immediate(String id) {
        for (Once read : reads) if (read.remaining.contains(id)) return true;
        return false;
    }
    synchronized boolean continuous(String id) {
        for (Client c : clients) if (c.demand.ids.contains(id)) return true;
        return false;
    }
    synchronized long interval(String id) {
        long best = Long.MAX_VALUE;
        for (Client c : clients) if (c.demand.ids.contains(id) && c.demand.intervalMs > 0)
            best = Math.min(best,c.demand.intervalMs);
        return best == Long.MAX_VALUE ? 0 : best;
    }
    synchronized void resolve(String id, FieldState state) {
        if (reads.isEmpty()) return;
        for (Once read : new ArrayList<>(reads)) {
            if (!read.remaining.remove(id)) continue;
            read.results.put(id,state.quality == Quality.VALID ? state :
                    new FieldState(state.capability,state.quality,state.reason,null));
            FieldState field = read.results.get(id);
            if (read.progress != null) read.post(() -> read.progress.accept(id,field));
            if (read.remaining.isEmpty()) read.finish();
        }
        merge();
    }
    @Override public synchronized Request readOnce(Collection<String> ids, long timeoutMs, Executor executor,
            java.util.function.Consumer<Map<String,FieldState>> callback) {
        return readOnce(ids,timeoutMs,executor,null,callback);
    }
    @Override public synchronized Request readOnce(Collection<String> ids, long timeoutMs, Executor executor,
            java.util.function.BiConsumer<String,FieldState> progress,
            java.util.function.Consumer<Map<String,FieldState>> callback) {
        if (ids.isEmpty() || timeoutMs <= 0) throw new IllegalArgumentException("需要字段和正超时");
        Once read = new Once(new Demand(ids,Mode.LATEST).ids,executor,callback);
        read.progress = progress;
        reads.add(read);
        read.timer = Timer.INSTANCE.schedule(() -> {
            synchronized (VehicleStream.this) {
                if (reads.contains(read)) read.fail(Reason.TIMEOUT);
            }
        },timeoutMs,TimeUnit.MILLISECONDS);
        if (session.connection != Connection.READY) read.fail(session.reason);
        else {
            merge();
            changed.run();
        }
        return read;
    }
    private final class Once implements Request {
        final Set<String> remaining;
        final Map<String,FieldState> results = new LinkedHashMap<>();
        final Executor executor;
        final java.util.function.Consumer<Map<String,FieldState>> callback;
        java.util.function.BiConsumer<String,FieldState> progress;
        CompletableFuture<Void> delivery = CompletableFuture.completedFuture(null);
        void post(Runnable action) {
            delivery = delivery.handleAsync((unused,error) -> (Void)null)
                    .thenRunAsync(() -> { if (!closed) action.run(); },executor);
        }
        ScheduledFuture<?> timer;
        volatile boolean closed;
        Once(Set<String> ids, Executor executor, java.util.function.Consumer<Map<String,FieldState>> callback) {
            remaining = new LinkedHashSet<>(ids);
            this.executor = Objects.requireNonNull(executor);
            this.callback = Objects.requireNonNull(callback);
        }
        void fail(Reason reason) {
            for (String id : remaining)
                results.put(id,new FieldState(fields.get(id).capability,Quality.UNAVAILABLE,reason,null));
            finish();
            merge();
        }
        void finish() {
            reads.remove(this);
            timer.cancel(false);
            post(() -> callback.accept(Collections.unmodifiableMap(results)));
        }
        public void close() {
            synchronized (VehicleStream.this) {
                closed = true;
                timer.cancel(false);
                if (reads.remove(this)) merge();
            }
        }
    }
    private void merge() {
        Set<String> next = new LinkedHashSet<>();
        for (Client client : clients) next.addAll(client.demand.ids);
        for (Once read : reads) next.addAll(read.remaining);
        gaps.keySet().retainAll(next);
        if (!wanted.equals(next)) {
            spacing.keySet().retainAll(next);
            wanted = Collections.unmodifiableSet(next);
            changed.run();
        }
    }

    synchronized void acquisition(Reason reason, Reason preflight, long now) {
        Session s = session;
        if (s.reason == reason && s.preflight == preflight) return;
        session = new Session(s.sessionId,s.vehicleKey,s.hmi,s.connection,reason,
                s.anchorElapsedNanos,s.anchorUtcMillis,preflight);
        emit(now,Kind.SESSION,null,null);
    }

    synchronized void connect(Session next, long now) {
        boolean different = !Objects.equals(next.sessionId,session.sessionId);
        if (different || next.connection != Connection.READY)
            for (Once read : new ArrayList<>(reads)) read.fail(different ? Reason.OFFLINE : next.reason);
        if (different) reset();
        if (next.connection != Connection.READY) spacing.clear();
        session = next;
        emit(now, Kind.SESSION, null, null);
        if (next.connection != Connection.READY) {
            for (String id : fields.keySet())
                state(id, Capability.UNKNOWN, Quality.UNAVAILABLE, next.reason, now);
        }
    }

    synchronized void state(String id, Capability cap, Quality quality, Reason reason, long now) {
        FieldState old = fields.get(id);
        if (old.capability == cap && old.quality == quality && old.reason == reason) return;
        fields.put(id, new FieldState(cap, quality, reason, old.last));
        emit(now, cap != old.capability ? Kind.CATALOG : Kind.STATE, id, null);
        if (wanted.contains(id) && reason != Reason.WAITING && reason != Reason.RELEASED
                && quality != Quality.VALID && !gaps.containsKey(id)) {
            Gap gap = new Gap(now, -1, -1, Collections.singleton(id), reason);
            gaps.put(id, gap);
            emit(now, Kind.GAP, id, gap);
        }
    }

    synchronized void sample(String id, Object value, long now, Source source) {
        if (!wanted.contains(id) || session.connection != Connection.READY) return;
        FieldState old = fields.get(id);
        if (old.last != null && old.last.elapsedNanos > now) return;
        if ("odometer".equals(id) && old.last != null && (Double) value < (Double) old.last.value) {
            state(id, old.capability, Quality.INVALID, Reason.ODOMETER_ROLLBACK, now);
            resolve(id,fields.get(id));
            return;
        }
        Gap gap = gaps.remove(id);
        if (gap != null) emit(now, Kind.GAP, id, new Gap(gap.start, now, -1, gap.fields, gap.reason));
        Sample sample = new Sample(session.sessionId, id, value, now, source);
        spacing.put(id, old.last != null && spacing.containsKey(id) && old.last.source == source
                ? now - old.last.elapsedNanos : -1L);
        fields.put(id, new FieldState(Capability.AVAILABLE, Quality.VALID, Reason.OK, sample));
        if (old.capability != Capability.AVAILABLE) emit(now, Kind.CATALOG, id, null);
        emit(now, Kind.SAMPLE, id, null);
        resolve(id,fields.get(id));
    }

    private void emit(long now, Kind kind, String id, Gap gap) {
        Event e = new Event(session, ++seq, now, kind, id, fields.get(id), gap);
        for (Client c : clients)
            if (id == null || c.demand.ids.contains(id) || kind == Kind.CATALOG) c.enqueue(e);
    }

    private final class Client implements Subscription {
        final Listener listener;
        final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "vehicle-listener"));
        final ArrayDeque<Object> queue = new ArrayDeque<>();
        final Map<String,Long> nextSample = new HashMap<>();
        Demand demand;
        boolean closed, draining;

        Client(Demand demand, Listener listener) {
            this.demand = Objects.requireNonNull(demand);
            this.listener = Objects.requireNonNull(listener);
        }
        @Override public void update(Demand replacement) {
            synchronized (VehicleStream.this) {
                if (closed) return;
                demand = Objects.requireNonNull(replacement);
                nextSample.clear();
                enqueue(snapshot());
                merge();
            }
        }
        @Override public void close() {
            synchronized (VehicleStream.this) {
                if (closed) return;
                closed = true;
                clients.remove(this);
                queue.clear();
                worker.shutdown();
                merge();
            }
        }

        // 队列过载时压缩连续样本为显式缺口；极端控制事件风暴用完整快照重新同步。
        void enqueue(Object item) {
            if (item instanceof Event && !demand.rawSamples && demand.intervalMs > 0) {
                Event e = (Event)item;
                if (e.kind == Kind.SESSION || e.kind == Kind.GAP) nextSample.clear();
                if (e.kind == Kind.SAMPLE) {
                    long due = nextSample.getOrDefault(e.fieldId,0L);
                    long step = demand.intervalMs * 1000000L;
                    if (e.elapsedNanos + Math.min(step / 10,50000000L) < due) return;
                    nextSample.put(e.fieldId,(due > 0 && Math.abs(e.elapsedNanos-due) < step/2 ? due : e.elapsedNanos) + step);
                }
            }
            if (demand.mode == Mode.LATEST && item instanceof Event && ((Event)item).kind == Kind.SAMPLE) {
                // 仅合并同一段尚未投递的样本，不跨会话、快照或状态边界。
                Iterator<Object> it = queue.descendingIterator();
                while (it.hasNext()) {
                    Object old = it.next();
                    if (!(old instanceof Event) || ((Event)old).kind != Kind.SAMPLE) break;
                    if (((Event)item).fieldId.equals(((Event)old).fieldId)) {
                        it.remove();
                        break;
                    }
                }
            }
            if (queue.size() >= 128) {
                Snapshot initial = queue.peekFirst() instanceof Snapshot ? (Snapshot) queue.removeFirst() : null;
                Set<String> lost = new LinkedHashSet<>();
                long start = clock.getAsLong(), count = 0;
                for (Object o : queue) if (o instanceof Event) {
                    Event e = (Event) o;
                    start = Math.min(start, e.elapsedNanos);
                    if (e.kind == Kind.SAMPLE) { lost.add(e.fieldId); count++; }
                    if (e.gap != null) {
                        lost.addAll(e.gap.fields);
                        start = Math.min(start, e.gap.start);
                        count += Math.max(0, e.gap.dropped);
                    }
                }
                queue.clear();
                if (initial != null) queue.add(initial);
                if (item instanceof Event && ((Event)item).kind == Kind.SAMPLE) {
                    lost.add(((Event)item).fieldId);
                    count++;
                }
                lost.addAll(demand.ids);
                long now = clock.getAsLong();
                queue.add(new Event(session, ++seq, now, Kind.GAP, null, null,
                        new Gap(start, now, count, lost, Reason.OVERFLOW)));
                item = snapshot();
            }
            queue.add(item);
            if (!draining) {
                draining = true;
                worker.execute(this::drain);
            }
        }

        void drain() {
            while (true) {
                Object next;
                synchronized (VehicleStream.this) {
                    if (closed || queue.isEmpty()) { draining = false; return; }
                    next = queue.removeFirst();
                }
                try {
                    if (next instanceof Snapshot) listener.onSnapshot((Snapshot) next);
                    else listener.onBatch(new EventBatch(Collections.singletonList((Event) next)));
                } catch (RuntimeException error) {
                    close();
                    return;
                }
            }
        }
    }
}
