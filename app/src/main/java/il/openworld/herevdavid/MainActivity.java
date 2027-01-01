package il.openworld.herevdavid;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** The game runs from inside the app; this class gives it a full screen, the microphone, a voice and files. */
public class MainActivity extends Activity {
  private static final String HOST = "appassets.androidplatform.net";
  private static final int ASK = 7, FILE = 8;
  private WebView web;
  private TextToSpeech tts;
  private boolean ttsReady;
  private SpeechRecognizer ear;
  private PermissionRequest waiting;
  private String waitingLang;
  private ValueCallback<Uri[]> picker;
  private long lastBack;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    web = new WebView(this);
    web.setBackgroundColor(0xff000000);
    setContentView(web);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setTextZoom(100);
    final WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
        .setDomain(HOST).addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
    web.addJavascriptInterface(new Bridge(), "HDApp");
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        return assets.shouldInterceptRequest(r.getUrl());
      }
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if (HOST.equals(u.getHost())) return false;
        String k = u.getScheme();
        if ("https".equals(k) || "mailto".equals(k)) open(u);
        return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(final PermissionRequest r) {
        runOnUiThread(() -> grant(r));
      }
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
        if (picker != null) picker.onReceiveValue(null);
        picker = cb;
        try { startActivityForResult(p.createIntent(), FILE); } catch (Exception e) { picker = null; return false; }
        return true;
      }
    });
    tts = new TextToSpeech(this, st -> {
      ttsReady = st == TextToSpeech.SUCCESS;
      if (!ttsReady) return;
      tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
        @Override public void onStart(String id) { js("HDvoice", id, "start"); }
        @Override public void onDone(String id) { if (id.startsWith("f:")) made(id.substring(2), true); else js("HDvoice", id, "end"); }
        @Override public void onError(String id) { if (id.startsWith("f:")) made(id.substring(2), false); else js("HDvoice", id, "error"); }
        @Override public void onStop(String id, boolean interrupted) { if (id.startsWith("f:")) made(id.substring(2), false); else js("HDvoice", id, "end"); }
      });
    });
    web.clearCache(true); // an update must never show yesterday's files
    web.loadUrl("https://" + HOST + "/assets/www/index.html");
  }

  private void open(Uri u) {
    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
  }

  private void grant(PermissionRequest r) {
    if (!HOST.equals(r.getOrigin().getHost())) { r.deny(); return; }
    ArrayList<String> need = new ArrayList<>();
    for (String x : r.getResources()) {
      if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(x) && !has(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO);
      if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(x) && !has(Manifest.permission.CAMERA)) need.add(Manifest.permission.CAMERA);
    }
    if (need.isEmpty()) { r.grant(r.getResources()); return; }
    if (waiting != null) waiting.deny();
    waiting = r;
    requestPermissions(need.toArray(new String[0]), ASK);
  }

  private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

  @Override public void onRequestPermissionsResult(int c, String[] p, int[] g) {
    if (c != ASK) return;
    if (waiting != null) {
      ArrayList<String> ok = new ArrayList<>();
      for (String x : waiting.getResources()) {
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(x) && has(Manifest.permission.RECORD_AUDIO)) ok.add(x);
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(x) && has(Manifest.permission.CAMERA)) ok.add(x);
      }
      if (ok.isEmpty()) waiting.deny(); else waiting.grant(ok.toArray(new String[0]));
      waiting = null;
    }
    if (waitingLang != null) {
      String l = waitingLang;
      waitingLang = null;
      if (has(Manifest.permission.RECORD_AUDIO)) listen(l); else js("HDear", "error", "not-allowed");
    }
  }

  @Override protected void onActivityResult(int c, int r, Intent d) {
    super.onActivityResult(c, r, d);
    if (c == FILE && picker != null) {
      picker.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r, d));
      picker = null;
    }
  }

  /** calls window[fn](...args) with every argument passed as a quoted string */
  private java.io.File clip(String id) { return new java.io.File(getCacheDir(), "say_" + id.replaceAll("[^A-Za-z0-9]", "") + ".wav"); }

  /** a line that the phone spoke into a file goes to the game as sound, and the file is removed */
  private void made(String id, boolean ok) {
    java.io.File f = clip(id);
    String out = "";
    if (ok && f.length() > 44 && f.length() < 12000000) {
      byte[] raw = new byte[(int) f.length()];
      try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
        in.readFully(raw);
        out = Base64.encodeToString(raw, Base64.NO_WRAP);
      } catch (Exception e) { out = ""; }
    }
    f.delete();
    js("HDwav", id, out);
  }

  private java.util.List<android.speech.tts.Voice> hebrew() {
    java.util.List<android.speech.tts.Voice> l = new ArrayList<>();
    try {
      for (android.speech.tts.Voice v : tts.getVoices()) {
        String g = v.getLocale().getLanguage();
        boolean missing = v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
        if (!missing && (g.equals("iw") || g.equals("he") || g.equals("heb"))) l.add(v);
      }
    } catch (Exception ignored) { }
    return l;
  }

  private void js(String fn, String... a) {
    StringBuilder q = new StringBuilder("window." + fn + "&&window." + fn + "(");
    for (int i = 0; i < a.length; i++) q.append(i > 0 ? "," : "").append(JSONObject.quote(a[i]));
    final String code = q.append(")").toString();
    runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
  }

  private void listen(String lang) {
    if (!SpeechRecognizer.isRecognitionAvailable(this)) { js("HDear", "error", "service-not-allowed"); return; }
    if (ear != null) ear.destroy();
    ear = SpeechRecognizer.createSpeechRecognizer(this);
    ear.setRecognitionListener(new RecognitionListener() {
      @Override public void onReadyForSpeech(Bundle b) { js("HDear", "start", ""); }
      @Override public void onBeginningOfSpeech() { }
      @Override public void onRmsChanged(float v) { }
      @Override public void onBufferReceived(byte[] b) { }
      @Override public void onEndOfSpeech() { }
      @Override public void onEvent(int t, Bundle b) { }
      @Override public void onPartialResults(Bundle b) { send("partial", b); }
      @Override public void onResults(Bundle b) { send("final", b); js("HDear", "end", ""); }
      @Override public void onError(int e) {
        js("HDear", "error", e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? "not-allowed"
            : e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ? "network" : "no-speech");
        js("HDear", "end", "");
      }
      private void send(String k, Bundle b) {
        ArrayList<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (l != null && !l.isEmpty() && !l.get(0).isEmpty()) js("HDear", k, new JSONArray(l).toString());
      }
    });
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
    i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
    i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4);
    ear.startListening(i);
  }

  public class Bridge {
    @JavascriptInterface public void listenStart(final String lang) {
      runOnUiThread(() -> {
        if (has(Manifest.permission.RECORD_AUDIO)) { listen(lang); return; }
        waitingLang = lang;
        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK);
      });
    }
    @JavascriptInterface public void listenStop(final boolean drop) {
      runOnUiThread(() -> { if (ear != null) { if (drop) { ear.cancel(); js("HDear", "end", ""); } else ear.stopListening(); } });
    }
    @JavascriptInterface public void say(String id, String text, String lang, float rate, float pitch, float vol) {
      if (!ttsReady) { js("HDvoice", id, "error"); return; }
      tts.setLanguage(Locale.forLanguageTag(lang));
      tts.setSpeechRate(rate);
      tts.setPitch(pitch);
      Bundle p = new Bundle();
      p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, vol);
      if (tts.speak(text, TextToSpeech.QUEUE_ADD, p, id) != TextToSpeech.SUCCESS) js("HDvoice", id, "error");
    }
    /** the names of the Hebrew voices on this phone */
    @JavascriptInterface public String voices() {
      org.json.JSONArray a = new org.json.JSONArray();
      if (ttsReady) for (android.speech.tts.Voice v : hebrew()) a.put(v.getName());
      return a.toString();
    }
    /** the same line as say(), but returned to the game as sound */
    @JavascriptInterface public void make(String id, String text, float rate, float pitch, String voice) {
      if (!ttsReady) { js("HDwav", id, ""); return; }
      try {
        tts.setLanguage(Locale.forLanguageTag("he-IL"));
        for (android.speech.tts.Voice v : hebrew()) if (v.getName().equals(voice)) { tts.setVoice(v); break; }
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        if (tts.synthesizeToFile(text, new Bundle(), clip(id), "f:" + id) != TextToSpeech.SUCCESS) js("HDwav", id, "");
      } catch (Exception e) { js("HDwav", id, ""); }
    }
    @JavascriptInterface public void hush() { if (ttsReady) tts.stop(); }
    /** saves a picture, a clip or a backup that the player made into the phone's Downloads folder */
    @JavascriptInterface public void save(String name, String mime, String data, boolean share) {
      try {
        byte[] raw = Base64.decode(data, Base64.DEFAULT);
        String safe = name.replaceAll("[^\\w.\\- ]", "_");
        Uri u;
        if (Build.VERSION.SDK_INT >= 29) {
          ContentValues v = new ContentValues();
          v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
          v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
          v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
          u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
          try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(raw); }
          if (share) {
            final Intent i = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> startActivity(Intent.createChooser(i, "שיתוף")));
          } else note("נשמר בתיקיית ההורדות");
        } else {
          java.io.File f = new java.io.File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), safe);
          try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(raw); }
          note("נשמר בתיקיית המשחק");
        }
      } catch (Exception e) { note("השמירה לא הצליחה"); }
    }
    private void note(final String t) { runOnUiThread(() -> Toast.makeText(MainActivity.this, t, Toast.LENGTH_SHORT).show()); }
  }

  @Override public void onWindowFocusChanged(boolean f) {
    super.onWindowFocusChanged(f);
    if (f) web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
  }

  @Override public void onBackPressed() {
    long n = System.currentTimeMillis();
    if (n - lastBack < 2500) { finish(); return; }
    lastBack = n;
    js("HDback");
    Toast.makeText(this, "לחיצה נוספת יוצאת מהמשחק", Toast.LENGTH_SHORT).show();
  }

  @Override protected void onPause() { super.onPause(); js("HDaway"); web.onPause(); if (ttsReady) tts.stop(); }
  @Override protected void onResume() { super.onResume(); web.onResume(); }
  @Override protected void onDestroy() {
    if (ear != null) ear.destroy();
    if (tts != null) tts.shutdown();
    if (web != null) { web.destroy(); web = null; }
    super.onDestroy();
  }
}
