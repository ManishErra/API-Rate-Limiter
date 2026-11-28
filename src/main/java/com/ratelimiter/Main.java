package com.ratelimiter;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

/**
 * Application Entry Point.
 *
 * Bootstraps the built-in Java HTTP server (jdk.httpserver) on port 8080,
 * registers REST API routes, and serves the static frontend assets.
 */
public class Main {

    public static final int DEFAULT_PORT = 8080;
    public static final int DEFAULT_MAX_REQUESTS = 5;
    public static final int DEFAULT_WINDOW_SECONDS = 10;

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                System.err.println("Warning: Invalid port argument '" + args[0] + "'. Defaulting to " + DEFAULT_PORT);
            }
        } else {
            String envPort = System.getenv("PORT");
            if (envPort != null && !envPort.isBlank()) {
                try {
                    port = Integer.parseInt(envPort.trim());
                } catch (NumberFormatException ignored) {}
            }
        }

        try {
            // Initialize Core Rate Limiter DSA Engine
            RateLimiter rateLimiter = new RateLimiter(DEFAULT_MAX_REQUESTS, DEFAULT_WINDOW_SECONDS);
            ApiHandler apiHandler = new ApiHandler(rateLimiter);

            // Create built-in JDK HTTP Server bound strictly to loopback (127.0.0.1)
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.setExecutor(Executors.newFixedThreadPool(10));

            // Register API and Static File Routes
            server.createContext("/api/state", apiHandler);
            server.createContext("/api/request", apiHandler);
            server.createContext("/api/config", apiHandler);
            server.createContext("/api/reset", apiHandler);
            server.createContext("/", apiHandler);

            // Graceful shutdown hook
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                System.out.println("\n[Server] Shutting down Rate Limiter Simulator...");
                server.stop(1);
                System.out.println("[Server] Stopped.");
            }));

            server.start();

            printBanner(port, DEFAULT_MAX_REQUESTS, DEFAULT_WINDOW_SECONDS);

        } catch (IOException e) {
            System.err.println("FATAL: Failed to start HTTP server on port " + port + ": " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static void printBanner(int port, int maxRequests, int windowSeconds) {
        System.out.println();
        System.out.println("======================================================================");
        System.out.println("            API RATE LIMITER SIMULATOR (Java 17+ / jdk.httpserver)    ");
        System.out.println("======================================================================");
        System.out.println("  Core DSA Structure  : ArrayDeque<Long> (FIFO Queue)");
        System.out.println("  Rate Limiting Logic : Sliding Window Log Algorithm");
        System.out.println("  Initial Config      : " + maxRequests + " max requests / " + windowSeconds + " seconds window");
        System.out.println("----------------------------------------------------------------------");
        System.out.println("  Server URL          : http://localhost:" + port);
        System.out.println("  State API           : http://localhost:" + port + "/api/state");
        System.out.println("  Request API         : http://localhost:" + port + "/api/request (POST)");
        System.out.println("----------------------------------------------------------------------");
        System.out.println("  Ready! Open http://localhost:" + port + " in your browser.");
        System.out.println("  Press Ctrl+C to terminate the server.");
        System.out.println("======================================================================");
        System.out.println();
    }
}
