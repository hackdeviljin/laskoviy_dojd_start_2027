package ru.rainclock.player;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.util.Log;
import java.io.IOException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Mix the local film with an optional, explicitly requested microphone.
 *  Work a few frames behind the screen so each block has a player timestamp.
 *  Audio and camera timestamps share System.nanoTime(), including pauses. */
final class RecordingAudio {
    private static final int RATE=44100, BLOCK=1024;
    private static final long NS=1_000_000_000L, DELAY=150_000_000L;
    private final Context context;
    private final RecordingMux mux;
    private final Thread worker=new Thread(this::run,"Rain audio");
    private volatile long endNano=Long.MAX_VALUE;
    private long startNano;
    private volatile boolean microphone;
    private volatile Throwable failure;

    private static final class Point {
        final long time, millis;
        final boolean playing;
        Point(long time,long millis,boolean playing){
            this.time=time;this.millis=millis;this.playing=playing;
        }
    }
    private final ConcurrentLinkedQueue<Point> positions=new ConcurrentLinkedQueue<>();
    private Point point;
    private double cursor=-1;
    private final short[] voice=new short[BLOCK];
    private AudioRecord mic;
    private AcousticEchoCanceler echo;
    private long micStart;
    private final Film film=new Film();
    private MediaCodec encoder;
    private final MediaCodec.BufferInfo packet=new MediaCodec.BufferInfo();
    private long primingUs;
    private boolean firstPacket=true;
    private ByteBuffer shortClip;
    private int shortFlags;

    RecordingAudio(Context context,RecordingMux mux,boolean microphone){
        this.context=context.getApplicationContext();
        this.mux=mux;this.microphone=microphone;
    }
    boolean hasMic(){return microphone;}
    void start(long startNano){
        this.startNano=startNano;
        worker.start();
    }
    void position(long frameNano,long filmMillis,boolean playing){
        if(endNano==Long.MAX_VALUE && failure==null)
            positions.offer(new Point(frameNano,filmMillis,playing));
    }
    void requestStop(long endNano){this.endNano=endNano;}
    void stop(long endNano) throws Exception {
        requestStop(endNano);
        worker.join(7000);
        if(worker.isAlive()){
            worker.interrupt();
            throw new IOException("Таймаут записи звука");
        }
        if(failure!=null)throw new IOException("Не удалось записать звук",failure);
    }

    private static long frames(long nanos){return Math.round(nanos*(RATE/1e9));}
    private void run(){
        try{
            if(microphone && endNano==Long.MAX_VALUE)openMic();
            MediaFormat aac=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,RATE,2);
            aac.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            aac.setInteger(MediaFormat.KEY_BIT_RATE,128000);
            aac.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,BLOCK*4);
            encoder=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            encoder.configure(aac,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            long frame=0;
            while(true){
                long end=endNano;
                boolean stopping=end!=Long.MAX_VALUE;
                long limit=stopping ? Math.max(BLOCK,frames(end-startNano)) :
                    frames(System.nanoTime()-startNano-DELAY);
                if(stopping && frame>=limit)break;
                if(!stopping && limit-frame<BLOCK){
                    drain(false);Thread.sleep(8);continue;
                }
                int count=(int)Math.min(BLOCK,limit-frame);
                int index=input();
                ByteBuffer data=encoder.getInputBuffer(index).order(ByteOrder.nativeOrder());
                ((Buffer)data).clear();
                mix(data,frame,count);
                encoder.queueInputBuffer(index,0,count*4,frame*1_000_000L/RATE,0);
                frame+=count;
            }
            closeMic();
            encoder.queueInputBuffer(input(),0,0,frame*1_000_000L/RATE,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drain(true);
        }catch(Throwable error){
            failure=error;mux.fail(error);
        }finally{
            closeMic();film.close();release(encoder);
        }
    }
    private static void release(MediaCodec codec){
        if(codec!=null)try{codec.release();}catch(RuntimeException ignored){}
    }

    private int input() throws IOException {
        long deadline=System.nanoTime()+3*NS;
        do{
            drain(false);
            int i=encoder.dequeueInputBuffer(10000);
            if(i>=0)return i;
        }while(System.nanoTime()<deadline);
        throw new IOException("Нет буфера AAC");
    }
    private void drain(boolean finish) throws IOException {
        long deadline=System.nanoTime()+3*NS;
        do{
            int i=encoder.dequeueOutputBuffer(packet,finish?10000:0);
            if(i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)startTrack();
            else if(i>=0){
                try{
                    if(packet.size>0 && (packet.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0)
                        writePacket(encoder.getOutputBuffer(i));
                    if((packet.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0){
                        // Even a device emitting fewer packets than the reported
                        // delay must still leave a track for a very short clip.
                        if(shortClip!=null){
                            packet.set(0,shortClip.remaining(),0,shortFlags);
                            mux.sample(true,shortClip,packet);
                            shortClip=null;
                        }
                        return;
                    }
                }finally{encoder.releaseOutputBuffer(i,false);}
            }else if(!finish)return;
        }while(System.nanoTime()<deadline);
        throw new IOException("Нет ответа от кодека AAC");
    }
    private void startTrack(){
        MediaFormat format=encoder.getOutputFormat();
        String key=MediaFormat.KEY_ENCODER_DELAY;
        int samples=format.containsKey(key)?format.getInteger(key):0;
        // Android's software AAC-LC codec can emit two priming packets at
        // nonnegative PTS without reporting a delay. Don't assume this for OEMs.
        String name=encoder.getName();
        if(samples<=0 && ("c2.android.aac.encoder".equals(name)||"OMX.google.aac.encoder".equals(name)))
            samples=2*BLOCK;
        long blocks=Math.max(0,Math.round(samples/(double)BLOCK));
        primingUs=blocks*BLOCK*1_000_000L/RATE;
        // We handle priming on the shared MP4 timeline. Never ask the player
        // to discard the same samples again via encoder-delay metadata.
        if(format.containsKey(key))format.setInteger(key,0);
        mux.format(true,format);
    }
    private void writePacket(ByteBuffer data){
        if(firstPacket){
            // Some encoders already express priming through negative timestamps.
            if(packet.presentationTimeUs < -1000)primingUs=0;
            firstPacket=false;
        }
        packet.presentationTimeUs-=primingUs;
        if(packet.presentationTimeUs < -1000){
            ByteBuffer copy=data.duplicate();
            ((Buffer)copy).position(packet.offset);
            ((Buffer)copy).limit(packet.offset+packet.size);
            shortClip=ByteBuffer.allocateDirect(packet.size);
            shortClip.put(copy);
            ((Buffer)shortClip).flip();
            shortFlags=packet.flags;
        }else{
            shortClip=null;
            mux.sample(true,data,packet);
        }
    }

    private void openMic(){
        if(endNano!=Long.MAX_VALUE)return;
        // Some devices do not offer the communication preset to third-party apps.
        // Keep microphone consent unchanged and retry with the ordinary input.
        try{openMic(MediaRecorder.AudioSource.VOICE_COMMUNICATION);}
        catch(RuntimeException first){
            closeMic();
            if(endNano!=Long.MAX_VALUE)return;
            try{openMic(MediaRecorder.AudioSource.MIC);}
            catch(RuntimeException error){disableMic(error);}
        }
    }
    private void openMic(int source){
        int channel=AudioFormat.CHANNEL_IN_MONO, pcm=AudioFormat.ENCODING_PCM_16BIT;
        int bytes=AudioRecord.getMinBufferSize(RATE,channel,pcm);
        if(bytes<=0)throw new IllegalStateException("Нет входа 44,1 кГц");
        mic=new AudioRecord(source,RATE,channel,pcm,Math.max(bytes*2,RATE*2));
        try{
            if(AcousticEchoCanceler.isAvailable()){
                echo=AcousticEchoCanceler.create(mic.getAudioSessionId());
                if(echo!=null)echo.setEnabled(true);
            }
        }catch(RuntimeException ignored){}
        if(endNano!=Long.MAX_VALUE){closeMic();return;}
        mic.startRecording();
        micStart=frames(System.nanoTime()-startNano);
        if(mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)
            throw new IllegalStateException("Микрофон недоступен");
    }
    private void disableMic(Exception error){
        microphone=false;closeMic();
        Log.w("RainAudio","Микрофон недоступен, сохраняем звук фильма",error);
    }
    private void closeMic(){
        if(echo!=null)try{echo.release();}catch(RuntimeException ignored){}
        if(mic!=null)try{mic.release();}catch(RuntimeException ignored){}
        echo=null;mic=null;
    }
    private int voiceFrames(long frame,int count){
        if(mic==null || frame+count<=micStart)return 0;
        try{
            int n=mic.read(voice,0,(int)Math.min(count,frame+count-micStart),AudioRecord.READ_NON_BLOCKING);
            if(n<0)throw new IllegalStateException("AudioRecord.read: "+n);
            return n;
        }catch(RuntimeException error){disableMic(error);return 0;}
    }
    private static short combine(int film,int voice){
        int sum=film*3/5+voice;
        return (short)Math.max(-32768,Math.min(32767,sum));
    }

    private void mix(ByteBuffer out,long frame,int count) throws IOException {
        long now=startNano+frame*NS/RATE;
        Point next;
        while((next=positions.peek())!=null && next.time<=now)point=positions.poll();
        // A late first camera frame can still have a precise movie timestamp.
        Point p=point;
        if(p==null && next!=null && next.time-now<DELAY)p=next;
        boolean playing=p!=null && p.playing && p.millis>=0;
        double rate=1;
        if(playing){
            double target=Math.max(0,(p.millis*1_000_000L+(now-p.time))*(RATE/1e9));
            double delta=target-cursor;
            if(cursor<0 || Math.abs(delta)>RATE*.10)cursor=target; // seek or resume
            else if(Math.abs(delta)>RATE*.002)
                rate+=Math.max(-.025,Math.min(.025,delta/(RATE*.30)));
            if(film.decoder==null)film.open(context);
            film.ensure((long)cursor,(long)(cursor+rate*count)+1);
        }else cursor=-1;
        int n=voiceFrames(frame,count);
        for(int i=0;i<count;i++){
            int left=0,right=0;
            if(playing){
                long sample=(long)cursor;
                if(sample>=film.base && sample+1<film.tail){
                    int a=((int)sample & Film.MASK)*2,b=((int)(sample+1) & Film.MASK)*2;
                    double part=cursor-sample;
                    short[] pcm=film.pcm;
                    left=(int)(pcm[a]+(pcm[b]-pcm[a])*part);
                    right=(int)(pcm[a+1]+(pcm[b+1]-pcm[a+1])*part);
                }
                cursor+=rate;
            }
            if(i>=count-n){
                int input=voice[i-count+n];
                out.putShort(combine(left,input)).putShort(combine(right,input));
            }else out.putShort((short)left).putShort((short)right);
        }
    }

    /** Keep a rolling stereo PCM window. All three shipped assets use AAC-LC,
     *  44.1 kHz stereo. Seeking starts several packets early to prime the decoder. */
    private static final class Film {
        static final int CAPACITY=16384,MASK=CAPACITY-1;
        final short[] pcm=new short[CAPACITY*2];
        final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        long base,tail;
        boolean started,inputDone,outputDone,first;
        MediaExtractor source;
        MediaCodec decoder;

        void open(Context context) throws IOException {
            source=new MediaExtractor();
            try(AssetFileDescriptor asset=context.getAssets().openFd("rain.mp4")){
                source.setDataSource(asset.getFileDescriptor(),asset.getStartOffset(),asset.getLength());
            }
            for(int i=0;i<source.getTrackCount();i++){
                MediaFormat format=source.getTrackFormat(i);
                String mime=format.getString(MediaFormat.KEY_MIME);
                if(!MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime))continue;
                source.selectTrack(i);
                decoder=MediaCodec.createDecoderByType(mime);
                decoder.configure(format,null,null,0);
                decoder.start();return;
            }
            throw new IOException("Не найдена дорожка фильма");
        }
        void close(){
            release(decoder);
            if(source!=null)try{source.release();}catch(RuntimeException ignored){}
        }
        void ensure(long from,long through) throws IOException {
            if(!started || from<base || from>tail+RATE/2){
                if(started)decoder.flush();
                source.seekTo(Math.max(0,from-8*BLOCK)*1_000_000L/RATE,
                        MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                started=first=true;inputDone=outputDone=false;base=tail=0;
            }
            long deadline=System.nanoTime()+3*NS;
            while(!outputDone && tail<=through){
                if(System.nanoTime()>deadline)throw new IOException("Не удалось прочитать звук фильма");
                while(!inputDone){
                    int i=decoder.dequeueInputBuffer(0);
                    if(i<0)break;
                    ByteBuffer data=decoder.getInputBuffer(i);
                    int n=source.readSampleData(data,0);
                    if(n<0){
                        inputDone=true;
                        decoder.queueInputBuffer(i,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    }else{
                        decoder.queueInputBuffer(i,0,n,source.getSampleTime(),0);
                        source.advance();
                    }
                }
                int i=decoder.dequeueOutputBuffer(info,5000);
                if(i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat format=decoder.getOutputFormat();
                    if(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=RATE ||
                        format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=2 ||
                        (format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        format.getInteger(MediaFormat.KEY_PCM_ENCODING)!=AudioFormat.ENCODING_PCM_16BIT))
                        throw new IOException("Неподдерживаемый формат звука фильма");
                }else if(i>=0){
                    try{
                        outputDone=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                        if(info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0)
                            append(decoder.getOutputBuffer(i));
                    }finally{decoder.releaseOutputBuffer(i,false);}
                }
            }
        }
        private void append(ByteBuffer data){
            if(first){
                base=tail=Math.round(info.presentationTimeUs*(RATE/1e6));
                first=false;
            }
            ((Buffer)data).position(info.offset);
            ((Buffer)data).limit(info.offset+info.size);
            java.nio.ShortBuffer input=data.order(ByteOrder.nativeOrder()).asShortBuffer();
            while(input.remaining()>=2){
                int pos=(int)tail & MASK;
                int frames=Math.min(CAPACITY-pos,input.remaining()/2);
                input.get(pcm,pos*2,frames*2);
                tail+=frames;
            }
            base=Math.max(base,tail-CAPACITY);
        }
    }
}
