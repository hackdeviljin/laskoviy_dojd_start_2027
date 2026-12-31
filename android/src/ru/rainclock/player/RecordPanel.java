package ru.rainclock.player;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import static android.view.Gravity.*;

/** Live camera surface, elapsed time and a persistent stop control.
 * Controls are separate from the two textures that enter the saved film. */
final class RecordPanel extends FrameLayout {
    final TextureView camera;
    private final TextView stop, clock, subtitle, sound;
    private final ImageButton flip;
    private boolean switching;
    private final Screen s;
    private LayoutParams movie;
    private int lastDuration=-1;
    private String previousClock="", previousLine="";

    RecordPanel(MainActivity activity, Screen screen) {
        super(activity);
        s=screen;
        setVisibility(GONE);
        setOnClickListener(v->activity.toggleControls());
        camera=new TextureView(activity);
        addView(camera);
        stop=label(15,0xfffff8ef,CENTER);
        GradientDrawable pill=new GradientDrawable();
        pill.setColor(0xff64262e);
        pill.setCornerRadius(s.dp(23));
        stop.setBackground(pill);
        stop.setOnClickListener(v->activity.stopRecording());
        clock=label(22,Screen.PAPER,END|CENTER_VERTICAL);
        subtitle=label(15,Screen.ICE,CENTER);
        sound=label(12,Screen.PAPER,CENTER);
        sound.setBackgroundColor(0xab141116);
        sound.setPadding(s.dp(9),0,s.dp(9),0);
        flip=new ImageButton(activity);
        flip.setImageDrawable(new Glyph(Glyph.FLIP,Screen.PAPER));
        flip.setScaleType(ImageView.ScaleType.FIT_XY);
        flip.setPadding(s.dp(10),s.dp(10),s.dp(10),s.dp(10));
        GradientDrawable disk=new GradientDrawable();
        disk.setShape(GradientDrawable.OVAL);disk.setColor(0xc5141116);
        disk.setStroke(s.dp(1),0x66fff3dd);
        flip.setBackground(disk);
        flip.setOnClickListener(v->activity.switchCamera());
        addView(flip);
    }
    private TextView label(int size,int color,int gravity){
        TextView view=new TextView(getContext());
        view.setTextColor(color);view.setTextSize(size);view.setGravity(gravity);
        view.setTypeface(Typeface.create("sans-serif-medium",0));
        view.setFontFeatureSettings("tnum");view.setMaxLines(1);
        view.setIncludeFontPadding(false);
        if(android.os.Build.VERSION.SDK_INT>=26)
            view.setAutoSizeTextTypeUniformWithConfiguration(10,size,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        addView(view);return view;
    }
    boolean active(){return getVisibility()==VISIBLE;}
    void opening(){
        flip.setVisibility(GONE);switching=false;
        lastDuration=-1;
        s.decorate(stop,Glyph.STOP,Screen.PAPER,18);
        stop.setText("Отмена");
        stop.setContentDescription("Отменить начало записи");
        stop.setGravity(CENTER_VERTICAL);
        stop.setPadding(s.dp(12),0,s.dp(6),0);
        sound.setText("Подготовка камеры…");
    }
    void progress(int seconds,boolean mic){
        if(seconds==lastDuration)return;
        lastDuration=seconds;
        String t=Schedule.position(seconds*1000);
        stop.setText("Стоп  "+t);
        stop.setContentDescription("Завершить запись, прошло "+t);
        if(!switching)sound.setText(mic?"Микрофон включён":"Только звук фильма");
    }
    void cameraButton(boolean available,boolean front,boolean changing){
        switching=changing;
        flip.setVisibility(available?VISIBLE:GONE);flip.setEnabled(!changing);
        flip.setAlpha(changing?.45f:1f);
        flip.setContentDescription(front?"Переключить на заднюю камеру":"Переключить на фронтальную камеру");
        if(changing)sound.setText("Смена камеры…");
        else lastDuration=-1;
    }
    void status(String time,String line){
        if(!previousClock.equals(time)){clock.setText(time);previousClock=time;}
        if(!previousLine.equals(line)){
            subtitle.setText(line);previousLine=line;
            subtitle.setTextColor(line.equals("С Новым годом!")?Screen.GOLD:Screen.ICE);
        }
    }
    private LayoutParams rect(int x,int y,int w,int h){
        LayoutParams p=new LayoutParams(w,h,LEFT|TOP);
        p.leftMargin=x;p.topMargin=y;return p;
    }
    LayoutParams filmBounds(){return movie;}
    void arrange(int w,int h,int y,int x){
        if(!active() || w<=0 || h<=0)return;
        boolean wide=w>h;
        int pad=Math.min(s.dp(14),w/25);
        int column=wide?Math.max(w/2,w-Math.round(h*720f/768)):w;
        int bar=Math.min(s.dp(66),h/5),line=Math.min(s.dp(46),h/7);
        int region=wide?h:Math.min(Math.round(h*.46f),bar+Math.round(w*.425f)+line);
        int fw=Math.min(column,Math.max(1,Math.round((region-bar-line)/.425f)));
        int fh=Math.round(fw*.425f);
        int fy=y+bar+Math.max(0,(region-bar-line-fh)/2);
        movie=rect(x+(column-fw)/2,fy,fw,fh);
        int bh=Math.min(s.dp(48),bar-s.dp(4));
        int sw=Math.min(s.dp(146),column/2);
        stop.setLayoutParams(rect(x+pad,y+(bar-bh)/2,sw,bh));
        clock.setLayoutParams(rect(x+sw+pad*2,y,column-sw-pad*3,bar));
        subtitle.setLayoutParams(rect(x+pad,fy+fh,column-2*pad,line));
        int roomW=wide?w-column:w,roomH=wide?h:h-region;
        int cw=Math.max(1,Math.min(roomW,Math.round(roomH*720f/768)));
        int ch=Math.round(cw*768f/720);
        int cx=x+(wide?column:0)+(roomW-cw)/2,cy=y+(wide?0:region)+(roomH-ch)/2;
        camera.setLayoutParams(rect(cx,cy,cw,ch));
        sound.setLayoutParams(rect(cx,cy,LayoutParams.WRAP_CONTENT,s.dp(25)));
        int side=Math.min(s.dp(50),Math.min(cw,ch));
        flip.setLayoutParams(rect(cx+cw-side-s.dp(10),cy+s.dp(10),side,side));
    }
}
