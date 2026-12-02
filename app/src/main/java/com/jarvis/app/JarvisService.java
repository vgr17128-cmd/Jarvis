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
    private String pendingCall;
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
                        say("नाम से भेजने के लिए जारविस को कॉन्टैक्ट की अनुमति दीजिए, या दस अंक का नंबर बोलिए");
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
                say("पहले जारविस को फ़ोन की अनुमति दीजिए");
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
                say("पहले जारविस को फ़ोन की अनुमति दीजिए");
            } catch (Exception e) {
                say("कॉल नहीं कट पाई");
            }
            return true;
        }
        if ((callWord || has(q, "डायल", "dial")) && has(q, "लगाओ", "लगा दो", "लगाइए", "करो", "कर दो", "मिलाओ", "बात करा", "डायल", "dial")) {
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
                    say("नाम से फ़ोन लगाने के लिए जारविस को कॉन्टैक्ट की अनुमति दीजिए, या दस अंक का नंबर बोलिए");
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

        // गाना / वीडियो: "<नाम> गाना चलाओ" -> यूट्यूब सर्च
        if (has(q, "चलाओ", "बजाओ", "लगाओ", "सुनाओ", "चला दो", "बजा दो", "play")
                && has(q, "गाना", "गाने", "गीत", "song", "यूट्यूब", "youtube", "वीडियो", "video")) {
            String s = strip(q, "यूट्यूब", "youtube", "पर", "गाना", "गाने", "गीत", "song", "वीडियो", "video",
                    "चलाओ", "बजाओ", "लगाओ", "सुनाओ", "चला", "बजा", "दो", "play", "जरा", "ज़रा", "जी", "एक", "मुझे");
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

        // ऐप खोलना: "<नाम> खोलो"
        if (has(q, "खोलो", "खोल दो", "खोलिए", "खोल दीजिए", "चालू करो", "open")) {
            String name = strip(q, "खोलो", "खोल", "दो", "दीजिए", "खोलिए", "चालू", "करो", "open",
                    "ऐप", "एप", "app", "जरा", "ज़रा", "जी", "प्लीज", "please");
            if (!name.isEmpty()) {
                if (openApp(name)) return true;
                say("बॉस, " + name + " नाम की ऐप मुझे नहीं मिली");
                return true;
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
        String t = s.toLowerCase(Locale.ROOT).replaceAll("(?<=[bcdfghjklmnpqrstvwxz])y(?![aeiou])", "").replace("chh", "C").replace("ch", "C").replace("ph", "p")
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
            // बाकी ऐप: इंस्टॉल की हुई ऐप के नाम से ढूँढना
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                String label = pm.getApplicationLabel(ai).toString().toLowerCase(Locale.ROOT);
                if (label.equals(name) || (name.length() > 2 && label.contains(name))) {
                    if (launch(pm.getLaunchIntentForPackage(ai.packageName))) return true;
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

    // 404 आए तो अपने आप अगला मॉडल आज़माता है
    private static final String[] MODELS = {"gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-flash-latest"};
    private int mi = 0;

    private JSONObject turn(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private String call(String q) throws Exception {
        String key = getSharedPreferences("j", 0).getString("key", "").trim();
        hist.put(turn("user", q));
        JSONObject sys = new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text",
                "तुम जार्विस हो, आयरन मैन वाला असिस्टेंट। हिंदी में, बोलने लायक 2-3 छोटे वाक्यों में जवाब दो। कोई मार्कडाउन, सूची या इमोजी नहीं।")));
        byte[] body = new JSONObject()
                .put("systemInstruction", sys)
                .put("contents", hist).toString().getBytes("UTF-8");
        int code;
        String raw;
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
            if (code == 404 && mi < MODELS.length - 1) { mi++; continue; }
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
