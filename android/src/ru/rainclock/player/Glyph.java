package ru.rainclock.player;

import android.graphics.*;
import android.graphics.drawable.Drawable;

final class Glyph extends Drawable {
    static final int FOLDER=1, PLAY=2, TIMER=3, CHECK=4, EXIT=5, PAUSE=6, VIDEO=7, SWAP=8, SYNC=9, CLOSE=10;
    static final int RECORD=11, STOP=12, FLIP=13;
    static final int LOCK=14, RESTORE=15;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int kind;
    Glyph(int kind,int color) {
        this.kind=kind;
        p.setColor(color); p.setStrokeWidth(1.9f);
        p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
    }
    private void path(Canvas c,float... xy) {
        Path s=new Path();
        s.moveTo(xy[0],xy[1]);
        for(int i=2;i<xy.length;i+=2) s.lineTo(xy[i],xy[i+1]);
        c.drawPath(s,p);
    }
    @Override public void draw(Canvas c) {
        Rect b=getBounds(); c.save(); c.translate(b.left,b.top); c.scale(b.width()/24f,b.height()/24f);
        p.setStyle(Paint.Style.STROKE);
        switch(kind){
            case LOCK:
                c.drawRoundRect(4,10,20,22,3,3,p);
                c.drawArc(7,2,17,12,180,180,false,p);
                path(c,7,7,7,10);path(c,17,7,17,10);path(c,12,15,12,17);break;
            case RESTORE:
                c.drawArc(3,3,21,21,-144,294,false,p);
                path(c,3,3,3,9,9,9);
                path(c,12,7,12,12,16,14);break;
            case FLIP:
                c.drawArc(3,3,21,21,199,128,false,p);
                path(c,15,7,20,7,20,2);
                c.drawArc(3,3,21,21,19,128,false,p);
                path(c,9,17,4,17,4,22);
                c.drawCircle(12,12,2.4f,p);
                break;
            case RECORD:
                c.drawCircle(12,12,10,p);
                p.setStyle(Paint.Style.FILL);c.drawCircle(12,12,5.9f,p);break;
            case STOP:
                p.setStyle(Paint.Style.FILL);c.drawRoundRect(4,4,20,20,3,3,p);break;
            case FOLDER:
                path(c,2,18,2,5,9,5,11,7,21,7,21,10);
                path(c,2,19,5,11,22,11,19,19,2,19); break;
            case PLAY:
                p.setStyle(Paint.Style.FILL); path(c,6,3,21,12,6,21,6,3); break;
            case TIMER:
                c.drawCircle(12,13,8.5f,p); path(c,10,1.5f,14,1.5f);path(c,12,8,12,13,15.5f,15);break;
            case CHECK:
                path(c,3,12,9,18,21,5); break;
            case EXIT:
                path(c,10,5,3,12,10,19);path(c,3,12,21,12);break;
            case PAUSE:
                p.setStyle(Paint.Style.FILL);c.drawRoundRect(5,4,10,20,1,1,p);c.drawRoundRect(14,4,19,20,1,1,p);break;
            case VIDEO:
                c.drawRoundRect(2,4,22,20,3,3,p);
                p.setStyle(Paint.Style.FILL);path(c,10,8,16,12,10,16);break;
            case SWAP: path(c,3,8,20,8,16,4);path(c,21,16,4,16,8,20);break;
            case SYNC:
                c.drawArc(4,4,20,20,-42,278,false,p);path(c,20,2,20,8,14,8);break;
            case CLOSE: path(c,5,5,19,19);path(c,5,19,19,5);break;
        }
        c.restore();
    }
    @Override public void setAlpha(int a){ p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f){ p.setColorFilter(f); }
    @Override public int getOpacity(){ return PixelFormat.TRANSLUCENT; }
}
