package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.RPCResponse;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.vehicle.VehicleScheduler.MS;
import static com.xigaigai.syncglance.vehicle.VehicleStreamTest.*;

public class VehicleSchedulerTest {
    final VehicleStream stream = new VehicleStream(System::nanoTime, () -> {});
    final VehicleScheduler engine = new VehicleScheduler(stream,v -> "opaque");
    final Map<String,PermissionProfile.Rule> grants = new HashMap<>();
    VehicleProfile focus;
    Subscription view;

    @Before public void init() throws Exception {
        focus = VehicleProfileTest.read("probes/focus",VehicleProfileTest.read("default",null));
        for (String rpc : Arrays.asList("SubscribeVehicleData","GetVehicleData","OnVehicleData","UnsubscribeVehicleData","ReadDID"))
            grants.put(rpc,new PermissionProfile.Rule(Collections.singleton("FULL"),null,
                    rpc.equals("ReadDID") ? null : Arrays.asList("speed","rpm","vin","externalTemperature","odometer","fuelLevel"),null));
        stream.connect(ready("A"),0);
        engine.configure(focus,new PermissionProfile(grants),true,0);
        view = stream.subscribe(demand(),new Sink());
    }
    private void measured(List<String> ids) {
        for (String id : ids) engine.timing.record(Collections.singletonList(id),100);
    }
    @After public void close() { view.close(); }
    static <T extends RPCResponse> T ok(T reply) {
        reply.setSuccess(true);
        reply.setResultCode(Result.SUCCESS);
        return reply;
    }
    @Test public void simulationSkipsPreflightAndAllReadsUntilDisabled() {
        engine.simulate(true,0);
        engine.configure(focus,new PermissionProfile(grants),true,MS);
        view.update(demand("rpm","vin","speed","coolantTemperature"));
        assertNull(engine.startPreflight());
        assertNull(engine.checkRpm(2*MS));
        assertNull(engine.next(3*MS));
        assertFalse(engine.active());
        engine.simulate(false,4*MS);
        assertNotNull(engine.startPreflight());
    }

    @Test public void simulationCleansUpLateSubscriptionWithoutRestoringRealSamples() {
        view.update(demand("rpm"));
        engine.finishPreflight(engine.startPreflight(),ok(new GetVehicleDataResponse().setRpm(800)),MS);
        VehicleScheduler.Op pending = engine.next(2*MS);
        assertTrue(pending.request instanceof SubscribeVehicleData);
        engine.simulate(true,3*MS);
        VehicleDataResult accepted = new VehicleDataResult().setResultCode(VehicleDataResultCode.SUCCESS);
        engine.finish(pending,ok(new SubscribeVehicleDataResponse().setRpm(accepted)),4*MS);
        engine.notification(new OnVehicleData().setRpm(2000),5*MS);
        assertNotEquals(Quality.VALID,stream.field("rpm").quality);
        VehicleScheduler.Op cleanup = engine.next(6*MS);
        assertTrue(cleanup.request instanceof UnsubscribeVehicleData);
        engine.finish(cleanup,ok(new UnsubscribeVehicleDataResponse().setRpm(accepted)),7*MS);
        assertNull(engine.next(8*MS));
        assertFalse(engine.active());
        engine.simulate(false,9*MS);
        assertTrue(engine.readyForData());
        assertNull(engine.startPreflight());
        assertTrue(engine.next(10*MS).request instanceof GetVehicleData);
    }

    @Test public void waitForFullAndGrantsThenCheckOnlyOnce() {
        engine.configure(focus,PermissionProfile.UNKNOWN,true,0);
        assertNull(engine.startPreflight());
        stream.connect(new Session("A",null,"BACKGROUND",Connection.SUSPENDED,Reason.FOCUS,0,0),MS);
        engine.configure(focus,new PermissionProfile(grants),false,MS);
        assertNull(engine.startPreflight());
        stream.connect(ready("A"),2*MS);
        engine.configure(focus,new PermissionProfile(grants),false,2*MS);
        GetVehicleData req = engine.startPreflight();
        assertEquals(Boolean.TRUE,req.getRpm());
        assertNull(engine.startPreflight());
        assertTrue(engine.finishPreflight(req,ok(new GetVehicleDataResponse()),3*MS));
        assertFalse(engine.readyForData());
        engine.configure(focus,new PermissionProfile(grants),false,10000*MS);
        assertNull(engine.startPreflight());
        view.update(demand("speed"));
        engine.resolveBlocked(10001*MS);
        assertEquals(Reason.MISSING,stream.field("speed").reason);
        engine.configure(focus,new PermissionProfile(grants),true,11000*MS);
        GetVehicleData fresh = engine.startPreflight();
        assertNotNull(fresh);
        assertFalse(engine.finishPreflight(req,ok(new GetVehicleDataResponse().setRpm(850)),11001*MS));
        assertFalse(engine.readyForData());
        assertTrue(engine.finishPreflight(fresh,ok(new GetVehicleDataResponse().setRpm(850)),11002*MS));
        assertTrue(engine.engineReady(11003*MS));
        assertTrue(engine.readyForData());
        assertNull(engine.startPreflight());
    }

    @Test public void zeroIsValidAndCanBecomeRunning() {
        view.update(demand("rpm"));
        engine.finishPreflight(engine.startPreflight(),ok(new GetVehicleDataResponse().setRpm(0)),MS);
        assertTrue(engine.readyForData());
        assertFalse(engine.engineReady(MS));
        assertEquals(0d,stream.field("rpm").last.value);
        assertTrue(engine.next(2*MS).request instanceof SubscribeVehicleData);
        engine.notification(new OnVehicleData().setRpm(900),3*MS);
        assertTrue(engine.engineReady(3*MS));
        assertFalse(engine.engineReady(3004*MS));
    }

    @Test public void invalidFailedAndTimedOutPreflightStayClosed() {
        for (RPCResponse response : Arrays.asList(null,new GetVehicleDataResponse().setSuccess(false),
                ok(new GetVehicleDataResponse().setRpm(-1)))) {
            engine.configure(focus,new PermissionProfile(grants),true,0);
            GetVehicleData req = engine.startPreflight();
            assertTrue(engine.finishPreflight(req,response,5000*MS));
            assertFalse(engine.finishPreflight(req,ok(new GetVehicleDataResponse().setRpm(800)),5001*MS));
            assertFalse(engine.readyForData());
            assertNull(engine.startPreflight());
        }
    }
    @Test public void nativeFirstSubscribeOnceAndRelease() {
        assertNull(engine.next(0));
        view.update(demand("rpm"));
        VehicleScheduler.Op get = engine.next(MS);
        assertEquals(Boolean.TRUE,((GetVehicleData)get.request).getRpm());
        assertNull(engine.next(200*MS));
        engine.finish(get,ok(new GetVehicleDataResponse().setRpm(0)),300*MS);
        assertEquals(0d,stream.field("rpm").last.value);
        VehicleScheduler.Op sub = engine.next(301*MS);
        assertEquals(Boolean.TRUE,((SubscribeVehicleData)sub.request).getRpm());
        VehicleDataResult accepted = new VehicleDataResult().setResultCode(VehicleDataResultCode.SUCCESS);
        engine.finish(sub,ok(new SubscribeVehicleDataResponse().setRpm(accepted)),350*MS);
        assertNull(engine.next(5000*MS));
        engine.notification(new OnVehicleData().setRpm(1500),6000*MS);
        assertEquals(1500d,stream.field("rpm").last.value);
        Subscription second = stream.subscribe(demand("rpm"),new Sink());
        view.close();
        engine.demandChanged(6100*MS);
        assertNull(engine.next(6100*MS));
        second.close();
        engine.demandChanged(6200*MS);
        VehicleScheduler.Op release = engine.next(6200*MS);
        assertTrue(release.request instanceof UnsubscribeVehicleData);
        engine.finish(release,ok(new UnsubscribeVehicleDataResponse().setRpm(accepted)),6300*MS);
        assertNull(engine.next(10000*MS));
    }
    @Test public void missingNativeValueAndGlobalDidBudget() {
        view.update(demand("rpm","coolantTemperature"));
        VehicleScheduler.Op get = engine.next(1);
        engine.finish(get,ok(new GetVehicleDataResponse()),MS);
        VehicleScheduler.Op first = engine.next(MS);
        assertEquals("coolantTemperature",first.id);
        engine.finish(first,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x038F,"124B")))),100*MS);
        assertEquals(73.171875,stream.field("coolantTemperature").last.value);
        assertNull(engine.next(500*MS));
        VehicleScheduler.Op second = engine.next(501*MS);
        assertEquals(Integer.valueOf(0xF40C),((ReadDID)second.request).getDidLocation().get(0));
        engine.finish(second,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0xF40C,"1000")))),650*MS);
        assertEquals(1024d,stream.field("rpm").last.value);
    }
    @Test public void silentSubscriptionWithoutQueryReleasesBeforeDid() {
        grants.remove("GetVehicleData");
        engine.configure(focus,new PermissionProfile(grants),false,0);
        view.update(demand("rpm"));
        VehicleScheduler.Op sub = engine.next(MS);
        assertTrue(sub.request instanceof SubscribeVehicleData);
        VehicleDataResult accepted = new VehicleDataResult().setResultCode(VehicleDataResultCode.SUCCESS);
        engine.finish(sub,ok(new SubscribeVehicleDataResponse().setRpm(accepted)),2*MS);
        assertNull(engine.next(3001*MS));
        VehicleScheduler.Op release = engine.next(3002*MS);
        assertTrue(release.request instanceof UnsubscribeVehicleData);
        engine.finish(release,ok(new UnsubscribeVehicleDataResponse().setRpm(accepted)),3003*MS);
        assertTrue(engine.next(3004*MS).request instanceof ReadDID);
    }

    @Test public void reprobeRestoresNativePriority() {
        view.update(demand("rpm"));
        engine.finish(engine.next(MS),ok(new GetVehicleDataResponse()),2*MS);
        assertTrue(engine.diagnostics().get("rpm").contains("DID"));
        engine.reprobe(Collections.singleton("rpm"),3*MS);
        assertTrue(engine.next(4*MS).request instanceof GetVehicleData);
    }

    @Test public void permissionChangeAndLateResponse() {
        view.update(demand("speed"));
        engine.configure(focus,PermissionProfile.UNKNOWN,false,0);
        assertNull(engine.next(MS));
        engine.configure(focus,new PermissionProfile(grants),false,MS);
        VehicleScheduler.Op op = engine.next(MS);
        grants.put("GetVehicleData",new PermissionProfile.Rule(Collections.singleton("FULL"),null,
                Collections.singleton("rpm"),Collections.singleton("speed")));
        engine.configure(focus,new PermissionProfile(grants),false,2*MS);
        engine.finish(op,ok(new GetVehicleDataResponse().setSpeed(100d)),3*MS);
        assertNull(stream.field("speed").last);
        assertNull(engine.next(4*MS));
        assertEquals(Capability.DENIED,stream.field("speed").capability);
        stream.connect(ready("B"),5*MS);
        engine.configure(focus,new PermissionProfile(grants),true,5*MS);
        engine.finish(op,ok(new GetVehicleDataResponse().setSpeed(80d)),6*MS);
        assertNull(stream.field("speed").last);
    }
    @Test public void vinOnceAndNoPlainIdentity() {
        view.update(demand("vin"));
        VehicleScheduler.Op op = engine.next(MS);
        engine.finish(op,ok(new GetVehicleDataResponse().setVin("AAAAAAAAAAAAAAAAA")),5*MS);
        assertEquals("opaque",stream.session().vehicleKey);
        assertEquals("opaque",stream.field("vin").last.value);
        assertNull(engine.next(999999*MS));
    }

    @Test public void unavailableFallsBackButDenialDoesNot() {
        view.update(demand("speed"));
        VehicleScheduler.Op first = engine.next(MS);
        GetVehicleDataResponse failed = new GetVehicleDataResponse();
        failed.setSuccess(false);
        failed.setResultCode(Result.VEHICLE_DATA_NOT_AVAILABLE);
        engine.finish(first,failed,5*MS);
        VehicleScheduler.Op did = engine.next(6*MS);
        assertEquals(Collections.singletonList(0xF40D),((ReadDID)did.request).getDidLocation());
        engine.finish(did,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0xF40D,"00")))),300*MS);
        assertEquals(0d,stream.field("speed").last.value);
        assertTrue(engine.diagnostics().get("speed").contains("VEHICLE_DATA_NOT_AVAILABLE"));
        engine.configure(focus,new PermissionProfile(grants),false,400*MS);
        failed.setResultCode(Result.DISALLOWED);
        engine.finish(engine.next(500*MS),failed,600*MS);
        assertNull(engine.next(10000*MS));
    }
    @Test public void powerChangeResumesPausedDidWithoutExtraRpmRequest() {
        view.update(demand("coolantTemperature"));
        for (long t : new long[]{1,5100,10200}) {
            VehicleScheduler.Op op = engine.next(t*MS);
            assertTrue(op.request instanceof ReadDID);
            engine.finish(op,null,(t+1)*MS);
        }
        assertEquals(Capability.UNVERIFIED,stream.field("coolantTemperature").capability);
        assertNull(engine.next(11000*MS));
        view.update(demand("coolantTemperature","rpm"));
        engine.finish(engine.next(11100*MS),ok(new GetVehicleDataResponse().setRpm(815)),11200*MS);
        assertEquals(PowerState.ENGINE_RUNNING,engine.power);
        assertEquals("coolantTemperature",engine.next(11300*MS).id);
        assertEquals(PowerState.UNKNOWN,PowerState.UNKNOWN.observe("rpm",0d));
        assertEquals(PowerState.ENGINE_STOPPED,engine.power.observe("rpm",0d));
    }
    @Test public void onceWaitsForNewDataAndReleasesFieldsIndividually() throws Exception {
        java.util.concurrent.BlockingQueue<Map<String,FieldState>> results = new java.util.concurrent.LinkedBlockingQueue<>();
        List<String> ids = Arrays.asList("rpm","odometer","prndl");
        stream.readOnce(ids,5000,Runnable::run,results::add);
        VehicleScheduler.Op first = engine.next(MS);
        engine.finish(first,ok(new GetVehicleDataResponse().setRpm(0)),2*MS);
        assertFalse(stream.wanted().contains("rpm"));
        VehicleScheduler.Op second = engine.next(3*MS);
        engine.finish(second,ok(new GetVehicleDataResponse().setOdometer(45)),4*MS);
        assertNull(engine.next(5*MS));
        Map<String,FieldState> values = results.poll(1,java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(0d,values.get("rpm").last.value);
        assertEquals(Reason.NO_ROUTE,values.get("prndl").reason);
        assertTrue(stream.wanted().isEmpty());
        stream.readOnce(Collections.singleton("odometer"),5000,Runnable::run,results::add);
        assertTrue(results.isEmpty());
        engine.finish(engine.next(6*MS),null,7*MS);
        assertNull(results.poll(1,java.util.concurrent.TimeUnit.SECONDS).get("odometer").last);
        assertTrue(stream.wanted().isEmpty());
    }
    @Test public void fastestDemandWinsAndSlowClientRemains() {
        List<String> ids = Collections.singletonList("odometer");
        view.update(Demand.every(ids,3000,Mode.LATEST));
        Subscription fast = stream.subscribe(Demand.every(ids,500,Mode.ALL_SAMPLES),new Sink());
        engine.finish(engine.next(MS),ok(new GetVehicleDataResponse().setOdometer(45)),10*MS);
        assertNull(engine.next(500*MS));
        engine.finish(engine.next(501*MS),ok(new GetVehicleDataResponse().setOdometer(45)),520*MS);
        fast.close();
        assertNull(engine.next(1001*MS));
        assertNotNull(engine.next(3501*MS));
    }
    @Test public void onceTimeoutAndCancellation() throws Exception {
        java.util.concurrent.BlockingQueue<Map<String,FieldState>> results = new java.util.concurrent.LinkedBlockingQueue<>();
        List<String> ids = Collections.singletonList("rpm");
        stream.readOnce(ids,10,Runnable::run,results::add);
        assertEquals(Reason.TIMEOUT,results.poll(2,java.util.concurrent.TimeUnit.SECONDS).get("rpm").reason);
        stream.readOnce(ids,5000,Runnable::run,results::add).close();
        assertTrue(stream.wanted().isEmpty());
    }
    @Test public void slowReplyDoesNotAccumulateOrPollAfterRelease() {
        view.update(demand("coolantTemperature","gear"));
        VehicleScheduler.Op op = engine.next(MS);
        for (int i=1;i<10;i++) assertNull(engine.next(i*500*MS));
        view.close();
        engine.demandChanged(4800*MS);
        assertNull(engine.next(6000*MS));
        engine.finish(op,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x038F,"124B")))),7000*MS);
        assertNull(stream.field("coolantTemperature").last);
    }
    @Test public void stableRpmExpiresAfterTenSecondsAndZeroStopsDid() {
        engine.finish(engine.checkRpm(MS),ok(new GetVehicleDataResponse().setRpm(810)),2*MS);
        assertFalse(engine.engineReady(3002*MS));
        engine.finish(engine.checkRpm(3003*MS),ok(new GetVehicleDataResponse().setRpm(830)),3100*MS);
        assertTrue(engine.engineReady(13099*MS));
        assertNull(engine.checkRpm(13099*MS));
        assertFalse(engine.engineReady(13100*MS));
        engine.finish(engine.checkRpm(13101*MS),ok(new GetVehicleDataResponse().setRpm(0)),13200*MS);
        assertFalse(engine.engineReady(13201*MS));
        assertNotNull(engine.checkRpm(16201*MS));
    }

    @Test public void previouslyWorkingDidWithoutDataRequiresRpmAfterCooldown() throws Exception {
        engine.configure(VehicleProfileTest.read("ford-focus-c346a",VehicleProfileTest.read("default",null)),
                new PermissionProfile(grants),true,0);
        view.update(Demand.every(Collections.singleton("tirePressure.fl"),500,Mode.LATEST));
        engine.finish(engine.next(MS),ok(new GetVehicleDataResponse().setRpm(850)),2*MS);
        engine.finish(engine.next(100*MS),ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x2813,"0287")))),200*MS);
        assertTrue(engine.engineReady(600*MS));
        engine.finish(engine.next(700*MS),ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x2813,"").setResultCode(VehicleDataResultCode.IGNORED)))),800*MS);
        assertFalse(engine.engineReady(801*MS));
        assertNull(engine.checkRpm(900*MS));
        assertNotNull(engine.checkRpm(3002*MS));
    }

    @Test public void gatedBatchRequiresFreshRpmAndFallsBackOnPartial() throws Exception {
        VehicleProfile real = VehicleProfileTest.read("ford-focus-c346a",VehicleProfileTest.read("default",null));
        engine.configure(real,new PermissionProfile(grants),true,0);
        view.update(demand("tirePressure.fl","tirePressure.fr"));
        VehicleScheduler.Op rpm = engine.next(MS);
        assertEquals("rpm",rpm.id);
        engine.finish(rpm,ok(new GetVehicleDataResponse().setRpm(200)),2*MS);
        assertNull(engine.next(3*MS));
        rpm = engine.next(3100*MS);
        engine.finish(rpm,ok(new GetVehicleDataResponse().setRpm(850)),3200*MS);
        measured(Arrays.asList("tirePressure.fl","tirePressure.fr"));
        VehicleScheduler.Op pair = engine.next(3300*MS);
        assertEquals(Arrays.asList(0x2813,0x2814),((ReadDID)pair.request).getDidLocation());
        engine.finish(pair,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x2813,"0287")))),3600*MS);
        assertNotNull(stream.field("tirePressure.fl").last);
        assertEquals(Reason.MISSING,stream.field("tirePressure.fr").reason);
        assertNull(engine.next(3700*MS));
        assertEquals(Long.MAX_VALUE,engine.timing.cost("tirePressure.fr"));
        assertEquals(100,engine.timing.cost("tirePressure.fl"));
        engine.reprobe(Collections.singleton("tirePressure.fr"),3800*MS);
        assertEquals(Collections.singletonList(0x2814),((ReadDID)engine.next(3800*MS).request).getDidLocation());
    }

    @Test public void mixedTiresResolveOnceIndividually() throws Exception {
        List<String> ids = Arrays.asList("tirePressure.fl","tirePressure.fr","tirePressure.rl","tirePressure.rr");
        java.util.concurrent.BlockingQueue<Map<String,FieldState>> queue = new java.util.concurrent.LinkedBlockingQueue<>();
        stream.readOnce(ids,5000,Runnable::run,queue::add);
        measured(ids);
        VehicleScheduler.Op group = engine.next(MS);
        assertEquals(4,group.group.size());
        engine.finish(group,ok(new ReadDIDResponse().setDidResult(Arrays.asList(
                VehicleProfileTest.did(0x2816,"0282"),VehicleProfileTest.did(0x2813,"0287"),
                VehicleProfileTest.did(0x2814,"").setResultCode(VehicleDataResultCode.IGNORED),
                VehicleProfileTest.did(0x2815,"0282")))),420*MS);
        Map<String,FieldState> fields = queue.poll(2,java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(4,fields.size());
        for (String id : ids) {
            if (id.equals("tirePressure.fr")) assertNull(fields.get(id).last);
            else assertEquals(420*MS,fields.get(id).last.elapsedNanos);
        }
        assertTrue(engine.diagnostics().get("tirePressure.fr").contains("IGNORED"));
        assertEquals(Reason.MISSING,fields.get("tirePressure.fr").reason);
        assertEquals(Long.MAX_VALUE,engine.timing.cost("tirePressure.fr"));
        assertEquals(100,engine.timing.cost("tirePressure.fl"));
        assertNull(engine.next(1000*MS));
    }

    @Test public void invalidAndDuplicateItemsAreIsolated() {
        List<String> ids = Arrays.asList("tirePressure.fl","tirePressure.fr","tirePressure.rl","tirePressure.rr");
        view.update(demand(ids.toArray(new String[0])));
        measured(ids);
        engine.finish(engine.next(MS),ok(new ReadDIDResponse().setDidResult(Arrays.asList(
                VehicleProfileTest.did(0x2813,"0287"),VehicleProfileTest.did(0x2813,"bad"),
                VehicleProfileTest.did(0x2814,"zzzz"),VehicleProfileTest.did(0x2816,"0282"),
                VehicleProfileTest.did(0x2815,"").setResultCode(VehicleDataResultCode.VEHICLE_DATA_NOT_AVAILABLE)
        ))),420*MS);
        assertEquals(Quality.INVALID,stream.field("tirePressure.fl").quality);
        assertEquals(Quality.INVALID,stream.field("tirePressure.fr").quality);
        assertEquals(Quality.VALID,stream.field("tirePressure.rl").quality);
        assertEquals(Quality.UNAVAILABLE,stream.field("tirePressure.rr").quality);
    }

    @Test public void batchTimeoutResolvesEveryField() {
        List<String> ids = Arrays.asList("tirePressure.fl","tirePressure.fr");
        view.update(demand("tirePressure.fl","tirePressure.fr"));
        measured(ids);
        VehicleScheduler.Op group = engine.next(MS);
        assertEquals(2,group.group.size());
        engine.next(5002*MS);
        for (String id : ids) assertEquals(Reason.TIMEOUT,stream.field(id).reason);
        assertTrue(engine.blocked(VehicleProfile.Path.GET,"vin"));
        assertFalse(engine.blocked(VehicleProfile.Path.GET,"rpm"));
        assertNull(engine.next(120000*MS));
        assertFalse(engine.late(new ReadDID()));
        engine.finish(group,ok(new ReadDIDResponse()),120001*MS);
        assertNull(stream.field(ids.get(0)).last);
        assertNull(engine.next(120002*MS).group);
    }

    @Test public void scanAndLiveShareTimeoutGuardUntilNewRegistration() {
        ReadDID request = new ReadDID();
        engine.expired(request);
        engine.configure(focus,new PermissionProfile(grants),false,1);
        view.update(demand("tirePressure.fl"));
        assertNull(engine.next(90000*MS));
        engine.configure(focus,new PermissionProfile(grants),true,90001*MS);
        assertNotNull(engine.next(90002*MS));
        assertFalse(engine.late(request));
    }

    @Test public void subscriptionDoesNotPollAtDisplayRate() {
        view.update(Demand.every(Collections.singleton("rpm"),500,Mode.LATEST));
        VehicleScheduler.Op sub = engine.next(MS);
        assertTrue(sub.request instanceof SubscribeVehicleData);
        VehicleDataResult accepted = new VehicleDataResult().setResultCode(VehicleDataResultCode.SUCCESS);
        engine.finish(sub,ok(new SubscribeVehicleDataResponse().setRpm(accepted)),2*MS);
        engine.notification(new OnVehicleData().setRpm(880),3*MS);
        assertNull(engine.next(505*MS));
        assertTrue(engine.next(5010*MS).request instanceof GetVehicleData);
    }
    @Test public void batchDecodesReorderedItemsAndNeverPullsUnrequestedFields() throws Exception {
        VehicleProfile real = VehicleProfileTest.read("ford-focus-c346a",VehicleProfileTest.read("default",null));
        engine.configure(real,new PermissionProfile(grants),true,0);
        measured(Arrays.asList("tirePressure.fl","tirePressure.fr"));
        view.update(demand("tirePressure.fl","tirePressure.fr"));
        engine.finish(engine.next(MS),ok(new GetVehicleDataResponse().setRpm(900)),2*MS);
        VehicleScheduler.Op pair = engine.next(3*MS);
        assertEquals(2,((ReadDID)pair.request).getDidLocation().size());
        engine.finish(pair,ok(new ReadDIDResponse().setDidResult(Arrays.asList(
                VehicleProfileTest.did(0x2814,"0291"),VehicleProfileTest.did(0x2813,"0287")))),410*MS);
        assertEquals(226.49,(Double)stream.field("tirePressure.fr").last.value,0.02);
        assertEquals(223.04,(Double)stream.field("tirePressure.fl").last.value,0.02);
        view.update(demand("tirePressure.fr"));
        engine.reprobe(Collections.singleton("tirePressure.fr"),510*MS);
        assertEquals(Collections.singletonList(0x2814),((ReadDID)engine.next(520*MS).request).getDidLocation());
    }
    @Test public void coldAndMixedRatesStaySeparate() {
        String a = "tirePressure.fl", b = "tirePressure.fr";
        view.update(Demand.every(Collections.singleton(a),500,Mode.LATEST));
        Subscription other = stream.subscribe(Demand.every(Collections.singleton(b),1000,Mode.LATEST),new Sink());
        assertNull(engine.next(MS).group);
        engine.configure(focus,new PermissionProfile(grants),true,0);
        measured(Arrays.asList(a,b));
        assertNull(engine.next(MS).group);
        other.close();
    }
    @Test public void detailReadJoinsDashboardAndRefreshesAfterCompletion() {
        String id = "tirePressure.fl";
        view.update(Demand.every(Collections.singleton(id),30000,Mode.LATEST));
        VehicleScheduler.Op first = engine.next(MS);
        stream.readOnce(Collections.singleton(id),5000,Runnable::run,result -> {});
        assertNull(engine.next(100*MS));
        engine.finish(first,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x2813,"0287")))),200*MS);
        assertFalse(stream.immediate(id));
        assertEquals(199,engine.timing.cost(id));
        assertNull(engine.next(501*MS));
        stream.readOnce(Collections.singleton(id),5000,Runnable::run,result -> {});
        assertEquals(id,engine.next(502*MS).id);
    }
    @Test public void ignoredOnFailedEnvelopeBacksOffWithoutRapidOnceRetries() {
        String id = "tirePressure.fl";
        view.update(Demand.every(Collections.singleton(id),500,Mode.LATEST));
        ReadDIDResponse reply = new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x2813,"").setResultCode(VehicleDataResultCode.IGNORED)));
        reply.setSuccess(false);
        reply.setResultCode(Result.INVALID_DATA);
        for (long time : new long[]{1,2200,6400}) {
            engine.finish(engine.next(time*MS),reply,(time+100)*MS);
            assertEquals(Reason.MISSING,stream.field(id).reason);
        }
        stream.readOnce(Collections.singleton(id),5000,Runnable::run,result -> {});
        assertNull(engine.next(8000*MS));
        assertFalse(stream.immediate(id));
        assertNotNull(engine.next(66500*MS));
    }
    @Test public void realSamplesQualifyDueTiresAndSlowBatchForcesSingles() {
        List<String> tires = Arrays.asList("tirePressure.fl","tirePressure.fr");
        view.update(Demand.every(tires,1000,Mode.LATEST));
        for (int i=0;i<2;i++) {
            VehicleScheduler.Op single = engine.next((1+500*i)*MS);
            assertNull(single.group);
            engine.finish(single,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                    VehicleProfileTest.did(0x2813+i,"0287")))),(101+500*i)*MS);
        }
        VehicleScheduler.Op pair = engine.next(1501*MS);
        assertEquals(2,pair.group.size());
        engine.finish(pair,ok(new ReadDIDResponse().setDidResult(Arrays.asList(
                VehicleProfileTest.did(0x2813,"0287"),VehicleProfileTest.did(0x2814,"0287")))),2401*MS);
        assertEquals(Quality.VALID,stream.field(tires.get(1)).quality);
        assertNull(engine.next(2501*MS).group);
    }

    @Test public void differentEcusAndCostlyPairsStaySeparate() {
        List<String> ids = Arrays.asList("tirePressure.fl","tirePressure.fr","coolantTemperature");
        view.update(Demand.every(ids,500,Mode.LATEST));
        measured(ids);
        engine.timing.record(Collections.singletonList(ids.get(1)),350);
        assertNull(engine.next(MS).group);
    }
    private void hmi(String level,long now) {
        Session old = stream.session();
        stream.connect(new Session("A",null,level,Connection.READY,old.reason,0,0,old.preflight),now);
        engine.levelChanged(now);
    }
    private void backgroundGrants() {
        grants.put("GetVehicleData",new PermissionProfile.Rule(Arrays.asList("FULL","BACKGROUND","LIMITED"),
                null,Arrays.asList("rpm","speed","odometer"),null));
        grants.put("ReadDID",new PermissionProfile.Rule(Arrays.asList("FULL","BACKGROUND"),null,null,null));
        engine.configure(focus,new PermissionProfile(grants),true,0);
    }

    @Test public void unavailableSurvivesBothTransitionsAndNoRetryUntilNewSession() {
        backgroundGrants();
        GetVehicleData req = engine.startPreflight();
        engine.publishStatus(MS);
        assertEquals(Reason.PREFLIGHT_RUNNING,stream.session().preflight);
        GetVehicleDataResponse response = new GetVehicleDataResponse();
        response.setSuccess(false);
        response.setResultCode(Result.VEHICLE_DATA_NOT_AVAILABLE);
        engine.finishPreflight(req,response,2*MS);
        for (String level : Arrays.asList("LIMITED","BACKGROUND","FULL")) {
            hmi(level,3*MS);
            assertEquals(level,stream.snapshot().session.hmi);
            assertEquals(Reason.DATA_UNAVAILABLE,stream.session().preflight);
            assertEquals(Reason.DATA_UNAVAILABLE,stream.session().reason);
            assertEquals(Reason.DATA_UNAVAILABLE,stream.field("rpm").reason);
            assertNull(engine.startPreflight());
        }
        engine.configure(focus,new PermissionProfile(grants),true,4*MS);
        assertNotNull(engine.startPreflight());
    }

    @Test public void backgroundFirstGetAndDidButNoSubscriptionOrIdlePolling() {
        backgroundGrants();
        hmi("BACKGROUND",MS);
        GetVehicleData check = engine.startPreflight();
        assertNotNull(check);
        engine.finishPreflight(check,ok(new GetVehicleDataResponse().setRpm(850)),2*MS);
        engine.publishStatus(2*MS);
        assertEquals(Reason.OK,stream.session().preflight);
        assertNull(engine.next(3*MS));
        stream.readOnce(Collections.singleton("odometer"),5000,Runnable::run,r -> {});
        VehicleScheduler.Op get = engine.next(4*MS);
        assertTrue(get.request instanceof GetVehicleData);
        engine.finish(get,ok(new GetVehicleDataResponse().setOdometer(123)),5*MS);
        assertFalse(stream.immediate("odometer"));
        view.update(Demand.every(Collections.singleton("tirePressure.fl"),500,Mode.LATEST));
        VehicleScheduler.Op did = engine.next(6*MS);
        assertTrue(did.request instanceof ReadDID);
        hmi("LIMITED",7*MS);
        engine.finish(did,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                VehicleProfileTest.did(0x2813,"0287")))),8*MS);
        assertNull(stream.field("tirePressure.fl").last);
        assertEquals(Reason.FOCUS,stream.field("tirePressure.fl").reason);
        assertNull(engine.next(600*MS));
        hmi("BACKGROUND",601*MS);
        assertTrue(engine.next(602*MS).request instanceof ReadDID);
    }

    @Test public void dashboardReleaseKeepsRecorderAndRechecksGetPermission() {
        backgroundGrants();
        engine.finishPreflight(engine.startPreflight(),ok(new GetVehicleDataResponse().setRpm(0)),MS);
        view.update(Demand.every(Collections.singleton("speed"),500,Mode.LATEST));
        Subscription log = stream.subscribe(Demand.record(Collections.singleton("speed"),1000),new Sink());
        hmi("BACKGROUND",2*MS);
        view.close();
        assertEquals(1000,stream.interval("speed"));
        VehicleScheduler.Op op = engine.next(3*MS);
        assertTrue(op.request instanceof GetVehicleData);
        engine.finish(op,ok(new GetVehicleDataResponse().setSpeed(55d)),4*MS);
        assertEquals(55d,stream.field("speed").last.value);
        engine.configure(focus,new PermissionProfile(Collections.emptyMap()),false,5*MS);
        engine.publishStatus(5*MS);
        assertEquals(Reason.PERMISSION,stream.session().reason);
        assertEquals(Reason.OK,stream.session().preflight);
        assertEquals(Reason.PERMISSION,stream.field("speed").reason);
        assertNull(engine.next(2000*MS));
        log.close();
    }

    @Test public void pendingPermissionAndHmiRestrictionDoNotConsumePreflight() {
        engine.configure(focus,PermissionProfile.UNKNOWN,true,0);
        hmi("BACKGROUND",MS);
        assertEquals(Reason.WAITING,stream.session().reason);
        engine.configure(focus,new PermissionProfile(grants),false,2*MS);
        engine.publishStatus(2*MS);
        assertEquals(Reason.FOCUS,stream.session().reason);
        assertNull(engine.startPreflight());
        hmi("FULL",3*MS);
        assertNotNull(engine.startPreflight());
    }
    @Test public void existingSubscriptionMayReceiveWithoutCreatingOneInBackground() {
        backgroundGrants();
        grants.put("OnVehicleData",new PermissionProfile.Rule(Arrays.asList("FULL","BACKGROUND"),
                null,Arrays.asList("speed","rpm"),null));
        engine.configure(focus,new PermissionProfile(grants),true,0);
        view.update(Demand.every(Collections.singleton("speed"),500,Mode.LATEST));
        VehicleScheduler.Op sub = engine.next(MS);
        assertTrue(sub.request instanceof SubscribeVehicleData);
        VehicleDataResult accepted = new VehicleDataResult().setResultCode(VehicleDataResultCode.SUCCESS);
        engine.finish(sub,ok(new SubscribeVehicleDataResponse().setSpeed(accepted)),2*MS);
        hmi("BACKGROUND",3*MS);
        assertFalse(engine.permitted("SubscribeVehicleData","speed"));
        engine.notification(new OnVehicleData().setSpeed(43d),4*MS);
        assertEquals(43d,stream.field("speed").last.value);
        view.close();
        assertNull(engine.next(5*MS));
        hmi("FULL",6*MS);
        assertTrue(engine.next(7*MS).request instanceof UnsubscribeVehicleData);
    }
    @Test public void missingRpmRefreshGrantBlocksDidEvenIfDidIsAllowed() throws Exception {
        VehicleProfile real = VehicleProfileTest.read("ford-focus-c346a",VehicleProfileTest.read("default",null));
        grants.put("ReadDID",new PermissionProfile.Rule(Arrays.asList("FULL","BACKGROUND"),null,null,null));
        engine.configure(real,new PermissionProfile(grants),true,0);
        engine.finishPreflight(engine.startPreflight(),ok(new GetVehicleDataResponse().setRpm(800)),MS);
        hmi("BACKGROUND",2*MS);
        view.update(demand("tirePressure.fl"));
        assertNull(engine.next(4000*MS));
        assertEquals(Reason.FOCUS,stream.field("tirePressure.fl").reason);
        assertEquals(Reason.OK,stream.session().preflight);
    }
}
