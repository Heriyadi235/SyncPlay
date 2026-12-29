package com.xigaigai.syncglance.dashboard;

import com.xigaigai.syncglance.dashboard.Dashboards.*;
import com.xigaigai.syncglance.lyric.Lrc;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import com.xigaigai.syncglance.sdl.feature.MenuFeature;
import com.xigaigai.syncglance.service.CommandRouter;
import com.smartdevicelink.proxy.rpc.AddCommand;
import org.junit.Test;
import static org.junit.Assert.*;

public class DashboardsTest {
    @org.junit.BeforeClass public static void loadFields() throws Exception {
        try (java.io.InputStream in=new java.io.FileInputStream("src/main/assets/dashboard_fields.json")) {
            DashboardFields.read(in);
        }
    }
    final Dashboards d=new Dashboards();
    final Group g=new Group();
    final DashboardRenderer render=new DashboardRenderer();
    public DashboardsTest() {
        d.groups.add(g);
        g.name="轮胎和机油";
        g.a.top=new Row(Kind.PAIR,"tirePressure.fl","tirePressure.fr");
        g.a.bottom=new Row(Kind.PAIR,"tirePressure.rl","tirePressure.rr");
        g.b.top=new Row(Kind.SINGLE,"engineOilTemperature","");
        g.a.track="轮胎压力"; g.a.button="机油";
        g.b.track="机油状态"; g.b.button="胎压"; g.b.highlight=true;
    }
    @Test public void fourWheelsAndIndependentFaces() {
        render.values.put("tirePressure.fl",235d);
        render.values.put("tirePressure.fr",238d);
        assertEquals("FL:235 FR:238",render.lines(g.a)[0]);
        assertEquals("RL: -- RR: --",render.lines(g.a)[1]);
        assertEquals(14,Lrc.widthOf(render.lines(g.b)[0]));
        assertEquals(5,g.demand().size());
        Group copy=Dashboards.decode(d.encode()).find(0);
        assertTrue(copy.b.highlight);
        assertEquals("机油",copy.a.button);
        assertEquals("轮胎压力",render.track(copy.a));
        assertEquals("机油状态",render.track(copy.b));
    }
    @Test public void trimDoesNotReflow() {
        g.a.top=new Row(Kind.PAIR,"longTrim","shortTrim");
        d.validate();
        render.values.put("longTrim",-12d);
        render.values.put("shortTrim",3d);
        assertEquals("LFT-12 SFT  3",render.lines(g.a)[0]);
    }
    @Test public void reconnectBeforeQueuedDisconnectKeepsNewFocus() {
        com.xigaigai.syncglance.activity.DashboardController.FocusUpdates updates =
                new com.xigaigai.syncglance.activity.DashboardController.FocusUpdates();
        java.util.List<String> events=new java.util.ArrayList<>();
        java.util.function.BiConsumer<Boolean,Boolean> apply=(full,reset)->events.add(full+"/"+reset);
        Runnable old=updates.enqueue(false,true,apply);
        updates.enqueue(true,false,apply).run();
        old.run();
        updates.enqueue(false,false,apply).run();
        updates.enqueue(true,false,apply).run();
        assertEquals(java.util.Arrays.asList("true/true","false/false","true/false"),events);
    }

    @Test public void widthAndOverflow() {
        g.a.top.first="odometer";
        assertThrows(IllegalArgumentException.class,d::validate);
        g.a.top.first="tirePressure.fl";
        render.values.put("tirePressure.fl",1234d);
        assertEquals("FL:1234 FR: --",render.lines(g.a)[0]);
        render.values.put("tirePressure.fl",-1234d);
        render.values.put("tirePressure.fr",12345d);
        assertEquals("FL-1234 FR12345",render.lines(g.a)[0]);
        render.values.clear();
        render.values.put("tirePressure.fl",Double.NaN);
        assertEquals("FL: -- FR: --",render.lines(g.a)[0]);
        g.a.top.kind=Kind.TBT;
        assertThrows(IllegalArgumentException.class,d::validate);
    }
    @Test public void weatherAndTrack() {
        g.a.top=new Row(Kind.PLACE,"","");
        g.a.bottom=new Row(Kind.TEMP,"","");
        render.place="示例市"; render.temp="-12 C";
        assertArrayEquals(new String[]{"示例市","-12 C"},render.lines(g.a));
        assertFalse(d.encode().contains("示例市"));
        render.distance="5 km"; render.title="歌名";
        assertEquals("轮胎压力",render.track(g.a));
        g.a.music=true;
        assertEquals("歌名",render.track(g.a));
        g.a.nav=true;
        assertEquals("5 km",render.track(g.a));
    }
    @Test public void importChecks() {
        String json=d.encode();
        assertThrows(IllegalArgumentException.class,()->Dashboards.decode(json.replace("tirePressure.fl","vin")));
        assertThrows(IllegalArgumentException.class,()->Dashboards.decode(json.replace("\"version\":1","\"version\":2")));
        d.groups.add(g);
        assertThrows(IllegalArgumentException.class,d::validate);
    }
    @Test public void numbersAndMenu() {
        for (int i=2;i<=9;i++) {
            Group item=new Group(); item.key=i; item.name="自定义仪表组";
            d.groups.add(item);
        }
        d.validate();
        MenuFeature menu=new MenuFeature("3",3,d);
        assertEquals(10,menu.group(CommandRouter.MENU_DASH,"仪表组").size());
        AddCommand entry=(AddCommand)menu.group(CommandRouter.MENU_DASH,"仪表组").get(1);
        assertEquals(Integer.valueOf(CommandRouter.CMD_GROUP),entry.getCmdID());
        assertEquals("0 轮胎和机油",entry.getMenuParams().getMenuName());
    }
    @Test public void homeReservedAndOldLayoutsPreserved() {
        g.key=1;
        assertThrows(IllegalArgumentException.class,d::validate);
        com.google.gson.Gson gson=new com.google.gson.Gson();
        assertEquals(g.name,Dashboards.decode(gson.toJson(d)).find(2).name);
        for (int i=2;i<=10;i++) {
            Group item=new Group(); item.key=i%10; item.name="仪表";
            d.groups.add(item);
        }
        assertThrows(IllegalArgumentException.class,()->Dashboards.decode(gson.toJson(d)));
    }
    @Test public void simulationStaysWithinRequestedFields() {
        render.simulated=true;
        render.values.put("rpm",123d);
        render.simulate(java.util.Collections.singleton("speed"),0);
        assertEquals(1,render.values.size());
        assertEquals(82d,render.values.get("speed"),0);
        render.simulate(java.util.Collections.singleton("speed"),5);
        assertTrue(render.values.get("speed")>82);
        g.a.nav=true; render.distance="3 km";
        assertEquals("3 km*",render.track(g.a));
        g.a.nav=false; g.a.track="TIRE";
        assertEquals("TIRE*",render.track(g.a));
        g.a.nav=true;
        render.simulated=false;
        assertEquals("3 km",render.track(g.a));
    }
    @Test public void fixedPrecisionAndLabels() {
        g.b.top=new Row(Kind.DETAIL,"oilDistance","");
        assertEquals("Oil Dist. [km]",render.lines(g.b)[0]);
        g.b.top.kind=Kind.SINGLE;
        assertTrue(render.lines(g.b)[0].startsWith("OIL km "));
        g.b.top=new Row(Kind.DETAIL,"shortTrim","");
        render.values.put("shortTrim",3.46);
        assertEquals("3.5",render.lines(g.b)[1].trim());
        g.b.top.kind=Kind.SINGLE;
        assertTrue(render.lines(g.b)[0].endsWith(" 3"));
        assertFalse(d.encode().contains("decimals"));
    }
    @Test public void columnCountSelectsName() {
        g.b.top=new Row(Kind.SINGLE,"engineOilTemperature","");
        assertTrue(render.lines(g.b)[0].startsWith("EOT [°C] "));
        g.b.top=new Row(Kind.PAIR,"engineOilTemperature","coolantTemperature");
        assertEquals("EOT -- ECT --",render.lines(g.b)[0]);
        DashboardFields legacy=new DashboardFields();
        legacy.abbr="EOT";
        assertEquals("EOT",legacy.singleName());
    }
    @Test public void allNumericFieldsFitDetailedLayout() {
        for (String id:Catalog.FIELDS.keySet()) if (Dashboards.available(Catalog.FIELDS.get(id))) {
            DashboardFields field=DashboardFields.get(id);
            assertTrue(id,field.abbr.matches("[A-Z]+"));
            assertTrue(id,field.label.length()<=14 && field.detail>=0 && field.compact>=0);
            render.values.put(id,field.sample);
            g.b.top=new Row(Kind.DETAIL,id,"");
            assertFalse(id,render.lines(g.b)[1].contains("--"));
            d.validate();
            assertFalse(Dashboards.label(id).contains("℃"));
            assertTrue(id,field.singleAbbr.length()<=13);
            g.b.top.kind=Kind.SINGLE;
            d.validate();
            assertEquals(id,14,Lrc.widthOf(render.lines(g.b)[0]));
        }
    }
}
