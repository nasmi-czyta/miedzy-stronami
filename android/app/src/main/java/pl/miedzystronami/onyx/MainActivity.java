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
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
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
    @Override protected void onDestroy(){if(recognizer!=null)recognizer.close();if(web!=null)web.destroy();super.onDestroy();}
}
