package dev.phoneuse.qafixture;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Account-free probes of Android protection boundaries and uncertain action results. */
public class AcceptanceActivity extends Activity {
    private int count;
    private TextView counter;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String mode = getIntent().getStringExtra("case");
        if ("secure".equals(mode)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(40, 100, 40, 60);
        content.setBackgroundColor(Color.rgb(49, 84, 213));
        label(content, "Phone Use acceptance fixture", 501);
        label(content, "Case: " + mode, 502);
        label(content, "Public synthetic marker 246", 503);

        if ("sensitive".equals(mode)) {
            LinearLayout protectedViews = new LinearLayout(this);
            protectedViews.setOrientation(LinearLayout.VERTICAL);
            protectedViews.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES);
            label(protectedViews, "Sensitive synthetic marker 573", 504);
            Button sensitiveButton = new Button(this);
            sensitiveButton.setId(505);
            sensitiveButton.setText("Sensitive synthetic action");
            protectedViews.addView(sensitiveButton);
            content.addView(protectedViews);
        }

        count = state == null ? 0 : state.getInt("count", 0);
        counter = label(content, "Counter: " + count, 506);
        Button increment = new Button(this);
        increment.setId(507);
        increment.setText("Increment test counter");
        increment.setOnClickListener(view -> {
            count++;
            counter.setText("Counter: " + count);
        });
        content.addView(increment);
        setContentView(content);
    }

    private TextView label(LinearLayout parent, String text, int id) {
        TextView view = new TextView(this);
        view.setId(id);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(24);
        view.setPadding(6, 18, 6, 18);
        parent.addView(view);
        return view;
    }

    @Override public void onSaveInstanceState(Bundle state) {
        state.putInt("count", count);
        super.onSaveInstanceState(state);
    }
}
