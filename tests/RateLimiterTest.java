package tests;

import com.ratelimiter.ApiHandler;
import com.ratelimiter.NanoClock;
import com.ratelimiter.RateLimiter;
import com.ratelimiter.RateLimiter.RequestResult;
import com.ratelimiter.RateLimiter.RequestStatus;
import com.ratelimiter.RateLimiter.StateSnapshot;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic unit and integration tests for RateLimiter.
 *
 * Uses a fake clock (TestClock) to simulate time advancement without real delays.
 * Covers all requirements in Section 8 of the specification.
 */
public class RateLimiterTest {

    /**
     * Fake monotonic clock for deterministic testing.
     */
    static class TestClock implements NanoClock {
        private long currentNanoTime;

        public TestClock(long initialNanos) {
            this.currentNanoTime = initialNanos;
        }

        @Override
        public synchronized long nanoTime() {
            return currentNanoTime;
        }

        public synchronized void advanceSeconds(long seconds) {
            this.currentNanoTime += seconds * 1_000_000_000L;
        }

        public synchronized void advanceMillis(long millis) {
            this.currentNanoTime += millis * 1_000_000L;
        }

        public synchronized void advanceNanos(long nanos) {
            this.currentNanoTime += nanos;
        }

        public synchronized void setTimeNanos(long nanos) {
            this.currentNanoTime = nanos;
        }
    }

    private static int testsRun = 0;
    private static int testsPassed = 0;
    private static int testsFailed = 0;
    private static int testsSkipped = 0;

    /**
     * Exception thrown when a test cannot execute due to OS or environmental constraints.
     */
    public static class TestSkippedException extends RuntimeException {
        public TestSkippedException(String message) {
            super(message);
        }
    }

    public static void main(String[] args) {
        System.out.println("=================================================");
        System.out.println("  Running RateLimiter Core DSA & Integration Tests ");
        System.out.println("=================================================\n");

        runTest("1. Request accepted when queue is empty", RateLimiterTest::testInitialRequestAccepted);
        runTest("2. Requests accepted until limit is reached", RateLimiterTest::testAcceptUntilLimit);
        runTest("3. Additional request is blocked when limit is reached", RateLimiterTest::testAdditionalRequestBlocked);
        runTest("4. Request accepted after an earlier request expires", RateLimiterTest::testRequestAcceptedAfterExpiration);
        runTest("5. Multiple expired requests are removed correctly", RateLimiterTest::testMultipleExpiredRequestsRemoved);
        runTest("6. Changing configuration resets the simulation", RateLimiterTest::testConfigChangeResetsSimulation);
        runTest("7. Reset clears statistics and the queue", RateLimiterTest::testResetClearsQueueAndStats);
        runTest("8. Invalid configuration is rejected", RateLimiterTest::testInvalidConfigRejected);
        runTest("9. Thread-safe under concurrent requests", RateLimiterTest::testConcurrencySafety);
        runTest("10. Sliding window edge boundary condition", RateLimiterTest::testExactWindowBoundary);
        runTest("11. Dual-queue invariants (sizes, FIFO order, and blocked requests)", RateLimiterTest::testQueueInvariants);
        runTest("12. Symbolic link path traversal rejection (Real-Path validation)", RateLimiterTest::testSymbolicLinkPathTraversal);

        System.out.println("\n-------------------------------------------------");
        System.out.printf("Test Summary: %d Run, %d Passed, %d Failed, %d Skipped.%n",
                testsRun, testsPassed, testsFailed, testsSkipped);
        System.out.println("-------------------------------------------------");

        if (testsFailed > 0) {
            System.err.println("FAILED: Some tests did not pass.");
            System.exit(1);
        } else {
            System.out.println("SUCCESS: All executed tests passed successfully!");
        }
    }

    private static void runTest(String testName, Runnable test) {
        testsRun++;
        try {
            test.run();
            testsPassed++;
            System.out.printf("[PASS] %s%n", testName);
        } catch (TestSkippedException e) {
            testsSkipped++;
            System.out.printf("[SKIP] %s (%s)%n", testName, e.getMessage());
        } catch (Throwable t) {
            testsFailed++;
            System.err.printf("[FAIL] %s - %s%n", testName, t.getMessage());
            t.printStackTrace(System.err);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Assertion Failed: " + message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null && actual == null) return;
        if (expected != null && expected.equals(actual)) return;
        throw new AssertionError(String.format("Assertion Failed [%s] - Expected: %s, Actual: %s", message, expected, actual));
    }

    /**
     * Requirement 1: A request is accepted when the queue is empty.
     */
    static void testInitialRequestAccepted() {
        TestClock clock = new TestClock(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(5, 10, clock);

        assertTrue(limiter.isQueueEmpty(), "Queue should initially be empty");
        RequestResult result = limiter.processRequest();

        assertEquals(RequestStatus.ACCEPTED, result.getStatus(), "Initial request must be accepted");
        assertEquals(200, result.getHttpStatusCode(), "HTTP status code should be 200");
        assertEquals(1, limiter.getQueueSize(), "Queue size should be 1");
        assertEquals(1L, limiter.getTotalRequests(), "Total requests should be 1");
        assertEquals(1L, limiter.getAcceptedRequests(), "Accepted requests should be 1");
        assertEquals(0L, limiter.getBlockedRequests(), "Blocked requests should be 0");
    }

    /**
     * Requirement 2: Requests are accepted until the configured limit is reached.
     */
    static void testAcceptUntilLimit() {
        TestClock clock = new TestClock(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(5, 10, clock);

        for (int i = 1; i <= 5; i++) {
            RequestResult result = limiter.processRequest();
            assertEquals(RequestStatus.ACCEPTED, result.getStatus(), "Request #" + i + " should be accepted");
            assertEquals(i, limiter.getQueueSize(), "Queue size should match count");
            clock.advanceMillis(200); // 200ms between requests
        }

        assertEquals(5, limiter.getQueueSize(), "Queue should have reached limit of 5");
        assertEquals(5L, limiter.getAcceptedRequests(), "Accepted count should be 5");
        assertEquals(0L, limiter.getBlockedRequests(), "Blocked count should be 0");
    }

    /**
     * Requirement 3: An additional request is blocked.
     */
    static void testAdditionalRequestBlocked() {
        TestClock clock = new TestClock(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(3, 10, clock);

        // Fill capacity
        for (int i = 0; i < 3; i++) {
            assertEquals(RequestStatus.ACCEPTED, limiter.processRequest().getStatus(), "Capacity filling requests must be accepted");
        }

        // 4th request within window must be blocked
        RequestResult blocked = limiter.processRequest();
        assertEquals(RequestStatus.BLOCKED, blocked.getStatus(), "4th request must be blocked");
        assertEquals(429, blocked.getHttpStatusCode(), "Blocked request must return 429 status code");
        assertEquals(3, limiter.getQueueSize(), "Queue size must remain at capacity 3");
        assertEquals(4L, limiter.getTotalRequests(), "Total requests should be 4");
        assertEquals(3L, limiter.getAcceptedRequests(), "Accepted requests should be 3");
        assertEquals(1L, limiter.getBlockedRequests(), "Blocked requests should be 1");
    }

    /**
     * Requirement 4: A request is accepted after an earlier request expires.
     */
    static void testRequestAcceptedAfterExpiration() {
        TestClock clock = new TestClock(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(2, 5, clock); // 2 requests per 5 seconds

        // Request 1 at t=0s
        assertEquals(RequestStatus.ACCEPTED, limiter.processRequest().getStatus(), "Req 1 accepted");
        // Request 2 at t=1s
        clock.advanceSeconds(1);
        assertEquals(RequestStatus.ACCEPTED, limiter.processRequest().getStatus(), "Req 2 accepted");

        // Request 3 at t=2s (blocked)
        clock.advanceSeconds(1);
        assertEquals(RequestStatus.BLOCKED, limiter.processRequest().getStatus(), "Req 3 blocked at t=2s");

        // Advance to t=5.1s (Request 1 was at t=0s, window is 5s, so Req 1 has expired)
        clock.advanceMillis(3100); // t = 5.1s
        RequestResult resultAfterExpiry = limiter.processRequest();

        assertEquals(RequestStatus.ACCEPTED, resultAfterExpiry.getStatus(), "Request at t=5.1s must be accepted as Req 1 expired");
        assertEquals(2, limiter.getQueueSize(), "Queue should have 2 active requests (Req 2 and Req 4)");
    }

    /**
     * Requirement 5: Multiple expired requests are removed correctly.
     */
    static void testMultipleExpiredRequestsRemoved() {
        TestClock clock = new TestClock(0L); // Start at t=0
        RateLimiter limiter = new RateLimiter(5, 10, clock);

        // Send 5 requests at t=0, t=1, t=2, t=3, t=4
        for (int i = 0; i < 5; i++) {
            assertEquals(RequestStatus.ACCEPTED, limiter.processRequest().getStatus(), "Req accepted");
            if (i < 4) {
                clock.advanceSeconds(1); // Advance between requests so Req 5 is at t=4s
            }
        }
        // At this point:
        // Req 1 at t=0s
        // Req 2 at t=1s
        // Req 3 at t=2s
        // Req 4 at t=3s
        // Req 5 at t=4s
        assertEquals(5, limiter.getQueueSize(), "Queue should be full with 5 items");

        // Now set time to t=12.5s (elapsed 8.5s from t=4s)
        // Window = 10s
        // Req 1 (t=0s): age = 12.5s >= 10s -> EXPIRED
        // Req 2 (t=1s): age = 11.5s >= 10s -> EXPIRED
        // Req 3 (t=2s): age = 10.5s >= 10s -> EXPIRED
        // Req 4 (t=3s): age = 9.5s < 10s   -> ACTIVE
        // Req 5 (t=4s): age = 8.5s < 10s   -> ACTIVE
        clock.setTimeNanos(12_500_000_000L);

        limiter.cleanupExpired();
        assertEquals(2, limiter.getQueueSize(), "Exactly 3 expired requests should have been removed, leaving 2");

        StateSnapshot state = limiter.getState();
        assertEquals(2, state.getActiveRequests(), "Active requests in state must be 2");
        assertEquals(4L, state.getQueue().get(0).getRequestId(), "Front of queue should now be Request #4");
        assertEquals(5L, state.getQueue().get(1).getRequestId(), "Rear of queue should now be Request #5");
    }

    /**
     * Requirement 6: Changing configuration resets the simulation.
     */
    static void testConfigChangeResetsSimulation() {
        TestClock clock = new TestClock(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(5, 10, clock);

        limiter.processRequest();
        limiter.processRequest();
        assertEquals(2, limiter.getQueueSize(), "Should have 2 requests in queue");

        // Update config to 10 requests / 20 seconds
        limiter.updateConfig(10, 20);

        assertEquals(10, limiter.getMaxRequests(), "Max requests should be updated to 10");
        assertEquals(20, limiter.getWindowSeconds(), "Window seconds should be updated to 20");
        assertEquals(0, limiter.getQueueSize(), "Queue should be cleared on config change");
        assertEquals(0L, limiter.getTotalRequests(), "Total requests should be reset to 0");
        assertEquals(0L, limiter.getAcceptedRequests(), "Accepted requests should be reset to 0");
    }

    /**
     * Requirement 7: Reset clears statistics and the queue while preserving config.
     */
    static void testResetClearsQueueAndStats() {
        TestClock clock = new TestClock(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(8, 15, clock);

        for (int i = 0; i < 8; i++) {
            limiter.processRequest();
        }
        limiter.processRequest(); // 9th blocked

        assertEquals(9L, limiter.getTotalRequests(), "Total requests should be 9");
        assertEquals(8L, limiter.getAcceptedRequests(), "Accepted requests should be 8");
        assertEquals(1L, limiter.getBlockedRequests(), "Blocked requests should be 1");

        // Reset
        limiter.reset();

        assertEquals(8, limiter.getMaxRequests(), "Config maxRequests should be preserved");
        assertEquals(15, limiter.getWindowSeconds(), "Config windowSeconds should be preserved");
        assertEquals(0, limiter.getQueueSize(), "Queue must be empty after reset");
        assertEquals(0L, limiter.getTotalRequests(), "Total requests must be 0");
        assertEquals(0L, limiter.getAcceptedRequests(), "Accepted requests must be 0");
        assertEquals(0L, limiter.getBlockedRequests(), "Blocked requests must be 0");
    }

    /**
     * Requirement 8: Invalid configuration is rejected.
     */
    static void testInvalidConfigRejected() {
        // Test maxRequests out of bounds (<1 or >20)
        assertThrowsIllegalArgument(() -> new RateLimiter(0, 10), "maxRequests=0 should throw");
        assertThrowsIllegalArgument(() -> new RateLimiter(-5, 10), "maxRequests=-5 should throw");
        assertThrowsIllegalArgument(() -> new RateLimiter(21, 10), "maxRequests=21 should throw");

        // Test windowSeconds out of bounds (<1 or >60)
        assertThrowsIllegalArgument(() -> new RateLimiter(5, 0), "windowSeconds=0 should throw");
        assertThrowsIllegalArgument(() -> new RateLimiter(5, -1), "windowSeconds=-1 should throw");
        assertThrowsIllegalArgument(() -> new RateLimiter(5, 61), "windowSeconds=61 should throw");

        // Test updateConfig validation
        RateLimiter limiter = new RateLimiter(5, 10);
        assertThrowsIllegalArgument(() -> limiter.updateConfig(0, 10), "updateConfig(0, 10) should throw");
        assertThrowsIllegalArgument(() -> limiter.updateConfig(5, 65), "updateConfig(5, 65) should throw");
    }

    private static void assertThrowsIllegalArgument(Runnable runnable, String msg) {
        boolean thrown = false;
        try {
            runnable.run();
        } catch (IllegalArgumentException e) {
            thrown = true;
        }
        assertTrue(thrown, msg);
    }

    /**
     * Requirement 9: Handles multiple incoming concurrent requests safely.
     */
    static void testConcurrencySafety() {
        int threads = 10;
        int requestsPerThread = 50;
        RateLimiter limiter = new RateLimiter(15, 60);

        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(threads);

        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    for (int j = 0; j < requestsPerThread; j++) {
                        RequestResult res = limiter.processRequest();
                        if (res.getStatus() == RequestStatus.ACCEPTED) {
                            accepted.incrementAndGet();
                        } else {
                            blocked.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    endGate.countDown();
                }
            });
        }

        // Fire all threads at once
        startGate.countDown();
        try {
            endGate.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        executor.shutdown();

        int total = accepted.get() + blocked.get();
        assertEquals(threads * requestsPerThread, total, "All concurrent requests must be accounted for");
        assertEquals(limiter.getTotalRequests(), (long) total, "Limiter total must match thread total");
        assertEquals(limiter.getAcceptedRequests(), (long) accepted.get(), "Limiter accepted count must match");
        assertEquals(limiter.getBlockedRequests(), (long) blocked.get(), "Limiter blocked count must match");
        assertEquals(15, limiter.getQueueSize(), "Queue size cannot exceed capacity 15");
    }

    /**
     * Test 10: Exact sliding window boundary condition (currentTime - oldest == windowDuration).
     */
    static void testExactWindowBoundary() {
        TestClock clock = new TestClock(10_000_000_000L);
        RateLimiter limiter = new RateLimiter(1, 10, clock);

        assertEquals(RequestStatus.ACCEPTED, limiter.processRequest().getStatus(), "First request accepted at t=10s");

        // Advance by EXACTLY 10 seconds: currentTime - oldestRequestTime == 10s >= 10s
        clock.advanceSeconds(10);

        // Under sliding window condition: currentTime - oldestRequestTime >= windowDuration,
        // it must expire and the new request should be accepted.
        RequestResult result = limiter.processRequest();
        assertEquals(RequestStatus.ACCEPTED, result.getStatus(), "Request at exact boundary (10s later) must be accepted");
        assertEquals(1, limiter.getQueueSize(), "Queue size should be 1 (old expired, new added)");
    }

    /**
     * Test 11: Verify all 6 dual-queue invariants between requestQueue and requestIdQueue:
     * 1. Both queues always contain the same number of elements.
     * 2. Adding an accepted request adds one element to each queue.
     * 3. Removing an expired request removes one element from each queue.
     * 4. Reset clears both queues.
     * 5. Blocked requests are never inserted into either queue.
     * 6. Both queues preserve FIFO ordering.
     */
    static void testQueueInvariants() {
        TestClock clock = new TestClock(0L);
        RateLimiter limiter = new RateLimiter(3, 10, clock);

        // Invariant 1: Initially both empty
        assertEquals(0, limiter.getQueueSize(), "requestQueue empty");
        assertEquals(0, limiter.getRequestIdQueueSize(), "requestIdQueue empty");

        // Invariant 2: Adding accepted requests increments both queues equally
        limiter.processRequest(); // Req 1
        clock.advanceSeconds(1);
        limiter.processRequest(); // Req 2
        clock.advanceSeconds(1);
        limiter.processRequest(); // Req 3

        assertEquals(3, limiter.getQueueSize(), "requestQueue size must be 3");
        assertEquals(3, limiter.getRequestIdQueueSize(), "requestIdQueue size must be 3");

        // Invariant 5: Blocked requests are NEVER inserted into either queue
        RequestResult blocked = limiter.processRequest(); // Req 4 (Blocked)
        assertEquals(RequestStatus.BLOCKED, blocked.getStatus(), "Req 4 must be blocked");
        assertEquals(3, limiter.getQueueSize(), "requestQueue must remain 3");
        assertEquals(3, limiter.getRequestIdQueueSize(), "requestIdQueue must remain 3");

        // Invariant 6: FIFO ordering verified in state snapshot
        StateSnapshot state = limiter.getState();
        assertEquals(1L, state.getQueue().get(0).getRequestId(), "Front of queue must be Req 1 (FIFO head)");
        assertEquals(2L, state.getQueue().get(1).getRequestId(), "Middle must be Req 2");
        assertEquals(3L, state.getQueue().get(2).getRequestId(), "Rear of queue must be Req 3 (FIFO tail)");

        // Invariant 3: Expiration removes one element from each queue
        clock.setTimeNanos(10_500_000_000L); // Req 1 expires (> 10s), Req 2 & 3 still active
        limiter.cleanupExpired();
        assertEquals(2, limiter.getQueueSize(), "requestQueue size must be 2 after 1 expires");
        assertEquals(2, limiter.getRequestIdQueueSize(), "requestIdQueue size must be 2 after 1 expires");

        // Invariant 4: Reset clears both queues
        limiter.reset();
        assertEquals(0, limiter.getQueueSize(), "requestQueue must be 0 after reset");
        assertEquals(0, limiter.getRequestIdQueueSize(), "requestIdQueue must be 0 after reset");
    }

    /**
     * Test 12: Regression test for symbolic link path traversal.
     * Verifies that loadStaticResource() uses toRealPath() to reject files
     * accessed via symlinks pointing outside the static resource root directory.
     */
    static void testSymbolicLinkPathTraversal() {
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("ratelimiter_symlink_test");
            Path staticDir = tempDir.resolve("static");
            Files.createDirectories(staticDir);

            // Create valid internal file
            Path internalFile = staticDir.resolve("safe.txt");
            Files.writeString(internalFile, "SAFE_INTERNAL_CONTENT");

            // Create external secret file outside the static directory
            Path outsideFile = tempDir.resolve("secret.txt");
            Files.writeString(outsideFile, "SECRET_EXTERNAL_CONTENT");

            // Attempt to create a symbolic link inside staticDir pointing to outsideFile
            Path symlinkFile = staticDir.resolve("symlink_leak.txt");
            boolean symlinkCreated = false;
            try {
                Files.createSymbolicLink(symlinkFile, outsideFile);
                symlinkCreated = true;
            } catch (UnsupportedOperationException | FileSystemException | SecurityException e) {
                System.out.printf("  [NOTE] Symlink creation restricted on this OS environment (%s).%n", e.getMessage());
            }

            RateLimiter limiter = new RateLimiter(5, 10);
            ApiHandler handler = new ApiHandler(limiter, staticDir);

            // 1. Valid internal file must be served normally
            byte[] safeBytes = handler.loadStaticResource("safe.txt");
            assertTrue(safeBytes != null && new String(safeBytes).equals("SAFE_INTERNAL_CONTENT"),
                    "Internal static file must be served normally");

            // 2. Regular path traversal attempts must also be rejected
            byte[] traversalBytes = handler.loadStaticResource("../secret.txt");
            assertTrue(traversalBytes == null, "Ordinary path traversal (..) must be rejected (return null)");

            // 3. Symbolic-link verification
            if (!symlinkCreated) {
                throw new TestSkippedException("Symbolic-link creation unsupported or restricted by OS filesystem permissions");
            }

            byte[] leakBytes = handler.loadStaticResource("symlink_leak.txt");
            assertTrue(leakBytes == null, "Symlink pointing outside static directory must be rejected (return null)");

        } catch (IOException e) {
            throw new RuntimeException("Test setup failed", e);
        } finally {
            if (tempDir != null) {
                try {
                    Files.walk(tempDir)
                            .sorted(Comparator.reverseOrder())
                            .forEach(p -> {
                                try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                            });
                } catch (Exception ignored) {}
            }
        }
    }
}
