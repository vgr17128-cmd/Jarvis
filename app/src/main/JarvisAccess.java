package com.jarvis.app;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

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

    public static boolean recents() {
        return inst != null && inst.performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
}
