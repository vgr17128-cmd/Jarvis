package com.jarvis.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class JarvisService extends Service {

    private static final String[] WAKE = {"जार्विस", "जारविस", "जर्विस", "जार्वीस", "जारवीस", "jarvis"};

    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private Intent recIntent;
    private boolean ttsReady, awaiting, busy, running;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final JSONArray hist = new JSONArray();

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        NotificationChannel c = new NotificationChannel("j", "Jarvis", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
        Notification n = new Notification.Builder(this, "j")
                .setContentTitle("जार्विस चालू है")
                .setContentText("“जार्विस” बोलकर सवाल पूछिए")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(1, n);
        }

        recIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);

        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) {}
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {}
            public void onPartialResults(Bundle b) {}
            public void onEvent(int t, Bundle b) {}
            public void onError(int e) {
                if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { stopSelf(); return; }
                h.postDelayed(JarvisService.this::listen,
                        e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ? 1500 : 400);
            }
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty()) {
                    h.postDelayed(JarvisService.this::listen, 300);
                    return;
                }
                handle(r.get(0));
            }
        });

        tts = new TextToSpeech(this, st -> {
            if (st == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("hi", "IN"));
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    public void onStart(String id) {}
                    public void onDone(String id) { busy = false; h.post(JarvisService.this::listen); }
                    public void onError(String id) { busy = false; h.post(JarvisService.this::listen); }
                });
                ttsReady = true;
                say("जार्विस तैयार है");
            } else {
                h.post(this::listen);
            }
        });
    }

    private void listen() {
        if (!running || busy) return;
        try {
            sr.cancel();
            sr.startListening(recIntent);
        } catch (Exception e) {
            h.postDelayed(this::listen, 1000);
        }
    }

    private void handle(String t) {
        String low = t.toLowerCase(Locale.ROOT);
        String q = null;
        boolean woke = false;
        for (String w : WAKE) {
            int i = low.indexOf(w);
            if (i >= 0) {
                woke = true;
                q = (t.substring(0, i) + " " + t.substring(i + w.length())).trim();
                break;
            }
        }
        if (!woke && awaiting) { q = t; woke = true; }
        if (!woke) { h.postDelayed(this::listen, 200); return; }
        if (q == null || q.isEmpty()) {
            awaiting = true;
            say("जी बॉस, बोलिए");
            return;
        }
        awaiting = false;
        busy = true;
        final String question = q;
        ex.execute(() -> {
            String ans;
            try {
                ans = call(question);
            } catch (Exception e) {
                ans = "माफ़ कीजिए बॉस, जवाब नहीं ला पाया। इंटरनेट या चाबी जाँच लीजिए।";
            }
            final String a = ans;
            h.post(() -> say(a));
        });
    }

    private void say(String text) {
        busy = true;
        if (ttsReady) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u");
        } else {
            busy = false;
            h.post(this::listen);
        }
    }

    private String call(String q) throws Exception {
        String key = getSharedPreferences("j", 0).getString("key", "");
        hist.put(new JSONObject().put("role", "user").put("content", q));
        JSONObject body = new JSONObject()
                .put("model", "claude-haiku-5-5")
                .put("max_tokens", 300)
                .put("system", "तुम जार्विस हो, आयरन मैन वाला असिस्टेंट। हिंदी में, बोलने लायक 2-3 छोटे वाक्यों में जवाब दो। कोई मार्कडाउन, सूची या इमोजी नहीं।")
                .put("messages", hist);
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.anthropic.com/v1/messages").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestProperty("content-type", "application/json");
        c.setRequestProperty("x-api-key", key);
        c.setRequestProperty("anthropic-version", "2023-06-01");
        c.getOutputStream().write(body.toString().getBytes("UTF-8"));
        int code = c.getResponseCode();
        InputStream is = code < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        String raw = bo.toString("UTF-8");
        if (code >= 400) {
            hist.remove(hist.length() - 1);
            throw new Exception(raw);
        }
        String a = new JSONObject(raw).getJSONArray("content").getJSONObject(0).getString("text");
        hist.put(new JSONObject().put("role", "assistant").put("content", a));
        while (hist.length() > 8) { hist.remove(0); hist.remove(0); }
        return a;
    }

    @Override
    public int onStartCommand(Intent i, int f, int id) { return START_STICKY; }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        running = false;
        try { sr.destroy(); } catch (Exception e) {}
        try { tts.shutdown(); } catch (Exception e) {}
        ex.shutdownNow();
        super.onDestroy();
    }
}
