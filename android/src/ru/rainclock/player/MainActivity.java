package ru.rainclock.player;

import android.app.*;
import android.content.res.*;
import android.graphics.SurfaceTexture;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int IDLE=0, ARMED=1, PLAYING=2;
    private static final Locale RU=new Locale("ru","RU");
    private static final int MUSIC=AudioManager.STREAM_MUSIC;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final PreciseClock time=new PreciseClock();
    private final Runnable tick=this::pulse;
    private final Runnable hide=this::hideControls;
    private final Runnable stay=this::stayInPlayer;
    private final SimpleDateFormat calendarDay=new SimpleDateFormat("d MMMM yyyy",RU);
    private final SimpleDateFormat plannedDay=new SimpleDateFormat("d MMMM yyyy",RU);
    private TimeZone zone;
    private Screen s;
    private CaptureController capture;
    private AudioManager audio;
    private Surface surface;
    private MediaPlayer film;
    private boolean visible, ready, error, focused, hasStarted, paused, seekDrag, pausedByFocus, waitingForSeek;
    private boolean syncedPlay, rateAdjusted, useRate=true, finishSeek, armedFocusAttempt;
    // Speed correction ends just after the cue. Protect the entire scheduled film.
    private boolean scheduledSession;
    private int savedEvent=-1;
    private long savedTarget;
    private int state, event, length=627542, lastSecond=-1, lastVolume=-1;
    private long target, nextSync, lastSync, lastDisplay=-1, lastCorrection, lastSeek, playedFrom;
    private long seekSequence;
    private boolean trial,testDone,measured;
    private long testMidnight;
    private String previousAction="";
    private Object audioRequest;
    private AlertDialog cancellation;
    private final AudioManager.OnAudioFocusChangeListener focusListener=this::focusChange;
    private final AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();

    long now(){ return time.now(); }
    private void hideControls(){if(state==PLAYING&&!paused&&!seekDrag)s.controls(false);}
    int playhead(){return film.getCurrentPosition();}
    boolean canStart(){return state==IDLE && ready;}
    boolean canRecord(){return visible && ready && state==PLAYING && !trial;}
    boolean soundPlaying(){return state==PLAYING && hasStarted && !paused && !waitingForSeek;}
    long untilYear(long n){return target+Schedule.OFFSETS[event]-n;}
    String localClock(long n){return Schedule.clock(n,zone);}
    void recordAction(){capture.prompt();}
    void stopRecording(){capture.stop();}
    void switchCamera(){capture.switchCamera();}

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                 View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        setVolumeControlStream(MUSIC);
        audio=(AudioManager)getSystemService(AUDIO_SERVICE);
        zone=TimeZone.getDefault();
        savedTarget=getPreferences(MODE_PRIVATE).getLong("sessionStart",0);
        savedEvent=getPreferences(MODE_PRIVATE).getInt("sessionEvent",-1);
        event=b==null?(SessionWindow.active(now(),savedTarget,savedEvent,length)?savedEvent:0)
            :b.getInt("choice",0);
        s=new Screen(this);
        capture=new CaptureController(this,s);
        s.video.setSurfaceTextureListener(this);
        s.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean user){
                if(user&&!scheduledSession)s.elapsed.setText(Schedule.position(progress));
            }
            public void onStartTrackingTouch(SeekBar bar){
                seekDrag=true;ui.removeCallbacks(hide);
            }
            public void onStopTrackingTouch(SeekBar bar){
                seekDrag=false;
                if(state!=PLAYING||!ready||scheduledSession)return;
                syncedPlay=false;
                normalSpeed();
                move(bar.getProgress(),false);
                showControls();
            }
        });
        if(Build.VERSION.SDK_INT>=33){
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
        }
        choose(event);
        if(b!=null && b.getLong("armed",0)>0 &&
                (now()<b.getLong("armed") || SessionWindow.active(now(),b.getLong("armed"),event,length))){
            target=b.getLong("armed");arm();
        }
    }

    @Override protected void onSaveInstanceState(Bundle b){
        b.putInt("choice",event);
        if(state==ARMED || (state==PLAYING && scheduledSession))b.putLong("armed",target);
        super.onSaveInstanceState(b);
    }
    @Override protected void onStart(){
        super.onStart();visible=true;
        updateZone();
        if(state!=PLAYING && (state==IDLE||target-now()>12000))sync(false);
        if(s.video.isAvailable() && surface==null)attach(s.video.getSurfaceTexture());
        lastDisplay=-1;pulse();
    }
    @Override protected void onResume(){
        super.onResume();capture.resume();
    }
    @Override protected void onPause(){
        capture.pause();super.onPause();
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results){
        super.onRequestPermissionsResult(code,names,results);
        capture.permissions(code);
    }
    @Override protected void onStop(){
        stayInPlayer();
        capture.cancelPending();
        visible=false;ui.removeCallbacks(tick);ui.removeCallbacks(hide);
        if(trial && !testDone)endTest(true);
        else if(state==PLAYING && (!paused || scheduledSession)) {
            if(scheduledSession){
                if(hasStarted)try{film.pause();}catch(RuntimeException ignored){}
                normalSpeed();finishSeek=false;hasStarted=false;paused=false;
                scheduledSession=false;state=ARMED;s.displayVideo(false);s.armUI(true);armedFocusAttempt=false;
            }else pause(false);
        }
        abandonFocus();
        super.onStop();
    }
    @Override protected void onDestroy(){
        visible=false;time.close();ui.removeCallbacksAndMessages(null);abandonFocus();
        release();
        if(surface!=null)surface.release();
        surface=null;super.onDestroy();
    }
    @Override public void onBackPressed(){back();}
    private void back(){
        if(state==PLAYING && scheduledSession){requestExit();return;}
        if(s.studio.active()){stopRecording();return;}
        if(state==PLAYING)leavePlayer();
        else if(state==ARMED){
            if(cancellation!=null && cancellation.isShowing())return;
            cancellation=new AlertDialog.Builder(this).setTitle("Отключить автостарт?")
                .setMessage("Для запуска оставьте приложение открытым.")
                .setPositiveButton("Отключить",(d,i)->{if(state==ARMED)cancel();})
                .setNegativeButton("Оставить",null).show();
        } else finish();
    }

    void requestExit(){
        if(state!=PLAYING)return;
        if(!scheduledSession){leavePlayer();return;}
        if(s.exitVisible()){stayInPlayer();return;}
        ui.removeCallbacks(hide);
        s.askExit(true);
        ui.postDelayed(stay,6000);
    }
    void stayInPlayer(){
        ui.removeCallbacks(stay);
        if(!s.exitVisible())return;
        s.askExit(false);
        if(paused && state==PLAYING)showControls();
    }
    void confirmExit(){
        if(state==PLAYING && scheduledSession && s.exitVisible())leavePlayer();
    }
    private void rememberSession(){
        if(savedEvent==event && savedTarget==target)return;
        savedEvent=event;savedTarget=target;
        getPreferences(MODE_PRIVATE).edit().putInt("sessionEvent",event)
            .putLong("sessionStart",target).apply();
    }
    private boolean restorable(long n){
        return savedEvent==event && savedTarget==target &&
            SessionWindow.active(n,savedTarget,savedEvent,length);
    }
    private void forgetSession(){
        if(savedEvent!=event || savedTarget!=target)return;
        savedEvent=-1;savedTarget=0;
        getPreferences(MODE_PRIVATE).edit().remove("sessionEvent").remove("sessionStart").apply();
    }
    private void updateZone(){
        TimeZone current=TimeZone.getDefault();
        if(!current.getID().equals(zone.getID()) || !current.hasSameRules(zone)){
            zone=current;
            if(state!=PLAYING)target=Schedule.target(now(),zone,event);
            lastDisplay=-1;
        }
        calendarDay.setTimeZone(zone);plannedDay.setTimeZone(zone);
    }
    void sync(boolean manual){
        if(time.refreshing() || state==PLAYING)return;
        long diff=target-now();
        if(state==ARMED && diff<10000){
            if(manual)toast("Часы зафиксированы до запуска");
            return;
        }
        lastSync=SystemClock.elapsedRealtime();
        nextSync=lastSync+300000;
        time.refresh(()->{
            if(isDestroyed())return;
            lastDisplay=-1;
            if(state==IDLE)target=Schedule.target(now(),zone,event);
            if(visible)pulse();
            if(manual)toast(time.synced()?"Время сверено по сети":"Сеть недоступна. Используются часы телефона.");
        });
        lastDisplay=-1;
    }

    void choose(int index){
        if(state!=IDLE)return;
        event=index;s.pick(event);
        target=Schedule.target(now(),zone,event);
        previousAction="";lastDisplay=-1;
        if(visible)pulse();
    }
    void primaryAction(){
        if(state==ARMED){back();return;}
        if(state!=IDLE)return;
        if(error){prepare();return;}
        if(!ready)return;
        updateZone();
        long n=now();
        target=Schedule.target(n,zone,event);
        if(restorable(n)){startSession(true,0);return;}
        if(n>=target&&!SessionWindow.active(n,target,event,length)){
            if(previousAction.equals("Восстановить сеанс")){
                lastDisplay=-1;pulse();toast("Сеанс уже закончился");return;
            }
            watch();return;
        }
        arm();
    }
    private void arm(){
        state=ARMED;armedFocusAttempt=false;lastVolume=-1;
        rememberSession();
        s.armUI(true);s.primary("Отменить автостарт",Glyph.CLOSE,true);
        s.startInfo.setText("Автостарт включён");
        wake(true);lastDisplay=-1;previousAction="";
        if(visible)pulse();
    }
    private void cancel(){
        if(cancellation!=null && cancellation.isShowing())cancellation.dismiss();
        forgetSession();
        state=IDLE;s.armUI(false);wake(false);abandonFocus();choose(event);
    }
    private void wake(boolean on){
        if(on)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}

    private void pulse(){
        ui.removeCallbacks(tick);
        if(!visible||isDestroyed())return;
        long n=now(),uptime=SystemClock.elapsedRealtime();
        if(trial){testPulse(uptime);return;}
        long delta=target-n;
        if(state==ARMED && ready && surface!=null){
            if(delta<=0){
                if(!SessionWindow.active(n,target,event,length)){cancel();toast("Сеанс уже закончился");return;}
                startSession(true,0);return;
            }
            if(delta<=1800 && !armedFocusAttempt){armedFocusAttempt=true;requestFocus();}
        }
        if(state!=PLAYING && !time.refreshing() && delta>12000 &&
            (uptime>=nextSync || (state==ARMED && delta<46000 && uptime-lastSync>45000)))sync(false);
        if(n/1000!=lastDisplay){
            updateZone();
            if(state==IDLE)target=Schedule.target(n,zone,event);
            delta=target-n;
            lastDisplay=n/1000;
            String value=Schedule.clock(n,zone);
            long toYear=target+Schedule.OFFSETS[event]-n;
            String untilNewYear=Schedule.countdown(toYear);
            s.clock.setText(value);
            if(state==PLAYING){
                String sub=toYear>0?"До Нового года  "+untilNewYear:
                    (toYear>-60000?"С Новым годом!":"");
                android.text.SpannableString stamp=new android.text.SpannableString(
                    sub.isEmpty()?value:value+"\n"+sub);
                if(!sub.isEmpty()){
                    stamp.setSpan(new android.text.style.RelativeSizeSpan(.66f),9,stamp.length(),0);
                    stamp.setSpan(new android.text.style.ForegroundColorSpan(toYear>0?Screen.ICE:Screen.GOLD),9,stamp.length(),0);
                }
                s.overlayClock.setText(stamp);
            }
            if(state!=PLAYING){
                s.countdown.setText(Schedule.countdown(delta));
                s.newYear.setText(untilNewYear);
                String day=calendarDay.format(new Date(n));
                s.date.setText(day.substring(0,1).toUpperCase(RU)+day.substring(1));
                String who=time.refreshing()&&!time.synced()?"Сверка…":time.source();
                s.source.setText((time.synced()?"Сеть":time.refreshing()?"Сверка…":"Телефон")+"  ·  "+Schedule.offset(n,zone));
                s.source.setContentDescription(who+", "+Schedule.offset(n,zone)+". Сверить время");
                s.source.setTextColor(time.synced()?Screen.ICE:Screen.MUTED);
                s.decorate(s.source,Glyph.SYNC,s.source.getCurrentTextColor(),15);
                if(state==ARMED){
                    s.detail.setText(plannedDay.format(new Date(target))+" в "+Schedule.STARTS[event]);
                    int volume=audio.getStreamVolume(MUSIC);
                    if(volume!=lastVolume){lastVolume=volume;s.volumeNote(volume==0);}
                }else updateHome(delta);
            }
        }
        int delay=(int)(1000-n%1000);
        if(state==PLAYING){
            if(ready&&!seekDrag&&hasStarted&&!waitingForSeek){
                try{
                    int pos=film.getCurrentPosition();
                    if(pos/1000!=lastSecond){
                        lastSecond=pos/1000;
                        s.elapsed.setText(Schedule.position(pos));s.seek.setProgress(pos);
                    }
                    if(syncedPlay&&!paused){
                        long remaining=playedFrom+Schedule.OFFSETS[event]-n;
                        if(uptime-lastCorrection>=(remaining<30000?280:750))correct(n,pos,uptime);
                    }
                }catch(RuntimeException ignored){}
            }
            delay=Math.min(delay,220);
        } else if(state==ARMED && delta>0){
            // Recompute the wall time after every wake-up. Never count down ticks.
            long until=target-now();
            if(until<=0)delay=0;
            else if(until<120)delay=(int)Math.min(until,12);
            else delay=Math.min(delay,(int)Math.min(250,until-80));
        }
        ui.postDelayed(tick,Math.max(0,delay));
    }

    private void updateHome(long delta){
        String when=plannedDay.format(new Date(target));
        String text;int icon;
        if(error){
            s.detail.setText("Не удалось воспроизвести видео");
            text="Повторить";icon=Glyph.SYNC;
        }else{
            s.detail.setText(when.equals(plannedDay.format(new Date(now()))) ?
                "Выберите момент для полуночи" : "Автостарт "+when);
            if(!ready){text="Подготовка видео…";icon=0;}
            else if(delta>0){text="Включить автостарт";icon=Glyph.TIMER;}
            else if(restorable(target-delta)){
                text="Восстановить сеанс";icon=Glyph.RESTORE;
                s.detail.setText("Сейчас в фильме  "+Schedule.position((int)Schedule.mediaAt(-delta,event))+"  из  "+Schedule.position(length));
            }
            else if(Schedule.mediaAt(-delta,event)<length){text="Догнать с "+Schedule.position((int)Schedule.mediaAt(-delta,event));icon=Glyph.PLAY;}
            else {text="Смотреть с начала";icon=Glyph.PLAY;}
        }
        if(!text.equals(previousAction)) {
            s.primary(text,icon,ready||error);previousAction=text;
            s.enable(s.playNow,ready);s.enable(s.checkMoment,ready);
        }
    }

    private void attach(SurfaceTexture texture){
        if(surface!=null)surface.release();
        surface=new Surface(texture);
        if(film==null && !error)prepare();
        else if(film!=null)film.setSurface(surface);
        if(visible)pulse();
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h){attach(t);}
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h){}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t){}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t){
        if(film!=null)try{film.setSurface(null);}catch(RuntimeException ignored){}
        if(surface!=null)surface.release();surface=null;return true;
    }
    private void release(){
        MediaPlayer old=film;film=null;ready=false;
        if(old!=null)old.release();
    }
    private void prepare(){
        release();error=false;hasStarted=false;waitingForSeek=false;finishSeek=false;
        lastDisplay=-1;previousAction="";
        if(surface==null)return;
        MediaPlayer player=new MediaPlayer();
        film=player;
        try(AssetFileDescriptor afd=getAssets().openFd("rain.mp4")){
            player.setAudioAttributes(attributes);
            player.setSurface(surface);
            player.setDataSource(afd.getFileDescriptor(),afd.getStartOffset(),afd.getLength());
            player.setOnErrorListener((mp,what,extra)->{if(mp==film)failure();return true;});
            player.setOnCompletionListener(mp->{
                if(mp==film && state==PLAYING){
                    if(scheduledSession)forgetSession();
                    leavePlayer();
                }
            });
            player.setOnVideoSizeChangedListener((mp,w,h)->{if(mp==film)s.dimensions(w,h);});
            player.setOnInfoListener((mp,what,extra)->{
                if(mp==film && what==MediaPlayer.MEDIA_INFO_VIDEO_NOT_PLAYING)failure();
                return false;
            });
            player.setOnPreparedListener(mp->{
                if(mp!=film)return;
                length=mp.getDuration();
                s.dimensions(mp.getVideoWidth(),mp.getVideoHeight());
                s.seek.setMax(length);s.duration.setText(Schedule.position(length));
                // Decode the first frame while the landscape still covers the surface.
                move(0,false);
                ui.postDelayed(()->{if(film==mp && !ready)primed();},1500);
            });
            player.setOnSeekCompleteListener(mp->{
                if(mp!=film)return;
                waitingForSeek=false;
                if(!ready){primed();return;}
                if(trial && testDone){s.test.still(mp.getCurrentPosition());return;}
                if(finishSeek && state==PLAYING && !paused && visible)startOnFrame(seekSequence);
            });
            player.prepareAsync();
        }catch(Exception e){failure();}
        if(visible)pulse();
    }
    private void primed(){
        waitingForSeek=false;ready=true;error=false;lastDisplay=-1;previousAction="";
        if(visible)pulse();
    }
    private void failure(){
        stayInPlayer();scheduledSession=false;
        capture.cancelPending();stopRecording();
        trial=false;s.test.setVisibility(View.GONE);
        release();error=true;state=IDLE;abandonFocus();wake(false);
        s.displayVideo(false);s.armUI(false);lastDisplay=-1;previousAction="";
        if(visible){
            pulse();
            new AlertDialog.Builder(this).setTitle("Видео не открылось")
                .setMessage("Возможно, устройство не поддерживает кодек этой версии. Попробуйте сборку для старых телефонов (H.264).")
                .setPositiveButton("Понятно",null).show();
        }
    }

    void watch(){
        if(!ready||state!=IDLE)return;
        startSession(false,0);
    }
    void rehearse(){
        if(!canStart())return;
        state=PLAYING;trial=true;
        startTest();
    }
    void replayTest(){if(trial && testDone && ready)startTest();}
    private void startTest(){
        if(waitingForSeek && SystemClock.elapsedRealtime()-lastSeek<2400){
            long sequence=seekSequence;
            ui.postDelayed(()->{if(trial && testDone && sequence==seekSequence)startTest();},80);
            return;
        }
        testDone=false;measured=false;hasStarted=false;paused=false;
        useRate=true;rateAdjusted=false;syncedPlay=false;
        testMidnight=0;
        s.test.begin(event);s.displayVideo(true);s.controls(false);wake(true);
        if(!focused)requestFocus();
        if(audio.getStreamVolume(MUSIC)==0)toast("Звук мультимедиа выключен");
        move(Schedule.CUES[event]-Rehearsal.BEFORE,true);
        pulse();
    }
    private void testPulse(long at){
        if(testDone)return;
        if(!hasStarted || testMidnight==0) {
            ui.postDelayed(tick,20);return;
        }
        // The virtual clock is independent. A stalled video must never make
        // the clock stop or produce a claim of perfect synchronisation.
        int pos;
        try{pos=film.getCurrentPosition();}catch(RuntimeException e){failure();return;}
        long after=SystemClock.elapsedRealtime();
        long relative=(at+after)/2-testMidnight;
        if(relative>=Rehearsal.AFTER){endTest(false);return;}
        s.test.update(relative,pos,Schedule.clock(now(),zone));
        if(relative>=0 && !measured){
            measured=true;
            int measuredPos=pos-(int)relative;
            boolean valid=relative<70 && after-at<=32 && !waitingForSeek && film.isPlaying();
            s.test.result(measuredPos,measuredPos-Schedule.CUES[event],valid);
        }
        if(relative<-250 && after-lastCorrection>=300 && !waitingForSeek){
            try{correct(at,pos,after);}catch(RuntimeException ignored){}
        }
        long remaining=testMidnight-SystemClock.elapsedRealtime();
        long boundary=(remaining%1000+1000)%1000;
        if(boundary==0)boundary=1000;
        long delay=Math.min(boundary,remaining<150 && remaining>0?6:42);
        if(!measured && remaining<=0)delay=1;
        ui.postDelayed(tick,delay);
    }
    private void endTest(boolean interrupted){
        if(!trial||testDone)return;
        testDone=true;paused=true;finishSeek=false;hasStarted=false;
        ui.removeCallbacks(tick);normalSpeed();
        try{film.pause();}catch(RuntimeException ignored){}
        abandonFocus();wake(false);s.test.completed(interrupted);
        if(!interrupted) {
            move(Schedule.CUES[event],false);
            long id=seekSequence;
            ui.postDelayed(()->{
                if(trial && testDone && id==seekSequence && waitingForSeek) {
                    waitingForSeek=false;
                    s.test.still(-1);
                }
            },2400);
        }
    }
    private void startSession(boolean timed,int start){
        if(cancellation!=null && cancellation.isShowing())cancellation.dismiss();
        scheduledSession=timed;
        s.protect(timed);
        state=PLAYING;syncedPlay=timed;hasStarted=false;paused=false;seekDrag=false;
        useRate=true;rateAdjusted=false;finishSeek=false;
        if(!focused)requestFocus();
        if(timed)start=(int)Math.max(0,Schedule.mediaAt(now()-target,event));
        playedFrom=timed?target:now()-start;
        lastCorrection=SystemClock.elapsedRealtime()+600;
        lastSecond=-1;
        if(start>120)move(start,true);
        else play();
        if(state!=PLAYING)return;
        if(timed)rememberSession();
        wake(true);s.paused(false);
        s.seek.setProgress(start);s.elapsed.setText(Schedule.position(start));
        s.displayVideo(true);s.controls(!timed);
        if(!timed)showControls();
        if(audio.getStreamVolume(MUSIC)==0)toast("Звук мультимедиа выключен");
        lastDisplay=-1;pulse();
    }

    private void move(int pos,boolean start){
        if(film==null)return;
        lastSeek=SystemClock.elapsedRealtime();long id=++seekSequence;
        waitingForSeek=true;finishSeek=start;lastSecond=-1;
        try{
            if(Build.VERSION.SDK_INT>=26 && syncedPlay && start && pos<length-2000) {
                // Seek a little ahead, prepare the chosen frame and release it
                // when the clock catches up. Never skip over the midnight cue.
                int lead=Math.min(1450,Math.max(0,Schedule.CUES[event]-pos-150));
                if(pos>Schedule.CUES[event])lead=900;
                film.seekTo(pos+(long)lead,MediaPlayer.SEEK_CLOSEST);
            } else if(Build.VERSION.SDK_INT>=26)film.seekTo(pos,MediaPlayer.SEEK_CLOSEST);
            else film.seekTo(pos);
            if(start)ui.postDelayed(()->{
                if(visible && state==PLAYING && seekSequence==id && finishSeek && !paused){
                    waitingForSeek=false;startOnFrame(id);
                }
            },3000);
        }catch(RuntimeException e){failure();}
    }
    private void startOnFrame(long id){
        if(!visible || state!=PLAYING || id!=seekSequence || !finishSeek || paused || !ready)return;
        if(trial){
            finishSeek=false;
            // Begin only after decoding the requested position. Old decoders
            // may land on a nearby key frame, so account for their reported PTS.
            int start=film.getCurrentPosition();
            int planned=Schedule.CUES[event]-Rehearsal.BEFORE;
            if(Math.abs(start-planned)>5500)start=planned;
            long at=SystemClock.elapsedRealtime();
            testMidnight=at+Schedule.CUES[event]-start;
            playedFrom=testMidnight-Schedule.OFFSETS[event];
            lastCorrection=at+260;
            play();
            if(trial)pulse();
            return;
        }
        if(syncedPlay){
            long wait=playedFrom+Schedule.elapsedAt(film.getCurrentPosition(),event)-now();
            if(wait>0 && wait<4000){
                ui.postDelayed(()->startOnFrame(id),wait);
                return;
            }
        }
        finishSeek=false;
        play();
    }
    void play(){
        try{
            film.start();hasStarted=true;
        }catch(RuntimeException e){failure();}
    }

    // Only the scheduled run follows wall time. Seek after a large interruption,
    // or gently reduce small decoder startup offsets without changing pitch.
    private void correct(long n,int pos,long uptime){
        lastCorrection=uptime;
        long expected=Schedule.mediaAt(n-playedFrom,event);
        if(expected>Schedule.CUES[event]+5000L){
            normalSpeed();syncedPlay=false;return;
        }
        long drift=expected-pos;
        if(Math.abs(drift)>650 && uptime-lastSeek>4500 && expected<length-1000 && expected>=0) {
            normalSpeed();move((int)expected,false);return;
        }
        if(!useRate || !film.isPlaying())return;
        long remaining=Schedule.CUES[event]-expected;
        // Hold the final speed across the cue. Avoid reopening the audio
        // resampler just as the first syllable or chime is played.
        if(remaining<=260) {
            if(remaining < -700)normalSpeed();
            return;
        }
        boolean fine=remaining<30000;
        int tolerance=fine?(rateAdjusted?3:7):(rateAdjusted?10:29);
        if(Math.abs(drift)<tolerance){normalSpeed();return;}
        try {
            float horizon=fine?Math.max(800f,Math.min(1750f,(float)remaining)):4000f;
            float rate=1f+Math.max(-.018f,Math.min(.018f,drift/horizon));
            film.setPlaybackParams(film.getPlaybackParams().setPitch(1f).setSpeed(rate));
            rateAdjusted=true;
        } catch(RuntimeException e){useRate=false;normalSpeed();}
    }
    private void normalSpeed(){
        if(!rateAdjusted||film==null)return;
        try{
            boolean stopped=!film.isPlaying();
            film.setPlaybackParams(film.getPlaybackParams().setSpeed(1f));
            if(stopped)film.pause();
        }catch(RuntimeException ignored){}
        rateAdjusted=false;
    }
    void toggleControls(){
        if(state!=PLAYING)return;
        if(s.exitVisible()){stayInPlayer();return;}
        if(s.controlsVisible())s.controls(false);else showControls();
    }
    private void showControls(){
        s.controls(true);ui.removeCallbacks(hide);
        if(!paused)ui.postDelayed(hide,3500);
    }
    void togglePlay(){
        if(!ready||state!=PLAYING)return;
        if(scheduledSession&&!paused)return;
        if(paused)resumeMovie();else pause(false);
    }
    private void pause(boolean system){
        if(!ready || state!=PLAYING || paused)return;
        paused=true;pausedByFocus=system;finishSeek=false;
        normalSpeed();
        if(hasStarted)try{film.pause();}catch(RuntimeException e){failure();return;}
        if(!system)abandonFocus();
        s.paused(true);showControls();
        if(syncedPlay&&!system)toast("После паузы фильм догонит текущее время");
    }
    private void resumeMovie(){
        if(!paused || !visible || !ready || state!=PLAYING)return;
        if(!focused)requestFocus();
        paused=false;pausedByFocus=false;
        if(scheduledSession){
            int pos=SessionWindow.position(now(),target,event,length);
            if(pos<0){leavePlayer();return;}
            syncedPlay=true;
            move(pos,true);
        }else play();
        s.paused(false);showControls();
    }
    void leavePlayer(){
        if(state!=PLAYING)return;
        stayInPlayer();scheduledSession=false;
        s.protect(false);
        capture.cancelPending();stopRecording();
        trial=false;testDone=false;s.test.setVisibility(View.GONE);
        ui.removeCallbacks(hide);state=IDLE;paused=false;hasStarted=false;
        syncedPlay=false;seekDrag=false;finishSeek=false;rateAdjusted=false;
        abandonFocus();wake(false);release();
        s.displayVideo(false);s.armUI(false);
        choose(event);prepare();
    }
    private void focusChange(int focus){
        if(trial){
            if(focus==AudioManager.AUDIOFOCUS_LOSS || focus==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                endTest(true);
            return;
        }
        if(focus==AudioManager.AUDIOFOCUS_GAIN){
            focused=true;
            if(state==PLAYING && paused && pausedByFocus)resumeMovie();
        }else if(focus==AudioManager.AUDIOFOCUS_LOSS || focus==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){
            focused=false;
            if(state==PLAYING)pause(focus==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        }
    }
    private void requestFocus(){
        if(focused)return;
        try{
            int result;
            if(Build.VERSION.SDK_INT>=26){
                AudioFocusRequest req=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attributes).setOnAudioFocusChangeListener(focusListener,ui).build();
                audioRequest=req;result=audio.requestAudioFocus(req);
            }else result=audio.requestAudioFocus(focusListener,MUSIC,AudioManager.AUDIOFOCUS_GAIN);
            focused=result==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }catch(RuntimeException ignored){}
    }
    private void abandonFocus(){
        try{
            if(Build.VERSION.SDK_INT>=26 && audioRequest!=null)
                audio.abandonAudioFocusRequest((AudioFocusRequest)audioRequest);
            else if(Build.VERSION.SDK_INT<26 && focused)audio.abandonAudioFocus(focusListener);
        }catch(RuntimeException ignored){}
        audioRequest=null;focused=false;pausedByFocus=false;
    }
}
