package dev.phoneuse.qafixture;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Offline native-view fixture. Every value and action is synthetic test data. */
public class MainActivity extends Activity {
    private EditText note;
    private TextView saved;
    private TextView actionResult;
    private Button sampleAction;
    private String sample = "A";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setId(101);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(28, 74, 28, 48);
        scroll.addView(content);

        addText(content, "Phone Use QA", 28, 102);
        addText(content, "Offline synthetic test data", 16, 103);
        note = new EditText(this);
        note.setId(104);
        note.setHint("Write a test note");
        note.setContentDescription("Test note field");
        note.setInputType(1);
        content.addView(note);
        Button save = new Button(this);
        save.setId(105);
        save.setText("Save test note");
        content.addView(save);
        saved = addText(content, "Saved note: none", 18, 106);
        save.setOnClickListener(view -> saved.setText("Saved note: " + note.getText()));

        sampleAction = new Button(this);
        sampleAction.setId(107);
        content.addView(sampleAction);
        actionResult = addText(content, "Action result: none", 18, 108);
        sampleAction.setOnClickListener(view -> actionResult.setText("Action result: sample " + sample));
        if (state != null) {
            sample = state.getString("sample", "A");
            note.setText(state.getString("note", ""));
            saved.setText(state.getString("saved", "Saved note: none"));
            actionResult.setText(state.getString("action", "Action result: none"));
        }
        applySample(getIntent());
        for (int index = 1; index <= 60; index++) {
            Button row = new Button(this);
            row.setId(200 + index);
            row.setText(String.format(java.util.Locale.ROOT, "Sample row %02d", index));
            final int selected = index;
            row.setOnClickListener(view -> actionResult.setText("Action result: row " + selected));
            content.addView(row);
        }
        setContentView(scroll);
    }

    private TextView addText(LinearLayout parent, String text, int size, int id) {
        TextView view = new TextView(this);
        view.setId(id);
        view.setText(text);
        view.setTextSize(size);
        view.setPadding(4, 12, 4, 12);
        parent.addView(view);
        return view;
    }

    private void applySample(Intent intent) {
        if (intent != null && intent.hasExtra("sample")) sample = intent.getStringExtra("sample");
        sampleAction.setText("Choose sample " + sample);
    }

    @Override public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applySample(intent);
    }

    @Override public void onSaveInstanceState(Bundle state) {
        state.putString("sample", sample);
        state.putString("note", note.getText().toString());
        state.putString("saved", saved.getText().toString());
        state.putString("action", actionResult.getText().toString());
        super.onSaveInstanceState(state);
    }
}
