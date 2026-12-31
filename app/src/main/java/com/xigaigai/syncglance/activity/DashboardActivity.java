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
import com.xigaigai.syncglance.vehicle.VehicleData;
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
        com.xigaigai.syncglance.dashboard.DashboardFields.init(this);
        prefs=getSharedPreferences(Dashboards.STORE,0);
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        if (state!=null && state.containsKey("edit")) {
            draft=new com.google.gson.Gson().fromJson(state.getString("edit"),Dashboards.class);
            group=draft.find(state.getInt("key"));
            fresh=state.getBoolean("fresh");
            original=state.getString("original");
            for(int i=0;i<2;i++) hidden[i]=new com.google.gson.Gson().fromJson(state.getString("hidden"+i),Row.class);
            side=state.getBoolean("side");
            edit();
        } else list();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        if (group!=null) {
            out.putString("edit",new com.google.gson.Gson().toJson(draft));
            out.putInt("key",group.key);
            out.putBoolean("fresh",fresh);
            out.putString("original",original);
            for(int i=0;i<2;i++) out.putString("hidden"+i,new com.google.gson.Gson().toJson(hidden[i]));
            out.putBoolean("side",side);
        }
        super.onSaveInstanceState(out);
    }
    private void back() {
        if (group==null) finish();
        else if (original.equals(snapshot())) list();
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
    private void action(String title,String suffix,Runnable click) {
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(16),dp(14),dp(16),dp(14));
        row.setBackgroundResource(R.drawable.home_tile);
        row.setElevation(dp(3));
        TextView name=label(title,17);
        name.setPadding(0,0,0,0);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        if (!suffix.isEmpty()) {
            TextView end=label(suffix,click==null?14:20);
            end.setPadding(dp(8),0,0,0);
            end.setTextColor(getColor(R.color.text_secondary));
            row.addView(end);
        }
        if (click!=null) {
            android.util.TypedValue feedback=new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,feedback,true)
                    && feedback.resourceId!=0) row.setForeground(getDrawable(feedback.resourceId));
            row.setOnClickListener(v->click.run());
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(12);
        content.addView(row,lp);
    }
    private TextView accessNotice;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable checkAccess = new Runnable() {
        @Override public void run() {
            refreshAccess();
            ui.postDelayed(this, 1000);
        }
    };
    @Override protected void onStart() {
        super.onStart();
        checkAccess.run();
    }
    @Override protected void onStop() {
        ui.removeCallbacks(checkAccess);
        super.onStop();
    }
    private void refreshAccess() {
        if (accessNotice == null) return;
        Set<String> ids = new LinkedHashSet<>();
        if (group != null) ids.addAll(group.demand());
        else for (Group item : draft.groups) ids.addAll(item.demand());
        com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.Snapshot snapshot = VehicleData.get().snapshot();
        String message = VehicleStatus.problem(snapshot.session, VehicleData.instance().simulated());
        if (message.isEmpty()) message = VehicleStatus.fields(snapshot, ids);
        else if (!ids.isEmpty()) message += "。仍可编辑仪表。";
        if (ids.isEmpty()) message = "";
        if (!message.contentEquals(accessNotice.getText())) accessNotice.setText(message);
        accessNotice.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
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
        accessNotice=label("",14);
        accessNotice.setGravity(Gravity.CENTER);
        accessNotice.setPadding(dp(8),dp(4),dp(8),dp(16));
        content.addView(accessNotice);
        refreshAccess();
        scroll.addView(content);
        root.addView(scroll,-1,-1);
        setContentView(root);
    }
    private void list() {
        group=null;
        side=false;
        String saved=prefs.getString(Dashboards.KEY,null);
        try { draft=saved==null?Dashboards.defaults(this):Dashboards.decode(saved); }
        catch (RuntimeException invalid) {
            draft=new Dashboards();
            toast("旧布局不兼容，请先导出备份再重新设置");
        }
        page("车机仪表");
        action("1     智能首页","固定",null);
        for (int i=2;i<=10;i++) {
            Group item=draft.find(i%10);
            if (item!=null) action(item.key+"     "+item.name,"›",()->{group=item;begin(false);});
        }
        if (draft.groups.size()<9) action("＋  新建仪表组","",this::add);
        content.addView(label("按数字键进入对应仪表，按 1 返回智能首页。首页固定，不可编辑。\n数字键立即生效，移除仪表后恢复原绑定。车机「更多」中的仪表列表在下次注册时更新。",14));
        LinearLayout tools=new LinearLayout(this);
        content.addView(tools);
        fileAction(tools,"导入布局",()->open.launch(new String[]{"application/json","text/plain","application/octet-stream"}));
        fileAction(tools,"导出布局",()->create.launch("SyncPlay-layouts.json"));
        fileAction(tools,"恢复默认布局",()->confirm("用默认布局替换全部现有布局？",()->{
            prefs.edit().putString(Dashboards.KEY,Dashboards.defaults(this).encode()).apply();
            list();
            toast("已恢复默认布局");
        }));
    }
    private void fileAction(LinearLayout tools,String name,Runnable click) {
        TextView t=label(name,15);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(getColor(R.color.accent));
        t.setOnClickListener(v->click.run());
        tools.addView(t,new LinearLayout.LayoutParams(0,dp(48),1));
    }
    private void add() {
        for (int i=2;i<=10;i++) if (draft.find(i%10)==null) {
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
            begin(true);
            return;
        }
        toast("数字键已全部占用");
    }
    private void save() {
        try {
            prefs.edit().putString(Dashboards.KEY,draft.encode()).apply();
            list();
        } catch (IllegalArgumentException e) { toast(e.getMessage()); }
    }
    private boolean fresh;
    private String original;
    private final Row[] hidden=new Row[2];
    private LinearLayout settings;
    private TextView primary,secondary,hint;
    private MfdPreviewView screen;

    private String snapshot() { return new com.google.gson.Gson().toJson(draft); }
    private void begin(boolean added) {
        fresh=added;
        original=snapshot();
        hidden[0]=hidden[1]=null;
        edit();
    }
    private android.graphics.drawable.GradientDrawable rounded(int color,int radius) {
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }
    private void edit() {
        page("编辑仪表");
        LinearLayout tabs=new LinearLayout(this);
        tabs.setBackground(rounded(getColor(R.color.tile_action),12));
        tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        primary=label("主显示",16);
        secondary=label("辅助显示",16);
        for(TextView tab:new TextView[]{primary,secondary}) {
            tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(v->{
                if (side!=(v==secondary)) { side=v==secondary; refresh(); }
            });
            tabs.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        content.addView(tabs);
        screen=new MfdPreviewView(this);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.width=-2;
        lp.gravity=Gravity.CENTER_HORIZONTAL;
        lp.topMargin=dp(12);
        content.addView(screen,lp);
        hint=label("",13);
        content.addView(hint);
        settings=new LinearLayout(this);
        settings.setOrientation(LinearLayout.VERTICAL);
        content.addView(settings);
        refresh();
    }
    private LinearLayout section(String title) {
        TextView head=label(title,14);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(getColor(R.color.text_secondary));
        settings.addView(head);
        LinearLayout card=new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(getColor(R.color.tile_surface),14));
        settings.addView(card);
        return card;
    }
    private void option(LinearLayout card,String name,String value,Runnable click) {
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.addView(label(name,16));
        TextView detail=label(value+"   ›",15);
        detail.setTextColor(getColor(R.color.text_secondary));
        detail.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        row.addView(detail,new LinearLayout.LayoutParams(0,-2,1));
        row.setOnClickListener(v->click.run());
        card.addView(row);
    }
    private void toggle(LinearLayout card,String title,boolean enabled,java.util.function.Consumer<Boolean> apply) {
        androidx.appcompat.widget.SwitchCompat sw=new androidx.appcompat.widget.SwitchCompat(this);
        sw.setText(title);
        sw.setTextSize(15);
        sw.setTextColor(getColor(R.color.text_primary));
        sw.setMinHeight(dp(48));
        sw.setPadding(dp(12),0,dp(12),0);
        sw.setChecked(enabled);
        sw.setOnCheckedChangeListener((v,on)->{apply.accept(on);preview(side?group.b:group.a);});
        card.addView(sw,-1,-2);
    }
    private void refresh() {
        refreshAccess();
        for(TextView tab:new TextView[]{primary,secondary}) {
            boolean selected=side==(tab==secondary);
            tab.setSelected(selected);
            tab.setBackground(rounded(selected?0xff164d88:0,10));
            tab.setTextColor(selected?0xffffffff:getColor(R.color.text_secondary));
        }
        Face f=side?group.b:group.a;
        preview(f);
        settings.removeAllViews();
        LinearLayout basic=section("仪表组");
        option(basic,"名称",group.name,()->input("仪表名称",group.name,s->{group.name=s;refresh();}));
        option(basic,"数字快捷键",String.valueOf(group.key),()->{
            List<Integer> keys=new ArrayList<>();
            for(int i=2;i<=10;i++) keys.add(i%10);
            pick("选择数字键",keys,k->{
                Group other=draft.find(k);
                if (other==null) {group.key=k;refresh();}
                else if (other!=group) confirm("与「"+other.name+"」交换数字键？",()->{
                    other.key=group.key; group.key=k; refresh();
                });
            });
        });
        LinearLayout rows=section("显示内容");
        option(rows,f.top.kind.rows==2?"两行":"第一行",describe(f.top),()->choose(f,true));
        if(f.top.kind.rows==1) option(rows,"第二行",describe(f.bottom),()->choose(f,false));
        if (!side || group.hasSecondary()) addTrackSettings(f);
        if (group.hasSecondary()) {
            LinearLayout keys=section("切换软键");
            option(keys,"软键文字",f.button,()->button(f));
            toggle(keys,"高亮第二软键",f.highlight,v->f.highlight=v);
            settings.addView(label("上下键临时查看另一面，第二软键交换两面并切换辅助信息。",13));
        } else {
            settings.addView(label("辅助显示两行均留空，车机只显示主面。添加辅助内容后可切换。",13));
        }
        settings.addView(label("天气来自手机最近一次更新。",13));
        if (!fresh) {
            TextView remove=label("移除仪表组",16);
            remove.setTextColor(0xffe95757);
            remove.setGravity(Gravity.CENTER);
            remove.setMinHeight(dp(50));
            remove.setOnClickListener(v->confirm("移除该组并放弃本次编辑？",()->{
                Dashboards stored=Dashboards.decode(original);
                stored.groups.remove(draft.groups.indexOf(group));
                prefs.edit().putString(Dashboards.KEY,stored.encode()).apply();
                list();
            }));
            settings.addView(remove);
        }
    }
    private void addTrackSettings(Face f) {
        LinearLayout extra=section("辅助信息");
        option(extra,"Track",f.track.isEmpty()?"留空":f.track,()->track(f));
        toggle(extra,"导航距离优先覆盖",f.nav,v->f.nav=v);
        toggle(extra,"允许歌曲名覆盖",f.music,v->f.music=v);
        toggle(extra,"长文字滚动",f.scroll,v->f.scroll=v);
        option(extra,"时钟",f.clock.toString(),()->clock(f));
    }
    private void track(Face f) { input("辅助信息",f.track,s->{f.track=s;refresh();}); }
    private void button(Face f) { input("切换键文字（最多两个汉字）",f.button,s->{f.button=s;refresh();}); }
    private void clock(Face f) { pick("时钟来源",Arrays.asList(Clock.values()),c->{f.clock=c;refresh();}); }
    private void preview(Face f) {
        DashboardRenderer d=new DashboardRenderer();
        d.title="歌曲名称"; d.artist="歌手"; d.lyrics=new String[]{"第一行歌词","第二行歌词"};
        d.turn="300m右转"; d.road="目标道路"; d.distance="12 km"; d.eta="13:20"; d.remaining=2400;
        d.place="示例城市"; d.temp="18°C";
        for (String id:group.demand()) d.values.put(id,com.xigaigai.syncglance.dashboard.DashboardFields.get(id).sample);
        String[] lines=d.lines(f);
        String issue="";
        try { draft.validate(); } catch(IllegalArgumentException e) { issue="\n"+e.getMessage(); }
        String clock=f.clock==Clock.NONE?"":f.clock==Clock.ETA?"13:20":"03:21";
        boolean swap=group.hasSecondary();
        boolean inactive=side && !swap;
        screen.bind(lines,inactive?"":d.track(f),inactive?"":clock,swap?f.button:"-",swap && f.highlight,
                ()->choose(f,true),()->choose(f,f.top.kind.rows==2),
                ()->{if (!inactive) track(f);},()->{if (!inactive) clock(f);},()->{if (swap) button(f);});
        hint.setText("MFD4 示例 · 点按正文编辑"+(swap?"，也可点按 Track、时钟或第二软键":"")+issue);
        hint.setTextColor(issue.isEmpty()?getColor(R.color.text_secondary):0xffe95757);
    }
    private String describe(Row r) {
        if (r.kind==Kind.TEXT) return r.text;
        if (!r.kind.vehicle()) return r.kind.label;
        return r.kind.label+" · "+Dashboards.label(r.first)+(r.kind==Kind.PAIR?" / "+Dashboards.label(r.second):"");
    }
    private void choose(Face f,boolean first) {
        Kind[][] sections={
            {Kind.DETAIL,Kind.SINGLE,Kind.PAIR},
            {Kind.SONG,Kind.LYRICS,Kind.TITLE,Kind.ARTIST},
            {Kind.TBT,Kind.TURN,Kind.ROAD,Kind.DISTANCE,Kind.ETA,Kind.REMAIN},
            {Kind.PLACE,Kind.TEMP},
            {Kind.DATE,Kind.TIME,Kind.TEXT,Kind.EMPTY}
        };
        String[] titles={"车辆参数","音乐","导航","天气","时间、文字与留空"};
        new AlertDialog.Builder(this).setTitle(first?"第一行组件":"第二行组件")
            .setItems(titles,(dialog,index)->{
                List<Kind> kinds=new ArrayList<>();
                List<String> labels=new ArrayList<>();
                for(Kind k:sections[index]) if(first || k.rows==1) {
                    kinds.add(k);
                    labels.add(k.label+(k.rows==2?"  ·  占两行":""));
                }
                pick(titles[index],labels,label->configure(f,first,kinds.get(labels.indexOf(label))));
            }).show();
    }
    private void configure(Face f,boolean first,Kind k) {
        Row row=new Row(k,"","");
        Runnable accept=()->{
            int i=side?1:0;
            if (!first) f.bottom=row;
            else if (k.rows==2 && f.bottom.kind!=Kind.EMPTY) {
                confirm("该组件占用两行。保存前换回单行可恢复第二行「"+describe(f.bottom)+"」。继续？",()->{
                    hidden[i]=f.bottom;
                    f.bottom=new Row();
                    f.top=row;
                    refresh();
                });
                return;
            } else {
                if(k.rows==1 && hidden[i]!=null) {
                    f.bottom=hidden[i];
                    hidden[i]=null;
                }
                f.top=row;
            }
            refresh();
        };
        if(k==Kind.TEXT) input("一行文字",(first?f.top:f.bottom).text,s->{row.text=s;accept.run();});
        else if(k.vehicle()) field(row,false,accept);
        else accept.run();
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
            else accept.run();
        });
    }
    private <T> void pick(String title,List<T> items,java.util.function.Consumer<T> accept) {
        String[] labels=new String[items.size()];
        for(int i=0;i<labels.length;i++) labels[i]=items.get(i).toString();
        new AlertDialog.Builder(this).setTitle(title).setItems(labels,(d,i)->{
            accept.accept(items.get(i));
        }).show();
    }
    private void input(String title,String value,java.util.function.Consumer<String> accept) {
        EditText field=new EditText(this);
        field.setSingleLine(); field.setText(value);
        new AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("取消",null)
            .setPositiveButton("确定",(d,i)->{accept.accept(field.getText().toString().trim());}).show();
    }
    private void confirm(String title,Runnable accept) {
        new AlertDialog.Builder(this).setMessage(title).setNegativeButton("取消",null)
                .setPositiveButton("确定",(d,i)->accept.run()).show();
    }
    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }

    private void transfer(Uri uri,boolean reading) {
        if (uri==null) return;
        String json=draft!=null?draft.encode():Dashboards.defaults(this).encode();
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
