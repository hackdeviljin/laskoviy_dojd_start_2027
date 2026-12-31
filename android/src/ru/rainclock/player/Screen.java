package ru.rainclock.player;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.*;
import static android.view.Gravity.*;

final class Screen {
    static final int PAPER=0xfffff3dd, MUTED=0xffc7bfb6, INK=0xff141116, GOLD=0xffffca79, ICE=0xffbde2da;
    private static final int M=MATCH_PARENT,W=WRAP_CONTENT;
    private final MainActivity a;
    private final FrameLayout root, hero, hud, bodyFrame;
    final TextureView video;
    final RecordPanel studio;
    final TextView recordPlay;
    private final LinearLayout home, choices, waiting, timePanel, body, skyColumn, timers;
    final Rehearsal test;
    private final ScrollView scroller;
    private final LinearLayout[] rows=new LinearLayout[Schedule.EVENTS.length];
    private final TextView[] events=new TextView[rows.length], starts=new TextView[rows.length];
    private final RadioButton[] radios=new RadioButton[rows.length];
    final TextView date, clock, source, overlayClock, primary, playNow, checkMoment, detail, startInfo, countdown, newYear, note, headline;
    final TextView elapsed, duration;
    final ImageButton play;
    final SeekBar seek;
    private final View actions;
    private final LinearLayout controls;
    private final LinearLayout exitPanel;
    private final TextView exitMessage;
    private boolean protectedPlay;
    private Toast lockHint;
    private int top, bottom, left, right;
    private int measuredWidth, measuredHeight;
    private boolean full;
    private long ignoreExitUntil;
    private final Typeface medium=Typeface.create("sans-serif-medium",Typeface.NORMAL);

    Screen(MainActivity activity) {
        a=activity;
        root=new FrameLayout(a);
        root.setBackgroundColor(Color.BLACK);
        video=new TextureView(a);
        root.addView(video,new FrameLayout.LayoutParams(M,M,CENTER));
        video.setOnClickListener(v->a.toggleControls());
        home=linear(false);
        home.setBackgroundColor(INK);
        root.addView(home,new FrameLayout.LayoutParams(M,M));
        hero=new FrameLayout(a);
        hero.addView(new FilmStill(a),new FrameLayout.LayoutParams(M,M));
        timePanel=linear(false); timePanel.setGravity(CENTER);
        date=label("",14,PAPER,false);
        date.setGravity(START|CENTER_VERTICAL);
        fit(date,10,14);
        clock=label("",67,PAPER,false);
        clock.setTypeface(Typeface.create("sans-serif-light",0));
        clock.setFontFeatureSettings("tnum");
        clock.setGravity(CENTER);
        clock.setLetterSpacing(-0.02f);
        fit(clock,40,74);
        source=label("",13,MUTED,true);
        source.setGravity(END|CENTER_VERTICAL);
        source.setPadding(dp(3),0,dp(2),0);
        fit(source,10,13);
        clickable(source,0x00000000,24);
        source.setOnClickListener(v->a.sync(true));
        source.setContentDescription("Сверить время");
        LinearLayout metadata=linear(true);
        metadata.setGravity(CENTER_VERTICAL);
        metadata.addView(date,new LinearLayout.LayoutParams(0,M,1));
        metadata.addView(source,line(dp(131),M));
        timePanel.addView(metadata,line(M,dp(32)));
        timePanel.addView(clock,line(M,dp(84)));
        hero.addView(timePanel,new FrameLayout.LayoutParams(M,W,TOP));
        skyColumn=linear(false);
        skyColumn.addView(hero,line(M,dp(270)));
        timers=linear(true);
        timers.setGravity(CENTER);
        countdown=timer("До начала фильма",GOLD);
        View separator=new View(a);separator.setBackgroundColor(0xff433837);
        timers.addView(separator,line(dp(1),dp(34)));
        newYear=timer("До Нового года",ICE);
        skyColumn.addView(timers,line(M,dp(67)));
        home.addView(skyColumn,line(M,W));

        scroller=new ScrollView(a); scroller.setFillViewport(true);
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroller.setVerticalScrollBarEnabled(false);
        bodyFrame=new FrameLayout(a);
        body=linear(false);
        bodyFrame.addView(body,new FrameLayout.LayoutParams(M,W,CENTER));
        scroller.addView(bodyFrame,new ScrollView.LayoutParams(M,W));
        home.addView(scroller,new LinearLayout.LayoutParams(M,0,1));
        headline=label("Будет ласковый дождь",25,PAPER,true);
        headline.setTypeface(Typeface.create("serif",Typeface.BOLD));
        headline.setGravity(CENTER);
        fit(headline,17,28);
        body.addView(headline,line(M,dp(38)));
        detail=label("",14,MUTED,false);
        detail.setGravity(CENTER);
        body.addView(detail,line(M,dp(29)));

        choices=linear(false);
        body.addView(choices,spaced(M,W,10));
        for(int i=0;i<rows.length;i++){
            int index=i;
            LinearLayout row=linear(true);
            row.setGravity(CENTER_VERTICAL);
            row.setPadding(dp(5),0,dp(14),0);
            RadioButton radio=new RadioButton(a);
            radio.setButtonTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked},{}},new int[]{GOLD,0xff658496}));
            radio.setClickable(false);radio.setFocusable(false);
            radio.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            radio.setScaleX(.88f);radio.setScaleY(.88f);
            row.addView(radio,line(dp(38),M));
            rows[i]=row;radios[i]=radio;
            TextView event=label(Schedule.EVENTS[i],16,PAPER,false);
            event.setGravity(CENTER_VERTICAL);
            fit(event,11,16);
            row.addView(event,new LinearLayout.LayoutParams(0,M,1));events[i]=event;
            TextView stamp=label(Schedule.STARTS[i],17,PAPER,true);
            stamp.setPadding(dp(6),0,0,0);
            stamp.setGravity(CENTER_VERTICAL|END);stamp.setFontFeatureSettings("tnum");
            row.addView(stamp,line(W,M));starts[i]=stamp;
            choices.addView(row,spaced(M,dp(48),2));
            row.setOnClickListener(v->a.choose(index));
        }

        waiting=linear(false);waiting.setGravity(CENTER);
        waiting.setVisibility(View.GONE);
        body.addView(waiting,spaced(M,W,12));
        startInfo=label("",20,ICE,true); startInfo.setGravity(CENTER);
        note=label("",15,MUTED,false);
        note.setGravity(CENTER);note.setLineSpacing(dp(2),1);
        waiting.addView(startInfo,line(M,dp(46)));
        waiting.addView(note,spaced(M,W,8));
        TextView hint=label("Запись с камеры можно включить во время фильма.",14,ICE,false);
        hint.setGravity(CENTER);
        waiting.addView(hint,spaced(M,W,20));
        primary=action("Подготовка видео…",0,GOLD,INK);
        body.addView(primary,spaced(M,dp(56),18));
        primary.setOnClickListener(v->a.primaryAction());
        LinearLayout row=linear(true);
        actions=row;
        body.addView(row,spaced(M,dp(51),6));
        playNow=action("Смотреть",Glyph.PLAY,0,ICE);
        playNow.setTextSize(15);
        row.addView(playNow,new LinearLayout.LayoutParams(0,M,.88f));
        playNow.setOnClickListener(v->a.watch());
        checkMoment=action("Тест полуночи",0,0,ICE);
        fit(checkMoment,11,15);
        row.addView(checkMoment,new LinearLayout.LayoutParams(0,M,1.12f));
        checkMoment.setOnClickListener(v->a.rehearse());
        row.setGravity(CENTER);
        pick(0);
        studio=new RecordPanel(a,this);
        root.addView(studio,new FrameLayout.LayoutParams(M,M));
        hud=new FrameLayout(a);
        hud.setOnClickListener(v->a.toggleControls());
        root.addView(hud,new FrameLayout.LayoutParams(M,M));
        hud.setVisibility(View.GONE);
        overlayClock=label("",20,PAPER,true);
        overlayClock.setFontFeatureSettings("tnum");overlayClock.setGravity(CENTER);
        overlayClock.setPadding(dp(12),dp(5),dp(12),dp(5));
        overlayClock.setBackground(shape(0x9a07111c,11));
        hud.addView(overlayClock,frame(W,W,TOP|END,14,12,14,0));
        controls=linear(false);
        controls.setGravity(BOTTOM);
        controls.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x00000000,0xd809131e}));
        controls.setPadding(dp(15),dp(30),dp(15),dp(14));
        hud.addView(controls,new FrameLayout.LayoutParams(M,W,BOTTOM));
        LinearLayout bar=linear(true);bar.setGravity(CENTER_VERTICAL);
        play=icon(Glyph.PAUSE,"Пауза");
        play.setOnClickListener(v->a.togglePlay());
        bar.addView(play,line(dp(48),dp(48)));
        elapsed=label("00:00",13,PAPER,true);
        bar.addView(elapsed,line(W,W));
        seek=new SeekBar(a);
        bar.addView(seek,new LinearLayout.LayoutParams(0,dp(48),1));
        duration=label("",13,PAPER,true);
        bar.addView(duration,line(W,W));
        controls.addView(bar,line(M,W));
        recordPlay=recordButton("Запись",0xe3301e22);
        hud.addView(recordPlay,frame(dp(108),dp(48),BOTTOM|START,15,0,0,70));
        ImageButton exit=icon(Glyph.EXIT,"К настройкам");
        exit.setOnClickListener(v->{if(android.os.SystemClock.uptimeMillis()>=ignoreExitUntil)a.requestExit();});
        hud.addView(exit,frame(dp(48),dp(48),TOP|START,12,6,0,0));
        backButton=exit;
        exitPanel=linear(false);
        exitPanel.setBackground(shape(0xf7231d22,20));
        exitPanel.setPadding(dp(16),dp(13),dp(16),dp(12));
        exitPanel.setVisibility(View.GONE);
        exitPanel.setClickable(true);
        TextView title=label("Выйти из сеанса?",19,PAPER,true);
        exitPanel.addView(title,line(M,W));
        exitMessage=label("",14,MUTED,false);
        exitPanel.addView(exitMessage,spaced(M,W,5));
        LinearLayout decisions=linear(true);
        TextView stay=action("Остаться",0,GOLD,INK);
        TextView leave=action("Выйти",0,0,PAPER);
        stay.setTextSize(15);leave.setTextSize(15);
        stay.setOnClickListener(v->a.stayInPlayer());
        leave.setOnClickListener(v->a.confirmExit());
        decisions.addView(stay,new LinearLayout.LayoutParams(0,M,1.25f));
        decisions.addView(leave,new LinearLayout.LayoutParams(0,M,1f));
        exitPanel.addView(decisions,spaced(M,dp(48),12));
        hud.addView(exitPanel,frame(M,W,BOTTOM|CENTER_HORIZONTAL,14,0,14,14));
        test=new Rehearsal(a);
        root.addView(test,new FrameLayout.LayoutParams(M,M));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if (Build.VERSION.SDK_INT>=30) {
                Insets in=i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                top=in.top; bottom=in.bottom;left=in.left;right=in.right;
            } else {
                top=i.getStableInsetTop();bottom=i.getStableInsetBottom();
                left=i.getStableInsetLeft();right=i.getStableInsetRight();
            }
            fitScreen(root.getWidth(),root.getHeight());return i;
        });
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=measuredWidth || b-t!=measuredHeight) fitScreen(r-l,b-t);
        });
        a.setContentView(root);
    }

    private final ImageButton backButton;
    private TextView timer(String name,int color) {
        LinearLayout l=linear(false);l.setGravity(CENTER);
        TextView title=label(name,14,MUTED,false);
        title.setGravity(CENTER);fit(title,10,14);
        TextView value=label("00:00:00",27,color,true);
        value.setGravity(CENTER);value.setFontFeatureSettings("tnum");fit(value,13,28);
        l.addView(title,line(M,dp(20)));l.addView(value,line(M,dp(36)));
        l.setPadding(dp(6),0,dp(6),0);
        timers.addView(l,new LinearLayout.LayoutParams(0,M,1));return value;
    }
    private void fitScreen(int w,int h) {
        if(w<=0||h<=0)return;
        measuredWidth=w; measuredHeight=h;
        int availableW=w-left-right,availableH=h-top-bottom;
        boolean wide=(availableW>dp(620) || (availableH<dp(380)&&availableW>=dp(500))) && availableW>availableH*1.14f;
        home.setPadding(left,top,right,bottom);
        hud.setPadding(left,top,right,full ? Math.min(dp(12),bottom) : bottom);
        home.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        int counters=dp(68);
        int height=wide ? availableH-counters : Math.max(dp(186),Math.min(dp(352),
            Math.min(availableH-dp(420)-counters,(int)(availableH*.39))));
        int heroWidth=wide ? (int)(availableW*.48f) : availableW;
        skyColumn.setLayoutParams(line(heroWidth,height+counters));
        hero.setLayoutParams(line(M,height));timers.setLayoutParams(line(M,counters));
        scroller.setLayoutParams(new LinearLayout.LayoutParams(wide?0:M,wide?M:0,1));
        int maxBody=wide?availableW-heroWidth:availableW;
        int margin=Math.max(dp(maxBody<dp(370)?17:24),(maxBody-dp(440))/2);
        boolean compact=wide && availableH<dp(428);
        body.setPadding(margin,dp(compact?2:8),margin,dp(compact?2:10));
        headline.setLayoutParams(line(M,dp(compact?30:37)));
        detail.setLayoutParams(line(M,dp(compact?21:27)));
        choices.setLayoutParams(spaced(M,W,compact?2:6));
        for(LinearLayout row:rows)row.setLayoutParams(spaced(M,dp(compact?37:46),compact?0:1));
        primary.setLayoutParams(spaced(M,dp(compact?45:55),compact?7:12));
        actions.setLayoutParams(spaced(M,dp(compact?44:49),compact?0:3));
        timePanel.setPadding(dp(18),Math.max(dp(0),(height-dp(285))/2),dp(18),0);
        int clockH=Math.min(dp(86),Math.min((int)(height*.27),heroWidth/4));
        clock.setLayoutParams(line(Math.min(heroWidth-dp(36),dp(440)),clockH));
        if(Build.VERSION.SDK_INT<26)clock.setTextSize(Math.min(66,heroWidth/a.getResources().getDisplayMetrics().scaledDensity/5.6f));
        test.arrange(availableW,availableH,top,bottom,left,right);
        studio.arrange(availableW,availableH,top,left);
        int controlWidth=studio.active() && availableW>availableH?
            Math.min(availableW,Math.max(dp(268),studio.camera.getLayoutParams().width)):M;
        controls.setLayoutParams(new FrameLayout.LayoutParams(controlWidth,W,BOTTOM|END));
        exitPanel.setLayoutParams(frame(Math.min(dp(392),Math.max(1,availableW-dp(28))),W,
            BOTTOM|CENTER_HORIZONTAL,0,0,0,16));
        controls(controlsVisible());
        applyAspect();
    }

    private int vw=1920,vh=816;
    void dimensions(int w,int h){ if(w>0 && h>0) {vw=w;vh=h;applyAspect();} }
    private void applyAspect(){
        if(measuredWidth<1||measuredHeight<1)return;
        if(studio.active()){
            video.setLayoutParams(studio.filmBounds());return;
        }
        if(test.getVisibility()==View.VISIBLE){
            video.setLayoutParams(test.filmBounds(vw,vh));return;
        }
        float z=Math.min((float)measuredWidth/vw,(float) measuredHeight/vh);
        video.setLayoutParams(new FrameLayout.LayoutParams(Math.round(vw*z),Math.round(vh*z),CENTER));
    }
    void displayVideo(boolean value) {
        full=value;
        home.setVisibility(value || studio.active()?View.GONE:View.VISIBLE);
        hud.setVisibility(value && test.getVisibility()!=View.VISIBLE?View.VISIBLE:View.GONE);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=a.getWindow().getInsetsController();
            if(c!=null){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(value)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());
            }
        } else {
            root.setSystemUiVisibility(value?View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION:View.SYSTEM_UI_FLAG_LAYOUT_STABLE|
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        fitScreen(measuredWidth,measuredHeight);
    }
    void controls(boolean show){
        if(exitVisible())show=false;
        boolean buttons=show && !studio.active();
        backButton.setVisibility(buttons?View.VISIBLE:View.GONE);
        boolean freeSpace=measuredHeight-measuredWidth*.425f>dp(262)+top+bottom;
        recordPlay.setVisibility(!exitVisible() && !studio.active() && (show||freeSpace)?View.VISIBLE:View.GONE);
        controls.setVisibility(show?View.VISIBLE:View.GONE);
    }
    void recording(boolean enabled){
        if(!enabled)ignoreExitUntil=android.os.SystemClock.uptimeMillis()+550;
        hud.setClickable(!enabled);
        studio.setVisibility(enabled?View.VISIBLE:View.GONE);
        home.setVisibility(full||enabled?View.GONE:View.VISIBLE);
        overlayClock.setVisibility(enabled?View.GONE:View.VISIBLE);
        controls(controlsVisible());
        fitScreen(measuredWidth,measuredHeight);
    }
    private TextView recordButton(String title,int bg){
        TextView view=action(title,Glyph.RECORD,bg,0xffffa69d);
        view.setTextSize(14);
        decorate(view,Glyph.RECORD,0xffff817b,17);
        view.setOnClickListener(v->a.recordAction());
        return view;
    }
    boolean exitVisible(){return exitPanel.getVisibility()==View.VISIBLE;}
    void askExit(boolean ask){
        if(ask){
            if(lockHint!=null)lockHint.cancel();
            exitMessage.setText(studio.active()?"Запись сохранится. Сеанс можно восстановить по текущему времени.":
                "Фильм идёт по расписанию. До его конца сеанс можно восстановить.");
        }
        exitPanel.setVisibility(ask?View.VISIBLE:View.GONE);
        controls(false);
    }
    void protect(boolean locked){
        protectedPlay=locked;
        seek.setEnabled(!locked);
        seek.setContentDescription(locked?"Перемотка заблокирована во время сеанса":null);
        paused(false);
    }
    boolean controlsVisible(){return controls.getVisibility()==View.VISIBLE;}
    void paused(boolean yes){
        if(protectedPlay&&!yes){
            play.setImageDrawable(new Glyph(Glyph.LOCK,GOLD));
            play.setContentDescription("Показ по расписанию. Пауза и перемотка заблокированы");
            play.setOnClickListener(v->{
                if(lockHint!=null)lockHint.cancel();
                lockHint=Toast.makeText(a,"Показ по расписанию. Пауза и перемотка заблокированы.",Toast.LENGTH_SHORT);
                lockHint.show();
            });
            return;
        }
        play.setOnClickListener(v->a.togglePlay());
        play.setImageDrawable(new Glyph(yes?Glyph.PLAY:Glyph.PAUSE,PAPER));
        play.setContentDescription(yes?"Продолжить":"Пауза");
    }
    void pick(int choice){
        for(int i=0;i<rows.length;i++){
            boolean selected=choice==i;
            radios[i].setChecked(selected);
            events[i].setTextColor(selected?GOLD:PAPER);
            starts[i].setTextColor(selected?GOLD:MUTED);
            clickable(rows[i],selected?0xff362a24:0x00000000,13);
            rows[i].setContentDescription(Schedule.EVENTS[i]+", старт в "+Schedule.STARTS[i]+(selected?", выбрано":""));
        }
    }
    void armUI(boolean armed) {
        choices.setVisibility(armed?View.GONE:View.VISIBLE);
        actions.setVisibility(armed?View.GONE:View.VISIBLE);
        waiting.setVisibility(armed?View.VISIBLE:View.GONE);
        clickable(primary,armed?0xff392d29:GOLD,16);
        primary.setTextColor(armed?PAPER:INK);
        scroller.scrollTo(0,0);
    }
    void primary(String name,int which,boolean active){
        primary.setText(name);
        decorate(primary,which,primary.getCurrentTextColor(),21);
        enable(primary,active);
    }
    void volumeNote(boolean muted){
        note.setTextColor(muted?GOLD:MUTED);
        note.setText(muted?"Звук мультимедиа выключен. Прибавьте громкость и оставьте приложение открытым.":
            "Оставьте приложение открытым.\nЭкран не погаснет сам.");
    }
    void enable(TextView label,boolean enabled){
        label.setEnabled(enabled);label.setAlpha(enabled?1f:.52f);
    }
    int dp(int value){return Math.round(value*a.getResources().getDisplayMetrics().density);}
    private LinearLayout linear(boolean horizontal) {
        LinearLayout l=new LinearLayout(a);
        l.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);return l;
    }
    private LinearLayout.LayoutParams line(int w,int h){return new LinearLayout.LayoutParams(w,h);}
    private LinearLayout.LayoutParams spaced(int w,int h,int top){
        LinearLayout.LayoutParams p=line(w,h);p.topMargin=dp(top);return p;
    }
    private FrameLayout.LayoutParams frame(int w,int h,int g,int l,int t,int r,int b){
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(w,h,g);
        p.setMargins(dp(l),dp(t),dp(r),dp(b));return p;
    }
    private TextView label(String t,float size,int color,boolean bold){
        TextView v=new TextView(a);
        v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setIncludeFontPadding(false);
        if(bold)v.setTypeface(medium);
        return v;
    }
    private void fit(TextView item,int min,int max) {
        item.setMaxLines(1);item.setEllipsize(TextUtils.TruncateAt.END);
        if(Build.VERSION.SDK_INT>=26)item.setAutoSizeTextTypeUniformWithConfiguration(min,max,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
    }
    private GradientDrawable shape(int color,int radius) {
        GradientDrawable s=new GradientDrawable();s.setColor(color);s.setCornerRadius(dp(radius));return s;
    }
    private void clickable(View v,int color,int radius){
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x380cc9e1),shape(color,radius),shape(Color.WHITE,radius)));
        v.setFocusable(true);
    }
    void decorate(TextView btn,int kind,int color,int size){
        Drawable d=null;
        if(kind>0){d=new Glyph(kind,color);d.setBounds(0,0,dp(size),dp(size));}
        btn.setCompoundDrawablesRelative(d,null,null,null);
        btn.setCompoundDrawablePadding(dp(9));
        if (btn instanceof ActionText) ((ActionText)btn).center();
    }
    private TextView action(String title,int kind,int background,int color){
        TextView btn=new ActionText(a);
        btn.setTypeface(medium);btn.setTextColor(color);btn.setTextSize(17);btn.setText(title);
        btn.setGravity(CENTER);btn.setIncludeFontPadding(false);btn.setMaxLines(1);
        clickable(btn,background,16);decorate(btn,kind,color,20);return btn;
    }
    private ImageButton icon(int id,String name) {
        ImageButton v=new ImageButton(a);
        v.setContentDescription(name);v.setImageDrawable(new Glyph(id,PAPER));v.setPadding(dp(11),dp(11),dp(11),dp(11));
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        clickable(v,0x7707111c,24);return v;
    }

    private static final class ActionText extends TextView {
        ActionText(MainActivity context){super(context);}
        @Override public CharSequence getAccessibilityClassName(){return Button.class.getName();}
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){super.onSizeChanged(w,h,oldw,oldh);center();}
        void center(){
            Drawable icon=getCompoundDrawablesRelative()[0];
            float width=getPaint().measureText(getText().toString());
            int pad=icon==null ? 0 : Math.max(0,(int)((getWidth()-width-icon.getBounds().width()-getCompoundDrawablePadding())/2));
            setPadding(pad,0,pad,0);
        }
    }
}
