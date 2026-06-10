package com.thinkinabout.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;

public final class ThoughtServer {
    private static final int DEFAULT_PORT = 8080;
    private static final int MAX_THOUGHT_LENGTH = 1000;

    private final Path dataFile;
    private final List<Thought> thoughts = new ArrayList<>();

    public ThoughtServer(Path dataFile) {
        this.dataFile = dataFile;
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        Path dataFile = args.length > 1 ? Path.of(args[1]) : Path.of("data", "thoughts.jsonl");

        ThoughtServer app = new ThoughtServer(dataFile);
        app.load();

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/health", app::handleHealth);
        server.createContext("/thoughts", app::handleThoughts);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        System.out.println("Thinkin' About server listening on http://0.0.0.0:" + port);
        System.out.println("Persisting thoughts to " + dataFile.toAbsolutePath());
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, jsonError("method_not_allowed"));
            return;
        }
        send(exchange, 200, "{\"ok\":true,\"thoughtCount\":" + thoughts.size() + "}");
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
        if (text.isEmpty()) {
            send(exchange, 400, jsonError("thought_required"));
            return;
        }
        if (text.length() > MAX_THOUGHT_LENGTH) {
            send(exchange, 400, jsonError("thought_too_long"));
            return;
        }

        Thought incoming = new Thought(UUID.randomUUID().toString(), text, Instant.now().toString());
        List<Match> matches;
        synchronized (thoughts) {
            matches = thoughts.stream()
                    .map(existing -> new Match(existing, similarity(text, existing.text())))
                    .filter(match -> match.score() > 0)
                    .sorted(Comparator.comparingDouble(Match::score).reversed())
                    .limit(5)
                    .toList();
            thoughts.add(incoming);
            append(incoming);
        }

        StringBuilder json = new StringBuilder();
        json.append("{\"thought\":").append(incoming.toJson()).append(",\"matches\":[");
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
        StringBuilder json = new StringBuilder("{\"thoughts\":[");
        synchronized (thoughts) {
            int start = Math.max(0, thoughts.size() - 50);
            for (int i = thoughts.size() - 1; i >= start; i--) {
                if (i < thoughts.size() - 1) {
                    json.append(',');
                }
                json.append(thoughts.get(i).toJson());
            }
        }
        json.append("]}");
        send(exchange, 200, json.toString());
    }

    private void load() throws IOException {
        if (!Files.exists(dataFile)) {
            return;
        }
        try (BufferedReader reader = Files.newBufferedReader(dataFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String id = extractJsonString(line, "id");
                String text = extractJsonString(line, "text");
                String createdAt = extractJsonString(line, "createdAt");
                if (!id.isEmpty() && !text.isEmpty() && !createdAt.isEmpty()) {
                    thoughts.add(new Thought(id, text, createdAt));
                }
            }
        }
    }

    private void append(Thought thought) throws IOException {
        Files.createDirectories(dataFile.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(dataFile, StandardCharsets.UTF_8,
                Files.exists(dataFile) ? java.nio.file.StandardOpenOption.APPEND : java.nio.file.StandardOpenOption.CREATE)) {
            writer.write(thought.toJson());
            writer.newLine();
        }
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

    private record Thought(String id, String text, String createdAt) {
        String toJson() {
            return "{\"id\":\"" + escape(id) + "\",\"text\":\"" + escape(text) + "\",\"createdAt\":\"" + escape(createdAt) + "\"}";
        }
    }

    private record Match(Thought thought, double score) {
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
