package com.xigaigai.syncglance.activity;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.dashboard.Dashboards;
import com.xigaigai.syncglance.dashboard.Dashboards.*;
import com.xigaigai.syncglance.dashboard.DashboardRenderer;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.FieldSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** 以独立副本编辑，只有保存或确认导入才整体替换当前布局。 */
public final class DashboardActivity extends AppCompatActivity {
    private SharedPreferences prefs;
    private Dashboards draft;
    private Group group;
    private boolean side;
    private LinearLayout content;
    private final ActivityResultLauncher<String[]> open = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> transfer(uri,true));
    private final ActivityResultLauncher<String> create = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/json"), uri -> transfer(uri,false));

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences(Dashboards.STORE,0);
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        if (state!=null && state.containsKey("edit")) {
            draft=new com.google.gson.Gson().fromJson(state.getString("edit"),Dashboards.class);
            group=draft.find(state.getInt("key"));
            side=state.getBoolean("side");
            edit();
        } else list();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        if (group!=null) {
            out.putString("edit",new com.google.gson.Gson().toJson(draft));
            out.putInt("key",group.key);
            out.putBoolean("side",side);
        }
        super.onSaveInstanceState(out);
    }
    private void back() {
        if (group==null) finish();
        else confirm("放弃本次编辑？",this::list);
    }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private TextView label(String s,int sp) {
        TextView t=new TextView(this);
        t.setTextColor(getColor(R.color.text_primary));
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setText(s);
        t.setPadding(dp(12),dp(10),dp(12),dp(10));
        return t;
    }
    private TextView action(String title,Runnable click) {
        TextView t=label(title,16);
        t.setMinHeight(dp(52));
        t.setBackgroundResource(R.drawable.home_chip);
        t.setOnClickListener(v->click.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(8);
        content.addView(t,lp);
        return t;
    }
    private void page(String title) {
        LinearLayout root=new LinearLayout(this);
        root.setFitsSystemWindows(true);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.color.settings_bg);
        LinearLayout bar=new LinearLayout(this);
        TextView back=label("‹ 返回",16), center=label(title,20), save=label(group==null?"＋":"保存",16);
        back.setOnClickListener(v->back());
        save.setOnClickListener(v->{ if (group==null) add(); else save(); });
        center.setTypeface(Typeface.DEFAULT_BOLD);
        center.setGravity(Gravity.CENTER);
        save.setGravity(Gravity.CENTER);
        bar.addView(back,dp(80),-1);
        bar.addView(center,new LinearLayout.LayoutParams(0,-1,1));
        bar.addView(save,dp(80),-1);
        root.addView(bar,-1,dp(64));
        ScrollView scroll=new ScrollView(this);
        content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16),0,dp(16),dp(24));
        scroll.addView(content);
        root.addView(scroll,-1,-1);
        setContentView(root);
    }
    private void list() {
        group=null;
        side=false;
        draft=Dashboards.decode(prefs.getString(Dashboards.KEY,new Dashboards().encode()));
        page("车机仪表");
        content.addView(label("智能首页  ·  系统内置\n按数字键进入对应仪表，再按一次返回首页。已分配的数字键优先打开仪表，移除后恢复原绑定。",14));
        for (int i=1;i<=10;i++) {
            Group item=draft.find(i%10);
            if (item!=null) action(item.key+"     "+item.name+"     ›",()->{group=item;edit();});
        }
        if (draft.groups.size()<10) action("＋  新建仪表组",this::add);
        content.addView(label("数字键立即生效。车机「更多」中的仪表列表在下次注册时更新。",14));
        action("导入布局…",()->open.launch(new String[]{"application/json","text/plain","application/octet-stream"}));
        action("导出布局…",()->create.launch("SyncPlay-layouts.json"));
    }
    private void add() {
        for (int i=1;i<=10;i++) if (draft.find(i%10)==null) {
            group=new Group();
            group.key=i%10;
            group.name="仪表 "+group.key;
            group.a.top=new Row(Kind.SINGLE,"speed","");
            group.a.bottom=new Row(Kind.SINGLE,"rpm","");
            group.b.top.kind=Kind.PLACE;
            group.b.bottom.kind=Kind.TEMP;
            group.a.track="行驶数据"; group.a.button="天气";
            group.b.track="天气"; group.b.button="仪表";
            draft.groups.add(group);
            edit();
            return;
        }
        toast("最多十组");
    }
    private void save() {
        try {
            prefs.edit().putString(Dashboards.KEY,draft.encode()).apply();
            list();
        } catch (IllegalArgumentException e) { toast(e.getMessage()); }
    }
    private void edit() {
        int offset = content==null ? 0 : ((ScrollView)content.getParent()).getScrollY();
        page("编辑仪表");
        ScrollView scroll=(ScrollView)content.getParent();
        scroll.post(()->scroll.scrollTo(0,offset));
        Face f=side?group.b:group.a;
        action("数字 "+group.key+"    "+group.name+"    ›",()->input("仪表名称",group.name,s->group.name=s));
        action("更换数字键   ›",()->{
            List<Integer> keys=new ArrayList<>();
            for(int i=1;i<=10;i++) keys.add(i%10);
            pick("选择数字键",keys,k->{
                Group other=draft.find(k);
                if (other==null) group.key=k;
                else if (other!=group) confirm("与「"+other.name+"」交换数字键？",()->{
                    other.key=group.key;
                    group.key=k;
                    edit();
                });
            });
        });
        action(side?"主显示       /       ● 辅助显示":"● 主显示       /       辅助显示",()->{side=!side;edit();})
                .setGravity(Gravity.CENTER);
        preview(f);
        action("第一行    "+describe(f.top),()->choose(f,true));
        if (f.top.kind.rows==1) action("第二行    "+describe(f.bottom),()->choose(f,false));
        action("Track    "+f.track,()->input("辅助信息",f.track,s->f.track=s));
        check("允许导航剩余距离覆盖（优先）",f.nav,v->f.nav=v);
        check("允许歌曲名覆盖",f.music,v->f.music=v);
        check("长 Track 文字滚动",f.scroll,v->f.scroll=v);
        action("时钟    "+f.clock,()->pick("时钟来源",Arrays.asList(Clock.values()),c->f.clock=c));
        action("第二软键    "+f.button,()->input("切换键文字（最多两个汉字）",f.button,s->f.button=s));
        check("高亮第二软键",f.highlight,v->f.highlight=v);
        content.addView(label("上下键临时查看另一面。第二软键稳定交换两面，同时切换 Track 和时钟。天气地点和温度来自最近一次手机天气更新。",14));
        action("移除仪表组",()->confirm("移除该组并返回列表？",()->{draft.groups.remove(group);save();}));
    }
    private void preview(Face f) {
        DashboardRenderer d=new DashboardRenderer();
        d.title="歌曲名称"; d.artist="歌手"; d.lyrics=new String[]{"第一行歌词","第二行歌词"};
        d.turn="300m右转"; d.road="目标道路"; d.distance="12 km"; d.eta="13:20"; d.remaining=2400;
        d.place="示例城市"; d.temp="18 C";
        for (String id:group.demand()) d.values.put(id, id.startsWith("tirePressure")?235d:
                id.equals("rpm")?2450d:id.equals("batteryVoltage")?14.2:82d);
        String[] lines=d.lines(f);
        String issue="";
        try { draft.validate(); } catch(IllegalArgumentException e) { issue="\n"+e.getMessage(); }
        String clock=f.clock==Clock.NONE?"":f.clock==Clock.ETA?"13:20":"03:21";
        TextView screen=label("SyncPlay        12:40\n\n"+lines[0]+"\n"+lines[1]+"\n"+d.track(f)+"    "+clock+
                "\n\n暂停   "+(f.highlight?"【"+f.button+"】":f.button)+"   计时   更多",16);
        screen.setTypeface(Typeface.MONOSPACE);
        screen.setBackgroundColor(0xff10253c);
        screen.setTextColor(0xffa3e4ff);
        screen.setGravity(Gravity.CENTER);
        screen.setOnClickListener(v->{side=!side;edit();});
        content.addView(screen,-1,-2);
        content.addView(label("示例值 · 点按预览换面"+issue,13));
    }
    private String describe(Row r) {
        if (r.kind==Kind.TEXT) return r.text;
        if (!r.kind.vehicle()) return r.kind.label;
        return r.kind.label+" · "+Dashboards.label(r.first)+(r.kind==Kind.PAIR?" / "+Dashboards.label(r.second):"");
    }
    private void choose(Face f,boolean first) {
        List<Kind> kinds=new ArrayList<>();
        for (Kind k:Kind.values()) if (first || k.rows==1) kinds.add(k);
        pick("选择组件",kinds,k->{
            Row row=new Row(k,"","");
            Runnable accept=()->{
                if (first) {
                    f.top=row;
                    if (k.rows==2) f.bottom=new Row();
                } else f.bottom=row;
                edit();
            };
            if (k==Kind.TEXT) input("一行文字","",s->{row.text=s;accept.run();});
            else if (k.vehicle()) field(row,false,accept);
            else accept.run();
        });
    }
    private void field(Row row,boolean second,Runnable accept) {
        List<String> ids=new ArrayList<>(), labels=new ArrayList<>();
        for (FieldSpec s:Catalog.FIELDS.values()) if (Dashboards.available(s) && !s.id.equals(row.first)) {
            ids.add(s.id);
            labels.add(s.name+"   "+Dashboards.label(s.id));
        }
        pick(second?"选择右侧参数":"选择参数（可用性取决于车型）",labels,s->{
            if (second) row.second=ids.get(labels.indexOf(s));
            else row.first=ids.get(labels.indexOf(s));
            if (!second && row.kind==Kind.PAIR) field(row,true,accept);
            else pick("小数位（固定）",Arrays.asList(0,1,2),n->{row.decimals=n;accept.run();});
        });
    }
    private <T> void pick(String title,List<T> items,java.util.function.Consumer<T> accept) {
        String[] labels=new String[items.size()];
        for(int i=0;i<labels.length;i++) labels[i]=items.get(i).toString();
        new AlertDialog.Builder(this).setTitle(title).setItems(labels,(d,i)->{
            accept.accept(items.get(i));
            edit();
        }).show();
    }
    private void check(String title,boolean selected,java.util.function.Consumer<Boolean> accept) {
        CheckBox box=new CheckBox(this);
        box.setText(title); box.setChecked(selected);
        box.setOnCheckedChangeListener((b,value)->{accept.accept(value);edit();});
        content.addView(box);
    }
    private void input(String title,String value,java.util.function.Consumer<String> accept) {
        EditText field=new EditText(this);
        field.setSingleLine(); field.setText(value);
        new AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("取消",null)
            .setPositiveButton("确定",(d,i)->{accept.accept(field.getText().toString().trim());edit();}).show();
    }
    private void confirm(String title,Runnable accept) {
        new AlertDialog.Builder(this).setMessage(title).setNegativeButton("取消",null)
                .setPositiveButton("确定",(d,i)->accept.run()).show();
    }
    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }

    private void transfer(Uri uri,boolean reading) {
        if (uri==null) return;
        String json=prefs.getString(Dashboards.KEY,new Dashboards().encode());
        new Thread(()->{
            try {
                if (reading) {
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    try (InputStream in=getContentResolver().openInputStream(uri)) {
                        byte[] buffer=new byte[4096];
                        int n;
                        while ((n=in.read(buffer))!=-1) {
                            if (bytes.size()+n>65536) throw new IOException();
                            bytes.write(buffer,0,n);
                        }
                    }
                    Dashboards imported=Dashboards.decode(bytes.toString("UTF-8"));
                    String clean=imported.encode();
                    runOnUiThread(()->{
                        if (!isDestroyed() && !isFinishing() && group==null)
                            confirm("用导入的 "+imported.groups.size()+" 组布局替换全部现有布局？",()->{
                                prefs.edit().putString(Dashboards.KEY,clean).apply();
                                list();
                            });
                    });
                } else {
                    try (OutputStream out=getContentResolver().openOutputStream(uri,"wt")) {
                        out.write(json.getBytes(StandardCharsets.UTF_8));
                    }
                    runOnUiThread(()->toast("布局已导出"));
                }
            } catch(Exception e) {
                runOnUiThread(()->toast(reading?"导入失败，请检查文件版本、大小和排版":"导出失败，请检查文件权限"));
            }
        },"DashboardFiles").start();
    }
}
