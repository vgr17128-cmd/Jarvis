package com.jarvis.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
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
    private String pendingPhone, pendingMsg, pendingName;
    private boolean torchOn;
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
        if (localCommand(q)) return;
        busy = true;
        final String question = q;
        ex.execute(() -> {
            String ans;
            try {
                ans = call(question);
            } catch (Exception e) {
                String m = e.getMessage();
                if (m == null || !m.startsWith("कोड")) m = "इंटरनेट या चाबी जाँच लीजिए।";
                ans = "माफ़ कीजिए बॉस, जवाब नहीं ला पाया। " + m;
            }
            final String a = ans;
            h.post(() -> say(a));
        });
    }


    // ---------- फ़ोन कंट्रोल ----------
    private boolean has(String q, String... w) {
        for (String x : w) if (q.contains(x)) return true;
        return false;
    }

    private boolean localCommand(String raw) {
        String q = raw.toLowerCase(Locale.ROOT).trim();

        // व्हाट्सऐप मैसेज की पुष्टि का इंतज़ार
        if (pendingPhone != null) {
            if (has(q, "हाँ", "हां", "भेज", "yes", "ठीक", "कर दो", "कर दीजिए")) {
                String ph = pendingPhone, msg = pendingMsg;
                pendingPhone = null; pendingMsg = null;
                if (JarvisAccess.inst == null) {
                    say("पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए, तभी मैं भेजें बटन दबा पाऊँगा");
                    return true;
                }
                try {
                    JarvisAccess.armSend();
                    Intent i = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://wa.me/" + ph + "?text=" + Uri.encode(msg)));
                    i.setPackage("com.whatsapp");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    say("भेज रहा हूँ");
                } catch (Exception e) {
                    say("व्हाट्सऐप नहीं खुल पाया");
                }
                return true;
            }
            pendingPhone = null; pendingMsg = null;
            say("ठीक है, मैसेज रद्द कर दिया");
            return true;
        }

        if (has(q, "होम स्क्रीन", "होम पर जाओ", "होम जाओ")) {
            say(JarvisAccess.home() ? "ठीक है" : "पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            return true;
        }
        if (has(q, "पीछे जाओ", "वापस जाओ", "बैक")) {
            say(JarvisAccess.back() ? "ठीक है" : "पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            return true;
        }
        if (has(q, "टॉर्च", "torch", "फ्लैशलाइट", "flashlight")) {
            try {
                CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                boolean off = has(q, "बंद", "ऑफ", "off");
                torchOn = !off;
                cm.setTorchMode(cm.getCameraIdList()[0], torchOn);
                say(torchOn ? "टॉर्च चालू" : "टॉर्च बंद");
            } catch (Exception e) {
                say("टॉर्च नहीं चल पाई");
            }
            return true;
        }

        // व्हाट्सऐप: "<नंबर> को व्हाट्सऐप पर मैसेज भेजो <मैसेज>"
        if (has(q, "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप", "whatsapp") && has(q, "मैसेज", "संदेश", "message")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d[\\d ]{8,13}\\d)").matcher(q.replace("-", ""));
            if (!m.find()) {
                say("बॉस, मैसेज भेजने के लिए नंबर बोलिए, जैसे: नौ एक दो तीन... की जगह अंकों में नंबर बोलकर, फिर मैसेज");
                return true;
            }
            String num = m.group(1).replace(" ", "");
            if (num.length() == 10) num = "91" + num;
            String msg = raw.substring(Math.min(raw.length(), raw.toLowerCase(Locale.ROOT).indexOf(m.group(1)) + m.group(1).length()))
                    .replaceAll("(?i)(को|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|व्हाट्सअप|whatsapp|पर|मैसेज|संदेश|message|भेजो|भेजना|भेज दो|लिखो)", " ")
                    .replaceAll("\\s+", " ").trim();
            if (msg.isEmpty()) {
                say("मैसेज में क्या लिखना है, यह भी साथ में बोलिए");
                return true;
            }
            pendingPhone = num; pendingMsg = msg;
            awaiting = true;
            say("इस नंबर पर यह मैसेज भेजूँ: " + msg + "। भेज दूँ? हाँ या ना बोलिए");
            return true;
        }

        // ऐप खोलना: "<नाम> खोलो"
        if (has(q, "खोलो", "खोल दो", "चालू करो", "open", "चलाओ")) {
            String name = q.replaceAll("(खोलो|खोल दो|चालू करो|open|चलाओ|ऐप|एप|app)", " ").replaceAll("\\s+", " ").trim();
            if (!name.isEmpty() && openApp(name)) return true;
        }
        return false;
    }

    private boolean openApp(String name) {
        String[][] alias = {
            {"यूट्यूब", "youtube", "com.google.android.youtube"},
            {"व्हाट्सएप", "com.whatsapp"}, {"व्हाट्सऐप", "com.whatsapp"}, {"whatsapp", "com.whatsapp"},
            {"क्रोम", "chrome", "com.android.chrome"},
            {"जीमेल", "gmail", "com.google.android.gm"},
            {"मैप", "maps", "com.google.android.apps.maps"},
            {"कैमरा", "camera", ""},
            {"सेटिंग", "settings", "com.android.settings"},
            {"फोनपे", "phonepe", "com.phonepe.app"},
            {"गूगल पे", "gpay", "com.google.android.apps.nbu.paisa.user"},
            {"इंस्टाग्राम", "instagram", "com.instagram.android"},
            {"फेसबुक", "facebook", "com.facebook.katana"},
            {"टेलीग्राम", "telegram", "org.telegram.messenger"},
        };
        PackageManager pm = getPackageManager();
        try {
            for (String[] a : alias) {
                for (int i = 0; i < a.length - 1; i++) {
                    if (name.contains(a[i])) {
                        String pkg = a[a.length - 1];
                        Intent it = pkg.isEmpty() ? new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                                                  : pm.getLaunchIntentForPackage(pkg);
                        if (it != null) {
                            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(it);
                            say("खोल रहा हूँ");
                            return true;
                        }
                    }
                }
            }
            // बाकी ऐप: नाम से ढूँढना
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                String label = pm.getApplicationLabel(ai).toString().toLowerCase(Locale.ROOT);
                if (label.equals(name) || (name.length() > 2 && label.contains(name))) {
                    Intent it = pm.getLaunchIntentForPackage(ai.packageName);
                    if (it != null) {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(it);
                        say("खोल रहा हूँ");
                        return true;
                    }
                }
            }
        } catch (Exception e) { }
        return false;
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

    // अगर कभी मॉडल का नाम बदलना पड़े तो सिर्फ़ यही एक लाइन बदलनी है
    private static final String MODEL = "gemini-2.5-flash";

    private JSONObject turn(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private String call(String q) throws Exception {
        String key = getSharedPreferences("j", 0).getString("key", "").trim();
        hist.put(turn("user", q));
        JSONObject sys = new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text",
                "तुम जार्विस हो, आयरन मैन वाला असिस्टेंट। हिंदी में, बोलने लायक 2-3 छोटे वाक्यों में जवाब दो। कोई मार्कडाउन, सूची या इमोजी नहीं।")));
        JSONObject body = new JSONObject()
                .put("systemInstruction", sys)
                .put("contents", hist);
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(40000);
        c.setDoOutput(true);
        c.setRequestProperty("content-type", "application/json");
        c.setRequestProperty("x-goog-api-key", key);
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
            throw new Exception("कोड " + code);
        }
        StringBuilder sb = new StringBuilder();
        try {
            JSONArray parts = new JSONObject(raw).getJSONArray("candidates")
                    .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            for (int i = 0; i < parts.length(); i++) sb.append(parts.getJSONObject(i).optString("text", ""));
        } catch (Exception e) {
            // खाली या रोका हुआ जवाब
        }
        String a = sb.toString().trim();
        if (a.isEmpty()) {
            hist.remove(hist.length() - 1);
            throw new Exception("कोड 0, जवाब खाली आया");
        }
        hist.put(turn("model", a));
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
