package com.thinkinabout;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private EditText serverInput;
    private EditText thoughtInput;
    private Button submitButton;
    private ProgressBar progressBar;
    private TextView statusText;
    private LinearLayout matchesList;

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(createContent());
    }

    private View createContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFFF7F2EA);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(22), dp(20), dp(24));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT
        ));

        TextView title = text("Thinkin' About", 30, 0xFF1E1B18);
        title.setGravity(Gravity.START);
        root.addView(title);

        TextView subtitle = text("Write a thought and compare it with what others have shared.", 15, 0xFF5E5851);
        subtitle.setPadding(0, dp(6), 0, dp(18));
        root.addView(subtitle);

        serverInput = input("Server URL");
        serverInput.setSingleLine(true);
        serverInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        serverInput.setText("http://10.0.2.2:8080");
        root.addView(serverInput);

        thoughtInput = input("What are you thinking about?");
        thoughtInput.setMinLines(5);
        thoughtInput.setGravity(Gravity.TOP | Gravity.START);
        thoughtInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        LinearLayout.LayoutParams thoughtParams = spacingParams();
        thoughtParams.topMargin = dp(12);
        root.addView(thoughtInput, thoughtParams);

        submitButton = new Button(this);
        submitButton.setText("Compare Thought");
        submitButton.setAllCaps(false);
        submitButton.setTextSize(16);
        submitButton.setOnClickListener(view -> submitThought());
        LinearLayout.LayoutParams buttonParams = spacingParams();
        buttonParams.topMargin = dp(14);
        root.addView(submitButton, buttonParams);

        progressBar = new ProgressBar(this);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(dp(36), dp(36));
        progressParams.gravity = Gravity.CENTER_HORIZONTAL;
        progressParams.topMargin = dp(18);
        root.addView(progressBar, progressParams);

        statusText = text("", 15, 0xFF3F3A35);
        statusText.setPadding(0, dp(18), 0, dp(10));
        root.addView(statusText);

        matchesList = new LinearLayout(this);
        matchesList.setOrientation(LinearLayout.VERTICAL);
        root.addView(matchesList, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        return scroll;
    }

    private void submitThought() {
        String server = serverInput.getText().toString().trim();
        String thought = thoughtInput.getText().toString().trim();
        if (server.isEmpty()) {
            showStatus("Enter the server URL.", true);
            return;
        }
        if (thought.isEmpty()) {
            showStatus("Enter a thought first.", true);
            return;
        }

        setLoading(true);
        showStatus("", false);
        matchesList.removeAllViews();

        network.execute(() -> {
            try {
                String response = postThought(server, thought);
                List<ThoughtMatch> matches = parseMatches(response);
                main.post(() -> showMatches(matches));
            } catch (Exception error) {
                main.post(() -> showStatus("Could not reach the server: " + error.getMessage(), true));
            } finally {
                main.post(() -> setLoading(false));
            }
        });
    }

    private static String postThought(String server, String thought) throws IOException {
        URL url = new URL(trimSlash(server) + "/thoughts");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(10000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");

        byte[] body = ("{\"text\":\"" + escapeJson(thought) + "\"}").getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }

        int status = connection.getResponseCode();
        String response = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
        if (status >= 400) {
            throw new IOException("HTTP " + status + " " + response);
        }
        return response;
    }

    private void showMatches(List<ThoughtMatch> matches) {
        if (matches.isEmpty()) {
            showStatus("Saved. No similar thoughts yet.", false);
            return;
        }

        showStatus("Saved. Closest shared thoughts:", false);
        matchesList.removeAllViews();
        for (ThoughtMatch match : matches) {
            TextView row = text(String.format(Locale.US, "%.0f%% similar\n%s", match.score * 100.0, match.text), 16, 0xFF1E1B18);
            row.setBackgroundColor(0xFFFFFFFF);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams params = spacingParams();
            params.topMargin = dp(10);
            matchesList.addView(row, params);
        }
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        submitButton.setEnabled(!loading);
    }

    private void showStatus(String message, boolean error) {
        statusText.setText(message);
        statusText.setTextColor(error ? 0xFFB3261E : 0xFF3F3A35);
    }

    private EditText input(String hint) {
        EditText editText = new EditText(this);
        editText.setHint(hint);
        editText.setTextSize(16);
        editText.setPadding(dp(12), dp(10), dp(12), dp(10));
        editText.setBackgroundColor(0xFFFFFFFF);
        return editText;
    }

    private TextView text(String value, int sp, int color) {
        TextView textView = new TextView(this);
        textView.setText(value);
        textView.setTextSize(sp);
        textView.setTextColor(color);
        textView.setLineSpacing(0, 1.15f);
        return textView;
    }

    private LinearLayout.LayoutParams spacingParams() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static List<ThoughtMatch> parseMatches(String json) {
        List<ThoughtMatch> matches = new ArrayList<>();
        int index = 0;
        while (true) {
            int scoreIndex = json.indexOf("\"score\":", index);
            if (scoreIndex < 0) {
                break;
            }
            int scoreStart = scoreIndex + "\"score\":".length();
            int scoreEnd = json.indexOf(',', scoreStart);
            if (scoreEnd < 0) {
                break;
            }
            double score = Double.parseDouble(json.substring(scoreStart, scoreEnd));
            int textIndex = json.indexOf("\"text\":\"", scoreEnd);
            if (textIndex < 0) {
                break;
            }
            String text = extractString(json, textIndex + "\"text\":\"".length());
            matches.add(new ThoughtMatch(score, text));
            index = textIndex + 1;
        }
        return matches;
    }

    private static String extractString(String json, int start) {
        StringBuilder value = new StringBuilder();
        boolean escaping = false;
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escaping) {
                if (c == 'n') {
                    value.append('\n');
                } else if (c == 'r') {
                    value.append('\r');
                } else if (c == 't') {
                    value.append('\t');
                } else {
                    value.append(c);
                }
                escaping = false;
            } else if (c == '\\') {
                escaping = true;
            } else if (c == '"') {
                return value.toString();
            } else {
                value.append(c);
            }
        }
        return value.toString();
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                body.append(line);
            }
            return body.toString();
        }
    }

    private static String trimSlash(String value) {
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static String escapeJson(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private static final class ThoughtMatch {
        final double score;
        final String text;

        ThoughtMatch(double score, String text) {
            this.score = score;
            this.text = text;
        }
    }
}
