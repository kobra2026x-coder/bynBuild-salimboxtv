package com.streambox.iptv;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import android.content.Intent;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.graphics.Color;
import android.view.Gravity;
import android.view.WindowManager;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import org.json.JSONObject;
import org.json.JSONArray;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.text.*;

public class MainActivity extends Activity {
  private WebView web;
  private ValueCallback<Uri[]> fileCallback;
  private View customView;
  private WebChromeClient.CustomViewCallback customViewCallback;
  private FrameLayout fullscreenContainer;
  private FrameLayout rootLayout;
  private PlayerView nativePlayerView;
  private ExoPlayer nativePlayer;
  private TextView nativeCloseButton;
  private static final int FILE_PICKER = 2048;
  // IPTV catalogs can be large. Keep a generous but finite safety cap.
  private static final int MAX_RESPONSE_BYTES = 64 * 1024 * 1024;
  private ExecutorService networkExecutor;
  private final LinkedHashMap<String, CacheEntry> getCache = new LinkedHashMap<String, CacheEntry>(80, 0.75f, true) {
    @Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) { return size() > 64; }
  };
  private long lastRequestAt = 0;
  private static class CacheEntry { final String json; final long expires; CacheEntry(String j, long e) { json=j; expires=e; } }
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    networkExecutor = Executors.newSingleThreadExecutor();
    web = new WebView(this);
    web.setFocusable(true); web.setFocusableInTouchMode(true);
    fullscreenContainer = new FrameLayout(this);
    rootLayout = new FrameLayout(this);
    rootLayout.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    WebSettings ws = web.getSettings();
    ws.setJavaScriptEnabled(true); ws.setDomStorageEnabled(true);
    ws.setAllowFileAccess(true); ws.setAllowContentAccess(true);
    ws.setMediaPlaybackRequiresUserGesture(false);
    ws.setDefaultTextEncodingName("UTF-8");
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onShowCustomView(View view, CustomViewCallback callback) {
        if (customView != null) { callback.onCustomViewHidden(); return; }
        customView = view; customViewCallback = callback;
        fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fullscreenContainer.setBackgroundColor(android.graphics.Color.BLACK);
        addContentView(fullscreenContainer, new ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setVisibility(View.GONE);
        getWindow().getDecorView().setSystemUiVisibility(
          View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
          View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
      }
      @Override public void onHideCustomView() {
        if (customView == null) return;
        fullscreenContainer.removeView(customView);
        fullscreenContainer.removeAllViews();
        if (fullscreenContainer.getParent() instanceof ViewGroup) ((ViewGroup)fullscreenContainer.getParent()).removeView(fullscreenContainer);
        customView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        if (customViewCallback != null) { customViewCallback.onCustomViewHidden(); customViewCallback = null; }
      }
      @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
        if (fileCallback != null) fileCallback.onReceiveValue(null);
        fileCallback = callback;
        Intent intent = params.createIntent();
        try { startActivityForResult(intent, FILE_PICKER); return true; }
        catch (Exception e) { if (fileCallback != null) fileCallback.onReceiveValue(null); fileCallback = null; return false; }
      }
    });
    web.setWebViewClient(new WebViewClient() {
      @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
        if (request.isForMainFrame()) android.util.Log.e("StreamBox", "Page load error: " + error.getDescription());
      }
    });
    web.addJavascriptInterface(new NativeNetwork(), "StreamBoxNative");
    setContentView(rootLayout);
    web.loadUrl("file:///android_asset/index.html");
  }

  private void startNativePlayback(String mediaUrl, String title) {
    try {
      stopNativePlayback();
      DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
          .setUserAgent("StreamBoxAndroid/1.2 (Android)")
          .setAllowCrossProtocolRedirects(true)
          .setConnectTimeoutMs(15000)
          .setReadTimeoutMs(25000);
      nativePlayer = new ExoPlayer.Builder(this)
          .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(httpFactory))
          .build();
      nativePlayerView = new PlayerView(this);
      nativePlayerView.setPlayer(nativePlayer);
      nativePlayerView.setUseController(true);
      nativePlayerView.setControllerAutoShow(true);
      nativePlayerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
      nativePlayerView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
      nativePlayerView.setBackgroundColor(Color.BLACK);
      FrameLayout.LayoutParams playerParams = new FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
      rootLayout.addView(nativePlayerView, playerParams);

      nativeCloseButton = new TextView(this);
      nativeCloseButton.setText("✕  إغلاق");
      nativeCloseButton.setTextColor(Color.WHITE);
      nativeCloseButton.setTextSize(15);
      nativeCloseButton.setGravity(Gravity.CENTER);
      nativeCloseButton.setPadding(24, 14, 24, 14);
      nativeCloseButton.setBackgroundColor(0xCC202020);
      FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
          Gravity.TOP | Gravity.END);
      closeParams.setMargins(12, 18, 12, 0);
      rootLayout.addView(nativeCloseButton, closeParams);
      nativeCloseButton.setOnClickListener(v -> stopNativePlayback());

      nativePlayer.addListener(new Player.Listener() {
        @Override public void onPlayerError(PlaybackException error) {
          android.util.Log.e("StreamBox", "Media3 playback error", error);
          runOnUiThread(() -> android.widget.Toast.makeText(MainActivity.this,
              "تعذر تشغيل هذا البث: " + error.getErrorCodeName(), android.widget.Toast.LENGTH_LONG).show());
        }
      });
      Uri parsedUri = Uri.parse(mediaUrl);
      String lowerPath = (parsedUri.getPath() == null ? mediaUrl : parsedUri.getPath()).toLowerCase(Locale.ROOT);
      MediaItem.Builder mediaBuilder = new MediaItem.Builder().setUri(parsedUri).setMediaId(title);
      if ("rtsp".equalsIgnoreCase(parsedUri.getScheme())) {
        // RTSP is handled by Media3's dedicated RTSP module.
      } else if (lowerPath.endsWith(".m3u8") || lowerPath.endsWith(".m3u")) {
        mediaBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
      } else if (lowerPath.endsWith(".mpd")) {
        mediaBuilder.setMimeType(MimeTypes.APPLICATION_MPD);
      }
      MediaItem item = mediaBuilder.build();
      nativePlayer.setMediaItem(item);
      nativePlayer.prepare();
      nativePlayer.play();
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
      getWindow().getDecorView().setSystemUiVisibility(
          View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
          View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    } catch (Exception e) {
      android.util.Log.e("StreamBox", "Unable to start native player", e);
      stopNativePlayback();
      android.widget.Toast.makeText(this, "تعذر تهيئة مشغّل الفيديو", android.widget.Toast.LENGTH_LONG).show();
    }
  }

  private void stopNativePlayback() {
    if (nativePlayer != null) { nativePlayer.release(); nativePlayer = null; }
    if (nativePlayerView != null) { rootLayout.removeView(nativePlayerView); nativePlayerView = null; }
    if (nativeCloseButton != null) { rootLayout.removeView(nativeCloseButton); nativeCloseButton = null; }
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
  }

  @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    if (requestCode == FILE_PICKER) {
      if (fileCallback != null) {
        Uri[] result = (resultCode == RESULT_OK && data != null && data.getData() != null)
          ? new Uri[]{data.getData()} : null;
        fileCallback.onReceiveValue(result);
        fileCallback = null;
      }
      return;
    }
    super.onActivityResult(requestCode, resultCode, data);
  }

  public class NativeNetwork {
    @JavascriptInterface
    public boolean playMedia(String mediaUrl, String title) {
      if (mediaUrl == null || mediaUrl.trim().isEmpty()) return false;
      runOnUiThread(() -> startNativePlayback(mediaUrl.trim(), title == null ? "StreamBox" : title));
      return true;
    }

    @JavascriptInterface
    public void stopMedia() { runOnUiThread(() -> stopNativePlayback()); }

    @JavascriptInterface
    public void requestAsync(String url, String method, String headersJson, String body, String callbackId) {
      if (networkExecutor == null || networkExecutor.isShutdown()) return;
      networkExecutor.execute(() -> {
        String result = performRequest(url, method, headersJson, body);
        final String id = JSONObject.quote(callbackId == null ? "" : callbackId);
        // Avoid WebView's practical per-call JavaScript payload limits.
        final int chunkSize = 128 * 1024;
        for (int offset = 0; offset < result.length(); offset += chunkSize) {
          final String chunk = result.substring(offset, Math.min(result.length(), offset + chunkSize));
          final boolean last = offset + chunkSize >= result.length();
          final String payload = JSONObject.quote(chunk);
          runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript(
              "window.__streamBoxNativeChunk && window.__streamBoxNativeChunk(" + id + "," + payload + "," + last + ")", null);
          });
        }
        if (result.isEmpty()) runOnUiThread(() -> {
          if (web != null) web.evaluateJavascript("window.__streamBoxNativeChunk && window.__streamBoxNativeChunk(" + id + ",\"\",true)", null);
        });
      });
    }

    private String performRequest(String url, String method, String headersJson, String body) {
      String verb = (method == null || method.trim().isEmpty()) ? "GET" : method.toUpperCase(Locale.ROOT);
      String cacheKey = verb + " " + url + " " + (headersJson == null ? "{}" : headersJson);
      synchronized (getCache) {
        CacheEntry cached = getCache.get(cacheKey);
        if ("GET".equals(verb) && cached != null && cached.expires > System.currentTimeMillis()) return cached.json;
      }
      HttpURLConnection c = null;
      try {
        URL u = new URL(url);
        if (!"http".equalsIgnoreCase(u.getProtocol()) && !"https".equalsIgnoreCase(u.getProtocol())) throw new Exception("Only HTTP and HTTPS URLs are supported");
        // Serialize requests and apply a small minimum interval to avoid accidental request bursts.
        long wait = 350L - (System.currentTimeMillis() - lastRequestAt);
        if (wait > 0) Thread.sleep(wait);
        lastRequestAt = System.currentTimeMillis();
        c = (HttpURLConnection)u.openConnection();
        c.setRequestMethod(verb);
        c.setConnectTimeout(15000); c.setReadTimeout(25000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "StreamBoxAndroid/1.1");
        c.setRequestProperty("Accept", "*/*");
        JSONObject hs = new JSONObject(headersJson == null ? "{}" : headersJson);
        Iterator<String> it = hs.keys();
        while (it.hasNext()) { String k=it.next(); if (!"host".equalsIgnoreCase(k) && !"content-length".equalsIgnoreCase(k)) c.setRequestProperty(k, hs.optString(k)); }
        if (body != null && !body.isEmpty() && !"GET".equals(verb) && !"HEAD".equals(verb)) {
          c.setDoOutput(true); byte[] bytes=body.getBytes("UTF-8"); c.setFixedLengthStreamingMode(bytes.length);
          try (OutputStream os=c.getOutputStream()) { os.write(bytes); }
        }
        int status = c.getResponseCode();
        if (status == 429 && "GET".equals(verb)) {
          long delay = retryDelayMillis(c.getHeaderField("Retry-After"));
          c.disconnect(); c=null;
          if (delay > 0 && delay <= 30000) {
            Thread.sleep(delay);
            return performRequestNoRetry(url, verb, headersJson, body);
          }
        }
        InputStream is = (status >= 400) ? c.getErrorStream() : c.getInputStream();
        String responseBody = readLimited(is, MAX_RESPONSE_BYTES);
        JSONObject result = makeResponse(status, c.getResponseMessage(), responseBody, c.getHeaderFields());
        String json = result.toString();
        if (status == 200 && "GET".equals(verb)) synchronized (getCache) { getCache.put(cacheKey, new CacheEntry(json, System.currentTimeMillis()+10000)); }
        return json;
      } catch (Exception e) { return errorJson(e); }
      finally { if (c != null) c.disconnect(); }
    }

    private String performRequestNoRetry(String url, String method, String headersJson, String body) {
      HttpURLConnection c=null;
      try {
        c=(HttpURLConnection)new URL(url).openConnection(); c.setRequestMethod(method); c.setConnectTimeout(15000); c.setReadTimeout(25000);
        c.setInstanceFollowRedirects(true); c.setRequestProperty("User-Agent", "StreamBoxAndroid/1.1");
        JSONObject hs=new JSONObject(headersJson == null ? "{}" : headersJson); Iterator<String> it=hs.keys();
        while(it.hasNext()){String k=it.next(); if(!"host".equalsIgnoreCase(k)&&!"content-length".equalsIgnoreCase(k))c.setRequestProperty(k,hs.optString(k));}
        int status=c.getResponseCode(); InputStream is=(status>=400)?c.getErrorStream():c.getInputStream();
        return makeResponse(status,c.getResponseMessage(),readLimited(is,MAX_RESPONSE_BYTES),c.getHeaderFields()).toString();
      } catch(Exception e){return errorJson(e);} finally{if(c!=null)c.disconnect();}
    }

    private long retryDelayMillis(String value) {
      if (value == null) return 0;
      try { return Math.max(0, Long.parseLong(value.trim()) * 1000L); } catch(Exception ignored) {}
      try { java.text.SimpleDateFormat f=new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US); return Math.max(0, f.parse(value).getTime()-System.currentTimeMillis()); } catch(Exception ignored) { return 0; }
    }
    private String readLimited(InputStream is, int max) throws Exception {
      if (is == null) return "";
      ByteArrayOutputStream out = new ByteArrayOutputStream(32 * 1024);
      byte[] buffer = new byte[32 * 1024];
      long total = 0;
      try (InputStream in = new BufferedInputStream(is)) {
        int n;
        while ((n = in.read(buffer)) != -1) {
          total += n;
          if (total > max) throw new IOException("Response exceeds safe 64 MB limit; split the playlist or load a smaller catalog");
          out.write(buffer, 0, n);
        }
      }
      return out.toString("UTF-8");
    }
    private JSONObject makeResponse(int status,String statusText,String body,Map<String,List<String>> fields)throws Exception{
      JSONObject r=new JSONObject();r.put("status",status);r.put("statusText",statusText==null?"":statusText);r.put("body",body);
      JSONObject h=new JSONObject();if(fields!=null)for(Map.Entry<String,List<String>> e:fields.entrySet())if(e.getKey()!=null&&e.getValue()!=null&&!e.getValue().isEmpty())h.put(e.getKey(),e.getValue().get(0));r.put("headers",h);return r;
    }
    private String errorJson(Exception e){try{JSONObject x=new JSONObject();x.put("error",e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage()));return x.toString();}catch(Exception ignored){return "{\"error\":\"Network error\"}";}}
  }

  @Override protected void onDestroy() {
    if (customView != null) { if (customViewCallback != null) customViewCallback.onCustomViewHidden(); customView = null; }
    if (fileCallback != null) { fileCallback.onReceiveValue(null); fileCallback=null; }
    if (web != null) { web.stopLoading(); web.loadUrl("about:blank"); web.removeJavascriptInterface("StreamBoxNative"); web.destroy(); web=null; }
    stopNativePlayback();
    if (networkExecutor != null) networkExecutor.shutdownNow();
    super.onDestroy();
  }

  @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
    if (keyCode == KeyEvent.KEYCODE_BACK && nativePlayerView != null) { stopNativePlayback(); return true; }
    if (keyCode == KeyEvent.KEYCODE_BACK && customView != null) { if (web != null) web.evaluateJavascript("document.exitFullscreen && document.exitFullscreen()", null); onHideFullscreenFallback(); return true; }
    if (keyCode == KeyEvent.KEYCODE_BACK && web.canGoBack()) { web.goBack(); return true; }
    return super.onKeyDown(keyCode,event);
  }

  private void onHideFullscreenFallback() {
    if (customView == null) return;
    fullscreenContainer.removeView(customView);
    fullscreenContainer.removeAllViews();
    if (fullscreenContainer.getParent() instanceof ViewGroup) ((ViewGroup)fullscreenContainer.getParent()).removeView(fullscreenContainer);
    customView = null;
    web.setVisibility(View.VISIBLE);
    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    if (customViewCallback != null) { customViewCallback.onCustomViewHidden(); customViewCallback = null; }
  }
  @Override public void onBackPressed() { if (nativePlayerView != null) { stopNativePlayback(); return; } if (customView != null) { onHideFullscreenFallback(); return; } if(web!=null && web.canGoBack()) web.goBack(); else super.onBackPressed(); }
}
