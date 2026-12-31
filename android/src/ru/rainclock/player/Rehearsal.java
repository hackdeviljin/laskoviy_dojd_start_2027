package ru.rainclock.player;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.*;
import static android.view.Gravity.*;

/** A virtual clock separate from both the phone and the video's playhead. */
final class Rehearsal extends FrameLayout {
    static final int BEFORE=10000, AFTER=6000;
    private static final int M=MATCH_PARENT,W=WRAP_CONTENT;
    private final MainActivity host;
    private final LinearLayout upper,lower;
    private final TextView label,clock,until,cue,pos,goal,report,explain,replay;
    private final Strip strip;
    private int width,height,left,top,panelWidth,filmHeight;
    private boolean side;
    private long last=-1;
    Rehearsal(MainActivity a) {
        super(a);host=a;setVisibility(GONE);setClickable(true);
        upper=stack();lower=stack();
        label=text(upper,14,Screen.MUTED,24);
        clock=text(upper,46,Screen.PAPER,66);
        until=text(upper,16,Screen.ICE,28);
        strip=new Strip(a);
        upper.addView(strip,new LinearLayout.LayoutParams(M,dp(22)));
        cue=text(lower,18,Screen.GOLD,32);
        LinearLayout row=new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        lower.addView(row,new LinearLayout.LayoutParams(M,dp(54)));
        pos=column(row,"В фильме",Screen.PAPER);
        goal=column(row,"Цель в 00:00:00",Screen.ICE);
        report=text(lower,14,Screen.PAPER,27);
        explain=text(lower,13,Screen.MUTED,24);
        LinearLayout buttons=new LinearLayout(a);
        buttons.setPadding(0,dp(7),0,0);
        lower.addView(buttons,new LinearLayout.LayoutParams(M,dp(53)));
        replay=action(buttons,"Повторить",0xff1e374a,Screen.ICE);
        replay.setOnClickListener(v->a.replayTest());
        View divider=new View(a);buttons.addView(divider,new LinearLayout.LayoutParams(dp(9),1));
        action(buttons,"Готово",Screen.GOLD,Screen.INK).setOnClickListener(v->a.leavePlayer());
        addView(upper);addView(lower);
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout stack(){
        LinearLayout box=new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);box.setGravity(CENTER);
        box.setPadding(dp(13),0,dp(13),0);
        return box;
    }
    private TextView text(LinearLayout parent,int sp,int color,int height){
        TextView t=new TextView(host);
        t.setGravity(CENTER);t.setTextColor(color);t.setTextSize(sp);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setFontFeatureSettings("tnum");t.setMaxLines(1);
        if(android.os.Build.VERSION.SDK_INT>=26)t.setAutoSizeTextTypeUniformWithConfiguration(
            Math.min(10,sp),sp,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        if(parent!=null)parent.addView(t,new LinearLayout.LayoutParams(M,dp(height)));
        return t;
    }
    private TextView column(LinearLayout row,String title,int color){
        LinearLayout l=stack();l.setPadding(0,0,0,0);
        row.addView(l,new LinearLayout.LayoutParams(0,M,1));
        text(l,13,Screen.MUTED,21).setText(title);
        return text(l,23,color,32);
    }
    private TextView action(LinearLayout row,String value,int fill,int color){
        TextView btn=text(null,15,color,48);
        GradientDrawable bg=new GradientDrawable();bg.setColor(fill);bg.setCornerRadius(dp(13));
        btn.setBackground(bg);btn.setText(value);btn.setFocusable(true);
        row.addView(btn,new LinearLayout.LayoutParams(0,M,1));return btn;
    }
    void arrange(int w,int h,int t,int b,int l,int r){
        width=w;height=h;left=l;top=t;
        side=w>h && w>dp(500);
        panelWidth=side?Math.max(dp(264),Math.min(w/3,dp(338))):w;
        filmHeight=side?h:Math.min(Math.round(w*816f/1920),Math.max(dp(82),h-dp(330)));
        int gap=side?0:filmHeight;
        int available=h-gap;
        int head=(int)(available*.43f);
        int compact=available<dp(345)?1:0;
        int maxHead=dp(compact==1?112:140);
        head=Math.min(Math.max(head,Math.min(maxHead,available-dp(160))),Math.max(maxHead,available-dp(188)));
        head=Math.max(1,Math.min(available-1,head));
        int foot=available-head;
        // The film uses the clear gap between the two panels in portrait.
        filmTop=side?t:t+head;
        int x=side?l+w-panelWidth:l;
        place(upper,x,t,panelWidth,head);
        place(lower,x,t+head+gap,panelWidth,foot);
        int[] heights={24,66,28,22};
        for(int i=0;i<heights.length;i++)size(upper.getChildAt(i),heights[i],head,140);
        int[] footHeights={32,54,27,24,53};
        for(int i=0;i<footHeights.length;i++)size(lower.getChildAt(i),footHeights[i],foot,190);
    }
    private int filmTop;
    private void size(View view,int base,int total,int natural){
        view.setLayoutParams(new LinearLayout.LayoutParams(M,
            Math.max(1,Math.min(dp(base),base*total/natural))));
    }
    private void place(View view,int x,int y,int w,int h){
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(w,h,LEFT|TOP);
        lp.leftMargin=x;lp.topMargin=y;view.setLayoutParams(lp);
    }
    FrameLayout.LayoutParams filmBounds(int vw,int vh){
        int area=width-(side?panelWidth:0);
        float zoom=Math.min(area/(float)vw,filmHeight/(float)vh);
        int w=Math.round(vw*zoom),h=Math.round(vh*zoom);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(w,h,LEFT|TOP);
        lp.leftMargin=left+(area-w)/2;lp.topMargin=filmTop+(filmHeight-h)/2;
        return lp;
    }
    void begin(int index){
        setVisibility(VISIBLE);
        last=Long.MIN_VALUE;
        label.setText("Тест полуночи");
        clock.setText("23:59:50");clock.setTextColor(Screen.PAPER);
        until.setText("Подготовка видео…");strip.set(-10000);
        cue.setText(Schedule.EVENTS[index]);
        pos.setText("—");goal.setText(Schedule.precise(Schedule.CUES[index]));
        report.setText("Часы телефона не изменятся");
        explain.setText("10 секунд до события и 6 после");
        replay.setEnabled(false);replay.setAlpha(.48f);
    }
    void update(long relative,int position,String realClock){
        long second=(relative+86400000)/1000;
        if(last!=second){
            label.setText("Тест полуночи    ·    Сейчас "+realClock);
            clock.setText(Schedule.testClock(relative));
            boolean zero=relative>=0&&relative<1000;
            clock.setTextColor(zero?Screen.GOLD:Screen.PAPER);
            until.setTextColor(zero?Screen.GOLD:Screen.ICE);
            until.setText(relative<0?"До Нового года  "+Schedule.countdown(-relative):
                zero?"Полночь":"После полуночи  +"+relative/1000+" с");
            last=second;
        }
        strip.set(relative);
        pos.setText(Schedule.precise(position));
        if(relative<0) {
            report.setText("Стрелка отмечает полночь");
            explain.setText("Часы идут независимо от видео");
        }
    }
    void result(int actual,int offset,boolean valid){
        if(valid){
            report.setText("В 00:00:00  ≈  "+Schedule.precise(actual));
            explain.setText(offset==0?"Плеер совпал с меткой":("Плеер "+
                (offset>0?"впереди на ":"отстаёт на ")+Math.abs(offset)+" мс"));
        }else{
            report.setText("Точный замер недоступен");
            explain.setText("Запустите тест ещё раз");
        }
    }
    void completed(boolean interrupted){
        label.setText(interrupted?"Тест прерван":"Тест завершён");
        until.setText(interrupted?"Повторите без пауз":"Стоп-кадр выбранного момента");
        if(!interrupted) {
            clock.setText("00:00:00");clock.setTextColor(Screen.GOLD);
            strip.set(0);pos.setText("…");
        } else {
            report.setText("Воспроизведение остановлено");explain.setText("");
        }
        replay.setEnabled(true);replay.setAlpha(1f);
    }
    void still(int frame){
        pos.setText(frame<0?"—":Schedule.precise(frame));
        if(frame<0)until.setText("Кадр не подтверждён");
    }
    private static final class Strip extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pointer=new Path();
        private long elapsed;
        Strip(MainActivity a){super(a);}
        void set(long ms){elapsed=ms;invalidate();}
        @Override protected void onDraw(Canvas c) {
            float h=getHeight(),w=getWidth(),gap=Math.min((w-26)/16f,h*.98f);
            float start=w/2-8*gap,y=h*.65f;
            float fraction=Math.max(0,Math.min(16,(elapsed+BEFORE)/1000f));
            p.setStrokeWidth(Math.max(1,h*.06f));
            p.setColor(0xff345168);c.drawLine(start,y,start+gap*16,y,p);
            p.setColor(Screen.ICE);c.drawLine(start,y,start+gap*fraction,y,p);
            for(int i=0;i<=16;i++){
                p.setColor(i==10?Screen.GOLD:(i<=fraction?Screen.ICE:0xff577486));
                c.drawCircle(start+gap*i,y,h*(i==10?.17f:.09f),p);
            }
            float mark=start+gap*10;
            pointer.reset();pointer.moveTo(mark-h*.13f,0);pointer.lineTo(mark+h*.13f,0);
            pointer.lineTo(mark,h*.27f);pointer.close();p.setColor(Screen.GOLD);
            c.drawPath(pointer,p);
            p.setColor(Screen.PAPER);c.drawCircle(start+gap*fraction,y,h*.12f,p);
        }
    }
}
