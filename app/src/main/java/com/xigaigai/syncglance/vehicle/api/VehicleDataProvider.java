package com.xigaigai.syncglance.vehicle.api;

import java.util.*;

/** 订阅与快照按同一水位衔接。时间均为手机接收时的 elapsedRealtimeNanos。 */
public interface VehicleDataProvider {
    Snapshot snapshot();
    Subscription subscribe(Demand demand, Listener listener);

    interface Listener {
        void onSnapshot(Snapshot initial);
        void onBatch(EventBatch batch);
    }
    interface Subscription extends AutoCloseable {
        void update(Demand replacement);
        @Override void close();
    }
    enum Mode { LATEST, ALL_SAMPLES }
    enum Connection { DISCONNECTED, CONNECTING, READY, SUSPENDED }
    enum Capability { UNKNOWN, UNVERIFIED, AVAILABLE, DENIED, UNSUPPORTED }
    enum Quality { VALID, STALE, INVALID, UNAVAILABLE }
    enum Kind { SESSION, CATALOG, STATE, SAMPLE, GAP }
    enum Group { INFO, STATUS, TELEMETRY }
    enum Source { NOTIFICATION, QUERY, DIAGNOSTIC }
    enum Reason { WAITING, OK, OFFLINE, FOCUS, PERMISSION, NO_ROUTE, TIMEOUT, MISSING,
        INVALID_VALUE, ODOMETER_ROLLBACK, EXPIRED, OVERFLOW, RELEASED, REJECTED, IDENTITY }

    final class Demand {
        public final Set<String> ids;
        public final Mode mode;
        public Demand(Collection<String> ids, Mode mode) {
            if (!Catalog.FIELDS.keySet().containsAll(ids)) throw new IllegalArgumentException("未知车辆字段");
            this.ids = Collections.unmodifiableSet(new LinkedHashSet<>(ids));
            this.mode = Objects.requireNonNull(mode);
        }
    }

    final class Session {
        public final String sessionId, vehicleKey, hmi;
        public final Connection connection;
        public final Reason reason;
        public final long anchorElapsedNanos, anchorUtcMillis;
        public Session(String id, String key, String hmi, Connection connection, Reason reason, long elapsed, long utc) {
            sessionId = id; vehicleKey = key; this.hmi = hmi; this.connection = connection;
            this.reason = reason; anchorElapsedNanos = elapsed; anchorUtcMillis = utc;
        }
    }

    final class FieldSpec {
        public final String id, name, unit;
        public final int version = 1;
        public final Group group;
        public final Class<?> type;
        public final boolean sensitive, recordable;
        public final long periodMs, expiresMs;
        public final Set<String> codes;
        FieldSpec(String id, String name, String unit, Group group, long period, long expires, String... codes) {
            this.id = id; this.name = name; this.unit = unit; this.group = group;
            periodMs = period; expiresMs = expires;
            sensitive = id.equals("vin"); recordable = !sensitive;
            type = sensitive || codes.length > 0 ? String.class : Double.class;
            this.codes = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(codes)));
        }
    }

    final class Sample {
        public final String fieldId, sessionId;
        public final Object value;
        public final long elapsedNanos;
        public final Quality quality = Quality.VALID;
        public final Source source;
        public final String timeSource = "PHONE_RECEIVED";
        public Sample(String sessionId, String id, Object value, long time, Source source) {
            this.sessionId = sessionId; fieldId = id; this.value = Catalog.FIELDS.get(id).type.cast(value);
            elapsedNanos = time; this.source = source;
        }
    }

    final class FieldState {
        public final Capability capability;
        public final Quality quality;
        public final Reason reason;
        public final Sample last;
        public FieldState(Capability capability, Quality quality, Reason reason, Sample last) {
            this.capability = capability; this.quality = quality; this.reason = reason; this.last = last;
        }
    }

    final class Snapshot {
        public final Session session;
        public final Map<String, FieldSpec> catalog = Catalog.FIELDS;
        public final Map<String, FieldState> fields;
        public final long watermark;
        public Snapshot(Session session, Map<String, FieldState> fields, long watermark) {
            this.session = session; this.fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
            this.watermark = watermark;
        }
    }

    final class Gap {
        public final long start, end, dropped; // -1 表示未知
        public final Set<String> fields;
        public final Reason reason;
        public Gap(long start, long end, long dropped, Collection<String> fields, Reason reason) {
            this.start = start; this.end = end; this.dropped = dropped; this.reason = reason;
            this.fields = Collections.unmodifiableSet(new LinkedHashSet<>(fields));
        }
    }

    final class Event {
        public final Session session;
        public final long seq, elapsedNanos;
        public final Kind kind;
        public final String fieldId;
        public final FieldState state;
        public final Gap gap;
        public Event(Session session, long seq, long time, Kind kind, String id, FieldState state, Gap gap) {
            this.session = session; this.seq = seq; elapsedNanos = time; this.kind = kind;
            fieldId = id; this.state = state; this.gap = gap;
        }
    }

    final class EventBatch {
        public final List<Event> events;
        public EventBatch(List<Event> events) {
            this.events = Collections.unmodifiableList(new ArrayList<>(events));
        }
    }
}
