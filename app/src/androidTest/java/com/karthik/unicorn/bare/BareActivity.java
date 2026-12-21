package com.karthik.unicorn.bare;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

/** One plain Android text field and a spinner that never stops: an app with nothing of ours in it that draws all the time. */
public class BareActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EditText e = new EditText(this);
        StringBuilder s = new StringBuilder();
        for (int i = 1; i < 60; i++) s.append("Line ").append(i).append(": a few plain words to tap on and to select.\n");
        e.setText(s); e.setGravity(Gravity.TOP | Gravity.START); e.setPadding(40, 160, 40, 160);
        FrameLayout f = new FrameLayout(this); f.addView(e);
        ProgressBar p = new ProgressBar(this); p.setIndeterminate(true); p.setClickable(false); p.setFocusable(false);
        f.addView(p, new FrameLayout.LayoutParams(300, 300, Gravity.TOP | Gravity.END));
        setContentView(f); e.requestFocus();
    }
}
