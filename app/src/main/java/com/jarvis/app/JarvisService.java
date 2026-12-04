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

    private static final String[] WAKE = {"कमांडो", "कमान्डो", "कमाण्डो", "कमांडोज", "कमांडों", "कमांडू", "commando"};

    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private Intent recIntent;
    private boolean ttsReady, awaiting, busy, running;
    private String pendingPhone, pendingMsg, pendingName;
    private String pendingCall;
    private String pendingPower;
    private boolean convMode;
    private long followUntil;
    private final java.util.List<android.speech.tts.Voice> voices = new ArrayList<>();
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
                .setContentTitle("कमांडो चालू है")
                .setContentText("“कमांडो” बोलकर सवाल पूछिए")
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
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName())
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L);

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
                long d = e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ? 1200
                        : (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) ? 100 : 600;
                h.postDelayed(JarvisService.this::listen, d);
            }
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty()) {
                    h.postDelayed(JarvisService.this::listen, 100);
                    return;
                }
                // पाँचों अनुमानों में से वो चुनो जिसमें जगाने वाला नाम हो
                String pick = r.get(0);
                for (String c : r) {
                    if (stripWake(c) != null) { pick = c; break; }
                }
                handle(pick);
            }
        });

        tts = new TextToSpeech(this, st -> {
            if (st == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("hi", "IN"));
                loadVoices();
                applyVoice();
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    public void onStart(String id) {}
                    public void onDone(String id) { busy = false; h.post(JarvisService.this::listen); }
                    public void onError(String id) { busy = false; h.post(JarvisService.this::listen); }
                });
                ttsReady = true;
                say("कमांडो तैयार है");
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

    // जगाने वाला नाम ढूँढता है। मिले तो बाकी वाक्य लौटाता है, न मिले तो null
    private String stripWake(String t) {
        String low = t.toLowerCase(Locale.ROOT);
        for (String w : WAKE) {
            int i = low.indexOf(w);
            if (i >= 0) return (t.substring(0, i) + " " + t.substring(i + w.length())).trim();
        }
        String[] tok = t.split("\\s+");
        for (int i = 0; i < tok.length; i++) {
            if (skel(tok[i]).equals("kmnd")) {
                StringBuilder sb = new StringBuilder();
                for (int j = 0; j < tok.length; j++) {
                    if (j != i) sb.append(tok[j]).append(' ');
                }
                return sb.toString().trim();
            }
        }
        return null;
    }

    private android.media.ToneGenerator tg;

    // छोटी बीप: "मैंने सुन लिया"
    private void beep() {
        try {
            if (tg == null) tg = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70);
            tg.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 120);
        } catch (Exception e) {
        }
    }

    private void handle(String t) {
        String q = stripWake(t);
        boolean woke = q != null;
        if (!woke && (awaiting || convMode || System.currentTimeMillis() < followUntil)) { q = t; woke = true; }
        if (!woke) { h.postDelayed(this::listen, 50); return; }
        beep();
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
            h.post(() -> {
                followUntil = System.currentTimeMillis() + 25000L + a.length() * 90L;
                say(a);
            });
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
        // कॉल लगाने की पुष्टि का इंतज़ार
        if (pendingCall != null) {
            String num = pendingCall;
            pendingCall = null;
            if (has(q, "हाँ", "हां", "लगाओ", "yes", "ठीक", "कर दो", "कर दीजिए")) {
                placeCall(num);
            } else {
                say("ठीक है, कॉल रद्द कर दिया");
            }
            return true;
        }

        // एयरप्लेन मोड चालू करने की पुष्टि का इंतज़ार
        if (pendingTogIdx >= 0) {
            int ti = pendingTogIdx;
            Boolean tw = pendingTogWant;
            pendingTogIdx = -1;
            if (has(q, "हाँ", "हां", "yes", "कर दो", "कर दीजिए")) runToggle(ti, tw);
            else say("ठीक है, रहने दिया");
            return true;
        }

        // फ़ोन बंद / रीस्टार्ट की पुष्टि का इंतज़ार
        if (pendingPower != null) {
            boolean off = pendingPower.equals("off");
            pendingPower = null;
            if (has(q, "हाँ", "हां", "yes", "कर दो", "कर दीजिए")) {
                if (JarvisAccess.inst == null) {
                    say("पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
                } else {
                    JarvisAccess.powerFail = () -> h.post(() ->
                            say("बॉस, पावर मेन्यू खोल दिया है, बटन आप दबा दीजिए"));
                    if (JarvisAccess.power(off)) {
                        say(off ? "ठीक है बॉस, फ़ोन बंद कर रहा हूँ" : "ठीक है बॉस, फ़ोन रीस्टार्ट कर रहा हूँ");
                    } else {
                        say("पावर मेन्यू नहीं खुल पाया");
                    }
                }
            } else {
                say("ठीक है, रहने दिया");
            }
            return true;
        }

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

        // किसने बनाया
        if (has(q, "किसने बनाया", "किसने बनाई", "किसने बनाये", "कौन बनाया", "बनाने वाला", "निर्माता", "क्रिएटर",
                "who made you", "who created you", "who built you", "who is your creator")) {
            say("मुझे रविंद्र सर जी ने बनाया है।");
            return true;
        }

        // रोकना / बातचीत बंद
        if (has(q, "चुप", "शांत हो", "बस करो", "बात बंद", "बातचीत बंद", "चैट बंद", "अलविदा", "stop")) {
            boolean was = convMode;
            convMode = false;
            followUntil = 0;
            if (was) {
                say("ठीक है बॉस, जब चाहिए कमांडो बोलिएगा");
            } else {
                try { tts.stop(); } catch (Exception e) { }
                h.post(this::listen);
            }
            return true;
        }

        // बातचीत मोड: "मुझसे बात करो", "चैट मोड"
        if (has(q, "बात", "बातचीत", "चैट", "गपशप")
                && strip(q, "बात", "बातचीत", "करो", "करते", "हैं", "चलो", "जरा", "ज़रा", "मुझसे", "से", "अब", "शुरू",
                        "करें", "चैट", "मोड", "थोड़ी", "थोड़ा", "देर", "आओ", "हम", "दोस्त", "यार", "बॉस", "जी", "गपशप",
                        "कर", "लो", "चालू", "का", "में", "साथ", "मेरे").isEmpty()) {
            convMode = true;
            say("ठीक है बॉस, अब कमांडो बोले बिना सीधा बात कीजिए। रोकना हो तो बोलिए, बात बंद");
            return true;
        }

        // वॉल्यूम
        if (has(q, "वॉल्यूम", "volume") || (has(q, "आवाज", "आवाज़")
                && has(q, "बढ़ा", "बढा", "घटा", "कम करो", "कम कर", "ज्यादा", "ज़्यादा", "म्यूट", "mute", "फुल", "तेज करो", "तेज़ करो", "धीमी करो"))) {
            try {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
                int now = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                int step = Math.max(1, max / 5);
                int target;
                if (has(q, "म्यूट", "mute", "साइलेंट")) target = 0;
                else if (has(q, "फुल", "full", "अधिकतम")) target = max;
                else if (has(q, "घटा", "कम", "धीमी", "धीमा")) target = Math.max(0, now - step);
                else target = Math.min(max, now + step);
                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, android.media.AudioManager.FLAG_SHOW_UI);
                say("ठीक है");
            } catch (Exception e) {
                say("वॉल्यूम नहीं बदल पाया");
            }
            return true;
        }

        // गाना या वीडियो: रोको, अगला, पिछला
        boolean musicWord = has(q, "गाना", "गाने", "गीत", "म्यूजिक", "संगीत", "वीडियो", "song", "music", "video");
        int mkey = 0;
        if (musicWord && has(q, "रोको", "रोक दो", "पॉज", "पौज", "pause", "बंद करो", "बंद कर दो")) mkey = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE;
        else if (musicWord && has(q, "अगला", "next")) mkey = android.view.KeyEvent.KEYCODE_MEDIA_NEXT;
        else if (musicWord && has(q, "पिछला", "previous")) mkey = android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        if (mkey != 0) {
            try {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, mkey));
                am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, mkey));
                say("ठीक है");
            } catch (Exception e) {
                say("ये नहीं हो पाया");
            }
            return true;
        }

        // नोटिफिकेशन, क्विक सेटिंग, स्क्रीनशॉट, लॉक
        if (has(q, "नोटिफिकेशन", "नोटिफ़िकेशन", "notification") && has(q, "खोल", "दिखा", "देख", "नीचे", "पैनल")) {
            say(JarvisAccess.notifications() ? "नोटिफिकेशन खोल दिए" : "पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            return true;
        }
        if (has(q, "क्विक सेटिंग", "कंट्रोल सेंटर", "क्विक पैनल")) {
            say(JarvisAccess.quickSettings() ? "क्विक सेटिंग खोल दी" : "पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            return true;
        }
        if (has(q, "स्क्रीनशॉट", "स्क्रीन शॉट", "screenshot")) {
            say(JarvisAccess.screenshot() ? "स्क्रीनशॉट ले रहा हूँ" : "स्क्रीनशॉट नहीं ले पाया");
            return true;
        }
        if (has(q, "फोन लॉक", "फ़ोन लॉक", "स्क्रीन लॉक", "लॉक करो", "स्क्रीन बंद")) {
            if (!JarvisAccess.lockScreen()) say("स्क्रीन लॉक नहीं हो पाई");
            return true;
        }

        // स्क्रॉल और स्वाइप
        boolean scrollWord = has(q, "स्क्रॉल", "स्क्रोल", "scroll");
        boolean swipeWord = has(q, "स्वाइप", "swipe");
        if (scrollWord || swipeWord) {
            String dir = null;
            if (swipeWord && has(q, "बाएं", "बाएँ", "लेफ्ट", "left")) dir = "left";
            else if (swipeWord && has(q, "दाएं", "दाएँ", "राइट", "right")) dir = "right";
            else if (has(q, "ऊपर") || java.util.Arrays.asList(q.split("\\s+")).contains("अप")
                    || java.util.Arrays.asList(q.split("\\s+")).contains("up")) dir = "down";
            else dir = "up";
            say(JarvisAccess.swipe(dir) ? "ठीक है" : "पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            return true;
        }

        // एंटर दबाना
        if (has(q, "एंटर", "enter") && has(q, "दबाओ", "दबा", "करो", "press")) {
            say(JarvisAccess.pressEnter() ? "ठीक है" : "एंटर नहीं दब पाया");
            return true;
        }

        // टाइप करना: "टाइप करो नमस्ते"
        if (has(q, "टाइप करो", "टाइप कर", "टाइप कीजिए", "टाइप करें")) {
            String rl2 = raw.toLowerCase(Locale.ROOT);
            int ti = rl2.indexOf("टाइप");
            String rest = ti >= 0 ? raw.substring(Math.min(raw.length(), ti + 4)).trim() : "";
            String[] tk = rest.split("\\s+");
            int k = 0;
            while (k < tk.length && (tk[k].equals("करो") || tk[k].equals("कर") || tk[k].equals("दो")
                    || tk[k].equals("कीजिए") || tk[k].equals("करें") || tk[k].isEmpty())) k++;
            StringBuilder sb = new StringBuilder();
            for (int m = k; m < tk.length; m++) sb.append(tk[m]).append(' ');
            String text = sb.toString().trim();
            if (!text.isEmpty()) {
                say(JarvisAccess.typeText(text) ? "लिख दिया" : "बॉस, कोई लिखने की जगह चुनी हुई नहीं है, पहले उस डिब्बे पर टैप कीजिए");
                return true;
            }
        }

        // स्क्रीन पर किसी बटन या नाम को दबाना: "सर्च पर क्लिक करो"
        if (has(q, "क्लिक", "click", "टैप", "tap", "दबाओ", "दबा दो")) {
            final String nm = strip(q, "पर", "को", "क्लिक", "click", "टैप", "tap", "दबाओ", "दबा", "दो", "करो", "कर", "बटन",
                    "button", "ऑप्शन", "जरा", "ज़रा", "जी", "प्लीज", "please", "में", "वाले", "वाला", "ऐप", "स्क्रीन");
            final String ns = skel(nm);
            if (!nm.isEmpty()) {
                boolean ok = JarvisAccess.clickMatching(txt -> {
                    String lt = txt.toLowerCase(Locale.ROOT).trim();
                    if (lt.equals(nm) || (nm.length() > 2 && lt.contains(nm) && lt.length() <= 60)) return true;
                    if (lt.length() > 40 || ns.length() < 2) return false;
                    String ts = skel(lt);
                    return ts.equals(ns) || (ns.length() >= 3 && ts.contains(ns));
                });
                say(ok ? "ठीक है, दबा दिया" : "बॉस, स्क्रीन पर " + nm + " नहीं दिखा");
                return true;
            }
        }

        // आवाज़ वापस सामान्य
        if (has(q, "आवाज", "आवाज़") && has(q, "सामान्य", "नॉर्मल", "normal", "रीसेट")) {
            getSharedPreferences("j", 0).edit().remove("pitch").remove("rate").apply();
            applyVoice();
            say("ठीक है बॉस, आवाज़ सामान्य कर दी");
            return true;
        }

        // आवाज़ बदलना
        if (has(q, "आवाज", "आवाज़", "वॉइस", "voice") && has(q, "बदल", "चेंज", "change", "दूसरी", "नई")) {
            if (voices.size() < 2) {
                say("बॉस, इस फ़ोन में दूसरी हिंदी आवाज़ नहीं मिली। गूगल टेक्स्ट टू स्पीच की सेटिंग में और आवाज़ें डाउनलोड हो सकती हैं");
                return true;
            }
            android.content.SharedPreferences sp = getSharedPreferences("j", 0);
            String cur = sp.getString("voice", "");
            int idx = -1;
            for (int i = 0; i < voices.size(); i++) if (voices.get(i).getName().equals(cur)) idx = i;
            android.speech.tts.Voice nv = voices.get((idx + 1) % voices.size());
            sp.edit().putString("voice", nv.getName()).apply();
            try { tts.setVoice(nv); } catch (Exception e) { }
            say("ये आवाज़ नंबर " + (((idx + 1) % voices.size()) + 1) + " है, कैसी लगी बॉस?");
            return true;
        }

        // आवाज़ भारी या पतली, तेज़ या धीमी
        boolean tone = has(q, "आवाज", "आवाज़") && has(q, "भारी", "गहरी", "पतली");
        boolean pace = has(q, "तेज बोलो", "तेज़ बोलो", "जल्दी बोलो", "धीरे बोलो", "धीमे बोलो", "आराम से बोलो");
        if (tone || pace) {
            android.content.SharedPreferences sp = getSharedPreferences("j", 0);
            float pitch = sp.getFloat("pitch", 1.0f);
            float rate = sp.getFloat("rate", 1.0f);
            if (tone) {
                if (has(q, "भारी", "गहरी")) pitch = Math.max(0.5f, pitch - 0.1f);
                else pitch = Math.min(1.5f, pitch + 0.1f);
            } else {
                if (has(q, "तेज बोलो", "तेज़ बोलो", "जल्दी बोलो")) rate = Math.min(1.6f, rate + 0.15f);
                else rate = Math.max(0.6f, rate - 0.15f);
            }
            sp.edit().putFloat("pitch", pitch).putFloat("rate", rate).apply();
            try { tts.setPitch(pitch); tts.setSpeechRate(rate); } catch (Exception e) { }
            say("अब कैसी लग रही है मेरी आवाज़?");
            return true;
        }

        // व्हाट्सऐप: "<नंबर या नाम> को व्हाट्सऐप पर मैसेज भेजो <मैसेज>"
        if (has(q, "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप", "whatsapp") && has(q, "मैसेज", "संदेश", "message")) {
            String r = raw.trim();
            String rl = r.toLowerCase(Locale.ROOT);
            String num = null, msg = null, who = null;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d[\\d ]{8,13}\\d)").matcher(rl.replace("-", ""));
            if (m.find()) {
                num = normNum(m.group(1));
                who = "इस नंबर";
                int at = rl.replace("-", "").indexOf(m.group(1));
                msg = r.replace("-", "").substring(Math.min(r.replace("-", "").length(), at + m.group(1).length()))
                        .replaceAll("(?i)(को|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|व्हाट्सअप|whatsapp|पर|मैसेज|संदेश|message|भेजो|भेजना|भेज दो|लिखो)", " ")
                        .replaceAll("\\s+", " ").trim();
            } else {
                int ko = rl.indexOf(" को ");
                int sendIdx = -1;
                String sendW = "";
                for (String w : new String[]{"भेजो", "भेजना", "भेज दो", "भेजिए", "लिखो"}) {
                    int i = rl.indexOf(w);
                    if (i >= 0 && (sendIdx < 0 || i < sendIdx)) { sendIdx = i; sendW = w; }
                }
                if (ko > 0 && sendIdx > ko) {
                    who = strip(r.substring(0, ko), "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप", "whatsapp", "पर", "में", "से");
                    msg = r.substring(sendIdx + sendW.length()).trim();
                    if (msg.startsWith("कि ")) msg = msg.substring(3).trim();
                    String f = findNumber(who);
                    if ("NOPERM".equals(f)) {
                        say("नाम से भेजने के लिए ऐप को कॉन्टैक्ट की अनुमति दीजिए, या दस अंक का नंबर बोलिए");
                        return true;
                    }
                    if (f == null) {
                        say("बॉस, कॉन्टैक्ट में " + who + " नहीं मिला");
                        return true;
                    }
                    num = normNum(f);
                    who = lastMatch;
                }
            }
            if (num == null) {
                say("बॉस, किसे भेजना है, नाम या दस अंक का नंबर बोलिए, फिर मैसेज");
                return true;
            }
            if (msg == null || msg.isEmpty()) {
                say("मैसेज में क्या लिखना है, यह भी साथ में बोलिए");
                return true;
            }
            pendingPhone = num; pendingMsg = msg;
            awaiting = true;
            say(who + " को यह मैसेज भेजूँ: " + msg + "। भेज दूँ? हाँ या ना बोलिए");
            return true;
        }

        // फ़ोन उठाना / काटना / लगाना
        boolean callWord = has(q, "फोन", "फ़ोन", "कॉल", "call", "कोल");
        if (callWord && has(q, "उठाओ", "उठा लो", "उठाइए", "रिसीव", "receive", "पिक अप", "अटेंड")) {
            try {
                android.telecom.TelecomManager tm = (android.telecom.TelecomManager) getSystemService(TELECOM_SERVICE);
                if (Build.VERSION.SDK_INT >= 26) {
                    tm.acceptRingingCall();
                    say("कॉल उठा रहा हूँ");
                } else {
                    say("इस फ़ोन में मैं कॉल नहीं उठा सकता");
                }
            } catch (SecurityException e) {
                say("पहले ऐप को फ़ोन की अनुमति दीजिए");
            } catch (Exception e) {
                say("कॉल नहीं उठ पाई");
            }
            return true;
        }
        if (callWord && has(q, "काटो", "काट दो", "कट करो", "कट कर दो", "रिजेक्ट", "reject", "डिस्कनेक्ट")) {
            try {
                android.telecom.TelecomManager tm = (android.telecom.TelecomManager) getSystemService(TELECOM_SERVICE);
                if (Build.VERSION.SDK_INT >= 28 && tm.endCall()) {
                    say("कॉल काट दी");
                } else {
                    say("कॉल नहीं कट पाई");
                }
            } catch (SecurityException e) {
                say("पहले ऐप को फ़ोन की अनुमति दीजिए");
            } catch (Exception e) {
                say("कॉल नहीं कट पाई");
            }
            return true;
        }
        if ((callWord || has(q, "डायल", "dial") || has(q, "से बात")) && has(q, "लगाओ", "लगा दो", "लगाइए", "करो", "कर दो", "मिलाओ", "बात करा", "डायल", "dial")) {
            String who = strip(q, "को", "फोन", "फ़ोन", "कॉल", "call", "कोल", "लगाओ", "लगा", "दो", "लगाइए", "करो", "कर", "मिलाओ",
                    "डायल", "dial", "जरा", "ज़रा", "जी", "से", "बात", "करा", "कराओ", "पर", "एक");
            String num = null, label = who;
            java.util.regex.Matcher dm = java.util.regex.Pattern.compile("(\\d[\\d ]{8,13}\\d)").matcher(q.replace("-", ""));
            if (dm.find()) {
                num = normNum(dm.group(1));
                label = "इस नंबर";
            } else if (!who.isEmpty()) {
                String f = findNumber(who);
                if ("NOPERM".equals(f)) {
                    say("नाम से फ़ोन लगाने के लिए ऐप को कॉन्टैक्ट की अनुमति दीजिए, या दस अंक का नंबर बोलिए");
                    return true;
                }
                if (f == null) {
                    say("बॉस, कॉन्टैक्ट में " + who + " नहीं मिला");
                    return true;
                }
                num = normNum(f);
                label = lastMatch;
            }
            if (num != null) {
                pendingCall = num;
                awaiting = true;
                say(label + " को फ़ोन लगाऊँ? हाँ या ना बोलिए");
                return true;
            }
        }

        // रिंगर: वाइब्रेट या सामान्य
        if (has(q, "वाइब्रेट", "वाईब्रेट", "कंपन", "vibrate") && has(q, "मोड", "करो", "चालू", "कर दो")) {
            try {
                ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).setRingerMode(android.media.AudioManager.RINGER_MODE_VIBRATE);
                say("वाइब्रेट मोड लगा दिया");
            } catch (Exception e) {
                say("वाइब्रेट मोड नहीं लग पाया");
            }
            return true;
        }
        if (has(q, "रिंगर", "रिंग मोड", "नॉर्मल मोड", "सामान्य मोड", "घंटी चालू")) {
            try {
                ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).setRingerMode(android.media.AudioManager.RINGER_MODE_NORMAL);
                say("रिंगर चालू कर दिया");
            } catch (Exception e) {
                say("रिंगर नहीं बदल पाया");
            }
            return true;
        }

        // फ़ोन के स्विच: हॉटस्पॉट, वाईफाई, ब्लूटूथ, डेटा वगैरह (क्विक सेटिंग के बटन दबाकर)
        java.util.List<String> tokens = java.util.Arrays.asList(q.split("\\s+"));
        boolean onW = has(q, "चालू", "ऑन", "शुरू", "एनेबल", "enable", "खोल") || tokens.contains("on");
        boolean offW = has(q, "बंद", "ऑफ", "डिसेबल", "disable", "हटा") || tokens.contains("off");
        boolean flipW = has(q, "बदलो", "पलटो", "टॉगल", "toggle");
        if (onW || offW || flipW) {
            for (int ti = 0; ti < TOGGLES.length; ti++) {
                boolean hit = false;
                for (String w : TOGGLES[ti][1].split(",")) {
                    if (q.contains(w)) { hit = true; break; }
                }
                if (!hit) continue;
                Boolean want = flipW ? null : ((offW && !onW) ? Boolean.FALSE : Boolean.TRUE);
                if (TOGGLES[ti][3].equals("airplane") && Boolean.TRUE.equals(want)) {
                    pendingTogIdx = ti;
                    pendingTogWant = want;
                    awaiting = true;
                    say("बॉस, एयरप्लेन मोड चालू होने पर इंटरनेट बंद हो जाएगा और मैं जवाब नहीं ला पाऊँगा। फिर भी चालू कर दूँ? हाँ या ना बोलिए");
                } else {
                    runToggle(ti, want);
                }
                return true;
            }
        }

        // फ़ोन रीस्टार्ट / बंद
        boolean restartWord = has(q, "रीस्टार्ट", "रिस्टार्ट", "restart", "रीबूट", "reboot");
        boolean offWord = has(q, "शटडाउन", "शट डाउन", "शटर डाउन", "शट-डाउन", "shutdown", "shut down", "स्विच ऑफ",
                "पावर ऑफ", "switch off", "power off")
                || (has(q, "फोन", "फ़ोन", "मोबाइल", "मोबाईल") && has(q, "बंद कर", "बंद कीजिए", "ऑफ कर"));
        if (restartWord || offWord) {
            pendingPower = restartWord ? "restart" : "off";
            awaiting = true;
            say(restartWord
                    ? "बॉस, फ़ोन रीस्टार्ट कर दूँ? हाँ या ना बोलिए"
                    : "बॉस, फ़ोन पूरा बंद कर दूँ? बंद होने के बाद मैं उसे दोबारा चालू नहीं कर पाऊँगा। हाँ या ना बोलिए");
            return true;
        }

        // गाना / वीडियो: "<नाम> गाना चलाओ" -> यूट्यूब सर्च
        if (has(q, "चलाओ", "बजाओ", "लगाओ", "सुनाओ", "चला दो", "बजा दो", "play")
                && has(q, "गाना", "गाने", "गीत", "song", "यूट्यूब", "youtube", "वीडियो", "video")) {
            String s = strip(q, "यूट्यूब", "youtube", "पर", "गाना", "गाने", "गीत", "song", "वीडियो", "video",
                    "चलाओ", "बजाओ", "लगाओ", "सुनाओ", "चला", "बजा", "दो", "play", "प्ले", "करो", "कर", "मेरे", "लिए", "जरा", "ज़रा", "जी", "एक", "मुझे");
            if (!s.isEmpty()) {
                try {
                    Intent it = new Intent(Intent.ACTION_SEARCH);
                    it.setPackage("com.google.android.youtube");
                    it.putExtra("query", s);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(it);
                } catch (Exception e1) {
                    try {
                        Intent it = new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(s)));
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(it);
                    } catch (Exception e2) {
                        say("यूट्यूब नहीं खुल पाया");
                        return true;
                    }
                }
                say("यूट्यूब पर खोज रहा हूँ: " + s);
                return true;
            }
        }

        // ऐप खोलना: "<नाम> खोलो / खोलने / ओपन करो"
        if (has(q, "खोल", "ओपन", "open", "चालू करो")) {
            String name = strip(q, "खोलो", "खोल", "खोलने", "खोलना", "खोलिए", "दो", "दीजिए", "चालू", "करो", "कर", "करना",
                    "open", "ओपन", "ऐप", "एप", "app", "जरा", "ज़रा", "जी", "प्लीज", "please", "के", "लिए", "को", "मुझे");
            if (!name.isEmpty()) {
                if (openApp(name)) return true;
                if (name.split("\\s+").length <= 2) {
                    say("बॉस, " + name + " नाम की ऐप मुझे नहीं मिली");
                    return true;
                }
            }
        }
        return false;
    }

    private String normNum(String n) {
        String d = n.replaceAll("[^0-9]", "");
        if (d.length() == 10) d = "91" + d;
        else if (d.length() == 11 && d.startsWith("0")) d = "91" + d.substring(1);
        return d;
    }

    private String lastMatch = "";

    // अक्षर को उसकी "आवाज़ वाली क्लास" में बदलता है (हिंदी और अंग्रेज़ी दोनों के लिए); स्वर छोड़ देता है
    private char cls(char ch) {
        if ("kqxc\u0915\u0916\u0958\u0959".indexOf(ch) >= 0) return 'k';
        if ("g\u0917\u0918\u095a".indexOf(ch) >= 0) return 'g';
        if ("C\u091a\u091b".indexOf(ch) >= 0) return 'c';
        if ("jz\u091c\u091d\u095b".indexOf(ch) >= 0) return 'j';
        if ("t\u091f\u0920\u0924\u0925".indexOf(ch) >= 0) return 't';
        if ("d\u0921\u0922\u0926\u0927".indexOf(ch) >= 0) return 'd';
        if ("n\u0919\u091e\u0923\u0928\u0902\u0901".indexOf(ch) >= 0) return 'n';
        if ("pf\u092a\u092b\u095e".indexOf(ch) >= 0) return 'p';
        if ("b\u092c\u092d".indexOf(ch) >= 0) return 'b';
        if ("m\u092e".indexOf(ch) >= 0) return 'm';
        if ("y\u092f\u095f".indexOf(ch) >= 0) return 'y';
        if ("r\u0930\u090b\u095c\u095d".indexOf(ch) >= 0) return 'r';
        if ("l\u0932\u0933".indexOf(ch) >= 0) return 'l';
        if ("vw\u0935".indexOf(ch) >= 0) return 'v';
        if ("s\u0936\u0937\u0938".indexOf(ch) >= 0) return 's';
        if ("h\u0939".indexOf(ch) >= 0) return 'h';
        return 0;
    }

    // "राहुल" और "Rahul" दोनों से एक जैसी चाबी "rhl" बनती है
    private String skel(String s) {
        String t = s.toLowerCase(Locale.ROOT).replaceAll("(?<=[bcdfghjklmnpqrstvwxz])y(?![aeiou])", "")
                .replace("chh", "C").replace("ch", "C").replace("ph", "p")
                .replace("kh", "k").replace("gh", "g").replace("sh", "s").replace("th", "t")
                .replace("dh", "d").replace("bh", "b").replace("jh", "j");
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            char k;
            if ((ch == '\u0921' || ch == '\u0922') && i + 1 < t.length() && t.charAt(i + 1) == '\u093c') k = 'r';
            else k = cls(ch);
            if (k != 0 && (o.length() == 0 || o.charAt(o.length() - 1) != k)) o.append(k);
        }
        return o.toString();
    }

    // कॉन्टैक्ट से नाम ढूँढकर नंबर देता है। अनुमति न हो तो "NOPERM", न मिले तो null
    private String findNumber(String name) {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return "NOPERM";
        String qs = skel(name);
        String low = name.toLowerCase(Locale.ROOT);
        if (qs.isEmpty()) return null;
        android.database.Cursor c = null;
        String best = null;
        int bestScore = Integer.MAX_VALUE;
        try {
            c = getContentResolver().query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null);
            while (c != null && c.moveToNext()) {
                String dn = c.getString(0);
                String nm = c.getString(1);
                if (dn == null || nm == null) continue;
                int score;
                if (dn.toLowerCase(Locale.ROOT).contains(low)) {
                    score = 0;
                } else {
                    String ds = skel(dn);
                    if (ds.equals(qs)) score = 1;
                    else if (qs.length() >= 2 && ds.contains(qs)) score = 2 + ds.length() - qs.length();
                    else continue;
                }
                if (score < bestScore) { bestScore = score; best = nm; lastMatch = dn; }
            }
        } catch (Exception e) {
        } finally {
            if (c != null) c.close();
        }
        return best;
    }

    private void placeCall(String num) {
        boolean ok = checkSelfPermission(android.Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
        try {
            Intent it = new Intent(ok ? Intent.ACTION_CALL : Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode("+" + num)));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            say(ok ? "फ़ोन लगा रहा हूँ" : "डायलर खोल दिया है, हरा बटन आप दबाइए");
        } catch (Exception e) {
            say("फ़ोन नहीं लग पाया");
        }
    }

    // शब्दों की सूची में से कमांड वाले शब्द हटाता है (शब्द के बीच का हिस्सा नहीं काटता)
    private String strip(String q, String... stop) {
        java.util.HashSet<String> set = new java.util.HashSet<>(java.util.Arrays.asList(stop));
        StringBuilder sb = new StringBuilder();
        for (String t : q.split("\\s+")) {
            t = t.replaceAll("[।,.!?]", "");
            if (!t.isEmpty() && !set.contains(t)) sb.append(t).append(' ');
        }
        return sb.toString().trim();
    }

    private Intent special(String t) {
        switch (t) {
            case "@camera":     return new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
            case "@settings":   return new Intent(android.provider.Settings.ACTION_SETTINGS);
            case "@phone":      return new Intent(Intent.ACTION_DIAL);
            case "@gallery":    return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY);
            case "@calculator": return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR);
            case "@contacts":   return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS);
            case "@messages":   return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING);
            case "@music":      return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC);
            case "@calendar":   return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR);
            case "@browser":    return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER);
        }
        return null;
    }

    private boolean launch(Intent it) {
        if (it == null) return false;
        try {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            say("खोल रहा हूँ");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean openApp(String name) {
        // आख़िरी चीज़ ऐप का पैकेज है, या @ से शुरू होने वाला ख़ास नाम
        String[][] alias = {
            {"यूट्यूब", "यू ट्यूब", "युट्यूब", "youtube", "com.google.android.youtube"},
            {"व्हाट्स", "वॉट्स", "वाट्स", "whats", "com.whatsapp"},
            {"क्रोम", "chrome", "com.android.chrome"},
            {"जीमेल", "gmail", "com.google.android.gm"},
            {"मैप", "नक्शा", "maps", "com.google.android.apps.maps"},
            {"फोनपे", "फोन पे", "phonepe", "com.phonepe.app"},
            {"गूगल पे", "जीपे", "gpay", "google pay", "com.google.android.apps.nbu.paisa.user"},
            {"इंस्टा", "insta", "com.instagram.android"},
            {"फेसबुक", "facebook", "com.facebook.katana"},
            {"टेलीग्राम", "telegram", "org.telegram.messenger"},
            {"कैमरा", "camera", "@camera"},
            {"गैलरी", "गेलरी", "gallery", "फोटो", "photos", "@gallery"},
            {"सेटिंग", "settings", "@settings"},
            {"डायलर", "dialer", "फोन", "phone", "@phone"},
            {"कैलकुलेटर", "calculator", "@calculator"},
            {"कॉन्टैक्ट", "कांटेक्ट", "contacts", "@contacts"},
            {"मैसेज", "संदेश", "messages", "@messages"},
            {"म्यूजिक", "संगीत", "music", "@music"},
            {"कैलेंडर", "calendar", "@calendar"},
            {"ब्राउज़र", "ब्राउजर", "browser", "@browser"},
        };
        PackageManager pm = getPackageManager();
        try {
            for (String[] a : alias) {
                for (int i = 0; i < a.length - 1; i++) {
                    if (name.contains(a[i])) {
                        String tgt = a[a.length - 1];
                        Intent it = tgt.startsWith("@") ? special(tgt) : pm.getLaunchIntentForPackage(tgt);
                        if (launch(it)) return true;
                        break;
                    }
                }
            }
            // बाकी ऐप: इंस्टॉल की हुई ऐप के नाम से ढूँढना (बोले हुए हिंदी नाम को अंग्रेज़ी नाम से भी मिलाता है)
            String qs = skel(name);
            String bestPkg = null;
            int bestScore = Integer.MAX_VALUE;
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
                String label = pm.getApplicationLabel(ai).toString().toLowerCase(Locale.ROOT);
                int score;
                if (label.equals(name)) {
                    score = 0;
                } else if (name.length() > 2 && label.contains(name)) {
                    score = 1;
                } else if (!qs.isEmpty()) {
                    String ls = skel(label);
                    if (ls.equals(qs)) score = 2;
                    else if (qs.length() >= 3 && ls.contains(qs)) score = 3 + ls.length() - qs.length();
                    else continue;
                } else {
                    continue;
                }
                if (score < bestScore) { bestScore = score; bestPkg = ai.packageName; }
            }
            if (bestPkg != null && launch(pm.getLaunchIntentForPackage(bestPkg))) return true;
        } catch (Exception e) { }
        return false;
    }

    // { नाम, बोले जाने वाले शब्द, क्विक सेटिंग में बटन के शब्द, सेटिंग पेज की पहचान }
    private static final String[][] TOGGLES = {
        {"हॉटस्पॉट", "हॉटस्पॉट,हॉट स्पॉट,hotspot,टेदरिंग", "hotspot,tethering,हॉटस्पॉट", "hotspot"},
        {"वाईफाई", "वाईफाई,वाई फाई,वायफाय,वाई-फाई,वाईफ़ाई,वाई फ़ाई,wifi,wi-fi", "wlan,wi-fi,wifi,वाई", "wifi"},
        {"ब्लूटूथ", "ब्लूटूथ,ब्लू टूथ,bluetooth", "bluetooth,ब्लूटूथ", "bluetooth"},
        {"मोबाइल डेटा", "मोबाइल डेटा,मोबाइल डाटा,मोबाईल डेटा,इंटरनेट डेटा,mobile data", "mobile data,cellular data,mobile network,मोबाइल डेटा", "data"},
        {"एयरप्लेन मोड", "एयरप्लेन,एरोप्लेन,फ्लाइट मोड,airplane,flight mode", "airplane,flight mode,aeroplane,एयरप्लेन,फ्लाइट", "airplane"},
        {"डू नॉट डिस्टर्ब", "डू नॉट डिस्टर्ब,डीएनडी,dnd,do not disturb,साइलेंट मोड,साइलेंट", "do not disturb,dnd,डू नॉट", "dnd"},
        {"ऑटो रोटेट", "ऑटो रोटेट,ऑटो रोटेशन,auto rotate,auto-rotate", "auto-rotate,auto rotate,rotate", "rotate"},
        {"लोकेशन", "लोकेशन,जीपीएस,gps,location", "location,gps,लोकेशन", "location"},
        {"बैटरी सेवर", "बैटरी सेवर,पावर सेविंग,पावर सेवर,battery saver,power saving", "battery saver,power saving,power saver,बैटरी सेवर", "battery"},
        {"एनएफसी", "एनएफसी,nfc", "nfc", "nfc"},
        {"डार्क मोड", "डार्क मोड,डार्क थीम,dark mode,dark theme", "dark mode,dark theme,डार्क", "dark"},
    };

    private int pendingTogIdx = -1;
    private Boolean pendingTogWant;

    // बटन न मिले तो सेटिंग का पेज खोलने के लिए
    private Intent[] settingsFor(String key) {
        Intent a = new Intent();
        a.setClassName("com.android.settings", "com.android.settings.TetherSettings");
        Intent b = new Intent();
        b.setClassName("com.android.settings", "com.android.settings.Settings$TetherSettingsActivity");
        switch (key) {
            case "hotspot":  return new Intent[]{a, b, new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)};
            case "wifi":     return new Intent[]{new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)};
            case "bluetooth":return new Intent[]{new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)};
            case "data":     return new Intent[]{new Intent(android.provider.Settings.ACTION_DATA_ROAMING_SETTINGS)};
            case "airplane": return new Intent[]{new Intent(android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS)};
            case "location": return new Intent[]{new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)};
            case "nfc":      return new Intent[]{new Intent(android.provider.Settings.ACTION_NFC_SETTINGS)};
            case "battery":  return new Intent[]{new Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)};
            case "dnd":      return new Intent[]{new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)};
            default:         return new Intent[]{new Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)};
        }
    }

    private void runToggle(int idx, Boolean want) {
        final String[] t = TOGGLES[idx];
        if (JarvisAccess.inst == null) {
            say("पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            return;
        }
        say("ठीक है");
        JarvisAccess.toggleTile(t[2].split(","), want, res -> h.post(() -> {
            String n = t[0];
            if (res.equals("ok-on")) say(n + " चालू कर दिया");
            else if (res.equals("ok-off")) say(n + " बंद कर दिया");
            else if (res.equals("ok-toggled")) say(n + " बदल दिया");
            else if (res.equals("already-on")) say(n + " पहले से चालू है");
            else if (res.equals("already-off")) say(n + " पहले से बंद है");
            else if (res.equals("noaccess")) say("पहले फ़ोन कंट्रोल की अनुमति चालू कीजिए");
            else {
                boolean opened = openAny(settingsFor(t[3]));
                say(opened ? "बॉस, क्विक सेटिंग में " + n + " का बटन नहीं मिला। मैंने सेटिंग का पेज खोल दिया है, स्विच आप दबा दीजिए"
                        : "बॉस, " + n + " का बटन नहीं मिला");
            }
        }));
    }

    // दिए गए इंटेंट में से जो पहला खुल जाए उसे खोलता है
    private boolean openAny(Intent... its) {
        for (Intent it : its) {
            try {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
                return true;
            } catch (Exception e) {
            }
        }
        return false;
    }

    // फ़ोन में मौजूद हिंदी आवाज़ों की सूची
    private void loadVoices() {
        voices.clear();
        try {
            java.util.Set<android.speech.tts.Voice> all = tts.getVoices();
            if (all != null) {
                for (android.speech.tts.Voice v : all) {
                    if (!"hi".equals(v.getLocale().getLanguage())) continue;
                    if (v.getFeatures() != null
                            && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                    voices.add(v);
                }
            }
            java.util.Collections.sort(voices, (x, y) -> {
                int c = y.getQuality() - x.getQuality();
                return c != 0 ? c : x.getName().compareTo(y.getName());
            });
        } catch (Exception e) {
        }
    }

    // पसंद की आवाज़, पिच और रफ़्तार लगाता है (डिफ़ॉल्ट पिच और रफ़्तार सामान्य)
    private void applyVoice() {
        android.content.SharedPreferences sp = getSharedPreferences("j", 0);
        String name = sp.getString("voice", "");
        boolean set = false;
        try {
            for (android.speech.tts.Voice v : voices) {
                if (v.getName().equals(name)) { tts.setVoice(v); set = true; break; }
            }
            if (!set) {
                android.speech.tts.Voice pick = null;
                for (android.speech.tts.Voice v : voices) {
                    if (!v.isNetworkConnectionRequired()) { pick = v; break; }
                }
                if (pick == null && !voices.isEmpty()) pick = voices.get(0);
                if (pick != null) tts.setVoice(pick);
                else tts.setLanguage(new Locale("hi", "IN"));
            }
            tts.setPitch(sp.getFloat("pitch", 1.0f));
            tts.setSpeechRate(sp.getFloat("rate", 1.0f));
        } catch (Exception e) {
        }
    }

    private void say(String text) {
        text = text.replaceAll("[*#`~]", "");
        if (text.length() > 3500) text = text.substring(0, 3500);
        busy = true;
        try { sr.cancel(); } catch (Exception e) { }
        if (ttsReady) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u");
        } else {
            busy = false;
            h.post(this::listen);
        }
    }

    // 404 आए तो अपने आप अगला मॉडल आज़माता है
    private static final String[] MODELS = {"gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-flash-latest"};
    private int mi = 0;

    private JSONObject turn(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private String call(String q) throws Exception {
        String key = getSharedPreferences("j", 0).getString("key", "").trim();
        hist.put(turn("user", q));
        JSONObject sys = new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text",
                "तुम कमांडो नाम के आयरन मैन वाले दोस्ताना असिस्टेंट हो। यूज़र को बॉस कहो। बातचीत की तरह बोलचाल की हिंदी में 2-3 छोटे वाक्यों में जवाब दो और पिछली बातें याद रखो। कभी-कभी बातचीत आगे बढ़ाने के लिए एक छोटा सवाल पूछ सकते हो। कोई मार्कडाउन, सूची, तारे या इमोजी नहीं। यूज़र अंग्रेज़ी में पूछे तो अंग्रेज़ी में जवाब दो। फ़ोन चलाने के काम, जैसे ऐप खोलना, कॉल, मैसेज, क्लिक, स्क्रॉल, वॉल्यूम, स्क्रीनशॉट, कमांडो के अलग कमांड करते हैं, तुम्हारे जवाब से नहीं होते। इसलिए कभी मत कहो कि तुमने कर दिया, और ये भी कभी मत कहो कि तुम फ़ोन कंट्रोल नहीं कर सकते। अगर यूज़र ऐसा कोई काम माँगे, तो एक छोटा वाक्य कहो कि सीधा कमांड बोलिए, जैसे 'कमांडो, यूट्यूब खोलो', और बस। अगर कोई पूछे कि तुम्हें किसने बनाया, तो कहो: मुझे रविंद्र सर जी ने बनाया है।")));
        byte[] body = new JSONObject()
                .put("systemInstruction", sys)
                .put("contents", hist).toString().getBytes("UTF-8");
        int code;
        String raw;
        int tries = 0;
        while (true) {
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://generativelanguage.googleapis.com/v1beta/models/" + MODELS[mi] + ":generateContent").openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(40000);
            c.setDoOutput(true);
            c.setRequestProperty("content-type", "application/json");
            c.setRequestProperty("x-goog-api-key", key);
            c.getOutputStream().write(body);
            code = c.getResponseCode();
            InputStream is = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            raw = bo.toString("UTF-8");
            if ((code == 404 || code == 429 || code == 500 || code == 503) && ++tries < MODELS.length * 2) {
                mi = (mi + 1) % MODELS.length;
                if (code == 500 || code == 503) Thread.sleep(800);
                continue;
            }
            break;
        }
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
        while (hist.length() > 12) { hist.remove(0); hist.remove(0); }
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
