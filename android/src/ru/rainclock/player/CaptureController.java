package ru.rainclock.player;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.Build;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import static android.Manifest.permission.*;

/** A recording always requires a fresh, explicit tap, even with remembered permissions. */
final class CaptureController {
    private static final int ACCESS=4210;
    private static final int M=ViewGroup.LayoutParams.MATCH_PARENT, W=ViewGroup.LayoutParams.WRAP_CONTENT;
    private final MainActivity a;
    private final Screen s;
    private MovieRecording session;
    private boolean resumed, pending, allowed, mic, saving;
    private Dialog sheet;

    CaptureController(MainActivity a,Screen s){this.a=a;this.s=s;}
    void resume(){resumed=true;beginIfReady();}
    void pause(){resumed=false;stop();}
    void cancelPending(){
        pending=allowed=false;
        if(sheet!=null)sheet.dismiss();
    }

    private TextView text(String value,int sp,int color){
        TextView t=new TextView(a);
        t.setText(value);t.setTextColor(color);t.setTextSize(sp);
        t.setLineSpacing(s.dp(2),1);return t;
    }
    private GradientDrawable rounded(int color){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);
        bg.setCornerRadius(s.dp(21));return bg;
    }
    private void toast(String message){
        Toast.makeText(a.getApplicationContext(),message,Toast.LENGTH_LONG).show();
    }
    void prompt(){
        if(!a.canRecord()||session!=null||pending||sheet!=null)return;
        if(saving){toast("Сохраняем предыдущую запись…");return;}
        Dialog dialog=new Dialog(a);
        sheet=dialog;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(a);
        LinearLayout content=new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(s.dp(22),s.dp(20),s.dp(22),s.dp(15));
        content.setBackground(rounded(0xff211b20));
        scroll.addView(content,new ScrollView.LayoutParams(M,W));
        TextView title=text("Запись с камерой",22,Screen.PAPER);
        title.setTypeface(Typeface.create("serif",Typeface.BOLD));
        content.addView(title,M,W);
        boolean front=a.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT);
        String view=front?"вы в кадре":"видео с задней камеры";
        TextView body=text("Сверху будут мультфильм и часы, снизу — "+view+". Кнопка «Стоп» завершит только запись.",15,Screen.PAPER);
        body.setPadding(0,s.dp(10),0,s.dp(12));content.addView(body,M,W);
        CheckBox option=new CheckBox(a);
        option.setText("Добавить звук с микрофона");
        option.setTextSize(15);option.setTextColor(Screen.ICE);
        option.setButtonTintList(ColorStateList.valueOf(Screen.ICE));
        option.setMinHeight(s.dp(46));
        content.addView(option,M,W);
        TextView audio=text("Звук мультфильма запишется в любом случае.",13,Screen.MUTED);
        option.setOnCheckedChangeListener((v,checked)->audio.setText(checked?
            "Для записи голоса без эха подключите наушники.":"Звук мультфильма запишется в любом случае."));
        content.addView(audio,M,W);
        TextView note=text("Один MP4 в галерее  ·  около 30 МБ/мин\nПри сворачивании запись завершится.",13,Screen.MUTED);
        note.setPadding(0,s.dp(14),0,s.dp(18));content.addView(note,M,W);
        TextView yes=text("Начать запись",17,Screen.INK);
        yes.setGravity(Gravity.CENTER);yes.setTypeface(Typeface.create("sans-serif-medium",0));
        yes.setBackground(rounded(Screen.GOLD));yes.setFocusable(true);
        yes.setOnClickListener(v->{dialog.dismiss();request(option.isChecked());});
        content.addView(yes,M,s.dp(52));
        TextView no=text("Отмена",15,Screen.ICE);
        no.setGravity(Gravity.CENTER);no.setFocusable(true);
        no.setOnClickListener(v->dialog.dismiss());content.addView(no,M,s.dp(48));
        dialog.setContentView(scroll);
        dialog.setOnDismissListener(d->{if(sheet==d)sheet=null;});
        dialog.setCanceledOnTouchOutside(true);
        Window window=dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.64f);
        dialog.show();
        int width=Math.min(s.dp(410),a.getResources().getDisplayMetrics().widthPixels-s.dp(28));
        window.setLayout(width,W);
    }

    private boolean has(String name){return a.checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED;}
    private void request(boolean withMic){
        if(!resumed||!a.canRecord())return;
        mic=withMic;pending=true;
        ArrayList<String> need=new ArrayList<>();
        if(!has(CAMERA))need.add(CAMERA);
        if(mic&&!has(RECORD_AUDIO))need.add(RECORD_AUDIO);
        if(Build.VERSION.SDK_INT<29&&!has(WRITE_EXTERNAL_STORAGE))need.add(WRITE_EXTERNAL_STORAGE);
        if(need.isEmpty())permissions(ACCESS);
        else a.requestPermissions(need.toArray(new String[0]),ACCESS);
    }
    void permissions(int code){
        if(code!=ACCESS||!pending)return;
        if(!has(CAMERA) || (Build.VERSION.SDK_INT<29&&!has(WRITE_EXTERNAL_STORAGE))){
            pending=false;
            toast(!has(CAMERA)?"Для записи разрешите доступ к камере в настройках приложения.":
                "Для сохранения видео нужен доступ к хранилищу.");
            return;
        }
        if(mic&&!has(RECORD_AUDIO)){mic=false;toast("Микрофон выключен. Запишется звук мультфильма.");}
        allowed=true;beginIfReady();
    }
    private void beginIfReady(){
        if(!resumed||!pending||!allowed)return;
        pending=allowed=false;
        if(!a.canRecord()||a.isFinishing()||a.isDestroyed())return;
        session=new MovieRecording(a,s,this,mic);
        session.open();
    }
    void stop(){
        if(session==null)return;
        MovieRecording current=session;session=null;saving=true;
        current.close();
    }
    void switchCamera(){if(resumed && session!=null)session.switchCamera();}
    void saved(Uri uri,String reason){
        saving=false;
        if(uri!=null)toast((reason.isEmpty()?"Запись сохранена":reason)+"\nГалерея → Ласковый дождь 2027");
        else if(!reason.isEmpty())toast(reason);
    }
}
