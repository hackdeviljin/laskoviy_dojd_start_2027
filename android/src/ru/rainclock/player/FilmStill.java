package ru.rainclock.player;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** An unmodified full-width frame of the dinner scene at 06:42. */
final class FilmStill extends View {
    private final Bitmap frame;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF target=new RectF();
    private Shader top,bottom,edges;
    private float from,to;
    FilmStill(Context context){
        super(context);
        frame=BitmapFactory.decodeResource(getResources(),R.drawable.table);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        float density=getResources().getDisplayMetrics().density;
        float textHeight=32*density+Math.min(86*density,Math.min(h*.27f,w/4f))+Math.max(0,(h-285*density)/2f);
        float ratio=Math.min((float)w/frame.getWidth(),(h-textHeight+6*density)/frame.getHeight());
        if(ratio<=0)return;
        float fw=frame.getWidth()*ratio,fh=frame.getHeight()*ratio;
        from=h-fh;to=h;
        target.set((w-fw)/2,from,(w+fw)/2,to);
        top=new LinearGradient(0,from,0,from+.215f*fh,Screen.INK,0x00141116,Shader.TileMode.CLAMP);
        bottom=new LinearGradient(0,h-.19f*fh,0,h,0x00141116,Screen.INK,Shader.TileMode.CLAMP);
        edges=new LinearGradient(target.left,0,target.right,0,
           new int[]{Screen.INK,0x00141116,0x00141116,Screen.INK},new float[]{0,.10f,.90f,1}, Shader.TileMode.CLAMP);
    }
    @Override protected void onDraw(Canvas c){
        c.drawColor(Screen.INK);
        if(top==null)return;
        p.setShader(null);c.drawBitmap(frame,null,target,p);
        p.setShader(edges);c.drawRect(0,from,getWidth(),to,p);
        p.setShader(top);c.drawRect(0,from,getWidth(),to,p);
        p.setShader(bottom);c.drawRect(0,from,getWidth(),to,p);
    }
}
