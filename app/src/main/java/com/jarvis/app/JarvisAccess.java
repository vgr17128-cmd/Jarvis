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

    // ---- नोटिफिकेशन, क्विक सेटिंग, लॉक, स्क्रीनशॉट ----
    public static boolean notifications() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
    }

    public static boolean quickSettings() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
    }

    public static boolean lockScreen() {
        return inst != null && android.os.Build.VERSION.SDK_INT >= 28
                && inst.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    public static boolean screenshot() {
        return inst != null && android.os.Build.VERSION.SDK_INT >= 28
                && inst.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
    }

    // ---- उँगली से स्वाइप: dir = उँगली किस तरफ़ चलेगी (up, down, left, right) ----
    public static boolean swipe(String dir) {
        if (inst == null) return false;
        try {
            android.util.DisplayMetrics m = inst.getResources().getDisplayMetrics();
            float w = m.widthPixels;
            float hgt = m.heightPixels;
            float x1 = w / 2, y1 = hgt / 2, x2 = w / 2, y2 = hgt / 2;
            if (dir.equals("up")) { y1 = hgt * 0.72f; y2 = hgt * 0.28f; }
            else if (dir.equals("down")) { y1 = hgt * 0.28f; y2 = hgt * 0.72f; }
            else if (dir.equals("left")) { x1 = w * 0.80f; x2 = w * 0.20f; }
            else if (dir.equals("right")) { x1 = w * 0.20f; x2 = w * 0.80f; }
            else return false;
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(x1, y1);
            path.lineTo(x2, y2);
            android.accessibilityservice.GestureDescription g =
                    new android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 350))
                            .build();
            return inst.dispatchGesture(g, null, null);
        } catch (Exception e) {
            return false;
        }
    }

    // ---- स्क्रीन पर नाम से बटन या लिखावट ढूँढकर दबाना ----
    public static boolean clickMatching(java.util.function.Predicate<String> match) {
        if (inst == null) return false;
        try {
            List<AccessibilityWindowInfo> ws = inst.getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r != null && inst.clickIn(r, match, 0)) return true;
                }
            }
            AccessibilityNodeInfo r = inst.getRootInActiveWindow();
            return r != null && inst.clickIn(r, match, 0);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean clickIn(AccessibilityNodeInfo n, java.util.function.Predicate<String> match, int depth) {
        if (n == null || depth > 25) return false;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        if ((t != null && match.test(t.toString())) || (d != null && match.test(d.toString()))) {
            if (clickNode(n)) return true;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            if (clickIn(n.getChild(i), match, depth + 1)) return true;
        }
        return false;
    }

    // ---- जिस डिब्बे में कर्सर है उसमें लिखना ----
    private AccessibilityNodeInfo inputFocus() {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    AccessibilityNodeInfo f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (f != null) return f;
                }
            }
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null) return r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        } catch (Exception e) {
        }
        return null;
    }

    public static boolean typeText(String text) {
        if (inst == null) return false;
        try {
            AccessibilityNodeInfo f = inst.inputFocus();
            if (f == null) return false;
            CharSequence cur = f.getText();
            String base = (cur == null || f.isShowingHintText()) ? "" : cur.toString();
            android.os.Bundle b = new android.os.Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, base + text);
            return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean pressEnter() {
        if (inst == null || android.os.Build.VERSION.SDK_INT < 30) return false;
        try {
            AccessibilityNodeInfo f = inst.inputFocus();
            return f != null && f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        } catch (Exception e) {
            return false;
        }
    }

    // ---- क्विक सेटिंग के बटन (वाईफाई, हॉटस्पॉट, ब्लूटूथ वगैरह) चालू या बंद करना ----
    // नतीजा: ok-on, ok-off, ok-toggled, already-on, already-off, notfound, noaccess
    public static void toggleTile(String[] words, Boolean wantOn, java.util.function.Consumer<String> done) {
        if (inst == null) { done.accept("noaccess"); return; }
        if (!inst.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)) { done.accept("notfound"); return; }
        inst.tileTry(words, wantOn, done, 0);
    }

    private void tileTry(final String[] words, final Boolean wantOn,
                         final java.util.function.Consumer<String> done, final int attempt) {
        hh.postDelayed(() -> {
            String r = tileAttempt(words, wantOn);
            if (r != null) {
                hh.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), 700);
                done.accept(r);
                return;
            }
            if (attempt == 3) swipe("left");
            if (attempt == 5) swipe("right");
            if (attempt < 7) {
                tileTry(words, wantOn, done, attempt + 1);
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK);
                done.accept("notfound");
            }
        }, attempt == 0 ? 1000 : 600);
    }

    private String tileAttempt(String[] words, Boolean wantOn) {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    String x = tileIn(r, words, wantOn, 0);
                    if (x != null) return x;
                }
            }
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null) return tileIn(r, words, wantOn, 0);
        } catch (Exception e) {
        }
        return null;
    }

    private String tileIn(AccessibilityNodeInfo n, String[] words, Boolean wantOn, int depth) {
        if (n == null || depth > 25) return null;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        String label = ((t == null ? "" : t.toString()) + " " + (d == null ? "" : d.toString()))
                .toLowerCase(java.util.Locale.ROOT).trim();
        if (!label.isEmpty() && label.length() <= 80) {
            for (String w : words) {
                if (label.contains(w)) {
                    int st = tileState(n);
                    if (wantOn != null && st != -1 && (st == 1) == wantOn.booleanValue()) {
                        return st == 1 ? "already-on" : "already-off";
                    }
                    if (clickNode(n)) {
                        return wantOn == null ? "ok-toggled" : (wantOn.booleanValue() ? "ok-on" : "ok-off");
                    }
                    break;
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            String x = tileIn(n.getChild(i), words, wantOn, depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    // बटन चालू है (1), बंद है (0) या पता नहीं (-1)
    private int tileState(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo x = n;
        for (int i = 0; i < 4 && x != null; i++) {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                int s = stateOfText(x.getStateDescription());
                if (s != -1) return s;
            }
            if (x.isCheckable()) return x.isChecked() ? 1 : 0;
            int s2 = stateOfText(x.getContentDescription());
            if (s2 != -1) return s2;
            x = x.getParent();
        }
        return -1;
    }

    private int stateOfText(CharSequence c) {
        if (c == null) return -1;
        String t = " " + c.toString().toLowerCase(java.util.Locale.ROOT).replace(",", " ").replace(".", " ") + " ";
        if (t.contains(" off ") || t.contains("बंद")) return 0;
        if (t.contains(" on ") || t.contains("चालू")) return 1;
        return -1;
    }

    public static boolean recents() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
}
