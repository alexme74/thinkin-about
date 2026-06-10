package com.thinkinabout;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String PREFS = "thinkin_about";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_CLIENT_ID = "client_id";
    private static final String KEY_DARK = "dark";
    private static final String DEFAULT_SERVER_URL = BuildConfig.DEFAULT_SERVER_URL;

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private EditText thoughtInput;
    private Button submitButton;
    private Button refreshButton;
    private ProgressBar progressBar;
    private TextView statusText;
    private TextView quotaText;
    private LinearLayout matchesList;
    private LinearLayout historyList;
    private Palette palette;
    private boolean dark;

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ensureClientId();
        dark = prefs.getBoolean(KEY_DARK, false);
        palette = Palette.forMode(dark);
        setContentView(createContent());
        loadHistory();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add("Connection").setOnMenuItemClickListener(item -> {
            showConnectionDialog();
            return true;
        });
        menu.add(dark ? "Light style" : "Dark style").setOnMenuItemClickListener(item -> {
            toggleStyle();
            return true;
        });
        menu.add("Refresh history").setOnMenuItemClickListener(item -> {
            loadHistory();
            return true;
        });
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        return super.onOptionsItemSelected(item);
    }

    private View createContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(palette.background);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(22), dp(20), dp(24));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT
        ));

        TextView title = text("Thinkin' About", 30, palette.primaryText);
        root.addView(title);

        TextView subtitle = text("Share a thought. See how close it is to active thoughts from other people.", 15, palette.secondaryText);
        subtitle.setPadding(0, dp(6), 0, dp(16));
        root.addView(subtitle);

        quotaText = text("3 thoughts per day. Thoughts stay active for 30 minutes.", 14, palette.secondaryText);
        quotaText.setPadding(0, 0, 0, dp(14));
        root.addView(quotaText);

        thoughtInput = input("What are you thinking about?");
        thoughtInput.setMinLines(5);
        thoughtInput.setGravity(Gravity.TOP | Gravity.START);
        thoughtInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        root.addView(thoughtInput, spacingParams());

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

        statusText = text("", 15, palette.primaryText);
        statusText.setPadding(0, dp(18), 0, dp(10));
        root.addView(statusText);

        root.addView(sectionTitle("Closest Active Thoughts"));
        matchesList = new LinearLayout(this);
        matchesList.setOrientation(LinearLayout.VERTICAL);
        root.addView(matchesList, spacingParams());

        LinearLayout historyHeader = new LinearLayout(this);
        historyHeader.setOrientation(LinearLayout.HORIZONTAL);
        historyHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams historyHeaderParams = spacingParams();
        historyHeaderParams.topMargin = dp(24);
        root.addView(historyHeader, historyHeaderParams);

        TextView historyTitle = sectionTitle("Your History");
        historyHeader.addView(historyTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        refreshButton = new Button(this);
        refreshButton.setText("Refresh");
        refreshButton.setAllCaps(false);
        refreshButton.setTextSize(13);
        refreshButton.setOnClickListener(view -> loadHistory());
        historyHeader.addView(refreshButton);

        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        root.addView(historyList, spacingParams());

        return scroll;
    }

    private void submitThought() {
        String thought = thoughtInput.getText().toString().trim();
        if (thought.isEmpty()) {
            showStatus("Enter a thought first.", true);
            return;
        }

        setLoading(true);
        showStatus("", false);
        matchesList.removeAllViews();

        network.execute(() -> {
            try {
                HttpResult result = postThought(serverUrl(), clientId(), thought);
                if (result.status == 429) {
                    String resetAt = extractJsonString(result.body, "resetAt");
                    main.post(() -> showStatus("Daily limit reached. You can post again after " + resetAt + " UTC.", true));
                    return;
                }
                if (result.status >= 400) {
                    throw new IOException("HTTP " + result.status + " " + result.body);
                }
                List<ThoughtMatch> matches = parseMatches(result.body);
                int remaining = extractJsonInt(result.body, "remainingToday", -1);
                main.post(() -> {
                    thoughtInput.setText("");
                    updateQuota(remaining);
                    showMatches(matches);
                    loadHistory();
                });
            } catch (Exception error) {
                main.post(() -> showStatus("Could not reach the server: " + error.getMessage(), true));
            } finally {
                main.post(() -> setLoading(false));
            }
        });
    }

    private void loadHistory() {
        setLoading(true);
        network.execute(() -> {
            try {
                String response = getHistory(serverUrl(), clientId());
                List<HistoryItem> history = parseHistory(response);
                main.post(() -> showHistory(history));
            } catch (Exception error) {
                main.post(() -> showStatus("Could not load history: " + error.getMessage(), true));
            } finally {
                main.post(() -> setLoading(false));
            }
        });
    }

    private static HttpResult postThought(String server, String clientId, String thought) throws IOException {
        URL url = new URL(trimSlash(server) + "/thoughts");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(10000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");

        byte[] body = ("{\"clientId\":\"" + escapeJson(clientId) + "\",\"text\":\"" + escapeJson(thought) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }

        int status = connection.getResponseCode();
        String response = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
        return new HttpResult(status, response);
    }

    private static String getHistory(String server, String clientId) throws IOException {
        String encodedClientId = URLEncoder.encode(clientId, StandardCharsets.UTF_8);
        URL url = new URL(trimSlash(server) + "/thoughts?clientId=" + encodedClientId);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(10000);
        int status = connection.getResponseCode();
        String response = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
        if (status >= 400) {
            throw new IOException("HTTP " + status + " " + response);
        }
        return response;
    }

    private void showMatches(List<ThoughtMatch> matches) {
        matchesList.removeAllViews();
        if (matches.isEmpty()) {
            showStatus("Saved. No similar active thoughts right now.", false);
            addEmpty(matchesList, "No active matches yet.");
            return;
        }

        showStatus("Saved. Closest active thoughts:", false);
        for (ThoughtMatch match : matches) {
            addCard(matchesList, String.format(Locale.US, "%.0f%% similar", match.score * 100.0), match.text);
        }
    }

    private void showHistory(List<HistoryItem> history) {
        historyList.removeAllViews();
        if (history.isEmpty()) {
            addEmpty(historyList, "No thoughts yet.");
            return;
        }
        for (HistoryItem item : history) {
            String count = item.activeSimilarCount == 1
                    ? "1 similar active thought"
                    : item.activeSimilarCount + " similar active thoughts";
            addCard(historyList, count, item.text);
        }
    }

    private void addCard(LinearLayout parent, String label, String body) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(palette.surface);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView top = text(label, 13, palette.accent);
        card.addView(top);

        TextView content = text(body, 16, palette.primaryText);
        content.setPadding(0, dp(5), 0, 0);
        card.addView(content);

        LinearLayout.LayoutParams params = spacingParams();
        params.topMargin = dp(10);
        parent.addView(card, params);
    }

    private void addEmpty(LinearLayout parent, String message) {
        TextView empty = text(message, 15, palette.secondaryText);
        empty.setPadding(0, dp(10), 0, dp(6));
        parent.addView(empty, spacingParams());
    }

    private TextView sectionTitle(String label) {
        TextView textView = text(label, 18, palette.primaryText);
        textView.setPadding(0, dp(4), 0, dp(2));
        return textView;
    }

    private void showConnectionDialog() {
        EditText input = input("Server URL");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(serverUrl());
        new AlertDialog.Builder(this)
                .setTitle("Connection")
                .setView(input)
                .setPositiveButton("Save", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (!value.isEmpty()) {
                        prefs.edit().putString(KEY_SERVER_URL, value).apply();
                        loadHistory();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void toggleStyle() {
        prefs.edit().putBoolean(KEY_DARK, !dark).apply();
        recreate();
    }

    private void updateQuota(int remaining) {
        if (remaining >= 0) {
            quotaText.setText(remaining + " of 3 thoughts left today. Thoughts stay active for 30 minutes.");
        }
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        submitButton.setEnabled(!loading);
        refreshButton.setEnabled(!loading);
    }

    private void showStatus(String message, boolean error) {
        statusText.setText(message);
        statusText.setTextColor(error ? palette.error : palette.primaryText);
    }

    private EditText input(String hint) {
        EditText editText = new EditText(this);
        editText.setHint(hint);
        editText.setTextSize(16);
        editText.setTextColor(palette.primaryText);
        editText.setHintTextColor(palette.secondaryText);
        editText.setPadding(dp(12), dp(10), dp(12), dp(10));
        editText.setBackgroundColor(palette.surface);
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

    private String serverUrl() {
        return prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL);
    }

    private String clientId() {
        return prefs.getString(KEY_CLIENT_ID, "");
    }

    private void ensureClientId() {
        if (prefs.getString(KEY_CLIENT_ID, "").isEmpty()) {
            prefs.edit().putString(KEY_CLIENT_ID, UUID.randomUUID().toString()).apply();
        }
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

    private static List<HistoryItem> parseHistory(String json) {
        List<HistoryItem> history = new ArrayList<>();
        int index = 0;
        while (true) {
            int textIndex = json.indexOf("\"text\":\"", index);
            if (textIndex < 0) {
                break;
            }
            String text = extractString(json, textIndex + "\"text\":\"".length());
            int count = extractJsonInt(json.substring(textIndex), "activeSimilarCount", 0);
            history.add(new HistoryItem(text, count));
            index = textIndex + 1;
        }
        return history;
    }

    private static int extractJsonInt(String json, String key, int fallback) {
        String needle = "\"" + key + "\":";
        int index = json.indexOf(needle);
        if (index < 0) {
            return fallback;
        }
        int start = index + needle.length();
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) {
            end++;
        }
        try {
            return Integer.parseInt(json.substring(start, end));
        } catch (NumberFormatException error) {
            return fallback;
        }
    }

    private static String extractJsonString(String json, String key) {
        String needle = "\"" + key + "\":\"";
        int index = json.indexOf(needle);
        if (index < 0) {
            return "";
        }
        return extractString(json, index + needle.length());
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

    private static final class HttpResult {
        final int status;
        final String body;

        HttpResult(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static final class ThoughtMatch {
        final double score;
        final String text;

        ThoughtMatch(double score, String text) {
            this.score = score;
            this.text = text;
        }
    }

    private static final class HistoryItem {
        final String text;
        final int activeSimilarCount;

        HistoryItem(String text, int activeSimilarCount) {
            this.text = text;
            this.activeSimilarCount = activeSimilarCount;
        }
    }

    private static final class Palette {
        final int background;
        final int surface;
        final int primaryText;
        final int secondaryText;
        final int accent;
        final int error;

        Palette(int background, int surface, int primaryText, int secondaryText, int accent, int error) {
            this.background = background;
            this.surface = surface;
            this.primaryText = primaryText;
            this.secondaryText = secondaryText;
            this.accent = accent;
            this.error = error;
        }

        static Palette forMode(boolean dark) {
            if (dark) {
                return new Palette(0xFF17191C, 0xFF24282D, 0xFFF3F0EA, 0xFFBAB5AD, 0xFF81B4FF, 0xFFFFB4AB);
            }
            return new Palette(0xFFF7F2EA, 0xFFFFFFFF, 0xFF1E1B18, 0xFF5E5851, 0xFF2D6CDF, 0xFFB3261E);
        }
    }
}
