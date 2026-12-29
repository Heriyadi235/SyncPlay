package com.xigaigai.syncglance.dashboard;

import com.google.gson.Gson;
import com.xigaigai.syncglance.lyric.Lrc;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.FieldSpec;
import java.util.*;

/** 仅保存布局。地址、实时样本及天气缓存均不进入交换文件。 */
public final class Dashboards {
    public static final String STORE = "dashboards", KEY = "layouts";
    private static final Gson JSON = new Gson();
    public int version = 1;
    public List<Group> groups = new ArrayList<>();

    public enum Kind {
        EMPTY("留空"), TITLE("歌名"), ARTIST("歌手"), SONG("歌曲与歌手",2), LYRICS("歌词",2),
        TBT("完整导航",2), TURN("转向提示与距离"), ROAD("道路"), DISTANCE("剩余距离"),
        ETA("到达时间"), REMAIN("导航剩余时间"), PLACE("天气地点"), TEMP("天气温度"),
        DATE("日期"), TIME("时间"), TEXT("自定义文字"),
        DETAIL("详细参数",2), SINGLE("标准参数"), PAIR("紧凑双参数");
        public final String label;
        public final int rows;
        Kind(String label) { this(label,1); }
        Kind(String label,int rows) { this.label=label; this.rows=rows; }
        public boolean vehicle() { return this==DETAIL || this==SINGLE || this==PAIR; }
        @Override public String toString() { return label; }
    }
    public enum Clock {
        AUTO("智能"), TIMER("计时器"), SONG("播放进度"), ETA("导航到达时间"), NONE("隐藏");
        final String label;
        Clock(String s) { label=s; }
        @Override public String toString() { return label; }
    }
    public static final class Row {
        public Kind kind = Kind.EMPTY;
        public String first="", second="", text="";
        public int decimals;
        public Row() {}
        public Row(Kind kind,String first,String second) {
            this.kind=kind; this.first=first; this.second=second;
        }
    }
    public static final class Face {
        public Row top=new Row(), bottom=new Row();
        public String track="", button="切换";
        public boolean nav, music, highlight, scroll;
        public Clock clock=Clock.AUTO;
    }
    public static final class Group {
        public int key;
        public String name="";
        public Face a=new Face(), b=new Face();
        public Set<String> demand() {
            Set<String> ids=new LinkedHashSet<>();
            for (Row r : Arrays.asList(a.top,a.bottom,b.top,b.bottom)) {
                if (r.kind.vehicle()) ids.add(r.first);
                if (r.kind==Kind.PAIR) ids.add(r.second);
            }
            return ids;
        }
    }
    public Group find(int key) {
        for (Group g:groups) if (g.key==key) return g;
        return null;
    }
    public String encode() { validate(); return JSON.toJson(this); }
    public static Dashboards decode(String json) {
        check(json!=null && json.length()<=65536,"布局文件过大");
        com.google.gson.JsonObject root=com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        check(root.has("version") && root.has("groups") && root.get("groups").isJsonArray(),"缺少布局版本或仪表组");
        for (com.google.gson.JsonElement item:root.getAsJsonArray("groups")) {
            com.google.gson.JsonObject g=item.getAsJsonObject();
            check(g.has("key") && g.has("a") && g.has("b"),"仪表组不完整");
            for (String key:Arrays.asList("a","b")) {
                com.google.gson.JsonObject face=g.getAsJsonObject(key);
                check(face!=null && face.has("clock") && face.has("button"),"缺少时钟或软键");
                for (String row:Arrays.asList("top","bottom"))
                    check(face.has(row) && face.getAsJsonObject(row).has("kind"),"缺少显示组件");
            }
        }
        Dashboards d=JSON.fromJson(root,Dashboards.class);
        check(d!=null,"空布局");
        // 旧布局可能占用了首页。没有空键时保留一套未分配布局，仍可交换、导出。
        check(d.groups!=null && !d.groups.contains(null),"仪表组无效");
        Group old=d.find(1);
        if (old!=null) {
            check(d.find(-1)==null,"未分配布局重复");
            old.key=-1;
            for (int i=2;i<=10;i++) if (d.find(i%10)==null) { old.key=i%10; break; }
        }
        for (Group g:d.groups) for (Face f:Arrays.asList(g.a,g.b))
            if (f!=null && "换面".equals(f.button)) f.button="切换";
        d.validate();
        return d;
    }
    private static void check(boolean valid,String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }
    private static void text(String s,int width) {
        check(s!=null && !s.matches("(?s).*\\p{Cc}.*") && Lrc.widthOf(s)<=width,"文字超宽或含控制字符（限 "+width+" 半角）");
    }
    public void validate() {
        check(version==1 && groups!=null && groups.size()<=10,"版本不支持或超过十组");
        Set<Integer> keys=new HashSet<>();
        for (Group g:groups) {
            check(g!=null && g.key!=1 && g.key>=-1 && g.key<=9 && keys.add(g.key),"数字键无效或重复");
            text(g.name,14);
            check(!g.name.trim().isEmpty(),"请填写仪表组名称");
            for (Face f:Arrays.asList(g.a,g.b)) {
                check(f!=null && f.top!=null && f.bottom!=null && f.clock!=null,"页面配置不完整");
                text(f.track,14); text(f.button,4);
                check(!f.button.trim().isEmpty(),"请填写切换键文字");
                for (Row r:Arrays.asList(f.top,f.bottom)) {
                    check(r.kind!=null && r.decimals>=0 && r.decimals<=2,"组件或精度无效");
                    text(r.text,14);
                    check(r.first!=null && r.second!=null && r.first.length()<80 && r.second.length()<80,"字段无效");
                    if (r.kind.vehicle()) {
                        String[] lines=values(r,Collections.emptyMap());
                        for (String line:lines) check(line.length()<=14,
                            g.name+(f==g.a?" 主显示":" 辅助显示")+"需要 "+line.length()+" 格，最多 14 格，请调整精度或组合");
                    }
                }
                check(f.bottom.kind.rows==1 && (f.top.kind.rows==1 || f.bottom.kind==Kind.EMPTY),"两行组件不能与其他组件重叠");
            }
        }
    }

    // 宽度为整数部分（含符号）预留，精度固定。超量程只显示占位，绝不截断数值。
    private static final Map<String,String> names=new HashMap<>();
    static {
        for (String item:("speed:VSS rpm:RPM shortTrim:SFT longTrim:LFT engineOilTemperature:EOT coolantTemperature:ECT "+
            "tirePressure.fl:FL tirePressure.fr:FR tirePressure.rl:RL tirePressure.rr:RR externalTemperature:AAT "+
            "engineLoad:LD intakeTemperature:IAT manifoldPressure:MAP batteryVoltage:BAT odometer:ODO fuelLevel:FUEL "+
            "rangeRemaining:RNG averageFuelConsumption:AVG fuelRate:FRS engineTorquePercent:TQ gear:GEAR "+
            "accPedalPosition:APP throttleAngle:TA catalyst:CAT absoluteLoad:ALD lambdaB1:LAM moduleVoltage:VB "+
            "pedalD:APD oilTempObd:OIL coolantObd:WTR maf:MAF throttlePct:TPS runTime:RUN milDistance:MIL "+
            "warmups:WUP clearDistance:CLR baro:BAR relativeThrottle:RTP pedalE:APE oilLife:LIFE referenceTorque:REF "+
            "batterySoc:SOC batteryTemp:BT steerTorque:STQ steerAngle:SWA steerActual:ACT cabinTemp:CAB bcmVoltage:BCM "+
            "batteryCurrent:AMP pedal032b:PED fanTarget:FAN fanRpm:FRPM grillePosition:GRL baro0353:BP exhaustTemp:EGT "+
            "fuelTemp:FT oilDistance:OD hybridSoc:HV boosterPressure:BPS").split(" ")) {
            String[] pair=item.split(":"); names.put(pair[0],pair[1]);
        }
    }
    public static boolean available(FieldSpec spec) {
        return spec!=null && spec.type==Double.class && !spec.sensitive && names.containsKey(spec.id);
    }
    public static String label(String id) {
        FieldSpec spec=Catalog.FIELDS.get(id);
        check(available(spec),"不支持的参数 "+id);
        String unit=spec.unit.replace("°C","C").replace("°","deg").replace("N·m","Nm")
                .replace("挡","").replace("次","").replace("λ","").replace("L/100 km","L/100km");
        return names.get(id)+(unit.isEmpty()?"":" ["+unit+"]");
    }
    private static String value(String id,int decimals,Map<String,Double> data) {
        label(id);
        int size;
        switch(id) {
            case "odometer": case "oilDistance": case "clearDistance": case "milDistance": size=6; break;
            case "runTime": size=7; break;
            case "rpm": case "fanRpm": case "engineTorquePercent": case "steerAngle": case "steerActual":
            case "batteryCurrent": case "exhaustTemp": case "catalyst": case "referenceTorque": case "rangeRemaining": size=4; break;
            case "batteryVoltage": case "moduleVoltage": case "bcmVoltage": size=2; break;
            default: size=3;
        }
        if (decimals>0) size+=decimals+1;
        Double n=data.get(id);
        String s=n==null || !Double.isFinite(n)?"--":String.format(Locale.ROOT,"%."+decimals+"f",n);
        return pad(s.length()>size?"--":s,size);
    }
    private static String pad(String s,int size) {
        return "              ".substring(0,Math.max(0,size-s.length()))+s;
    }
    public static String[] values(Row r,Map<String,Double> data) {
        String v=value(r.first,r.decimals,data);
        String header=label(r.first);
        if (r.kind==Kind.DETAIL) return new String[]{header,v};
        if (r.kind==Kind.PAIR) {
            String left=names.get(r.first), right=names.get(r.second);
            String w=value(r.second,r.decimals,data);
            // 两个三字母缩写共用一格分隔，是否加冒号只取决于配置。
            String sep=left.length()+right.length()+v.length()+w.length()+3<=14?":":"";
            return new String[]{left+sep+v+" "+right+sep+w};
        }
        return new String[]{header+" "+pad(v,13-header.length())};
    }
}
