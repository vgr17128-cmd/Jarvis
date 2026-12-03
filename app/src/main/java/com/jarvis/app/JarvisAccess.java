package com.jarvis.app;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

public class JarvisAccess extends AccessibilityService {

    public static JarvisAccess inst;
    // true होने पर व्हाट्सऐप में दिखते ही "भेजें" बटन दबा दिया जाएगा
    public static volatile boolean pressSend;
    private static volatile long sendDeadline;

    public static void armSend() {
        pressSend = true;
        sendDeadline = System.currentTimeMillis() + 15000;
    }

    @Override
    protected void onServiceConnected() { inst = this; }

    @Override
    public boolean onUnbind(android.content.Intent i) { inst = null; return super.onUnbind(i); }

    @Override
    public void onInterrupt() {}

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (!pressSend) return;
        if (System.currentTimeMillis() > sendDeadline) { pressSend = false; return; }
        CharSequence pkg = e.getPackageName();
        if (pkg == null || !pkg.toString().startsWith("com.whatsapp")) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        String[] ids = {"com.whatsapp:id/send", "com.whatsapp.w4b:id/send"};
        for (String id : ids) {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByViewId(id);
            if (l != null && !l.isEmpty()) {
                if (l.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    pressSend = false;
                    return;
                }
            }
        }
        for (String d : new String[]{"Send", "भेजें", "भेजे"}) {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText(d);
            if (l != null) {
                for (AccessibilityNodeInfo n : l) {
                    if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        pressSend = false;
                        return;
                    }
                }
            }
        }
    }

    public static boolean home() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_HOME);
    }

    public static boolean back() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_BACK);
    }

    // ---- पावर मेन्यू: बंद करना / रीस्टार्ट ----
    private static final android.os.Handler hh = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final String[] OFF_WORDS = {"Power off", "Shut down", "Shutdown", "Switch off", "पावर ऑफ", "बंद करें", "स्विच ऑफ"};
    private static final String[] RESTART_WORDS = {"Restart", "Reboot", "रीस्टार्ट", "रिस्टार्ट", "पुनः आरंभ"};
    private static volatile boolean powerWantOff;
    private static volatile boolean powerClicked;
    private static volatile int powerTries;
    // बटन न मिलने पर इसे चलाया जाता है
    public static volatile Runnable powerFail;

    public static boolean power(boolean off) {
        if (inst == null) return false;
        if (!inst.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)) return false;
        powerWantOff = off;
        powerClicked = false;
        powerTries = 0;
        hh.postDelayed(inst::clickPower, 900);
        return true;
    }

    private boolean clickNode(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo x = n;
        int up = 0;
        while (x != null && up < 5) {
            if (x.isClickable() && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            x = x.getParent();
            up++;
        }
        return false;
    }

    private boolean findAndClick(AccessibilityNodeInfo root, String[] words) {
        for (String w : words) {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText(w);
            if (l == null) continue;
            for (AccessibilityNodeInfo n : l) {
                if (clickNode(n)) return true;
            }
        }
        return false;
    }

    private void clickPower() {
        String[] words = powerWantOff ? OFF_WORDS : RESTART_WORDS;
        boolean clicked = false;
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r != null && findAndClick(r, words)) { clicked = true; break; }
                }
            }
            if (!clicked) {
                AccessibilityNodeInfo r = getRootInActiveWindow();
                if (r != null && findAndClick(r, words)) clicked = true;
            }
        } catch (Exception e) {
        }
        if (clicked) {
            // कुछ फ़ोन में दूसरी पुष्टि वाला बटन भी आता है, इसलिए एक बार और देखते हैं
            if (!powerClicked) {
                powerClicked = true;
                hh.postDelayed(this::clickPower, 1300);
            }
            return;
        }
        if (powerClicked) return;
        if (++powerTries < 8) {
            hh.postDelayed(this::clickPower, 600);
        } else {
            Runnable f = powerFail;
            if (f != null) f.run();
        }
    }

    public static boolean recents() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
}
