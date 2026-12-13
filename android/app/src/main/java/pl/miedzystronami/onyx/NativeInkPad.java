package pl.miedzystronami.onyx;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.os.Build;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import com.onyx.android.sdk.pen.TouchHelper;
import com.onyx.android.sdk.pen.RawInputCallback;
import com.onyx.android.sdk.pen.data.TouchPointList;
import com.onyx.android.sdk.data.note.TouchPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import org.json.*;

final class NativeInkPad extends Dialog {
    interface Result { void done(String action, JSONArray strokes); }
    private final Activity activity;
    private final Result result;
    private final ArrayList<ArrayList<P>> strokes=new ArrayList<>();
    private final ArrayList<ArrayList<ArrayList<P>>> undo=new ArrayList<>();
    private final SharedPreferences prefs;
    private final Paper paper;
    private TextView status;
    private Button hardwareButton,penButton,eraseButton;
    private TouchHelper helper;
    private boolean hardware=false, preferHardware=true, erase=false, calibrating=false, done=false;
    private boolean closing=false;
    private float offsetX, offsetY;
    private ArrayList<P> current;
    private long started;
    private int generation=0;
    private final int W=1200,H=1600;
    private static class P {
        final float x,y; final long t;
        P(float x,float y,long t){this.x=x;this.y=y;this.t=t;}
    }
    NativeInkPad(Activity activity,String title,JSONArray existing,Result result) {
        super(activity,android.R.style.Theme_Material_Light_NoActionBar);
        this.activity=activity;this.result=result;
        prefs=activity.getSharedPreferences("ink-pad-calibration",Context.MODE_PRIVATE);
        offsetX=prefs.getFloat("dx",0);offsetY=prefs.getFloat("dy",0);
        preferHardware=prefs.getBoolean("hardware",true);
        read(existing);
        LinearLayout root=new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.rgb(248,244,235));
        TextView heading=new TextView(activity);
        heading.setText(title.isEmpty()?"Kartka odręczna":title);
        heading.setTextSize(22);heading.setTextColor(Color.rgb(48,56,48));
        heading.setPadding(dp(12),dp(8),dp(12),dp(4));heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);root.addView(heading);
        LinearLayout tools=new LinearLayout(activity);
        HorizontalScrollView toolScroll=new HorizontalScrollView(activity);
        toolScroll.setFillViewport(true);toolScroll.addView(tools);
        penButton=button(tools,"Pióro",()->{erase=false;calibrating=false;refreshMode();});
        eraseButton=button(tools,"Gumka",()->{erase=true;calibrating=false;refreshMode();});
        button(tools,"Cofnij",()->{stopHardware();commitCurrent();if(!undo.isEmpty()){strokes.clear();strokes.addAll(undo.remove(undo.size()-1));}paper.render();refreshMode();});
        button(tools,"Wyczyść",()->{stopHardware();commitCurrent();new AlertDialog.Builder(activity).setMessage("Wyczyścić całą kartkę?").setPositiveButton("Wyczyść",(d,w)->{checkpoint();strokes.clear();paper.render();refreshMode();}).setNegativeButton("Anuluj",(d,w)->refreshMode()).setOnCancelListener(d->refreshMode()).show();});
        button(tools,"Kalibruj",()->{stopHardware();commitCurrent();calibrating=true;paper.render();status.setText("Dotknij rysikiem środka krzyżyka. Kalibracja dotyczy trybu zgodności.");});
        button(tools,"Reset kalibracji",()->{offsetX=offsetY=0;prefs.edit().remove("dx").remove("dy").apply();calibrating=false;refreshMode();});
        hardwareButton=button(tools,"Tryb BOOX",()->{preferHardware=!preferHardware;prefs.edit().putBoolean("hardware",preferHardware).apply();calibrating=false;refreshMode();});
        root.addView(toolScroll);
        status=new TextView(activity);status.setTextSize(15);status.setPadding(dp(10),dp(4),dp(10),dp(4));root.addView(status);
        paper=new Paper(activity);
        root.addView(paper,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(activity);
        button(actions,"Wróć",()->finish("keep"));
        button(actions,"Zapisz PNG",()->finish("png"));
        button(actions,"Zamień na tekst",()->finish("convert"));
        root.addView(actions);
        setContentView(root);setCancelable(false);
        getWindow().setLayout(-1,-1);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        setOnDismissListener(d->{closing=true;stopHardware();if(!done){done=true;result.done("keep",json());}});
    }
    private int dp(float v){return Math.round(v*activity.getResources().getDisplayMetrics().density);}
    private Button button(LinearLayout parent,String text,Runnable run){
        Button b=new Button(activity);b.setAllCaps(false);b.setTextSize(16);b.setText(text);b.setMinHeight(dp(44));b.setOnClickListener(v->run.run());parent.addView(b,new LinearLayout.LayoutParams(-2,-2));return b;
    }
    @Override public void show(){super.show();getWindow().setLayout(-1,-1);}
    @Override public void onBackPressed(){finish("keep");}
    void pause(){stopHardware();commitCurrent();}
    void resume(){if(isShowing()&&!closing)paper.post(()->{if(isShowing()&&!closing)refreshMode();});}
    private void read(JSONArray a){if(a==null)return;int n=0;for(int i=0;i<a.length()&&i<5000;i++){JSONArray arr=a.optJSONArray(i);if(arr==null)continue;ArrayList<P> s=new ArrayList<>();for(int j=0;j<arr.length()&&n<150000;j++,n++){JSONObject p=arr.optJSONObject(j);if(p!=null)s.add(new P((float)p.optDouble("x",0),(float)p.optDouble("y",0),p.optLong("t",0)));}if(!s.isEmpty())strokes.add(s);}}
    private JSONArray json(){JSONArray a=new JSONArray();for(ArrayList<P>s:strokes){JSONArray row=new JSONArray();for(P p:s){JSONObject o=new JSONObject();try{o.put("x",p.x);o.put("y",p.y);o.put("t",p.t);}catch(Exception ignored){}row.put(o);}a.put(row);}return a;}
    private void finish(String action){
        if(done||closing)return;
        stopHardware();commitCurrent();
        if((action.equals("png")||action.equals("convert"))&&strokes.isEmpty()){status.setText("Najpierw napisz coś na kartce.");refreshMode();return;}
        done=true;closing=true;JSONArray value=json();dismiss();result.done(action,value);
    }
    private void checkpoint(){undo.add(new ArrayList<>(strokes));if(undo.size()>60)undo.remove(0);}
    private void commitCurrent(){if(current!=null&&!current.isEmpty()){checkpoint();strokes.add(current);}current=null;}
    private float clamp(float x,float max){return Math.max(0,Math.min(max,x));}
    private P point(float x,float y,boolean applyOffset,long t){
        return new P(clamp(x*W/Math.max(1,paper.getWidth())+(applyOffset?offsetX:0),W),clamp(y*H/Math.max(1,paper.getHeight())+(applyOffset?offsetY:0),H),Math.max(0,t));
    }
    private void eraseAt(P p){float radius=36;for(int i=strokes.size()-1;i>=0;i--){ArrayList<P>s=strokes.get(i);boolean hit=false;for(P q:s){if(Math.hypot(q.x-p.x,q.y-p.y)<radius){hit=true;break;}}if(hit)strokes.remove(i);}}
    private void stopHardware(){generation++;hardware=false;TouchHelper h=helper;helper=null;if(h!=null){try{h.setRawDrawingEnabled(false);}catch(Throwable ignored){}try{h.closeRawDrawing();}catch(Throwable ignored){}}}
    private void refreshMode(){
        if(closing||paper.getWidth()<1||paper.getHeight()<1||!paper.getHolder().getSurface().isValid())return;
        stopHardware();commitCurrent();
        penButton.setEnabled(erase);eraseButton.setEnabled(!erase);
        hardwareButton.setText(preferHardware?"BOOX: włączony":"BOOX: wyłączony");
        paper.render();
        if(calibrating){status.setText("Dotknij środka krzyżyka.");return;}
        if(erase){status.setText("Gumka — dotknij linii, aby usunąć kreskę.");return;}
        if(!preferHardware){status.setText("Tryb zgodności Android — pisanie rysikiem.");return;}
        String brand=(Build.MANUFACTURER+" "+Build.BRAND).toLowerCase(java.util.Locale.ROOT);
        if(!brand.contains("onyx")&&!brand.contains("boox")){status.setText("Tryb zgodności Android.");return;}
        try{
            final int epoch=generation;
            helper=TouchHelper.create(paper,new RawInputCallback(){
                private void ui(Runnable r){activity.runOnUiThread(()->{if(!closing&&hardware&&epoch==generation)r.run();});}
                @Override public void onBeginRawDrawing(boolean b,TouchPoint p){final float x=p.getX(),y=p.getY();ui(()->{commitCurrent();started=SystemClock.uptimeMillis();current=new ArrayList<>();current.add(point(x,y,false,0));});}
                @Override public void onRawDrawingTouchPointMoveReceived(TouchPoint p){final float x=p.getX(),y=p.getY();ui(()->{if(current!=null)current.add(point(x,y,false,SystemClock.uptimeMillis()-started));});}
                @Override public void onRawDrawingTouchPointListReceived(TouchPointList points){final ArrayList<P> list=new ArrayList<>();long t=0;for(TouchPoint p:points.getPoints()){list.add(point(p.getX(),p.getY(),false,t));t+=8;}ui(()->{if(!list.isEmpty())current=list;});}
                @Override public void onEndRawDrawing(boolean b,TouchPoint p){final float x=p.getX(),y=p.getY();ui(()->{if(current!=null){if(current.isEmpty())current.add(point(x,y,false,0));commitCurrent();paper.render();}});}
                @Override public void onBeginRawErasing(boolean b,TouchPoint p){}
                @Override public void onEndRawErasing(boolean b,TouchPoint p){}
                @Override public void onRawErasingTouchPointMoveReceived(TouchPoint p){}
                @Override public void onRawErasingTouchPointListReceived(TouchPointList p){}
            });
            Rect limit=new Rect(0,0,paper.getWidth(),paper.getHeight());
            helper.setStrokeWidth(Math.max(2f,paper.getWidth()*5f/W)).setLimitRect(limit,Collections.emptyList()).openRawDrawing();
            helper.setStrokeStyle(TouchHelper.STROKE_STYLE_PENCIL);
            helper.setRawDrawingRenderEnabled(true);hardware=true;helper.setRawDrawingEnabled(true);
            status.setText("Szybkie pisanie BOOX · jeśli ślad nie działa, wyłącz tryb BOOX.");
        }catch(Throwable failure){stopHardware();status.setText("Tryb BOOX niedostępny — działa tryb zgodności Android.");}
    }
    private final class Paper extends SurfaceView implements SurfaceHolder.Callback {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect=new RectF();
        private int pointer=-1;
        private boolean erasing=false;
        Paper(Context c){super(c);getHolder().addCallback(this);setFocusable(true);}
        @Override public void surfaceCreated(SurfaceHolder h){render();post(()->refreshMode());}
        @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int hgt){render();post(()->refreshMode());}
        @Override public void surfaceDestroyed(SurfaceHolder h){stopHardware();}
        void render(){
            if(!getHolder().getSurface().isValid())return;
            Canvas canvas=null;
            try{canvas=getHolder().lockCanvas();if(canvas==null)return;canvas.drawColor(Color.rgb(255,253,250));canvas.save();canvas.scale(canvas.getWidth()/(float)W,canvas.getHeight()/(float)H);
                p.setStyle(Paint.Style.STROKE);p.setColor(Color.rgb(218,222,215));p.setStrokeWidth(1.5f);
                for(int y=64;y<H;y+=64)canvas.drawLine(18,y,W-18,y,p);
                p.setColor(Color.rgb(215,187,175));canvas.drawLine(60,0,60,H,p);
                p.setColor(Color.rgb(40,48,40));p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeWidth(5);
                for(ArrayList<P> s:strokes)drawStroke(canvas,s);
                if(current!=null)drawStroke(canvas,current);
                if(calibrating){p.setColor(Color.BLACK);p.setStrokeWidth(4);canvas.drawLine(W/2-35,H/2,W/2+35,H/2,p);canvas.drawLine(W/2,H/2-35,W/2,H/2+35,p);canvas.drawCircle(W/2,H/2,20,p);}
                canvas.restore();
            }catch(Throwable ignored){}finally{if(canvas!=null)try{getHolder().unlockCanvasAndPost(canvas);}catch(Throwable ignored){}}
        }
        private void drawStroke(Canvas canvas,ArrayList<P> s){if(s.isEmpty())return;if(s.size()==1){P q=s.get(0);canvas.drawPoint(q.x,q.y,p);return;}Path path=new Path();path.moveTo(s.get(0).x,s.get(0).y);for(int i=1;i<s.size();i++){P q=s.get(i);path.lineTo(q.x,q.y);}canvas.drawPath(path,p);}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(hardware)return true;
            int action=e.getActionMasked(),idx=e.getActionIndex();
            if(action==MotionEvent.ACTION_DOWN){
                if(e.getToolType(idx)==MotionEvent.TOOL_TYPE_FINGER)return true;
                requestUnbufferedDispatch(e);pointer=e.getPointerId(idx);
                if(calibrating){P q=point(e.getX(idx),e.getY(idx),false,0);if(Math.abs(W/2-q.x)<W*.1&&Math.abs(H/2-q.y)<H*.1){offsetX=W/2-q.x;offsetY=H/2-q.y;prefs.edit().putFloat("dx",offsetX).putFloat("dy",offsetY).apply();calibrating=false;preferHardware=false;prefs.edit().putBoolean("hardware",false).apply();refreshMode();}else status.setText("Dotknij środka krzyżyka.");pointer=-1;return true;}
                erasing=erase||e.getToolType(idx)==MotionEvent.TOOL_TYPE_ERASER;started=e.getEventTime();P q=point(e.getX(idx),e.getY(idx),true,0);if(erasing){checkpoint();eraseAt(q);}else{current=new ArrayList<>();current.add(q);}render();return true;
            }
            int i=e.findPointerIndex(pointer);if(i<0)return true;
            if(action==MotionEvent.ACTION_MOVE){for(int j=0;j<e.getHistorySize();j++){P q=point(e.getHistoricalX(i,j),e.getHistoricalY(i,j),true,e.getHistoricalEventTime(j)-started);if(erasing)eraseAt(q);else if(current!=null)current.add(q);}P q=point(e.getX(i),e.getY(i),true,e.getEventTime()-started);if(erasing)eraseAt(q);else if(current!=null)current.add(q);render();return true;}
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||(action==MotionEvent.ACTION_POINTER_UP&&e.getPointerId(idx)==pointer)){commitCurrent();pointer=-1;render();}
            return true;
        }
    }
}
