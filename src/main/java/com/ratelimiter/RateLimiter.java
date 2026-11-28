package com.ratelimiter;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;

/**
 * Core Data Structures and Algorithms class: Sliding Window Rate Limiter.
 *
 * This class implements a thread-safe sliding window log rate limiting algorithm
 * backed by Java's ArrayDeque (FIFO Queue).
 *
 * DSA Concepts Used:
 * 1. Queue (FIFO - First-In-First-Out):
 *    Requests are queued in the exact chronological order of their arrival.
 * 2. ArrayDeque:
 *    A resizable array implementation of the Deque interface. Unlike LinkedList,
 *    it has lower memory overhead, excellent CPU cache locality, and guaranteed
 *    O(1) amortized time complexity for insertion at tail (addLast) and deletion
 *    at head (removeFirst).
 * 3. Sliding Window:
 *    Instead of fixed time buckets that suffer from burst boundary issues,
 *    a sliding window continuously measures the elapsed time from (now - windowDuration).
 *    Expired requests older than windowDuration are popped from the head of the queue.
 */
public class RateLimiter {

    /**
     * Request Status enumeration.
     */
    public enum RequestStatus {
        ACCEPTED,
        BLOCKED
    }

    /**
     * Immutable result of processing an incoming request.
     */
    public static class RequestResult {
        private final long requestId;
        private final RequestStatus status;
        private final String message;
        private final long timestampNs;
        private final String formattedTime;
        private final int httpStatusCode;

        public RequestResult(long requestId, RequestStatus status, String message,
                             long timestampNs, String formattedTime, int httpStatusCode) {
            this.requestId = requestId;
            this.status = status;
            this.message = message;
            this.timestampNs = timestampNs;
            this.formattedTime = formattedTime;
            this.httpStatusCode = httpStatusCode;
        }

        public long getRequestId() { return requestId; }
        public RequestStatus getStatus() { return status; }
        public String getMessage() { return message; }
        public long getTimestampNs() { return timestampNs; }
        public String getFormattedTime() { return formattedTime; }
        public int getHttpStatusCode() { return httpStatusCode; }
    }

    /**
     * Data Transfer Object for an active request currently occupying a slot in the queue.
     */
    public static class QueueItem {
        private final long requestId;
        private final double ageSeconds;
        private final double remainingSeconds;
        private final double progressPercent;
        private final boolean isFront;
        private final boolean isRear;

        public QueueItem(long requestId, double ageSeconds, double remainingSeconds,
                         double progressPercent, boolean isFront, boolean isRear) {
            this.requestId = requestId;
            this.ageSeconds = ageSeconds;
            this.remainingSeconds = remainingSeconds;
            this.progressPercent = progressPercent;
            this.isFront = isFront;
            this.isRear = isRear;
        }

        public long getRequestId() { return requestId; }
        public double getAgeSeconds() { return ageSeconds; }
        public double getRemainingSeconds() { return remainingSeconds; }
        public double getProgressPercent() { return progressPercent; }
        public boolean isFront() { return isFront; }
        public boolean isRear() { return isRear; }
    }

    /**
     * Data Transfer Object representing the full state of the rate limiter.
     */
    public static class StateSnapshot {
        private final int maxRequests;
        private final int windowSeconds;
        private final long totalRequests;
        private final long acceptedRequests;
        private final long blockedRequests;
        private final int activeRequests;
        private final List<QueueItem> queue;
        private final List<RequestResult> recentHistory;

        public StateSnapshot(int maxRequests, int windowSeconds, long totalRequests,
                             long acceptedRequests, long blockedRequests, int activeRequests,
                             List<QueueItem> queue, List<RequestResult> recentHistory) {
            this.maxRequests = maxRequests;
            this.windowSeconds = windowSeconds;
            this.totalRequests = totalRequests;
            this.acceptedRequests = acceptedRequests;
            this.blockedRequests = blockedRequests;
            this.activeRequests = activeRequests;
            this.queue = queue;
            this.recentHistory = recentHistory;
        }

        public int getMaxRequests() { return maxRequests; }
        public int getWindowSeconds() { return windowSeconds; }
        public long getTotalRequests() { return totalRequests; }
        public long getAcceptedRequests() { return acceptedRequests; }
        public long getBlockedRequests() { return blockedRequests; }
        public int getActiveRequests() { return activeRequests; }
        public List<QueueItem> getQueue() { return queue; }
        public List<RequestResult> getRecentHistory() { return recentHistory; }
    }

    // -------------------------------------------------------------
    // Configuration Parameters
    // -------------------------------------------------------------
    public static final int MIN_MAX_REQUESTS = 1;
    public static final int MAX_MAX_REQUESTS = 20;
    public static final int MIN_WINDOW_SECONDS = 1;
    public static final int MAX_WINDOW_SECONDS = 60;
    private static final int MAX_HISTORY_SIZE = 20;

    private int maxRequests;
    private int windowSeconds;

    // -------------------------------------------------------------
    // Core Queue Data Structures
    // -------------------------------------------------------------
    /**
     * Primary FIFO queue storing timestamps of accepted requests in nanoseconds.
     * Front of queue (head) contains the oldest accepted timestamp.
     * Rear of queue (tail) contains the most recently accepted timestamp.
     */
    private final ArrayDeque<Long> requestQueue = new ArrayDeque<>();

    /**
     * Parallel FIFO queue tracking the sequential request IDs corresponding
     * to the timestamps stored in requestQueue.
     */
    private final ArrayDeque<Long> requestIdQueue = new ArrayDeque<>();

    // -------------------------------------------------------------
    // Counters & History
    // -------------------------------------------------------------
    private long totalRequests = 0;
    private long acceptedRequests = 0;
    private long blockedRequests = 0;
    private final List<RequestResult> history = new ArrayList<>();

    // -------------------------------------------------------------
    // Clock & Time Provider (Injectable for Deterministic Tests)
    // -------------------------------------------------------------
    private final NanoClock clock;
    private final Supplier<String> timeFormatter;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /**
     * Default constructor using System.nanoTime() and local system clock.
     */
    public RateLimiter(int maxRequests, int windowSeconds) {
        this(maxRequests, windowSeconds, NanoClock.system(), null);
    }

    /**
     * Constructor allowing custom clock injection for deterministic testing.
     */
    public RateLimiter(int maxRequests, int windowSeconds, NanoClock clock) {
        this(maxRequests, windowSeconds, clock, null);
    }

    /**
     * Full constructor with custom monotonic clock and wall-clock time supplier.
     */
    public RateLimiter(int maxRequests, int windowSeconds, NanoClock clock, Supplier<String> timeFormatter) {
        validateConfig(maxRequests, windowSeconds);
        this.maxRequests = maxRequests;
        this.windowSeconds = windowSeconds;
        this.clock = (clock != null) ? clock : NanoClock.system();
        this.timeFormatter = (timeFormatter != null) ? timeFormatter : () -> LocalTime.now().format(TIME_FORMAT);
    }

    // -------------------------------------------------------------
    // Core Queue Operations Required by Prompt
    // -------------------------------------------------------------

    /**
     * Operation 1: addLast(timestamp)
     * Adds a newly accepted request timestamp to the rear (tail) of the queue.
     * Time complexity: Amortized O(1).
     */
    public synchronized void addLast(long timestamp) {
        requestQueue.addLast(timestamp);
        requestIdQueue.addLast(totalRequests);
    }

    /**
     * Helper operation: addLast with explicit requestId.
     */
    private synchronized void addLast(long timestamp, long requestId) {
        requestQueue.addLast(timestamp);
        requestIdQueue.addLast(requestId);
    }

    /**
     * Operation 2: peekFirst()
     * Checks the oldest accepted request timestamp at the front (head) of the queue
     * without removing it.
     * Time complexity: O(1).
     */
    public synchronized Long peekFirst() {
        return requestQueue.peekFirst();
    }

    /**
     * Operation 3: removeFirst()
     * Removes and returns the oldest expired request timestamp from the front (head) of the queue.
     * Time complexity: O(1).
     */
    public synchronized Long removeFirst() {
        if (!requestIdQueue.isEmpty()) {
            requestIdQueue.removeFirst();
        }
        return requestQueue.removeFirst();
    }

    // -------------------------------------------------------------
    // Sliding Window Algorithm
    // -------------------------------------------------------------

    /**
     * Core Algorithm:
     * Removes all expired requests whose age exceeds the configured windowDuration.
     *
     * The sliding window condition:
     * currentTime - oldestRequestTime >= windowDuration
     *
     * While condition holds, pop from head using removeFirst().
     */
    private void removeExpired(long currentTime) {
        long windowDurationNs = (long) windowSeconds * 1_000_000_000L;

        while (!requestQueue.isEmpty()) {
            Long oldestRequestTime = peekFirst();
            if (oldestRequestTime != null && (currentTime - oldestRequestTime >= windowDurationNs)) {
                // Oldest request has expired, remove it from the head of the FIFO queue
                removeFirst();
            } else {
                // Since queue is strictly ordered by arrival time (FIFO),
                // if the oldest hasn't expired, none of the subsequent ones have.
                break;
            }
        }
    }

    /**
     * Processes an incoming request through the sliding window rate limiter.
     *
     * Algorithm steps:
     * 1. Get current monotonic timestamp using clock.nanoTime().
     * 2. Calculate configured time window in nanoseconds.
     * 3. Check oldest timestamp in the queue.
     * 4. While oldest request is outside the time window, remove using removeFirst().
     * 5. Check current queue size.
     * 6. If queue size < maxRequests:
     *      Add current timestamp using addLast().
     *      Return ACCEPTED.
     * 7. Otherwise:
     *      Return BLOCKED.
     *      Do not add rejected request to the queue.
     *
     * @return RequestResult with status, status code, and explanatory message
     */
    public synchronized RequestResult processRequest() {
        long currentTime = clock.nanoTime();
        totalRequests++;
        long currentRequestId = totalRequests;
        String formattedTime = timeFormatter.get();

        // Step 3 & 4: Remove all expired requests
        removeExpired(currentTime);

        long windowDurationNs = (long) windowSeconds * 1_000_000_000L;

        // Step 5: Check current queue size
        if (requestQueue.size() < maxRequests) {
            // Step 6: Queue has available capacity -> ACCEPT
            addLast(currentTime, currentRequestId);
            acceptedRequests++;

            String msg = String.format("Request #%d ACCEPTED. Active queue: %d/%d slots used.",
                    currentRequestId, requestQueue.size(), maxRequests);
            RequestResult result = new RequestResult(currentRequestId, RequestStatus.ACCEPTED,
                    msg, currentTime, formattedTime, 200);
            addHistory(result);
            return result;
        } else {
            // Step 7: Queue is full -> BLOCK
            blockedRequests++;

            long oldestTime = peekFirst();
            long elapsedNs = currentTime - oldestTime;
            double remainingWaitSec = Math.max(0.1, (windowDurationNs - elapsedNs) / 1_000_000_000.0);

            String msg = String.format("Request #%d BLOCKED! Limit of %d requests per %ds reached. Slot opens in ~%.1fs.",
                    currentRequestId, maxRequests, windowSeconds, remainingWaitSec);
            RequestResult result = new RequestResult(currentRequestId, RequestStatus.BLOCKED,
                    msg, currentTime, formattedTime, 429);
            addHistory(result);
            return result;
        }
    }

    /**
     * Periodic cleanup of expired requests.
     * Called by GET /api/state to ensure active queue representation is always fresh.
     */
    public synchronized void cleanupExpired() {
        long currentTime = clock.nanoTime();
        removeExpired(currentTime);
    }

    /**
     * Returns a snapshot of the current state for visualization and dashboard API.
     */
    public synchronized StateSnapshot getState() {
        long currentTime = clock.nanoTime();
        // Remove expired requests before generating state
        removeExpired(currentTime);

        long windowDurationNs = (long) windowSeconds * 1_000_000_000L;
        List<QueueItem> queueItems = new ArrayList<>();

        Iterator<Long> timeIter = requestQueue.iterator();
        Iterator<Long> idIter = requestIdQueue.iterator();

        int index = 0;
        int totalInQueue = requestQueue.size();

        while (timeIter.hasNext() && idIter.hasNext()) {
            long ts = timeIter.next();
            long id = idIter.next();

            long elapsedNs = Math.max(0, currentTime - ts);
            double ageSec = elapsedNs / 1_000_000_000.0;
            double remainingSec = Math.max(0.0, (windowDurationNs - elapsedNs) / 1_000_000_000.0);
            double progress = Math.min(100.0, (ageSec / (double) windowSeconds) * 100.0);

            boolean isFront = (index == 0);
            boolean isRear = (index == totalInQueue - 1);

            queueItems.add(new QueueItem(id, ageSec, remainingSec, progress, isFront, isRear));
            index++;
        }

        // Return a copy of recent history (newest first for UI table display)
        List<RequestResult> historyCopy = new ArrayList<>(history);
        Collections.reverse(historyCopy);

        return new StateSnapshot(
                maxRequests,
                windowSeconds,
                totalRequests,
                acceptedRequests,
                blockedRequests,
                requestQueue.size(),
                queueItems,
                historyCopy
        );
    }

    /**
     * Updates configuration parameters and cleanly resets the simulation state.
     *
     * @param newMaxRequests new request limit (1 to 20)
     * @param newWindowSeconds new time window in seconds (1 to 60)
     */
    public synchronized void updateConfig(int newMaxRequests, int newWindowSeconds) {
        validateConfig(newMaxRequests, newWindowSeconds);
        this.maxRequests = newMaxRequests;
        this.windowSeconds = newWindowSeconds;
        reset();
    }

    /**
     * Resets active queue, counters, and history, while preserving current configuration.
     */
    public synchronized void reset() {
        requestQueue.clear();
        requestIdQueue.clear();
        totalRequests = 0;
        acceptedRequests = 0;
        blockedRequests = 0;
        history.clear();
    }

    // -------------------------------------------------------------
    // Helper Methods
    // -------------------------------------------------------------

    private void addHistory(RequestResult result) {
        history.add(result);
        if (history.size() > MAX_HISTORY_SIZE) {
            history.remove(0);
        }
    }

    public static void validateConfig(int maxRequests, int windowSeconds) {
        if (maxRequests < MIN_MAX_REQUESTS || maxRequests > MAX_MAX_REQUESTS) {
            throw new IllegalArgumentException(String.format(
                    "Maximum requests must be between %d and %d (received %d)",
                    MIN_MAX_REQUESTS, MAX_MAX_REQUESTS, maxRequests));
        }
        if (windowSeconds < MIN_WINDOW_SECONDS || windowSeconds > MAX_WINDOW_SECONDS) {
            throw new IllegalArgumentException(String.format(
                    "Time window must be between %d and %d seconds (received %d)",
                    MIN_WINDOW_SECONDS, MAX_WINDOW_SECONDS, windowSeconds));
        }
    }

    // Getters for internal state inspection
    public synchronized int getMaxRequests() { return maxRequests; }
    public synchronized int getWindowSeconds() { return windowSeconds; }
    public synchronized long getTotalRequests() { return totalRequests; }
    public synchronized long getAcceptedRequests() { return acceptedRequests; }
    public synchronized long getBlockedRequests() { return blockedRequests; }
    public synchronized int getQueueSize() { return requestQueue.size(); }
    public synchronized int getRequestIdQueueSize() { return requestIdQueue.size(); }
    public synchronized boolean isQueueEmpty() { return requestQueue.isEmpty(); }
}
