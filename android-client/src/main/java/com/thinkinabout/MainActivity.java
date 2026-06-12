package com.thinkinabout;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowInsets;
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
    private static final String KEY_CLIENT_ID = "client_id";
    private static final String KEY_DARK = "dark";
    private static final String KEY_LANGUAGE = "language";
    private static final String DEFAULT_SERVER_URL = BuildConfig.DEFAULT_SERVER_URL;
    private static final int MAX_THOUGHT_LENGTH = 1000;
    private static final int HISTORY_RETRY_DELAY_MS = 5000;
    private static final Language[] LANGUAGES = new Language[]{
            new Language("en", "English", false),
            new Language("ru", "Русский", false),
            new Language("es", "Español", false),
            new Language("zh", "中文", false),
            new Language("hi", "हिन्दी", false),
            new Language("ar", "العربية", true),
            new Language("pt", "Português", false),
            new Language("fr", "Français", false),
            new Language("de", "Deutsch", false),
            new Language("ja", "日本語", false)
    };

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private EditText thoughtInput;
    private Button submitButton;
    private Button refreshButton;
    private ProgressBar progressBar;
    private TextView statusText;
    private TextView quotaText;
    private TextView counterText;
    private LinearLayout matchesList;
    private LinearLayout historyList;
    private Palette palette;
    private Language language;
    private boolean dark;
    private boolean loading;
    private boolean historyRetryScheduled;

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ensureClientId();
        dark = prefs.getBoolean(KEY_DARK, false);
        language = languageByCode(prefs.getString(KEY_LANGUAGE, Locale.getDefault().getLanguage()));
        palette = Palette.forMode(dark);
        getWindow().setStatusBarColor(palette.statusBar);
        getWindow().setNavigationBarColor(palette.background);
        getWindow().getDecorView().setLayoutDirection(language.rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        setContentView(createContent());
        loadHistory();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(dark ? tr("lightStyle") : tr("darkStyle")).setOnMenuItemClickListener(item -> {
            toggleStyle();
            return true;
        });
        menu.add(tr("languageMenu")).setOnMenuItemClickListener(item -> {
            showLanguageDialog();
            return true;
        });
        menu.add(tr("refreshHistoryMenu")).setOnMenuItemClickListener(item -> {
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
        scroll.setClipToPadding(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int baseLeft = dp(20);
        int baseTop = dp(22);
        int baseRight = dp(20);
        int baseBottom = dp(24);
        root.setPadding(baseLeft, baseTop, baseRight, baseBottom);
        root.setLayoutDirection(language.rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT
        ));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(
                    baseLeft + insets.getSystemWindowInsetLeft(),
                    baseTop + insets.getSystemWindowInsetTop(),
                    baseRight + insets.getSystemWindowInsetRight(),
                    baseBottom + insets.getSystemWindowInsetBottom()
            );
            return insets;
        });
        root.requestApplyInsets();

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));
        hero.setBackground(gradient(palette.heroStart, palette.heroEnd, dp(22)));
        root.addView(hero, spacingParams());

        TextView title = text(tr("appTitle"), 31, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        hero.addView(title);

        TextView subtitle = text(tr("subtitle"), 15, palette.heroText);
        subtitle.setPadding(0, dp(8), 0, dp(14));
        hero.addView(subtitle);

        quotaText = pill(tr("quotaInitial"), palette.heroPill, 0xFFFFFFFF);
        hero.addView(quotaText);

        TextView prompt = sectionTitle(tr("newThought"));
        LinearLayout.LayoutParams promptParams = spacingParams();
        promptParams.topMargin = dp(22);
        root.addView(prompt, promptParams);

        thoughtInput = input(tr("inputHint"));
        thoughtInput.setMinLines(5);
        thoughtInput.setMaxLines(8);
        thoughtInput.setGravity(Gravity.TOP | Gravity.START);
        thoughtInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        LinearLayout.LayoutParams inputParams = spacingParams();
        inputParams.topMargin = dp(8);
        root.addView(thoughtInput, inputParams);

        counterText = text("0 / " + MAX_THOUGHT_LENGTH, 12, palette.secondaryText);
        counterText.setGravity(Gravity.END);
        counterText.setPadding(0, dp(6), 0, 0);
        root.addView(counterText, spacingParams());
        thoughtInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence value, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence value, int start, int before, int count) {
                updateCounter(value.length());
            }

            @Override
            public void afterTextChanged(Editable value) {
            }
        });

        submitButton = new Button(this);
        submitButton.setText(tr("compare"));
        submitButton.setAllCaps(false);
        submitButton.setTextSize(16);
        submitButton.setTextColor(0xFFFFFFFF);
        submitButton.setTypeface(Typeface.DEFAULT_BOLD);
        submitButton.setPadding(dp(12), dp(12), dp(12), dp(12));
        submitButton.setBackground(rounded(palette.accent, dp(16)));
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

        statusText = text("", 14, palette.primaryText);
        statusText.setPadding(dp(14), dp(10), dp(14), dp(10));
        statusText.setVisibility(View.GONE);
        root.addView(statusText);

        TextView matchesTitle = sectionTitle(tr("closest"));
        LinearLayout.LayoutParams matchesTitleParams = spacingParams();
        matchesTitleParams.topMargin = dp(16);
        root.addView(matchesTitle, matchesTitleParams);
        matchesList = new LinearLayout(this);
        matchesList.setOrientation(LinearLayout.VERTICAL);
        root.addView(matchesList, spacingParams());

        LinearLayout historyHeader = new LinearLayout(this);
        historyHeader.setOrientation(LinearLayout.HORIZONTAL);
        historyHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams historyHeaderParams = spacingParams();
        historyHeaderParams.topMargin = dp(24);
        root.addView(historyHeader, historyHeaderParams);

        TextView historyTitle = sectionTitle(tr("history"));
        historyHeader.addView(historyTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        refreshButton = new Button(this);
        refreshButton.setText(tr("refresh"));
        refreshButton.setAllCaps(false);
        refreshButton.setTextSize(13);
        refreshButton.setTextColor(palette.accent);
        refreshButton.setBackground(rounded(palette.buttonSecondary, dp(14)));
        refreshButton.setMinHeight(dp(42));
        refreshButton.setPadding(dp(12), dp(8), dp(12), dp(8));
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
            showStatus(tr("emptyThought"), true);
            return;
        }
        if (thought.length() > MAX_THOUGHT_LENGTH) {
            showStatus(format("tooLong", MAX_THOUGHT_LENGTH), true);
            return;
        }

        setLoading(true);
        showStatus("", false);
        matchesList.removeAllViews();

        network.execute(() -> {
            try {
                String accountId = ensureServerAccount(serverUrl(), clientId());
                saveClientId(accountId);
                HttpResult result = postThought(serverUrl(), accountId, thought);
                if (result.status == 429) {
                    String resetAt = extractJsonString(result.body, "resetAt");
                    main.post(() -> showStatus(format("dailyLimit", resetAt), true));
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
                main.post(() -> showStatus(format("serverError", error.getMessage()), true));
            } finally {
                main.post(() -> setLoading(false));
            }
        });
    }

    private void loadHistory() {
        historyRetryScheduled = false;
        setLoading(true);
        showHistoryLoading();
        network.execute(() -> {
            try {
                String accountId = ensureServerAccount(serverUrl(), clientId());
                saveClientId(accountId);
                String response = getHistory(serverUrl(), accountId);
                List<HistoryItem> history = parseHistory(response);
                main.post(() -> {
                    historyRetryScheduled = false;
                    showHistory(history);
                });
            } catch (Exception error) {
                main.post(() -> {
                    showHistoryWaiting();
                    scheduleHistoryRetry();
                });
            } finally {
                main.post(() -> setLoading(false));
            }
        });
    }

    private static String ensureServerAccount(String server, String clientId) throws IOException {
        HttpResult result = postAccount(server, clientId);
        if (result.status == 404) {
            return clientId;
        }
        if (result.status >= 400) {
            throw new IOException("HTTP " + result.status + " " + result.body);
        }
        String accountId = extractJsonString(result.body, "id");
        return accountId.isEmpty() ? clientId : accountId;
    }

    private static HttpResult postAccount(String server, String clientId) throws IOException {
        URL url = new URL(trimSlash(server) + "/accounts");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(10000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");

        byte[] body = ("{\"clientId\":\"" + escapeJson(clientId) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }

        int status = connection.getResponseCode();
        String response = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
        return new HttpResult(status, response);
    }

    private void scheduleHistoryRetry() {
        if (historyRetryScheduled) {
            return;
        }
        historyRetryScheduled = true;
        main.postDelayed(this::loadHistory, HISTORY_RETRY_DELAY_MS);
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
            showStatus(tr("savedNoMatches"), false);
            addEmpty(matchesList, tr("emptyMatches"));
            return;
        }

        showStatus(tr("savedMatches"), false);
        for (ThoughtMatch match : matches) {
            addCard(matchesList, format("similarPercent", Math.round(match.score * 100.0)), match.text, match.score);
        }
    }

    private void showHistory(List<HistoryItem> history) {
        historyList.removeAllViews();
        if (history.isEmpty()) {
            addEmpty(historyList, tr("emptyHistory"));
            return;
        }
        for (HistoryItem item : history) {
            String count = item.activeSimilarCount == 1
                    ? tr("oneSimilar")
                    : format("manySimilar", item.activeSimilarCount);
            addCard(historyList, count, item.text, -1.0);
        }
    }

    private void showHistoryLoading() {
        historyList.removeAllViews();
        addEmpty(historyList, tr("historyLoading"));
    }

    private void showHistoryWaiting() {
        historyList.removeAllViews();
        addEmpty(historyList, tr("historyWaiting"));
    }

    private void addCard(LinearLayout parent, String label, String body, double score) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(palette.surface, dp(18), palette.stroke));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView top = pill(label, palette.chip, palette.accent);
        card.addView(top);

        TextView content = text(body, 16, palette.primaryText);
        content.setPadding(0, dp(10), 0, 0);
        card.addView(content);

        if (score >= 0) {
            card.addView(scoreBar(score));
        }

        LinearLayout.LayoutParams params = spacingParams();
        params.topMargin = dp(10);
        parent.addView(card, params);
    }

    private void addEmpty(LinearLayout parent, String message) {
        TextView empty = text(message, 15, palette.secondaryText);
        empty.setPadding(dp(16), dp(14), dp(16), dp(14));
        empty.setBackground(rounded(palette.emptySurface, dp(16), palette.stroke));
        parent.addView(empty, spacingParams());
    }

    private TextView sectionTitle(String label) {
        TextView textView = text(label, 18, palette.primaryText);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setPadding(0, dp(4), 0, dp(2));
        return textView;
    }

    private void toggleStyle() {
        prefs.edit().putBoolean(KEY_DARK, !dark).apply();
        recreate();
    }

    private void showLanguageDialog() {
        String[] names = new String[LANGUAGES.length];
        int checked = 0;
        for (int i = 0; i < LANGUAGES.length; i++) {
            names[i] = LANGUAGES[i].name;
            if (LANGUAGES[i].code.equals(language.code)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(tr("languageTitle"))
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    prefs.edit().putString(KEY_LANGUAGE, LANGUAGES[which].code).apply();
                    dialog.dismiss();
                    recreate();
                })
                .setNegativeButton(tr("cancel"), null)
                .show();
    }

    private void updateQuota(int remaining) {
        if (remaining >= 0) {
            quotaText.setText(format("quotaRemaining", remaining));
        }
    }

    private void setLoading(boolean loading) {
        this.loading = loading;
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        boolean tooLong = thoughtInput.getText().toString().length() > MAX_THOUGHT_LENGTH;
        submitButton.setEnabled(!loading && !tooLong);
        submitButton.setAlpha(loading || tooLong ? 0.65f : 1.0f);
        refreshButton.setEnabled(!loading);
        refreshButton.setAlpha(loading ? 0.65f : 1.0f);
    }

    private void showStatus(String message, boolean error) {
        statusText.setText(message);
        statusText.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        statusText.setTextColor(error ? palette.error : palette.successText);
        statusText.setBackground(rounded(error ? palette.errorSurface : palette.successSurface, dp(16)));
    }

    private EditText input(String hint) {
        EditText editText = new EditText(this);
        editText.setHint(hint);
        editText.setTextSize(16);
        editText.setTextColor(palette.primaryText);
        editText.setHintTextColor(palette.secondaryText);
        editText.setPadding(dp(14), dp(12), dp(14), dp(12));
        editText.setBackground(rounded(palette.surface, dp(18), palette.stroke));
        return editText;
    }

    private TextView text(String value, int sp, int color) {
        TextView textView = new TextView(this);
        textView.setText(value);
        textView.setTextSize(sp);
        textView.setTextColor(color);
        textView.setLineSpacing(0, 1.15f);
        textView.setGravity(language != null && language.rtl ? Gravity.RIGHT : Gravity.LEFT);
        return textView;
    }

    private TextView pill(String value, int background, int foreground) {
        TextView textView = text(value, 13, foreground);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setPadding(dp(12), dp(7), dp(12), dp(7));
        textView.setBackground(rounded(background, dp(999)));
        return textView;
    }

    private View scoreBar(double score) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(rounded(palette.track, dp(999)));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8)
        );
        trackParams.topMargin = dp(12);
        track.setLayoutParams(trackParams);

        View fill = new View(this);
        fill.setBackground(rounded(palette.accentWarm, dp(999)));
        int weight = Math.max(1, Math.min(100, (int) Math.round(score * 100.0)));
        track.addView(fill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight));
        View remainder = new View(this);
        track.addView(remainder, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 100 - weight));
        return track;
    }

    private void updateCounter(int length) {
        counterText.setText(length + " / " + MAX_THOUGHT_LENGTH);
        counterText.setTextColor(length > MAX_THOUGHT_LENGTH ? palette.error : palette.secondaryText);
        submitButton.setEnabled(!loading && length <= MAX_THOUGHT_LENGTH);
        submitButton.setAlpha(loading || length > MAX_THOUGHT_LENGTH ? 0.65f : 1.0f);
    }

    private LinearLayout.LayoutParams spacingParams() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private GradientDrawable rounded(int color, int radius, int stroke) {
        GradientDrawable drawable = rounded(color, radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private GradientDrawable gradient(int start, int end, int radius) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{start, end}
        );
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String serverUrl() {
        return DEFAULT_SERVER_URL;
    }

    private String clientId() {
        return prefs.getString(KEY_CLIENT_ID, "");
    }

    private void saveClientId(String clientId) {
        if (!clientId.isEmpty() && !clientId.equals(clientId())) {
            prefs.edit().putString(KEY_CLIENT_ID, clientId).apply();
        }
    }

    private void ensureClientId() {
        if (prefs.getString(KEY_CLIENT_ID, "").isEmpty()) {
            prefs.edit().putString(KEY_CLIENT_ID, UUID.randomUUID().toString()).apply();
        }
    }

    private static Language languageByCode(String code) {
        for (Language candidate : LANGUAGES) {
            if (candidate.code.equals(code)) {
                return candidate;
            }
        }
        return LANGUAGES[0];
    }

    private String tr(String key) {
        return translation(language.code, key);
    }

    private String format(String key, Object... args) {
        return String.format(language.locale(), tr(key), args);
    }

    private static String translation(String code, String key) {
        switch (code) {
            case "ru":
                switch (key) {
                    case "appTitle": return "Thinkin' About";
                    case "subtitle": return "Запишите мысль, сравните её с активными идеями рядом и сохраните историю.";
                    case "quotaInitial": return "3 мысли сегодня. Активны 30 минут.";
                    case "newThought": return "Новая мысль";
                    case "inputHint": return "О чём вы думаете?";
                    case "compare": return "Опубликовать";
                    case "closest": return "Самые близкие мысли";
                    case "history": return "Ваша история";
                    case "refresh": return "Обновить";
                    case "lightStyle": return "Светлая тема";
                    case "darkStyle": return "Тёмная тема";
                    case "languageMenu": return "Язык";
                    case "languageTitle": return "Выберите язык";
                    case "refreshHistoryMenu": return "Обновить историю";
                    case "cancel": return "Отмена";
                    case "emptyThought": return "Сначала введите мысль.";
                    case "tooLong": return "Не больше %d символов.";
                    case "dailyLimit": return "Дневной лимит достигнут. Попробуйте после %s UTC.";
                    case "serverError": return "Сервер недоступен: %s";
                    case "historyError": return "Не удалось загрузить историю: %s";
                    case "historyLoading": return "Загрузка истории...";
                    case "historyWaiting": return "Ждём соединение. История появится автоматически.";
                    case "savedNoMatches": return "Сохранено. Похожих активных мыслей пока нет.";
                    case "savedMatches": return "Сохранено. Самые близкие активные мысли:";
                    case "emptyMatches": return "Совпадений пока нет. Попробуйте другую мысль, пока эта активна.";
                    case "emptyHistory": return "Мыслей пока нет. Отправленные мысли появятся здесь.";
                    case "similarPercent": return "%d%% похоже";
                    case "oneSimilar": return "1 похожая активная мысль";
                    case "manySimilar": return "%d похожих активных мыслей";
                    case "quotaRemaining": return "Осталось %d из 3 сегодня. Активны 30 минут.";
                    default: return translation("en", key);
                }
            case "es":
                switch (key) {
                    case "subtitle": return "Escribe una idea, compárala con ideas activas cercanas y guarda tu historial.";
                    case "quotaInitial": return "3 ideas hoy. Activas 30 minutos.";
                    case "newThought": return "Nueva idea";
                    case "inputHint": return "¿En qué estás pensando?";
                    case "compare": return "Publicar";
                    case "closest": return "Ideas activas cercanas";
                    case "history": return "Tu historial";
                    case "refresh": return "Actualizar";
                    case "lightStyle": return "Tema claro";
                    case "darkStyle": return "Tema oscuro";
                    case "languageMenu": return "Idioma";
                    case "languageTitle": return "Elegir idioma";
                    case "refreshHistoryMenu": return "Actualizar historial";
                    case "cancel": return "Cancelar";
                    case "emptyThought": return "Escribe una idea primero.";
                    case "tooLong": return "Máximo %d caracteres.";
                    case "dailyLimit": return "Límite diario alcanzado. Intenta después de %s UTC.";
                    case "serverError": return "No se pudo llegar al servidor: %s";
                    case "historyError": return "No se pudo cargar el historial: %s";
                    case "historyLoading": return "Cargando historial...";
                    case "historyWaiting": return "Esperando conexión. El historial aparecerá automáticamente.";
                    case "savedNoMatches": return "Guardado. No hay ideas activas similares ahora.";
                    case "savedMatches": return "Guardado. Ideas activas más cercanas:";
                    case "emptyMatches": return "Aún no hay coincidencias. Prueba otra idea mientras esta está activa.";
                    case "emptyHistory": return "Aún no hay ideas. Tus ideas enviadas aparecerán aquí.";
                    case "similarPercent": return "%d%% similar";
                    case "oneSimilar": return "1 idea activa similar";
                    case "manySimilar": return "%d ideas activas similares";
                    case "quotaRemaining": return "Quedan %d de 3 hoy. Activas 30 minutos.";
                    default: return translation("en", key);
                }
            case "zh":
                switch (key) {
                    case "subtitle": return "写下一个想法，与附近的活跃想法比较，并保存你的记录。";
                    case "quotaInitial": return "今天可发 3 个想法。活跃 30 分钟。";
                    case "newThought": return "新想法";
                    case "inputHint": return "你在想什么？";
                    case "compare": return "发布";
                    case "closest": return "最接近的活跃想法";
                    case "history": return "你的历史";
                    case "refresh": return "刷新";
                    case "lightStyle": return "浅色主题";
                    case "darkStyle": return "深色主题";
                    case "languageMenu": return "语言";
                    case "languageTitle": return "选择语言";
                    case "refreshHistoryMenu": return "刷新历史";
                    case "cancel": return "取消";
                    case "emptyThought": return "请先输入一个想法。";
                    case "tooLong": return "请控制在 %d 个字符以内。";
                    case "dailyLimit": return "已达到每日限制。请在 %s UTC 后再试。";
                    case "serverError": return "无法连接服务器：%s";
                    case "historyError": return "无法加载历史：%s";
                    case "historyLoading": return "正在加载历史...";
                    case "historyWaiting": return "正在等待连接。历史会自动显示。";
                    case "savedNoMatches": return "已保存。目前没有相似的活跃想法。";
                    case "savedMatches": return "已保存。最接近的活跃想法：";
                    case "emptyMatches": return "还没有匹配。在它活跃时试试另一个想法。";
                    case "emptyHistory": return "还没有想法。你提交的想法会显示在这里。";
                    case "similarPercent": return "%d%% 相似";
                    case "oneSimilar": return "1 个相似活跃想法";
                    case "manySimilar": return "%d 个相似活跃想法";
                    case "quotaRemaining": return "今天还剩 %d/3。活跃 30 分钟。";
                    default: return translation("en", key);
                }
            case "hi":
                switch (key) {
                    case "subtitle": return "एक विचार लिखें, सक्रिय विचारों से मिलाएं, और अपना इतिहास रखें।";
                    case "quotaInitial": return "आज 3 विचार। 30 मिनट तक सक्रिय।";
                    case "newThought": return "नया विचार";
                    case "inputHint": return "आप क्या सोच रहे हैं?";
                    case "compare": return "प्रकाशित करें";
                    case "closest": return "सबसे करीबी सक्रिय विचार";
                    case "history": return "आपका इतिहास";
                    case "refresh": return "रीफ्रेश";
                    case "lightStyle": return "हल्की थीम";
                    case "darkStyle": return "गहरी थीम";
                    case "languageMenu": return "भाषा";
                    case "languageTitle": return "भाषा चुनें";
                    case "refreshHistoryMenu": return "इतिहास रीफ्रेश";
                    case "cancel": return "रद्द करें";
                    case "emptyThought": return "पहले एक विचार लिखें।";
                    case "tooLong": return "%d अक्षरों से कम रखें।";
                    case "dailyLimit": return "दैनिक सीमा पूरी हो गई। %s UTC के बाद कोशिश करें।";
                    case "serverError": return "सर्वर नहीं मिला: %s";
                    case "historyError": return "इतिहास लोड नहीं हुआ: %s";
                    case "historyLoading": return "इतिहास लोड हो रहा है...";
                    case "historyWaiting": return "कनेक्शन का इंतजार है। इतिहास अपने आप दिखेगा।";
                    case "savedNoMatches": return "सहेजा गया। अभी कोई मिलता-जुलता सक्रिय विचार नहीं है।";
                    case "savedMatches": return "सहेजा गया। सबसे करीबी सक्रिय विचार:";
                    case "emptyMatches": return "अभी कोई मैच नहीं। इसके सक्रिय रहते दूसरा विचार आजमाएं।";
                    case "emptyHistory": return "अभी कोई विचार नहीं। भेजे गए विचार यहां दिखेंगे।";
                    case "similarPercent": return "%d%% समान";
                    case "oneSimilar": return "1 समान सक्रिय विचार";
                    case "manySimilar": return "%d समान सक्रिय विचार";
                    case "quotaRemaining": return "आज 3 में से %d बचे। 30 मिनट सक्रिय।";
                    default: return translation("en", key);
                }
            case "ar":
                switch (key) {
                    case "subtitle": return "اكتب فكرة، قارنها بالأفكار النشطة القريبة، واحتفظ بسجلك.";
                    case "quotaInitial": return "3 أفكار اليوم. نشطة لمدة 30 دقيقة.";
                    case "newThought": return "فكرة جديدة";
                    case "inputHint": return "بماذا تفكر؟";
                    case "compare": return "نشر";
                    case "closest": return "أقرب الأفكار النشطة";
                    case "history": return "سجلك";
                    case "refresh": return "تحديث";
                    case "lightStyle": return "النمط الفاتح";
                    case "darkStyle": return "النمط الداكن";
                    case "languageMenu": return "اللغة";
                    case "languageTitle": return "اختر اللغة";
                    case "refreshHistoryMenu": return "تحديث السجل";
                    case "cancel": return "إلغاء";
                    case "emptyThought": return "اكتب فكرة أولا.";
                    case "tooLong": return "اجعلها أقل من %d حرف.";
                    case "dailyLimit": return "تم بلوغ الحد اليومي. حاول بعد %s UTC.";
                    case "serverError": return "تعذر الوصول إلى الخادم: %s";
                    case "historyError": return "تعذر تحميل السجل: %s";
                    case "historyLoading": return "جار تحميل السجل...";
                    case "historyWaiting": return "بانتظار الاتصال. سيظهر السجل تلقائيا.";
                    case "savedNoMatches": return "تم الحفظ. لا توجد أفكار نشطة مشابهة الآن.";
                    case "savedMatches": return "تم الحفظ. أقرب الأفكار النشطة:";
                    case "emptyMatches": return "لا توجد مطابقات بعد. جرب فكرة أخرى وهي نشطة.";
                    case "emptyHistory": return "لا توجد أفكار بعد. ستظهر أفكارك هنا.";
                    case "similarPercent": return "%d%% مشابه";
                    case "oneSimilar": return "فكرة نشطة مشابهة واحدة";
                    case "manySimilar": return "%d أفكار نشطة مشابهة";
                    case "quotaRemaining": return "بقي %d من 3 اليوم. نشطة 30 دقيقة.";
                    default: return translation("en", key);
                }
            case "pt":
                switch (key) {
                    case "subtitle": return "Escreva um pensamento, compare com ideias ativas e guarde seu histórico.";
                    case "quotaInitial": return "3 pensamentos hoje. Ativos por 30 minutos.";
                    case "newThought": return "Novo pensamento";
                    case "inputHint": return "No que você está pensando?";
                    case "compare": return "Publicar";
                    case "closest": return "Pensamentos ativos próximos";
                    case "history": return "Seu histórico";
                    case "refresh": return "Atualizar";
                    case "lightStyle": return "Tema claro";
                    case "darkStyle": return "Tema escuro";
                    case "languageMenu": return "Idioma";
                    case "languageTitle": return "Escolher idioma";
                    case "refreshHistoryMenu": return "Atualizar histórico";
                    case "cancel": return "Cancelar";
                    case "emptyThought": return "Escreva um pensamento primeiro.";
                    case "tooLong": return "Use até %d caracteres.";
                    case "dailyLimit": return "Limite diário atingido. Tente após %s UTC.";
                    case "serverError": return "Não foi possível acessar o servidor: %s";
                    case "historyError": return "Não foi possível carregar o histórico: %s";
                    case "historyLoading": return "Carregando histórico...";
                    case "historyWaiting": return "Aguardando conexão. O histórico aparecerá automaticamente.";
                    case "savedNoMatches": return "Salvo. Não há pensamentos ativos similares agora.";
                    case "savedMatches": return "Salvo. Pensamentos ativos mais próximos:";
                    case "emptyMatches": return "Ainda sem combinações. Tente outro pensamento enquanto este está ativo.";
                    case "emptyHistory": return "Ainda não há pensamentos. Seus envios aparecerão aqui.";
                    case "similarPercent": return "%d%% similar";
                    case "oneSimilar": return "1 pensamento ativo similar";
                    case "manySimilar": return "%d pensamentos ativos similares";
                    case "quotaRemaining": return "Restam %d de 3 hoje. Ativos por 30 minutos.";
                    default: return translation("en", key);
                }
            case "fr":
                switch (key) {
                    case "subtitle": return "Notez une pensée, comparez-la aux idées actives et gardez votre historique.";
                    case "quotaInitial": return "3 pensées aujourd'hui. Actives 30 minutes.";
                    case "newThought": return "Nouvelle pensée";
                    case "inputHint": return "À quoi pensez-vous ?";
                    case "compare": return "Publier";
                    case "closest": return "Pensées actives proches";
                    case "history": return "Votre historique";
                    case "refresh": return "Actualiser";
                    case "lightStyle": return "Thème clair";
                    case "darkStyle": return "Thème sombre";
                    case "languageMenu": return "Langue";
                    case "languageTitle": return "Choisir la langue";
                    case "refreshHistoryMenu": return "Actualiser l'historique";
                    case "cancel": return "Annuler";
                    case "emptyThought": return "Saisissez d'abord une pensée.";
                    case "tooLong": return "Limitez à %d caractères.";
                    case "dailyLimit": return "Limite quotidienne atteinte. Réessayez après %s UTC.";
                    case "serverError": return "Serveur inaccessible : %s";
                    case "historyError": return "Impossible de charger l'historique : %s";
                    case "historyLoading": return "Chargement de l'historique...";
                    case "historyWaiting": return "En attente de connexion. L'historique apparaîtra automatiquement.";
                    case "savedNoMatches": return "Enregistré. Aucune pensée active similaire pour l'instant.";
                    case "savedMatches": return "Enregistré. Pensées actives les plus proches :";
                    case "emptyMatches": return "Aucune correspondance. Essayez une autre pensée pendant qu'elle est active.";
                    case "emptyHistory": return "Aucune pensée pour l'instant. Vos envois apparaîtront ici.";
                    case "similarPercent": return "%d%% similaire";
                    case "oneSimilar": return "1 pensée active similaire";
                    case "manySimilar": return "%d pensées actives similaires";
                    case "quotaRemaining": return "%d sur 3 restantes aujourd'hui. Actives 30 minutes.";
                    default: return translation("en", key);
                }
            case "de":
                switch (key) {
                    case "subtitle": return "Notiere einen Gedanken, vergleiche ihn mit aktiven Ideen und behalte den Verlauf.";
                    case "quotaInitial": return "3 Gedanken heute. 30 Minuten aktiv.";
                    case "newThought": return "Neuer Gedanke";
                    case "inputHint": return "Woran denkst du?";
                    case "compare": return "Veröffentlichen";
                    case "closest": return "Nächste aktive Gedanken";
                    case "history": return "Dein Verlauf";
                    case "refresh": return "Aktualisieren";
                    case "lightStyle": return "Helles Design";
                    case "darkStyle": return "Dunkles Design";
                    case "languageMenu": return "Sprache";
                    case "languageTitle": return "Sprache wählen";
                    case "refreshHistoryMenu": return "Verlauf aktualisieren";
                    case "cancel": return "Abbrechen";
                    case "emptyThought": return "Gib zuerst einen Gedanken ein.";
                    case "tooLong": return "Maximal %d Zeichen.";
                    case "dailyLimit": return "Tageslimit erreicht. Versuch es nach %s UTC.";
                    case "serverError": return "Server nicht erreichbar: %s";
                    case "historyError": return "Verlauf konnte nicht geladen werden: %s";
                    case "historyLoading": return "Verlauf wird geladen...";
                    case "historyWaiting": return "Warte auf Verbindung. Der Verlauf erscheint automatisch.";
                    case "savedNoMatches": return "Gespeichert. Derzeit keine ähnlichen aktiven Gedanken.";
                    case "savedMatches": return "Gespeichert. Nächste aktive Gedanken:";
                    case "emptyMatches": return "Noch keine Treffer. Probiere einen anderen Gedanken, solange dieser aktiv ist.";
                    case "emptyHistory": return "Noch keine Gedanken. Deine Einträge erscheinen hier.";
                    case "similarPercent": return "%d%% ähnlich";
                    case "oneSimilar": return "1 ähnlicher aktiver Gedanke";
                    case "manySimilar": return "%d ähnliche aktive Gedanken";
                    case "quotaRemaining": return "%d von 3 heute übrig. 30 Minuten aktiv.";
                    default: return translation("en", key);
                }
            case "ja":
                switch (key) {
                    case "subtitle": return "思いついたことを書き、近いアクティブな考えと比べて履歴に残します。";
                    case "quotaInitial": return "今日は3件まで。30分間アクティブ。";
                    case "newThought": return "新しい考え";
                    case "inputHint": return "何を考えていますか？";
                    case "compare": return "公開";
                    case "closest": return "近いアクティブな考え";
                    case "history": return "履歴";
                    case "refresh": return "更新";
                    case "lightStyle": return "ライトテーマ";
                    case "darkStyle": return "ダークテーマ";
                    case "languageMenu": return "言語";
                    case "languageTitle": return "言語を選択";
                    case "refreshHistoryMenu": return "履歴を更新";
                    case "cancel": return "キャンセル";
                    case "emptyThought": return "まず考えを入力してください。";
                    case "tooLong": return "%d文字以内にしてください。";
                    case "dailyLimit": return "今日の上限に達しました。%s UTC後に再試行してください。";
                    case "serverError": return "サーバーに接続できません: %s";
                    case "historyError": return "履歴を読み込めません: %s";
                    case "historyLoading": return "履歴を読み込み中...";
                    case "historyWaiting": return "接続を待っています。履歴は自動的に表示されます。";
                    case "savedNoMatches": return "保存しました。今は似たアクティブな考えがありません。";
                    case "savedMatches": return "保存しました。近いアクティブな考え:";
                    case "emptyMatches": return "まだ一致がありません。この考えが有効な間に別の考えを試してください。";
                    case "emptyHistory": return "まだ考えはありません。送信した考えがここに表示されます。";
                    case "similarPercent": return "%d%% 類似";
                    case "oneSimilar": return "似たアクティブな考え 1件";
                    case "manySimilar": return "似たアクティブな考え %d件";
                    case "quotaRemaining": return "今日は残り%d/3件。30分間アクティブ。";
                    default: return translation("en", key);
                }
            default:
                switch (key) {
                    case "appTitle": return "Thinkin' About";
                    case "subtitle": return "Drop a thought, compare it with active minds nearby, and keep your recent ideas in one place.";
                    case "quotaInitial": return "3 thoughts today. Active for 30 minutes.";
                    case "newThought": return "New Thought";
                    case "inputHint": return "What are you thinking about?";
                    case "compare": return "Publish";
                    case "closest": return "Closest Active Thoughts";
                    case "history": return "Your History";
                    case "refresh": return "Refresh";
                    case "lightStyle": return "Light style";
                    case "darkStyle": return "Dark style";
                    case "languageMenu": return "Language";
                    case "languageTitle": return "Choose language";
                    case "refreshHistoryMenu": return "Refresh history";
                    case "cancel": return "Cancel";
                    case "emptyThought": return "Enter a thought first.";
                    case "tooLong": return "Keep it under %d characters.";
                    case "dailyLimit": return "Daily limit reached. You can post again after %s UTC.";
                    case "serverError": return "Could not reach the server: %s";
                    case "historyError": return "Could not load history: %s";
                    case "historyLoading": return "Loading history...";
                    case "historyWaiting": return "Waiting for connection. History will appear automatically.";
                    case "savedNoMatches": return "Saved. No similar active thoughts right now.";
                    case "savedMatches": return "Saved. Closest active thoughts:";
                    case "emptyMatches": return "No active matches yet. Try another thought while this one is live.";
                    case "emptyHistory": return "No thoughts yet. Your submitted thoughts will appear here.";
                    case "similarPercent": return "%d%% similar";
                    case "oneSimilar": return "1 similar active thought";
                    case "manySimilar": return "%d similar active thoughts";
                    case "quotaRemaining": return "%d of 3 thoughts left today. Active for 30 minutes.";
                    default: return key;
                }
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

    private static final class Language {
        final String code;
        final String name;
        final boolean rtl;

        Language(String code, String name, boolean rtl) {
            this.code = code;
            this.name = name;
            this.rtl = rtl;
        }

        Locale locale() {
            return Locale.forLanguageTag(code);
        }
    }

    private static final class Palette {
        final int background;
        final int surface;
        final int emptySurface;
        final int primaryText;
        final int secondaryText;
        final int accent;
        final int accentWarm;
        final int buttonSecondary;
        final int chip;
        final int track;
        final int stroke;
        final int error;
        final int errorSurface;
        final int successText;
        final int successSurface;
        final int heroStart;
        final int heroEnd;
        final int heroText;
        final int heroPill;
        final int statusBar;

        Palette(
                int background,
                int surface,
                int emptySurface,
                int primaryText,
                int secondaryText,
                int accent,
                int accentWarm,
                int buttonSecondary,
                int chip,
                int track,
                int stroke,
                int error,
                int errorSurface,
                int successText,
                int successSurface,
                int heroStart,
                int heroEnd,
                int heroText,
                int heroPill,
                int statusBar
        ) {
            this.background = background;
            this.surface = surface;
            this.emptySurface = emptySurface;
            this.primaryText = primaryText;
            this.secondaryText = secondaryText;
            this.accent = accent;
            this.accentWarm = accentWarm;
            this.buttonSecondary = buttonSecondary;
            this.chip = chip;
            this.track = track;
            this.stroke = stroke;
            this.error = error;
            this.errorSurface = errorSurface;
            this.successText = successText;
            this.successSurface = successSurface;
            this.heroStart = heroStart;
            this.heroEnd = heroEnd;
            this.heroText = heroText;
            this.heroPill = heroPill;
            this.statusBar = statusBar;
        }

        static Palette forMode(boolean dark) {
            if (dark) {
                return new Palette(
                        0xFF101722,
                        0xFF1B2533,
                        0xFF162131,
                        0xFFF6F8FF,
                        0xFFC3CEDB,
                        0xFF7CC7FF,
                        0xFFFFB86B,
                        0xFF24364B,
                        0xFF223247,
                        0xFF32455F,
                        0xFF314054,
                        0xFFFFB4AB,
                        0xFF3B2026,
                        0xFFBFF4D2,
                        0xFF173528,
                        0xFF3C6BFF,
                        0xFFE95F8B,
                        0xFFEAF1FF,
                        0x33FFFFFF,
                        0xFF243A70
                );
            }
            return new Palette(
                    0xFFF5F7FF,
                    0xFFFFFFFF,
                    0xFFEFF4FF,
                    0xFF172033,
                    0xFF5C667A,
                    0xFF2864D8,
                    0xFFFF8A3D,
                    0xFFE8F0FF,
                    0xFFEAF1FF,
                    0xFFDCE6F8,
                    0xFFD9E2F2,
                    0xFFB3261E,
                    0xFFFFE8E6,
                    0xFF0F7A45,
                    0xFFE7F8EE,
                    0xFF2F6BFF,
                    0xFFFF6B8B,
                    0xFFF7FBFF,
                    0x33FFFFFF,
                    0xFF2F6BFF
            );
        }
    }
}
