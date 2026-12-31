package ru.rainclock.player;

import android.graphics.*;
import android.content.pm.PackageManager;
import android.widget.Toast;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import java.io.IOException;

/** Record only the player's two live textures. No projection, desktop capture or background service. */
final class MovieRecording {
    private static final long PERIOD=1_000_000_000L/24;
    private static final String TAG="RainRecording";
    private final MainActivity a;
    private final Screen s;
    private final CaptureController owner;
    private final boolean withMic;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final HandlerThread thread=new HandlerThread("Rain video");
    private Handler worker;
    private RecordingCamera camera;
    private boolean cameraReady, videoReady, closed;
    private boolean front, canSwitch;
    private RecordingAudio audio;
    private RecordingVideo video;
    private RecordingMux mux;
    private Bitmap selfie,film,composite;
    private Canvas canvas;
    private final Matrix cameraTransform=new Matrix();
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Rect filmArea=new Rect(0,98,720,404);
    private final Typeface type=Typeface.create("sans-serif-medium",0);
    private final Typeface serif=Typeface.create("serif",Typeface.BOLD);
    private long start, nextFrame;
    private volatile boolean busy;
    private String reason="";
    private final Runnable tick=this::readFrame;

    MovieRecording(MainActivity a,Screen s,CaptureController owner,boolean mic){
        this.a=a;this.s=s;this.owner=owner;withMic=mic;
    }

    void open(){
        s.studio.opening();
        status(a.now());
        s.recording(true);
        thread.start();worker=new Handler(thread.getLooper());
        worker.post(this::prepare);
        PackageManager pm=a.getPackageManager();
        front=pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT);
        canSwitch=front && pm.hasSystemFeature(PackageManager.FEATURE_CAMERA);
        openLens(front,false);
    }

    void switchCamera(){
        if(closed || !canSwitch || !cameraReady || start==0)return;
        s.studio.cameraButton(true,front,true);
        openLens(!front,true);
    }
    private void openLens(boolean newFront,boolean retryPrevious){
        cameraReady=false;
        if(camera!=null)camera.close();
        camera=new RecordingCamera(a,s.studio.camera,()->{
            if(closed)return;
            front=newFront;cameraReady=true;
            s.studio.cameraButton(canSwitch,front,false);
            begin();
        },()->{
            if(closed)return;
            if(retryPrevious && start!=0 && !cameraReady){
                Toast.makeText(a,"Камера недоступна. Возвращаем предыдущую.",Toast.LENGTH_SHORT).show();
                openLens(front,false);
                return;
            }
            reason=start==0?"Камера недоступна. Закройте другие приложения с камерой.":"Камера отключилась. Запись сохранена.";
            owner.stop();
        });
        camera.open(newFront);
    }

    private void prepare(){
        try{
            mux=new RecordingMux(a);
            video=new RecordingVideo(mux);
            audio=new RecordingAudio(a,mux,withMic);
            selfie=Bitmap.createBitmap(720,768,Bitmap.Config.ARGB_8888);
            film=Bitmap.createBitmap(720,306,Bitmap.Config.ARGB_8888);
            composite=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888);
            canvas=new Canvas(composite);
            video.warmUp(composite);
            ui.post(()->{videoReady=true;begin();});
        }catch(Throwable failure){
            Log.e(TAG,"Cannot initialise recorder",failure);
            ui.post(()->{
                if(closed)return;
                reason=message(failure,"Не удалось подготовить запись на этом устройстве.");
                owner.stop();
            });
        }
    }

    private void begin(){
        if(closed||!cameraReady||!videoReady||start!=0)return;
        if(!a.canRecord()){owner.stop();return;}
        start=nextFrame=System.nanoTime();
        audio.start(start);
        readFrame();
    }

    private String caption(long now){
        long until=a.untilYear(now);
        return until>0?"До Нового года   "+Schedule.countdown(until):"С Новым годом!";
    }
    private void status(long now){
        s.studio.status(a.localClock(now),caption(now));
    }
    private void readFrame(){
        if(closed)return;
        if(mux.error()!=null || mux.lowSpace()){
            if(mux.lowSpace())reason="Мало места. Запись сохранена.";
            owner.stop();return;
        }
        long at=System.nanoTime(),now=a.now();
        try{
            String stamp=a.localClock(now),line=caption(now);
            s.studio.progress((int)((at-start)/1_000_000_000L),audio.hasMic());
            s.studio.status(stamp,line);
            audio.position(at,a.playhead(),a.soundPlaying());
            // Reuse a single pair of bitmaps. A slow encoder drops a frame, never
            // queues a growing backlog or slows the player's wall clock.
            float w=s.studio.camera.getWidth(),h=s.studio.camera.getHeight();
            if(!busy && w>0 && h>0 && s.video.isAvailable()){
                s.video.getBitmap(film);
                // Keep the last camera frame during a lens switch. Film, sound,
                // clock and the MP4 timeline all keep advancing.
                if(cameraReady && s.studio.camera.isAvailable()){
                    // Copy the same crop and rotation used for the live preview.
                    s.studio.camera.getTransform(cameraTransform);
                    cameraTransform.preScale(w/selfie.getWidth(),h/selfie.getHeight());
                    cameraTransform.postScale(720f/w,768f/h);
                    s.studio.camera.getBitmap(selfie);
                }
                busy=true;
                worker.post(()->encode(at,stamp,line));
            }
        }catch(RuntimeException error){
            Log.w(TAG,"Texture unavailable",error);
            reason="Съёмка прервана";owner.stop();return;
        }
        nextFrame+=PERIOD;
        long remaining=nextFrame-System.nanoTime();
        if(remaining<0){nextFrame=System.nanoTime()+4_000_000;remaining=4_000_000;}
        ui.postDelayed(tick,Math.max(1,remaining/1_000_000L));
    }

    private void encode(long at,String stamp,String line){
        try{
            canvas.drawColor(Screen.INK);
            canvas.drawBitmap(film,null,filmArea,p);
            canvas.save();
            canvas.translate(0,512);
            canvas.clipRect(0,0,720,768);
            canvas.drawBitmap(selfie,cameraTransform,p);
            canvas.restore();
            p.setTypeface(serif);p.setTextAlign(Paint.Align.LEFT);
            p.setColor(Screen.PAPER);p.setTextSize(32);
            canvas.drawText("Будет ласковый дождь",26,61,p);
            p.setTypeface(type);p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(Screen.GOLD);p.setTextSize(47);
            canvas.drawText(stamp,694,65,p);
            p.setTextAlign(Paint.Align.CENTER);p.setTextSize(36);
            if(p.measureText(line)>670)p.setTextSize(36*670/p.measureText(line));
            p.setColor(line.equals("С Новым годом!")?Screen.GOLD:Screen.ICE);
            canvas.drawText(line,360,470,p);
            video.frame(composite,(at-start)/1000);
        }catch(Throwable error){mux.fail(error);}
        finally{busy=false;}
    }

    void close(){
        if(closed)return;
        closed=true;
        long end=System.nanoTime();
        if(start!=0)audio.requestStop(end);
        ui.removeCallbacks(tick);
        camera.close();
        s.recording(false);
        worker.post(()->finish(end));
    }
    private static String message(Throwable error,String fallback){
        String details=error.getMessage();
        return error instanceof IOException && details!=null && details.matches("^[А-ЯЁ].*")?details:fallback;
    }
    private void finish(long end){
        Uri result=null;
        try{
            if(start!=0){
                audio.stop(end);
                video.finish();
                result=mux.finish();
            }
        }catch(Throwable failure){
            Log.e(TAG,"Cannot save recording",failure);
            reason=message(failure,"Не удалось сохранить запись. Проверьте свободное место.");
        }finally{
            if(video!=null)try{video.release();}catch(RuntimeException error){Log.w(TAG,"Encoder release",error);}
            if(result==null && mux!=null)mux.discard();
            for(Bitmap image:new Bitmap[]{composite,film,selfie})if(image!=null)image.recycle();
            thread.quitSafely();
            Uri saved=result;
            ui.post(()->owner.saved(saved,reason));
        }
    }
}
