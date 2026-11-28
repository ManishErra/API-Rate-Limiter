# API Rate Limiter Simulator

> **College Java Data Structures and Algorithms Mini-Project**  
> An interactive, visual developer dashboard demonstrating how distributed backend systems control traffic flow using **Java 17+**, **`ArrayDeque<Long>`**, and the **Sliding Window Log Algorithm**.

---

## 1. Project Introduction

In modern cloud computing and web applications, backend servers receive millions of incoming HTTP requests every minute. If traffic surges unexpectedly (due to flash sales, bots, or Denial of Service attacks), servers can become overwhelmed, leading to high latency or complete service outages.

An **API Rate Limiter** acts as a protective shield in front of backend servers. It monitors the frequency of client requests and enforces a strict limit (e.g., maximum 5 requests per 10-second window). If a client respects the limit, their requests are accepted (HTTP `200 OK`). If they exceed the quota, their requests are blocked (HTTP `429 Too Many Requests`) until an earlier accepted request expires.

This project is an **educational simulator** built with pure Java (no Spring Boot, no external libraries) and a modern dark-navy developer dashboard frontend. It visually demonstrates the internal mechanics of a FIFO queue and the sliding window algorithm in real time.

---

## 2. Problem Statement

How do web servers ensure that an API client cannot exceed a threshold (e.g., $N$ requests per $W$ seconds) at **any arbitrary point in time**, while maintaining high throughput and minimal memory overhead?

Traditional naive approaches like **Fixed Window Counters** suffer from a critical flaw called the *boundary burst problem*:
- If a client makes 5 requests at `00:00:59` (end of window 1) and 5 requests at `00:01:01` (start of window 2), the fixed window counter allows all 10 requests.
- Even though each individual fixed window saw only 5 requests, the server actually handled **10 requests in a 2-second span**, which can crash the system!

**Solution**: The **Sliding Window Log Algorithm** tracks the exact monotonic timestamps of accepted requests in a FIFO Queue (`ArrayDeque<Long>`). It continuously slides the evaluation window backwards by $W$ seconds from the current instant (`currentTime - windowDuration`), strictly preventing burst attacks across boundaries.

---

## 3. Project Objectives

1. **Demonstrate Core DSA**: Implement and visualize a Queue (FIFO) using `java.util.ArrayDeque<Long>`.
2. **Implement Sliding Window Rate Limiting**: Enforce exact time window constraints using monotonic clock timestamps (`System.nanoTime()`).
3. **Zero External Dependencies**: Build the entire backend using pure standard library (`jdk.httpserver`), keeping it lightweight, reliable, and easy to run on any computer.
4. **Real-time Live Visualization**: Visually represent the actual backend queue with individual cards, showing FRONT/REAR positions, elapsed ages, remaining lifetimes, and automatic request expiration.
5. **Classroom & Viva Ready**: Provide clear documentation, deterministic test suites, and step-by-step demonstration scripts for college presentations.

---

## 4. Technologies Used

| Layer | Technology | Details |
| :--- | :--- | :--- |
| **Backend Runtime** | Java 17+ | Modern core Java, records, lambdas, standard library |
| **HTTP Server** | Built-in `jdk.httpserver` | `com.sun.net.httpserver.HttpServer` with multi-threaded executor |
| **Data Structures** | `ArrayDeque<Long>` | High-performance, resizable circular array implementation of FIFO Queue |
| **Time Tracking** | `System.nanoTime()` | High-resolution monotonic clock immune to system clock shifts |
| **Frontend** | HTML5, CSS3, Vanilla JS | Dark navy developer theme, responsive layout, CSS variables |
| **Architecture** | REST API & Single Source of Truth | Java backend drives all decisions; frontend renders actual server state |

---

## 5. DSA Concepts & Theoretical Foundations

### 5.1 What is a Queue (FIFO)?
A **Queue** is a linear data structure that follows the **First-In, First-Out (FIFO)** principle:
- Elements are inserted at the **Rear** (tail) via `addLast()`.
- Elements are inspected at the **Front** (head) via `peekFirst()`.
- Elements are removed from the **Front** (head) via `removeFirst()`.
- The first request accepted into the rate limiter is always the first one to expire.

### 5.2 Why `ArrayDeque` instead of `LinkedList` or `ArrayList`?

In Java, a Queue can be implemented using `java.util.LinkedList` or `java.util.ArrayDeque`. For rate limiting, **`ArrayDeque` is strictly superior**:

```
Comparison: ArrayDeque vs LinkedList vs ArrayList
────────────────────────────────────────────────────────────────────────────────────────
Feature                 ArrayDeque<Long>            LinkedList<Long>         ArrayList<Long>
────────────────────────────────────────────────────────────────────────────────────────
Underlying Structure    Circular Resizable Array   Doubly-Linked List       Dynamic Array
Elements Stored         Long wrapper references    Node objects containing  Long wrapper refs
                        in a contiguous array      Long ref, prev & next    in dynamic array
addLast() Time          Amortized O(1)             O(1)                     Amortized O(1)
removeFirst() Time      O(1)                       O(1)                     O(N) (Shift elements!)
Memory Overhead         Low (flat array of refs)   High (Node object +      Low
                                                   2 pointers per item)
CPU Cache Locality      Excellent (contiguous)     Poor (scattered heap)    Excellent
Node Allocation / GC    No Node objects created;   Continuous Node creation None
                        only Long wrappers         & GC churn
────────────────────────────────────────────────────────────────────────────────────────
```

1. **`ArrayDeque` uses a circular buffer with head and tail pointers**. Adding at the rear and removing from the head simply updates pointers (modulo capacity), giving true $O(1)$ operations with zero element shifting.
2. **Object Wrapper Clarification**: Because Java generics do not support primitive types (`long`), `ArrayDeque<Long>` stores references to boxed `java.lang.Long` wrapper objects rather than raw 64-bit primitives. However, unlike `LinkedList`—which allocates an entire `Node` wrapper object (with two extra reference pointers) for every single element—`ArrayDeque` stores its `Long` references in a contiguous internal array, drastically reducing memory fragmentation, GC pressure, and pointer chasing.

### 5.3 Dual-Queue Architecture: Timestamps & Request IDs
`RateLimiter` maintains two parallel, synchronized FIFO queues:
- `ArrayDeque<Long> requestQueue`: Stores monotonic timestamps in nanoseconds, strictly fulfilling the prompt's core algorithmic interface.
- `ArrayDeque<Long> requestIdQueue`: Stores corresponding sequential request IDs (`#1`, `#2`, etc.) matching each timestamp 1:1.

This dual-queue structure maintains a strict 1:1 invariant:
- Both queues always have the exact same size (`requestQueue.size() == requestIdQueue.size()`).
- Adding an accepted request calls `addLast()` on both queues.
- Removing an expired request calls `removeFirst()` on both queues.
- Reset clears both queues.
- Blocked requests are never inserted into either queue.
This cleanly separates the mathematical rate-limiting calculation from human-readable metadata, allowing the UI dashboard to display request numbers without polluting the timestamp deque.

### 5.4 Monotonic Clock vs Wall-Clock Time
We use `System.nanoTime()` instead of `System.currentTimeMillis()`:
- `System.currentTimeMillis()` is vulnerable to **NTP time synchronization jumps**, daylight saving shifts, or manual system clock modifications. If the clock moves backward, requests could remain locked forever!
- `System.nanoTime()` is a **monotonic clock** that measures elapsed time from an arbitrary fixed point, guaranteed to only tick forward.

---

## 6. How the Algorithm Works Step-by-Step

Whenever an HTTP request arrives at `POST /api/request`:

```
               Incoming Request
                      │
                      ▼
         1. Capture currentTime = nanoTime()
                      │
                      ▼
         2. Calculate windowDuration in nanoseconds
                      │
                      ▼
┌─────────────────────────────────────────────────────────┐
│ 3. Check Front of Queue: oldestTime = peekFirst()       │
│                                                         │
│ 4. WHILE (currentTime - oldestTime >= windowDuration):  │
│        Call removeFirst()  ──> [Request Expired & Freed]│
└─────────────────────────────────────────────────────────┘
                      │
                      ▼
       5. Check Queue Size: requestQueue.size()
                      │
             ┌────────┴────────┐
             ▼                 ▼
     size < maxRequests   size >= maxRequests
             │                 │
             ▼                 ▼
   6. Call addLast(now)   7. Do NOT add to queue
      Return ACCEPTED        Return BLOCKED
      HTTP 200 OK            HTTP 429 Too Many Requests
```

### Sliding Window Expiration Condition
Every accepted request in the queue expires independently based on its own unique arrival timestamp. An accepted request at timestamp `requestTimestamp` has expired when:
$$\text{currentTime} - \text{requestTimestamp} \ge \text{windowDuration}$$

Because requests are appended in strictly chronological order (FIFO):
- The head of the queue (`peekFirst()`) is always the oldest accepted request.
- **If the oldest request at the front has not expired, no subsequent request in the queue has expired either.** The expiration check terminates immediately on the first active request, yielding $O(1)$ amortized cleanup!
- There is no global or fixed-bucket reset: each request lives for exactly the full configured `windowDuration` (e.g. 10.0 seconds) from its own recorded arrival instant.

---

## 7. Project Folder Structure

```
Rate Limiter/
│
├── src/
│   └── main/
│       ├── java/
│       │   └── com/
│       │       └── ratelimiter/
│       │           ├── Main.java          # Server entry point & route definitions
│       │           ├── RateLimiter.java   # Core DSA implementation (ArrayDeque & Sliding Window)
│       │           ├── ApiHandler.java    # REST API endpoints & static asset delivery
│       │           └── NanoClock.java     # Clock interface for deterministic testing
│       │
│       └── resources/
│           └── static/
│               ├── index.html             # Dashboard structure & visualization UI
│               ├── style.css              # Dark navy developer theme styling
│               └── script.js              # Vanilla JS frontend controller & API client
│
├── tests/
│   └── RateLimiterTest.java               # Comprehensive unit & concurrency test suite
│
├── run.bat                                # 1-click build, test & run script (Windows)
├── run.sh                                 # 1-click build, test & run script (Linux/macOS)
├── README.md                              # Complete documentation & viva prep
└── .gitignore                             # Git ignore rules for build artifacts
```

---

## 8. How to Run the Application

### Option A: Using Windows One-Click Script (Recommended)
Double-click `run.bat` or open PowerShell / Command Prompt and run:
```cmd
run.bat
```
The script will:
1. Verify your Java installation.
2. Clean and compile all backend and test files into the `out` directory.
3. Automatically execute all 12 core DSA and security unit tests.
4. Launch the HTTP server on port 8080.
5. You can now open your browser at **`http://localhost:8080`**.

### Option B: Using Linux / macOS Script
Make the script executable and run:
```bash
chmod +x run.sh
./run.sh
```

### Option C: Manual Command Line Execution
```bash
# 1. Compile all Java files
javac -d out $(find src/main/java tests -name "*.java")

# 2. Run unit tests
java -cp out tests.RateLimiterTest

# 3. Start server
java -cp out com.ratelimiter.Main 8080
```
Open **`http://localhost:8080`** in any modern web browser.

---

## 9. Interactive Features & Dashboard Walkthrough

| Feature | Description |
| :--- | :--- |
| **Configuration Panel** | Configure `Max Requests` ($1$ to $20$) and `Time Window` ($1$ to $60$ seconds). Applying changes cleanly resets the active simulation. |
| **Send Request Button** | Fires an actual HTTP `POST /api/request` to the Java backend. Renders an immediate status indicator with HTTP 200 or 429. |
| **Send 5 Requests (Burst)** | Sends 5 rapid sequential HTTP calls to simulate burst traffic, instantly illustrating the transition from accepted to blocked. |
| **Live Queue Visualization** | Renders cards directly representing the items in the backend `ArrayDeque`. Shows `FRONT` (oldest) and `REAR` (newest), age, and countdown progress bar. |
| **Automatic 500ms Refresh** | The frontend polls `GET /api/state` every 500ms. Expired requests disappear automatically from the screen without user interaction. |
| **Real-time Statistics** | Real-time counters for Total Requests, Accepted Requests, Blocked Requests, and Active Queue Capacity. |
| **Reset Simulation** | Resets active queues, history, and counters while preserving the current configuration. |
| **Request History Table** | Keeps a table of the latest 20 processed requests showing Request ID, timestamp, HTTP status code, and backend message. |

---

## 10. Example Classroom Demonstration Walkthrough

When presenting this project to a professor or lab examiner, follow this demonstration script:

1. **Clean Start**: Open `http://localhost:8080`. Note the default configuration: **5 requests per 10 seconds**.
2. **Normal Traffic**: Click **Send Request** 3 times spaced 1 second apart.
   - Point out that all 3 requests are **ACCEPTED (HTTP 200)**.
   - Show how the queue cards appear on screen: Request #1 is marked **FRONT**, Request #3 is marked **REAR**.
   - Show the countdown bars steadily decreasing.
3. **Hitting the Limit**: Click **Send Request** 2 more times (total 5).
   - Queue capacity reaches **5/5 (100%)**.
   - Click **Send Request** a 6th time.
   - Show the red banner: **Request #6 BLOCKED (HTTP 429)**!
   - Highlight that Request #6 was **never added to the queue**, preserving the capacity constraint.
4. **Demonstrating Individual Sliding Window Expiration**:
   - Wait until the full configured time window (10 seconds) has elapsed since Request #1 was sent.
   - As Request #1 reaches its full 10-second lifetime, point out that it automatically expires and disappears from the **FRONT** of the queue!
   - Highlight to the examiner that Request #2 (sent 1 second later) is still active in the queue with ~1 second remaining. Emphasize that each request expires strictly on its own individual arrival timestamp, proving true sliding window behavior rather than a crude fixed-window reset.
   - Request #2 now becomes the new **FRONT**, and active capacity drops from 5 to 4.
5. **Acceptance After Expiry**: Click **Send Request** once more.
   - Because a slot opened up, Request #7 is now **ACCEPTED (HTTP 200)** and added to the **REAR**!
6. **Burst Simulation**: Click **Send 5 Requests (Burst)** to demonstrate rapid consecutive processing and live rate limiting under sudden spikes.

---

## 11. Backend REST API Specification

| Endpoint | Method | Request Body | Response (JSON) | Description |
| :--- | :--- | :--- | :--- | :--- |
| `/api/state` | `GET` | None | `{ config, stats, queue, history }` | Cleans expired requests and returns complete server state. |
| `/api/request` | `POST` | None | `{ requestId, status, httpCode, message, state }` | Processes one request through the rate limiter. Returns 200 or 429. |
| `/api/config` | `POST` | `{"maxRequests": 10, "windowSeconds": 15}` | `{"status": "OK", "state": ...}` | Validates configuration, updates parameters, and resets simulation. |
| `/api/reset` | `POST` | None | `{"status": "OK", "state": ...}` | Clears queue, counters, and history while keeping configuration. |

---

## 12. Unit Testing & Verification

The project includes a standalone test suite in `tests/RateLimiterTest.java` that uses a **fake clock (`TestClock`)** to simulate time deterministically without thread sleeps or flaky waits.

To execute tests directly:
```cmd
java -cp out tests.RateLimiterTest
```

### Verified Test Cases:
1. `testInitialRequestAccepted`: Request accepted when queue is initially empty.
2. `testAcceptUntilLimit`: Exactly $N$ requests accepted until queue capacity is reached.
3. `testAdditionalRequestBlocked`: $(N+1)$-th request is blocked with HTTP 429.
4. `testRequestAcceptedAfterExpiration`: A new request is accepted immediately after an earlier request expires.
5. `testMultipleExpiredRequestsRemoved`: Multiple expired requests are purged from the front of the queue in a single cleanup.
6. `testConfigChangeResetsSimulation`: Updating configuration resets counters and clears queue.
7. `testResetClearsQueueAndStats`: Reset endpoint clears statistics and history while keeping configuration intact.
8. `testInvalidConfigRejected`: Out-of-bounds parameters ($<1$ or $>20$ requests, $<1$ or $>60$ seconds) throw `IllegalArgumentException`.
9. `testConcurrencySafety`: Thread-safety stress test across 10 concurrent threads processing 500 requests simultaneously without race conditions or data corruption.
10. `testExactWindowBoundary`: Verifies the exact boundary condition `currentTime - oldest == windowDuration`.
11. `testQueueInvariants`: Verifies synchronous dual-queue counts, FIFO ordering, and that blocked requests are never queued.
12. `testSymbolicLinkPathTraversal`: Verifies real-path validation (`toRealPath()`) preventing symlink and path traversal attacks outside static root.

### Accurate Test Skip Reporting:
The test runner explicitly differentiates **`PASS`**, **`FAIL`**, and **`SKIP`**:
- **Operating System Permissions**: On Windows, creating symbolic links requires elevated Administrator privileges or Windows Developer Mode (`SeCreateSymbolicLinkPrivilege`). When running in a standard unprivileged user environment, Test 12 reports `[SKIP]` with an explanation.
- **Accurate Interpretation**: A skipped test does **not** prove that the symlink attack scenario passed; it accurately reflects that the OS environment prevented the test from creating the link.
- **Real-Path Containment**: In production, `ApiHandler.java` continuously validates all requests against `staticResourcePath.toRealPath()`, guaranteeing that any symlink pointing outside the root directory is rejected with HTTP 404.
- **Clear Summary**: The test runner prints a four-metric summary (e.g., `Test Summary: 12 Run, 11 Passed, 0 Failed, 1 Skipped.`) and exits with code 0 only when there are zero failures.

---

## 13. Frequently Asked Questions (Viva / Interview Prep)

#### Q1: Why not simply count the number of requests in an integer variable?
> An integer counter can only implement a **Fixed Window Counter**. It cannot remember *when* individual requests arrived. A client could send all requests in the last second of window 1 and the first second of window 2, doubling the allowed traffic rate across the boundary.

#### Q2: What is the time complexity of processing a request?
> **Amortized $O(1)$**. Checking `peekFirst()` and `removeFirst()` takes $O(1)$. In the worst case where $K$ requests expire at once, $K$ elements are removed. However, each request is added at most once and removed at most once, meaning across $M$ requests, the total removals cannot exceed $M$. Hence, the amortized cost per request is $O(1)$.

#### Q3: What is the space complexity?
> **$O(N)$**, where $N$ is `maxRequests`. The queue only ever holds accepted requests that are currently active within the time window. Rejected requests are never added to the queue.

#### Q4: How is thread-safety achieved?
> All mutating methods (`processRequest()`, `cleanupExpired()`, `updateConfig()`, `reset()`) and state snapshot reads are marked **`synchronized`** on the `RateLimiter` monitor lock. This guarantees mutual exclusion and prevents race conditions when concurrent HTTP threads access the shared `ArrayDeque`.

#### Q5: What HTTP status code should be returned when rate-limited?
> **HTTP 429 Too Many Requests** (standardized in RFC 6585). Servers often also return a `Retry-After` header indicating the number of seconds until a slot opens.

#### Q6: Why are there no CORS headers (`Access-Control-Allow-Origin`)?
> **Same-Origin Architecture**: The application serves both the static frontend (HTML, CSS, JS) and the backend REST API from the exact same origin (`http://localhost:8080`). Consequently, Cross-Origin Resource Sharing (CORS) headers are completely unnecessary.
>
> **Accurate Understanding of CORS**: CORS is a **browser security mechanism** that instructs web browsers whether client-side scripts running on a *different* origin are permitted to read the server's HTTP responses. It is **not** an authentication mechanism, and omitting CORS headers does not block non-browser HTTP clients (such as `curl` or automated scripts) from sending requests. For a local educational server bound to loopback (`127.0.0.1`), removing permissive wildcard headers (`*`) adheres to clean, standard same-origin security practices.

---

## 14. License & Academic Integrity

This project is created as an educational demonstration of Data Structures and Algorithms in Java. Feel free to use it for learning, demonstrations, coursework presentations, and viva preparation.
