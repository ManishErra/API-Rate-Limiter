package com.ratelimiter;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP Handler implementing REST API endpoints and static resource delivery
 * using Java's built-in jdk.httpserver.
 */
public class ApiHandler implements HttpHandler {

    private final RateLimiter rateLimiter;
    private final Path staticResourcePath;

    public ApiHandler(RateLimiter rateLimiter) {
        this(rateLimiter, Paths.get("src", "main", "resources", "static"));
    }

    public ApiHandler(RateLimiter rateLimiter, Path staticResourcePath) {
        this.rateLimiter = rateLimiter;
        this.staticResourcePath = staticResourcePath;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase();
        String path = exchange.getRequestURI().getPath();

        try {
            switch (path) {
                case "/api/state" -> handleState(exchange, method);
                case "/api/request" -> handleRequest(exchange, method);
                case "/api/config" -> handleConfig(exchange, method);
                case "/api/reset" -> handleReset(exchange, method);
                default -> handleStatic(exchange, method, path);
            }
        } catch (Exception e) {
            e.printStackTrace();
            sendJson(exchange, 500, "{\"error\":\"Internal Server Error: " + escapeJson(e.getMessage()) + "\"}");
        }
    }

    // ----------------------------------------------------------------------
    // API Endpoint Handlers
    // ----------------------------------------------------------------------

    /**
     * GET /api/state
     * Removes expired requests and returns active queue, configuration, and statistics.
     */
    private void handleState(HttpExchange exchange, String method) throws IOException {
        if (!"GET".equals(method)) {
            sendJson(exchange, 405, "{\"error\":\"Method Not Allowed. Use GET.\"}");
            return;
        }

        RateLimiter.StateSnapshot state = rateLimiter.getState();
        String json = stateToJson(state);
        sendJson(exchange, 200, json);
    }

    /**
     * POST /api/request
     * Processes one incoming request through the sliding window rate limiter.
     * Returns 200 OK when accepted, or 429 Too Many Requests when blocked.
     */
    private void handleRequest(HttpExchange exchange, String method) throws IOException {
        if (!"POST".equals(method)) {
            sendJson(exchange, 405, "{\"error\":\"Method Not Allowed. Use POST.\"}");
            return;
        }

        RateLimiter.RequestResult result = rateLimiter.processRequest();
        RateLimiter.StateSnapshot state = rateLimiter.getState();

        String json = requestResultToJson(result, state);
        int statusCode = result.getHttpStatusCode(); // 200 for ACCEPTED, 429 for BLOCKED
        sendJson(exchange, statusCode, json);
    }

    /**
     * POST /api/config
     * Updates max requests and time window, and resets simulation.
     * Body format: {"maxRequests": 5, "windowSeconds": 10}
     */
    private void handleConfig(HttpExchange exchange, String method) throws IOException {
        if (!"POST".equals(method)) {
            sendJson(exchange, 405, "{\"error\":\"Method Not Allowed. Use POST.\"}");
            return;
        }

        String body = readRequestBody(exchange);
        Integer maxReq = extractIntField(body, "maxRequests");
        Integer windowSec = extractIntField(body, "windowSeconds");

        if (maxReq == null || windowSec == null) {
            sendJson(exchange, 400, "{\"error\":\"Invalid request body. Expected JSON: {\\\"maxRequests\\\": number, \\\"windowSeconds\\\": number}\"}");
            return;
        }

        try {
            rateLimiter.updateConfig(maxReq, windowSec);
            RateLimiter.StateSnapshot state = rateLimiter.getState();
            String json = "{\"status\":\"OK\",\"message\":\"Configuration updated successfully and simulation reset.\",\"state\":" + stateToJson(state) + "}";
            sendJson(exchange, 200, json);
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    /**
     * POST /api/reset
     * Clears queue, counters, and history, keeping current configuration.
     */
    private void handleReset(HttpExchange exchange, String method) throws IOException {
        if (!"POST".equals(method)) {
            sendJson(exchange, 405, "{\"error\":\"Method Not Allowed. Use POST.\"}");
            return;
        }

        rateLimiter.reset();
        RateLimiter.StateSnapshot state = rateLimiter.getState();
        String json = "{\"status\":\"OK\",\"message\":\"Simulation reset successfully.\",\"state\":" + stateToJson(state) + "}";
        sendJson(exchange, 200, json);
    }

    // ----------------------------------------------------------------------
    // Static Resource Handler
    // ----------------------------------------------------------------------

    /**
     * Serves frontend files (HTML, CSS, JS) from classpath or filesystem.
     */
    private void handleStatic(HttpExchange exchange, String method, String path) throws IOException {
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            sendJson(exchange, 405, "{\"error\":\"Method Not Allowed.\"}");
            return;
        }

        String resourceName = path.equals("/") ? "/index.html" : path;

        // Strip leading slash for relative file lookup
        String relativeFile = resourceName.startsWith("/") ? resourceName.substring(1) : resourceName;

        byte[] content = loadStaticResource(relativeFile);

        if (content == null) {
            String notFound = "{\"error\":\"404 Not Found: " + escapeJson(path) + "\"}";
            sendJson(exchange, 404, notFound);
            return;
        }

        String contentType = determineContentType(resourceName);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");

        exchange.sendResponseHeaders(200, content.length);
        if (!"HEAD".equals(method)) {
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(content);
            }
        }
        exchange.close();
    }

    /**
     * Loads a static resource with strict real-path containment validation.
     * Prevents both ordinary directory traversal (..) and symbolic-link traversal.
     *
     * @param relativeName requested resource path relative to static root
     * @return file byte contents or null if invalid, inaccessible, or outside static root
     */
    public byte[] loadStaticResource(String relativeName) {
        if (relativeName == null || relativeName.isBlank()) {
            return null;
        }

        try {
            // 1. Filesystem check with Real-Path containment (resolves symlinks)
            if (Files.exists(staticResourcePath) && Files.isDirectory(staticResourcePath)) {
                Path realBase = staticResourcePath.toRealPath();
                Path candidate = realBase.resolve(relativeName).normalize();

                // Check candidate existence and ensure it's a regular file (reject directories)
                if (Files.exists(candidate) && !Files.isDirectory(candidate)) {
                    // Resolve file to its real canonical path (follows symlinks)
                    Path realFile = candidate.toRealPath();

                    // Real-path containment check: realFile MUST start with realBase
                    if (realFile.startsWith(realBase)) {
                        return Files.readAllBytes(realFile);
                    }
                    // If realFile resolves outside realBase (e.g., via symlink), reject
                }
            }

            // 2. Classpath fallback (used when running from packaged resources)
            // Disallow path traversal tokens in relativeName before querying classpath
            Path normalizedRelative = Paths.get(relativeName).normalize();
            if (normalizedRelative.isAbsolute() || normalizedRelative.startsWith("..") || relativeName.contains("..")) {
                return null;
            }

            String resourcePath = "/static/" + normalizedRelative.toString().replace('\\', '/');
            try (InputStream is = getClass().getResourceAsStream(resourcePath)) {
                if (is != null) {
                    return is.readAllBytes();
                }
            } catch (Exception ignored) {}

        } catch (Exception ignored) {}

        return null;
    }

    private String determineContentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=UTF-8";
        if (path.endsWith(".css")) return "text/css; charset=UTF-8";
        if (path.endsWith(".js")) return "application/javascript; charset=UTF-8";
        if (path.endsWith(".json")) return "application/json; charset=UTF-8";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    // ----------------------------------------------------------------------
    // JSON Serialization Helpers (Zero External Dependencies)
    // ----------------------------------------------------------------------

    public static String stateToJson(RateLimiter.StateSnapshot state) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");

        // config
        sb.append("\"config\":{")
                .append("\"maxRequests\":").append(state.getMaxRequests()).append(",")
                .append("\"windowSeconds\":").append(state.getWindowSeconds())
                .append("},");

        // stats
        sb.append("\"stats\":{")
                .append("\"totalRequests\":").append(state.getTotalRequests()).append(",")
                .append("\"acceptedRequests\":").append(state.getAcceptedRequests()).append(",")
                .append("\"blockedRequests\":").append(state.getBlockedRequests()).append(",")
                .append("\"activeRequests\":").append(state.getActiveRequests()).append(",")
                .append("\"maxRequests\":").append(state.getMaxRequests()).append(",")
                .append("\"windowSeconds\":").append(state.getWindowSeconds())
                .append("},");

        // queue
        sb.append("\"queue\":[");
        List<RateLimiter.QueueItem> queue = state.getQueue();
        for (int i = 0; i < queue.size(); i++) {
            RateLimiter.QueueItem item = queue.get(i);
            if (i > 0) sb.append(",");
            sb.append("{")
                    .append("\"requestId\":").append(item.getRequestId()).append(",")
                    .append("\"ageSeconds\":").append(String.format(Locale.US, "%.2f", item.getAgeSeconds())).append(",")
                    .append("\"remainingSeconds\":").append(String.format(Locale.US, "%.2f", item.getRemainingSeconds())).append(",")
                    .append("\"progressPercent\":").append(String.format(Locale.US, "%.1f", item.getProgressPercent())).append(",")
                    .append("\"isFront\":").append(item.isFront()).append(",")
                    .append("\"isRear\":").append(item.isRear())
                    .append("}");
        }
        sb.append("],");

        // history
        sb.append("\"history\":[");
        List<RateLimiter.RequestResult> history = state.getRecentHistory();
        for (int i = 0; i < history.size(); i++) {
            RateLimiter.RequestResult h = history.get(i);
            if (i > 0) sb.append(",");
            sb.append("{")
                    .append("\"requestId\":").append(h.getRequestId()).append(",")
                    .append("\"status\":\"").append(h.getStatus()).append("\",")
                    .append("\"message\":\"").append(escapeJson(h.getMessage())).append("\",")
                    .append("\"timestamp\":\"").append(escapeJson(h.getFormattedTime())).append("\",")
                    .append("\"httpCode\":").append(h.getHttpStatusCode())
                    .append("}");
        }
        sb.append("]");

        sb.append("}");
        return sb.toString();
    }

    public static String requestResultToJson(RateLimiter.RequestResult result, RateLimiter.StateSnapshot state) {
        return "{" +
                "\"requestId\":" + result.getRequestId() + "," +
                "\"status\":\"" + result.getStatus() + "\"," +
                "\"message\":\"" + escapeJson(result.getMessage()) + "\"," +
                "\"timestamp\":\"" + escapeJson(result.getFormattedTime()) + "\"," +
                "\"httpCode\":" + result.getHttpStatusCode() + "," +
                "\"state\":" + stateToJson(state) +
                "}";
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 32) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static Integer extractIntField(String json, String field) {
        if (json == null) return null;
        Pattern pattern = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*(-?\\d+)");
        Matcher matcher = pattern.matcher(json);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private String readRequestBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int read;
            while ((read = is.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            return baos.toString(StandardCharsets.UTF_8);
        }
    }

    private void sendJson(HttpExchange exchange, int statusCode, String jsonResponse) throws IOException {
        byte[] bytes = jsonResponse.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
        exchange.close();
    }
}
