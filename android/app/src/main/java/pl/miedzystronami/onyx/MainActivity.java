package pl.miedzystronami.onyx;

import android.app.Activity;
import android.os.Bundle;
import android.net.Uri;
import android.webkit.*;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.JavaScriptReplyProxy;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.vision.digitalink.recognition.*;
import org.json.*;
import java.util.Collections;

public class MainActivity extends Activity {
    private static final String ORIGIN = "https://appassets.androidplatform.net";
    private WebView web;
    private DigitalInkRecognizer recognizer;
    private boolean busy;
    private NativeInkPad nativePad;
    private byte[] pendingPng;
    private JavaScriptReplyProxy pngReply;
    private String pngId;
    private static final int PNG_REQUEST = 1001;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if(android.os.Build.VERSION.SDK_INT>=30)
                org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Landroid/onyx/","Landroid/view/View;","Landroid/view/Surface;","Landroid/view/SurfaceControl;");
            com.onyx.android.sdk.utils.ResManager.init(getApplication());
            com.onyx.android.sdk.rx.RxBaseAction.init(getApplication());
        }catch(Throwable ignored){}
        web = new WebView(this);
        setContentView(web);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !ORIGIN.equals(request.getUrl().getScheme()+"://"+request.getUrl().getHost());
            }
        });
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "OnyxInk", Collections.singleton(ORIGIN),
                (view, message, origin, mainFrame, reply) -> {
                    if (!mainFrame || !ORIGIN.equals(origin.toString())) return;
                    String raw=message.getData();
                    if (raw==null || raw.length()>4000000) return;
                    recognize(raw, reply);
                });
            WebViewCompat.addWebMessageListener(web, "OnyxPad", Collections.singleton(ORIGIN),
                (view, message, origin, mainFrame, reply) -> {
                    if(!mainFrame||!ORIGIN.equals(origin.toString()))return;
                    String raw=message.getData();
                    if(raw!=null&&raw.length()<8000000)openPad(raw,reply);
                });
            WebViewCompat.addWebMessageListener(web, "OnyxPng", Collections.singleton(ORIGIN),
                (view, message, origin, mainFrame, reply) -> {
                    if (!mainFrame || !ORIGIN.equals(origin.toString())) return;
                    String raw=message.getData();
                    if(raw==null || raw.length()>16000000) return;
                    savePng(raw, reply);
                });
        } else {
            Toast.makeText(this,"Zaktualizuj Android System WebView, aby rozpoznawać pismo.",Toast.LENGTH_LONG).show();
        }
        web.loadUrl(ORIGIN+"/assets/index.html");
    }
    private void send(JavaScriptReplyProxy reply, String id, String type, String value) {
        try {
            JSONObject obj=new JSONObject();
            obj.put("id",id);obj.put("type",type);obj.put("value",value);
            reply.postMessage(obj.toString());
        } catch(Exception ignored) {}
    }
    private void openPad(String raw, JavaScriptReplyProxy reply) {
        String id="";
        try{
            JSONObject request=new JSONObject(raw);id=request.getString("id");
            if(nativePad!=null){send(reply,id,"error","Kartka jest już otwarta.");return;}
            final String requestId=id;
            nativePad=new NativeInkPad(this,request.optString("title","Kartka odręczna"),request.optJSONArray("strokes"),(action,points)->{
                nativePad=null;
                try{JSONObject payload=new JSONObject();payload.put("action",action);payload.put("strokes",points);send(reply,requestId,"result",payload.toString());}
                catch(Exception e){send(reply,requestId,"error","Nie udało się przekazać kartki.");}
            });
            nativePad.show();
        }catch(Throwable e){if(nativePad!=null){try{nativePad.dismiss();}catch(Throwable ignored){}nativePad=null;}send(reply,id,"error","Nie udało się otworzyć szybkiej kartki.");}
    }
    @Override protected void onPause(){if(nativePad!=null)nativePad.pause();super.onPause();}
    @Override protected void onResume(){super.onResume();if(nativePad!=null)nativePad.resume();}
    private void savePng(String raw, JavaScriptReplyProxy reply) {
        String id="";
        try {
            JSONObject obj=new JSONObject(raw);id=obj.getString("id");
            if(pendingPng!=null){send(reply,id,"error","Zapis pliku już trwa.");return;}
            String data=obj.getString("data");
            if(!data.startsWith("data:image/png;base64,"))throw new IllegalArgumentException();
            byte[] bytes=android.util.Base64.decode(data.substring(22),android.util.Base64.DEFAULT);
            if(bytes.length<8 || bytes.length>12000000 || bytes[0]!=(byte)137 || bytes[1]!=80 || bytes[2]!=78 || bytes[3]!=71)throw new IllegalArgumentException();
            pendingPng=bytes;pngReply=reply;pngId=id;
            android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            intent.setType("image/png");
            String name=obj.optString("name","miedzy-stronami.png").replaceAll("[^a-zA-Z0-9._-]","_");
            intent.putExtra(android.content.Intent.EXTRA_TITLE,name);
            startActivityForResult(intent,PNG_REQUEST);
        }catch(Exception e){pendingPng=null;pngReply=null;send(reply,id,"error","Nie udało się otworzyć zapisu PNG.");}
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,android.content.Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=PNG_REQUEST || pendingPng==null)return;
        byte[] bytes=pendingPng;JavaScriptReplyProxy reply=pngReply;String id=pngId;
        pendingPng=null;pngReply=null;pngId=null;
        if(resultCode!=RESULT_OK || data==null || data.getData()==null){send(reply,id,"error","Anulowano zapis PNG.");return;}
        try(java.io.OutputStream out=getContentResolver().openOutputStream(data.getData(),"w")){
            if(out==null)throw new java.io.IOException();
            out.write(bytes);out.flush();
            send(reply,id,"result","Zapisano plik PNG.");
        }catch(Exception e){send(reply,id,"error","Nie udało się zapisać pliku PNG.");}
    }
    private void recognize(String raw, JavaScriptReplyProxy reply) {
        String id="";
        try {
            JSONObject request=new JSONObject(raw);
            id=request.getString("id");
            if(busy){send(reply,id,"error","Rozpoznawanie już trwa.");return;}
            JSONArray strokes=request.getJSONArray("strokes");
            if(strokes.length()==0||strokes.length()>5000)throw new IllegalArgumentException("Nieprawidłowa kartka.");
            Ink.Builder ink=Ink.builder();
            int total=0;long offset=0;
            for(int i=0;i<strokes.length();i++){
                JSONArray points=strokes.getJSONArray(i);
                if(points.length()==0)continue;
                Ink.Stroke.Builder stroke=Ink.Stroke.builder();
                long last=offset;
                for(int j=0;j<points.length();j++){
                    if(++total>150000)throw new IllegalArgumentException("Kartka jest za długa.");
                    JSONObject p=points.getJSONObject(j);
                    float x=(float)p.getDouble("x"), y=(float)p.getDouble("y");
                    last=Math.max(last,offset+Math.max(0,p.optLong("t",0)));
                    stroke.addPoint(Ink.Point.create(x,y,last));
                }
                ink.addStroke(stroke.build());offset=last+50;
            }
            final String requestId=id;
            final Ink data=ink.build();
            DigitalInkRecognitionModelIdentifier identifier=DigitalInkRecognitionModelIdentifier.fromLanguageTag("pl");
            if(identifier==null)throw new IllegalStateException("Brak modelu polskiego.");
            DigitalInkRecognitionModel model=DigitalInkRecognitionModel.builder(identifier).build();
            busy=true;
            send(reply,id,"status","Sprawdzanie modelu polskiego pisma…");
            RemoteModelManager.getInstance().download(model,new DownloadConditions.Builder().build())
                .addOnSuccessListener(unused -> {
                    try {
                        if(recognizer==null)recognizer=DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build());
                        send(reply,requestId,"status","Rozpoznawanie pisma…");
                        recognizer.recognize(data)
                            .addOnSuccessListener(result -> {
                                busy=false;
                                if(result.getCandidates().isEmpty())send(reply,requestId,"error","Nie rozpoznano tekstu.");
                                else send(reply,requestId,"result",result.getCandidates().get(0).getText());
                            }).addOnFailureListener(e -> {busy=false;send(reply,requestId,"error","Nie udało się rozpoznać pisma.");});
                    } catch(Exception e){busy=false;send(reply,requestId,"error","Nie udało się uruchomić modelu.");}
                }).addOnFailureListener(e -> {busy=false;send(reply,requestId,"error","Nie udało się pobrać modelu. Sprawdź internet i wolne miejsce.");});
        } catch(Exception e){busy=false;send(reply,id,"error","Nie udało się odczytać kartki.");}
    }
    @Override protected void onDestroy(){if(nativePad!=null){nativePad.pause();nativePad.dismiss();nativePad=null;}if(recognizer!=null)recognizer.close();if(web!=null)web.destroy();super.onDestroy();}
}
