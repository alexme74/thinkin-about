package com.thinkinabout.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;

public final class ThoughtServer {
    private static final int DEFAULT_PORT = 8080;
    private static final int MAX_THOUGHT_LENGTH = 1000;
    private static final int DAILY_LIMIT = 3;
    private static final Duration ACTIVE_WINDOW = Duration.ofMinutes(30);

    private final Path dataFile;
    private final Path accountsFile;
    private final Map<String, UserAccount> accounts = new LinkedHashMap<>();
    private final List<Thought> thoughts = new ArrayList<>();

    public ThoughtServer(Path dataFile, Path accountsFile) {
        this.dataFile = dataFile;
        this.accountsFile = accountsFile;
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : envPort();
        Path dataFile = args.length > 1 ? Path.of(args[1]) : Path.of("data", "thoughts.jsonl");
        Path accountsFile = args.length > 2 ? Path.of(args[2]) : dataFile.resolveSibling("accounts.jsonl");

        ThoughtServer app = new ThoughtServer(dataFile, accountsFile);
        app.load();

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/health", app::handleHealth);
        server.createContext("/accounts", app::handleAccounts);
        server.createContext("/thoughts", app::handleThoughts);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        System.out.println("Thinkin' About server listening on http://0.0.0.0:" + port);
        System.out.println("Persisting accounts to " + accountsFile.toAbsolutePath());
        System.out.println("Persisting thoughts to " + dataFile.toAbsolutePath());
    }

    private static int envPort() {
        String port = System.getenv("PORT");
        if (port == null || port.isBlank()) {
            return DEFAULT_PORT;
        }
        return Integer.parseInt(port);
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, jsonError("method_not_allowed"));
            return;
        }
        send(exchange, 200, "{\"ok\":true,\"accountCount\":" + accounts.size()
                + ",\"thoughtCount\":" + thoughts.size()
                + ",\"dailyLimit\":" + DAILY_LIMIT
                + ",\"activeMinutes\":" + ACTIVE_WINDOW.toMinutes() + "}");
    }

    private void handleAccounts(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 405, jsonError("method_not_allowed"));
            return;
        }

        String body = readBody(exchange);
        String requestedId = extractJsonString(body, "clientId").trim();
        Instant now = Instant.now();
        UserAccount account;
        synchronized (accounts) {
            account = ensureAccount(requestedId, now);
        }
        send(exchange, 200, "{\"account\":" + account.toJson() + "}");
    }

    private void handleThoughts(HttpExchange exchange) throws IOException {
        if ("POST".equals(exchange.getRequestMethod())) {
            handleCreateThought(exchange);
            return;
        }
        if ("GET".equals(exchange.getRequestMethod())) {
            handleListThoughts(exchange);
            return;
        }
        send(exchange, 405, jsonError("method_not_allowed"));
    }

    private void handleCreateThought(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        String text = extractJsonString(body, "text").trim();
        String clientId = extractJsonString(body, "clientId").trim();
        if (text.isEmpty()) {
            send(exchange, 400, jsonError("thought_required"));
            return;
        }
        if (text.length() > MAX_THOUGHT_LENGTH) {
            send(exchange, 400, jsonError("thought_too_long"));
            return;
        }

        Instant now = Instant.now();
        UserAccount account;
        List<Match> matches;
        int remainingToday;
        int activeSimilarCount;
        Thought incoming;
        synchronized (accounts) {
            synchronized (thoughts) {
                account = ensureAccount(clientId, now);
                incoming = new Thought(UUID.randomUUID().toString(), account.id(), text, now.toString());
                int postsToday = countPostsToday(account.id(), now);
                if (postsToday >= DAILY_LIMIT) {
                    send(exchange, 429, "{\"error\":\"daily_limit_reached\",\"dailyLimit\":" + DAILY_LIMIT
                            + ",\"remainingToday\":0,\"resetAt\":\"" + nextUtcMidnight(now) + "\"}");
                    return;
                }
                matches = thoughts.stream()
                        .filter(existing -> !existing.clientId().equals(account.id()))
                        .filter(existing -> isActive(existing, now))
                        .map(existing -> new Match(existing, similarity(text, existing.text())))
                        .filter(match -> match.score() > 0)
                        .sorted(Comparator.comparingDouble(Match::score).reversed())
                        .limit(5)
                        .toList();
                thoughts.add(incoming);
                append(incoming);
                remainingToday = DAILY_LIMIT - postsToday - 1;
                activeSimilarCount = activeSimilarCount(incoming, now);
            }
        }

        StringBuilder json = new StringBuilder();
        json.append("{\"account\":").append(account.toJson())
                .append(",\"thought\":").append(incoming.toJson(activeSimilarCount))
                .append(",\"dailyLimit\":").append(DAILY_LIMIT)
                .append(",\"remainingToday\":").append(remainingToday)
                .append(",\"activeMinutes\":").append(ACTIVE_WINDOW.toMinutes())
                .append(",\"matches\":[");
        for (int i = 0; i < matches.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            Match match = matches.get(i);
            json.append("{\"score\":").append(String.format(Locale.US, "%.4f", match.score()))
                    .append(",\"thought\":").append(match.thought().toJson()).append('}');
        }
        json.append("]}");
        send(exchange, 201, json.toString());
    }

    private void handleListThoughts(HttpExchange exchange) throws IOException {
        String clientId = queryParams(exchange).getOrDefault("clientId", "");
        Instant now = Instant.now();
        UserAccount account;
        StringBuilder json = new StringBuilder("{\"thoughts\":[");
        synchronized (accounts) {
            synchronized (thoughts) {
                account = ensureAccount(clientId, now);
                int written = 0;
                for (int i = thoughts.size() - 1; i >= 0 && written < 50; i--) {
                    Thought thought = thoughts.get(i);
                    if (!thought.clientId().equals(account.id())) {
                        continue;
                    }
                    if (written > 0) {
                        json.append(',');
                    }
                    json.append(thought.toJson(activeSimilarCount(thought, now)));
                    written++;
                }
            }
        }
        json.append("],\"account\":").append(account.toJson())
                .append(",\"dailyLimit\":").append(DAILY_LIMIT)
                .append(",\"activeMinutes\":").append(ACTIVE_WINDOW.toMinutes())
                .append("}");
        send(exchange, 200, json.toString());
    }

    private void load() throws IOException {
        loadAccounts();
        loadThoughts();
        for (Thought thought : thoughts) {
            if (!accounts.containsKey(thought.clientId())) {
                UserAccount account = new UserAccount(thought.clientId(), thought.createdAt(), thought.createdAt());
                accounts.put(account.id(), account);
                appendAccount(account);
            }
        }
    }

    private void loadAccounts() throws IOException {
        if (!Files.exists(accountsFile)) {
            return;
        }
        try (BufferedReader reader = Files.newBufferedReader(accountsFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String id = extractJsonString(line, "id");
                String createdAt = extractJsonString(line, "createdAt");
                String lastSeenAt = extractJsonString(line, "lastSeenAt");
                if (!id.isEmpty() && !createdAt.isEmpty()) {
                    accounts.put(id, new UserAccount(id, createdAt, lastSeenAt.isEmpty() ? createdAt : lastSeenAt));
                }
            }
        }
    }

    private void loadThoughts() throws IOException {
        if (!Files.exists(dataFile)) {
            return;
        }
        try (BufferedReader reader = Files.newBufferedReader(dataFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String id = extractJsonString(line, "id");
                String clientId = extractJsonString(line, "clientId");
                String text = extractJsonString(line, "text");
                String createdAt = extractJsonString(line, "createdAt");
                if (!id.isEmpty() && !text.isEmpty() && !createdAt.isEmpty()) {
                    thoughts.add(new Thought(id, clientId.isEmpty() ? "legacy" : clientId, text, createdAt));
                }
            }
        }
    }

    private UserAccount ensureAccount(String requestedId, Instant now) throws IOException {
        String id = requestedId.isBlank() ? UUID.randomUUID().toString() : requestedId;
        UserAccount existing = accounts.get(id);
        if (existing != null) {
            UserAccount updated = new UserAccount(existing.id(), existing.createdAt(), now.toString());
            accounts.put(id, updated);
            return updated;
        }
        UserAccount created = new UserAccount(id, now.toString(), now.toString());
        accounts.put(id, created);
        appendAccount(created);
        return created;
    }

    private void append(Thought thought) throws IOException {
        Files.createDirectories(dataFile.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(dataFile, StandardCharsets.UTF_8,
                Files.exists(dataFile) ? java.nio.file.StandardOpenOption.APPEND : java.nio.file.StandardOpenOption.CREATE)) {
            writer.write(thought.toJson());
            writer.newLine();
        }
    }

    private void appendAccount(UserAccount account) throws IOException {
        Files.createDirectories(accountsFile.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(accountsFile, StandardCharsets.UTF_8,
                Files.exists(accountsFile) ? java.nio.file.StandardOpenOption.APPEND : java.nio.file.StandardOpenOption.CREATE)) {
            writer.write(account.toJson());
            writer.newLine();
        }
    }

    private int countPostsToday(String clientId, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        int count = 0;
        for (Thought thought : thoughts) {
            if (thought.clientId().equals(clientId)
                    && LocalDate.ofInstant(Instant.parse(thought.createdAt()), ZoneOffset.UTC).equals(today)) {
                count++;
            }
        }
        return count;
    }

    private int activeSimilarCount(Thought thought, Instant now) {
        int count = 0;
        for (Thought other : thoughts) {
            if (!other.id().equals(thought.id())
                    && !other.clientId().equals(thought.clientId())
                    && isActive(other, now)
                    && similarity(thought.text(), other.text()) > 0) {
                count++;
            }
        }
        return count;
    }

    private static boolean isActive(Thought thought, Instant now) {
        Instant createdAt = Instant.parse(thought.createdAt());
        return !createdAt.isAfter(now) && createdAt.isAfter(now.minus(ACTIVE_WINDOW));
    }

    private static Instant nextUtcMidnight(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private static double similarity(String left, String right) {
        Set<String> a = words(left);
        Set<String> b = words(right);
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        Set<String> intersection = new HashSet<>(a);
        intersection.retainAll(b);
        Set<String> union = new HashSet<>(a);
        union.addAll(b);
        return (double) intersection.size() / union.size();
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>();
        for (String token : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (token.length() >= 3) {
                words.add(token);
            }
        }
        return words;
    }

    private static Map<String, String> queryParams(HttpExchange exchange) {
        Map<String, String> params = new LinkedHashMap<>();
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals >= 0 ? pair.substring(0, equals) : pair;
            String value = equals >= 0 ? pair.substring(equals + 1) : "";
            params.put(urlDecode(key), urlDecode(value));
        }
        return params;
    }

    private static String urlDecode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStreamReader reader = new InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8)) {
            StringBuilder body = new StringBuilder();
            char[] buffer = new char[1024];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                body.append(buffer, 0, read);
            }
            return body.toString();
        }
    }

    private static String extractJsonString(String json, String key) {
        String needle = "\"" + key + "\"";
        int keyIndex = json.indexOf(needle);
        if (keyIndex < 0) {
            return "";
        }
        int colon = json.indexOf(':', keyIndex + needle.length());
        int start = json.indexOf('"', colon + 1);
        if (colon < 0 || start < 0) {
            return "";
        }
        StringBuilder value = new StringBuilder();
        boolean escaping = false;
        for (int i = start + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escaping) {
                value.append(switch (c) {
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case '"', '\\', '/' -> c;
                    default -> c;
                });
                escaping = false;
            } else if (c == '\\') {
                escaping = true;
            } else if (c == '"') {
                return value.toString();
            } else {
                value.append(c);
            }
        }
        return "";
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static String jsonError(String code) {
        return "{\"error\":\"" + code + "\"}";
    }

    private record Thought(String id, String clientId, String text, String createdAt) {
        String toJson() {
            return toJson(-1);
        }

        String toJson(int activeSimilarCount) {
            return "{\"id\":\"" + escape(id) + "\",\"clientId\":\"" + escape(clientId) + "\",\"text\":\""
                    + escape(text) + "\",\"createdAt\":\"" + escape(createdAt) + "\""
                    + (activeSimilarCount >= 0 ? ",\"activeSimilarCount\":" + activeSimilarCount : "")
                    + "}";
        }
    }

    private record Match(Thought thought, double score) {
    }

    private record UserAccount(String id, String createdAt, String lastSeenAt) {
        String toJson() {
            return "{\"id\":\"" + escape(id) + "\",\"createdAt\":\"" + escape(createdAt)
                    + "\",\"lastSeenAt\":\"" + escape(lastSeenAt) + "\"}";
        }
    }

    private static String escape(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
