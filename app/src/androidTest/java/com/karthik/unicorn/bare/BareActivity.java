package com.karthik.unicorn.bare;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.EditText;

/** One plain Android text field and nothing else. If the robot freezes this too, the emulator is what freezes. */
public class BareActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EditText e = new EditText(this);
        StringBuilder s = new StringBuilder();
        for (int i = 1; i < 60; i++) s.append("Line ").append(i).append(": a few plain words to tap on and to select.\n");
        e.setText(s); e.setGravity(Gravity.TOP | Gravity.START); e.setPadding(40, 160, 40, 160);
        setContentView(e); e.requestFocus();
    }
}
