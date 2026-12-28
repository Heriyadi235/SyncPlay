package com.xigaigai.syncglance.dashboard;

import java.util.*;
import java.text.SimpleDateFormat;
import com.xigaigai.syncglance.lyric.Lrc;
import static com.xigaigai.syncglance.dashboard.Dashboards.*;

/** 预览和真实车机使用同一套排版。数值在保存时已经校验宽度。 */
public final class DashboardRenderer {
    public final Map<String,Double> values=new HashMap<>();
    public String title="", artist="", turn="", road="", distance="", eta="", place="", temp="";
    public String[] lyrics={"--",""};
    public long remaining=-1;
    public static String clip(String s) {
        if (s==null || s.isEmpty()) return "--";
        int width=0, i=0;
        while (i<s.length()) {
            int size=Character.charCount(s.codePointAt(i));
            int next=width+Lrc.widthOf(s.substring(i,i+size));
            if (next>14) break;
            width=next;
            i+=size;
        }
        return s.substring(0,i);
    }
    public String track(Face f) {
        if (f.nav && distance!=null && !distance.isEmpty()) return distance;
        if (f.music && title!=null && !title.isEmpty()) return title;
        return f.track;
    }
    public String[] lines(Face f) {
        Row r=f.top;
        switch(r.kind) {
            case DETAIL: return values(r,values);
            case SONG: return new String[]{clip(title),clip(artist)};
            case TBT: return new String[]{clip(turn),clip(road)};
            case LYRICS: return lyrics;
            default: return new String[]{line(r),line(f.bottom)};
        }
    }
    private String line(Row r) {
        switch(r.kind) {
            case SINGLE: case PAIR: return values(r,values)[0];
            case TITLE: return clip(title);
            case ARTIST: return clip(artist);
            case TURN: return clip(turn);
            case ROAD: return clip(road);
            case DISTANCE: return clip(distance);
            case ETA: return clip(eta);
            case REMAIN: return remaining<0?"--":String.format(Locale.ROOT,"%d:%02d",remaining/3600,remaining/60%60);
            case PLACE: return clip(place);
            case TEMP: return clip(temp);
            case TIME: case DATE:
                return new SimpleDateFormat(r.kind==Kind.TIME?"HH:mm":"yyyy-MM-dd",Locale.ROOT).format(new Date());
            case TEXT: return r.text;
            default: return "";
        }
    }
}
