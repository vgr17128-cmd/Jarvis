package com.jarvis.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        askPermissions();
        SharedPreferences sp = getSharedPreferences("j", 0);

        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(Color.parseColor("#02080f"));
        l.setPadding(48, 140, 48, 48);

        TextView t = new TextView(this);
        t.setText("J.A.R.V.I.S");
        t.setTextColor(Color.parseColor("#37e6ff"));
        t.setTextSize(36);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, 60);

        TextView s = new TextView(this);
        s.setText("बंद है");
        s.setTextColor(Color.parseColor("#bff6ff"));
        s.setTextSize(18);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, 40, 0, 40);

        EditText k = new EditText(this);
        k.setHint("यहाँ API की चाबी चिपकाइए");
        k.setHintTextColor(Color.GRAY);
        k.setTextColor(Color.WHITE);
        k.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        k.setText(sp.getString("key", ""));

        Button on = new Button(this);
        on.setText("जार्विस चालू करें");
        on.setOnClickListener(v -> {
            String key = k.getText().toString().trim();
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                s.setText("पहले माइक की अनुमति दीजिए");
                askPermissions();
                return;
            }
            if (key.isEmpty()) {
                s.setText("पहले चाबी डालिए");
                return;
            }
            sp.edit().putString("key", key).apply();
            startForegroundService(new Intent(this, JarvisService.class));
            s.setText("चालू है। “जार्विस” बोलिए, फिर सवाल पूछिए");
        });

        Button off = new Button(this);
        off.setText("बंद करें");
        off.setOnClickListener(v -> {
            stopService(new Intent(this, JarvisService.class));
            s.setText("बंद है");
        });

        Button acc = new Button(this);
        acc.setText("फ़ोन कंट्रोल की अनुमति (एक्सेसिबिलिटी)");
        acc.setOnClickListener(v -> startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        l.addView(t);
        l.addView(k);
        l.addView(on);
        l.addView(off);
        l.addView(acc);
        l.addView(s);
        setContentView(l);
    }
}
