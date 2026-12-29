package com.xigaigai.syncglance.activity;

import android.content.Context;
import android.graphics.*;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.TextView;

/** MFD4 正视图。坐标是实拍校正后的布局比例，不代表固件像素。 */
public final class MfdPreviewView extends ViewGroup {
    private static final int INK=0xfffff5e4, CYAN=0xff32e4ed, LINE=0xff9898ae;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final TextView first, second, track, timer, key;
    private final Typeface face=Typeface.create("sans-serif-light",Typeface.NORMAL);
    // 有效区 320 × 200 逻辑坐标，边框随同缩放。16:9 是预览比例。
    private static final float Y = (320f / 200f) * (9f / 16f);
    private boolean lit, leftLit, rightLit, secondPage;
    private String title="SyncPlay", time="12:40", left="暂停", right="计时";

    MfdPreviewView(Context context) {
        this(context, null);
    }

    public void live(String name,String now,String[] lines,String info,String clock,
                     String[] keys,boolean[] highlights,boolean lower) {
        title=name;
        time=now;
        secondPage=lower;
        left=keys.length>0?keys[0]:"-";
        right=keys.length>2?keys[2]:"-";
        leftLit=highlights.length>0 && highlights[0];
        rightLit=highlights.length>2 && highlights[2];
        bind(lines,info,clock,keys.length>1?keys[1]:"-",highlights.length>1 && highlights[1],
                null,null,null,null,null);
    }
    private float scale;
    private final LinearGradient glass=new LinearGradient(0,4,0,204,
            new int[]{0xff393e5d,0xff252a44,0xff30334d},null,Shader.TileMode.CLAMP);
    private final LinearGradient panel=new LinearGradient(0,43,0,163,
            new int[]{0xff555b7b,0xff333b5c,0xff394364},new float[]{0,.4f,1},Shader.TileMode.CLAMP);

    public MfdPreviewView(Context context, android.util.AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        first=cell("第一行");
        second=cell("第二行");
        track=cell("辅助信息");
        timer=cell("时钟");
        key=cell("第二软键");
        timer.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        key.setGravity(Gravity.CENTER);
    }

    private TextView cell(String name) {
        TextView t=new TextView(getContext());
        t.setTextColor(INK);
        t.setTypeface(face);
        t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTag(name);
        t.setFocusable(true);
        addView(t);
        return t;
    }

    void bind(String[] lines,String info,String clock,String button,boolean highlight,
              Runnable editFirst,Runnable editSecond,Runnable editTrack,Runnable editClock,Runnable editButton) {
        lit=highlight;
        key.setTextColor(lit?0xff122636:INK);
        update(first,lines[0],editFirst);
        update(second,lines[1],editSecond);
        update(track,info,editTrack);
        update(timer,clock,editClock);
        update(key,button,editButton);
        if (editFirst!=null) requestLayout();
        invalidate();
    }

    private void update(TextView t,String value,Runnable click) {
        if (!value.contentEquals(t.getText())) t.setText(value);
        if (click==null) { t.setFocusable(false); return; }
        t.setContentDescription("编辑"+t.getTag()+"，"+(value.isEmpty()?"留空":value));
        t.setOnClickListener(v->click.run());
    }

    @Override protected void onMeasure(int w,int h) {
        int width=resolveSize(Math.round(260*getResources().getDisplayMetrics().density),w);
        scale=width/332f;
        setMeasuredDimension(width,Math.round(212*scale*Y));
        measureCell(first,208,38,26);
        measureCell(second,208,38,26);
        int clock=timer.length()==0?34:timer.length()>5?89:62;
        measureCell(track,204-clock,42,25);
        measureCell(timer,clock,42,24);
        measureCell(key,74,38,26);
    }

    // 14 半角的正文使用统一字号，预留七个全宽字的位置。
    private void measureCell(TextView t,int w,int h,int size) {
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX,size*scale*Y);
        float natural=t.getPaint().measureText(t.getText().toString())/t.getTextScaleX();
        float limit=t==key?.94f:.89f;
        t.setTextScaleX(natural>0 ? Math.max(.68f,Math.min(limit,(w*scale-1)/natural)) : limit);
        t.measure(MeasureSpec.makeMeasureSpec(Math.round(w*scale),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(h*scale*Y),MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        place(first,82,46);
        place(second,82,84);
        place(track,82,122);
        place(timer,290-timer.getMeasuredWidth()/Math.max(.01f,scale),122);
        place(key,91,167);
    }
    private void place(View v,float x,float y) {
        int left=Math.round(x*scale), top=Math.round(y*scale*Y);
        v.layout(left,top,left+v.getMeasuredWidth(),top+v.getMeasuredHeight());
    }
    private void stroke(Canvas c,int color,float width,float... xy) {
        pen.setStyle(Paint.Style.STROKE);
        pen.setColor(color);
        pen.setStrokeWidth(width);
        path.rewind();
        path.moveTo(xy[0],xy[1]);
        for(int i=2;i<xy.length;i+=2) path.lineTo(xy[i],xy[i+1]);
        c.drawPath(path,pen);
    }
    private void text(Canvas c,String s,float x,float y,float size,int color,boolean center) {
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(color);
        pen.setTypeface(face);
        pen.setTextSize(size);
        pen.setTextAlign(center?Paint.Align.CENTER:Paint.Align.LEFT);
        c.save();
        c.scale(center?.94f:.83f,1,x,y);
        c.drawText(s,x,y,pen);
        c.restore();
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(scale,scale*Y);
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(0xff10111a);
        c.drawRoundRect(0,0,332,212,8,8,pen);
        pen.setShader(glass);
        c.drawRoundRect(6,6,326,206,3,3,pen);
        pen.setShader(panel);
        c.drawRect(16,45,68,164,pen);
        c.drawRect(75,45,315,164,pen);
        pen.setShader(null);
        stroke(c,0xff151a30,1,16,164,16,45,68,45,68,164,16,164);
        stroke(c,0xff151a30,1,75,164,75,108,69,102,75,96,75,45,315,45,315,164,75,164);
        stroke(c,0xff727a97,.7f,76,163,76,108,70,102,76,96,76,46);
        text(c,title,18,35,title.length()>10?18:26,CYAN,false);
        text(c,time,254,35,27,INK,false);
        stroke(c,LINE,1.4f,216,34,216,18,223,18,223,34,216,34);
        stroke(c,LINE,2,218,16,221,16);
        stroke(c,LINE,3,219.5f,32,219.5f,21);
        for(int i=0;i<4;i++) stroke(c,INK,2,229+4*i,35,229+4*i,27-4*i);

        for(int x:new int[]{42,302}) {
            stroke(c,LINE,1.4f,x-7,62,x,54,x+7,62);
            stroke(c,LINE,1.4f,x-7,147,x,155,x+7,147);
        }
        stroke(c,0xff495271,8,302,68,302,141);
        stroke(c,0xffa4a4b7,8,302,secondPage?107:68,302,secondPage?141:102);
        stroke(c,CYAN,2,315,45,315,164);

        // AppLink 模板的拼图轮廓与 SYNC 连笔字标。
        stroke(c,CYAN,1.4f,31,83,25,83,25,109,31,109);
        path.rewind();
        path.moveTo(31,78); path.lineTo(55,78); path.lineTo(55,113);
        path.lineTo(31,113); path.lineTo(31,103);
        path.cubicTo(41,103,41,88,31,88); path.close();
        c.drawPath(path,pen);
        stroke(c,CYAN,1.3f,20,127,25,127,31,121,35,121);
        stroke(c,CYAN,1.3f,34,122,39,125,44,121);
        stroke(c,CYAN,1.3f,39,125,39,128);
        stroke(c,CYAN,1.3f,45,127,45,121,53,127,53,121);
        stroke(c,CYAN,1.3f,64,121,57,121,55,124,57,127,64,127);
        for(int i=0;i<4;i++) {
            int x=16+i*75;
            stroke(c,0xff15172b,1,x,167,x+3,164,x+70,164,x+73,167);
            stroke(c,0xffc2bec6,1,x,168,x+3,165,x+70,165,x+73,168);
        }
        if(lit || leftLit || rightLit) {
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(CYAN);
            if(leftLit) c.drawRoundRect(16,166,90,204,3,3,pen);
            if(rightLit) c.drawRoundRect(166,166,240,204,3,3,pen);
            if(lit) c.drawRoundRect(91,166,165,204,3,3,pen);
        }
        text(c,left,53,196,26,leftLit?0xff122636:INK,true);
        text(c,right,203,196,26,rightLit?0xff122636:INK,true);
        text(c,"更多",274,196,25,INK,true);
        text(c,"...",301,196,16,INK,false);
        c.restore();
    }
}
