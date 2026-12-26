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

    private void reset() {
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

    private void merge() {
        Set<String> next = new LinkedHashSet<>();
        for (Client client : clients) next.addAll(client.demand.ids);
        gaps.keySet().retainAll(next);
        if (!wanted.equals(next)) {
            wanted = Collections.unmodifiableSet(next);
            changed.run();
        }
    }

    synchronized void connect(Session next, long now) {
        if (!Objects.equals(next.sessionId, session.sessionId)) reset();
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
            return;
        }
        Gap gap = gaps.remove(id);
        if (gap != null) emit(now, Kind.GAP, id, new Gap(gap.start, now, -1, gap.fields, gap.reason));
        Sample sample = new Sample(session.sessionId, id, value, now, source);
        fields.put(id, new FieldState(Capability.AVAILABLE, Quality.VALID, Reason.OK, sample));
        if (old.capability != Capability.AVAILABLE) emit(now, Kind.CATALOG, id, null);
        emit(now, Kind.SAMPLE, id, null);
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
