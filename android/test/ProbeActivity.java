package ru.rainclock.player;

import android.os.*;
import android.graphics.SurfaceTexture;
import android.util.Log;
import java.util.TimeZone;

/** Test-only clock. No system time changes and no commands from outside the test APK. */
public final class ProbeActivity extends MainActivity {
    private long planned, zero, lastStart;
    private boolean first;
    private int choice;
    @Override public void onCreate(Bundle b) {
        long real=System.currentTimeMillis();
        int slot=choice=Math.max(0,Math.min(3,getIntent().getIntExtra("slot",0)));
        planned=Schedule.target(real,TimeZone.getDefault(),slot);
        zero=SystemClock.elapsedRealtime()+getIntent().getIntExtra("in",9000);
        super.onCreate(b);
        if(!getIntent().getBooleanExtra("restore",false)){
            choose(slot);
            new Handler(Looper.getMainLooper()).postDelayed(this::activate,1800);
        }
    }
    private void activate(){
        if(isDestroyed())return;
        if(canStart())primaryAction();
        else new Handler(Looper.getMainLooper()).postDelayed(this::activate,150);
    }
    @Override long now(){return planned+(SystemClock.elapsedRealtime()-zero);}
    @Override void play(){
        lastStart=now();first=true;
        super.play();
        Log.i("RainProbe","MediaPlayer.start() "+(lastStart-planned)+" ms, returned "+(now()-planned)+" ms");
        for(int delay:new int[]{150,500,1300,2500,4800,9000,17000,29000,64000,75000,90000,120000,180000,240000,300000,330000,340000,342950,343000,343020,343150,344000}){
            new Handler(Looper.getMainLooper()).postDelayed(()->{
                if(isDestroyed())return;
                try{
                    int pos=playhead();
                    long elapsed=now()-planned;
                    long expected=Schedule.mediaAt(elapsed,choice);
                    Log.i("RainProbe","position="+pos+" ms, elapsed="+elapsed+" ms, expected="+expected+" ms, delta="+(expected-pos)+" ms");
                }catch(Exception ignored){}
            },delay);
        }
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t){
        if(!first)return;
        first=false;
        Log.i("RainProbe","First texture update "+(now()-planned)+" ms, playhead="+playhead()+" ms");
    }
}
