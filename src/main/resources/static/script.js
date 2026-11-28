/**
 * API Rate Limiter Simulator - Frontend Controller (Vanilla JavaScript)
 *
 * Communicates with the Java backend (jdk.httpserver) via REST API.
 * The Java backend is the single source of truth for all rate limiting logic,
 * ArrayDeque queue state, and simulation metrics.
 */

(function () {
    'use strict';

    // -------------------------------------------------------------
    // API Endpoints
    // -------------------------------------------------------------
    const API_STATE = '/api/state';
    const API_REQUEST = '/api/request';
    const API_CONFIG = '/api/config';
    const API_RESET = '/api/reset';

    // -------------------------------------------------------------
    // DOM Elements
    // -------------------------------------------------------------
    // Header & Connection
    const connectionStatusEl = document.getElementById('connection-status');
    const statusDotEl = document.querySelector('.status-dot');

    // Config Panel
    const configForm = document.getElementById('config-form');
    const maxRequestsInput = document.getElementById('max-requests');
    const windowSecondsInput = document.getElementById('window-seconds');
    const btnApplyConfig = document.getElementById('btn-apply-config');

    // Stats Elements
    const statTotalEl = document.getElementById('stat-total');
    const statAcceptedEl = document.getElementById('stat-accepted');
    const statBlockedEl = document.getElementById('stat-blocked');
    const statActiveEl = document.getElementById('stat-active');
    const statCapacitySubEl = document.getElementById('stat-capacity-sub');
    const capacityPercentageEl = document.getElementById('capacity-percentage');
    const capacityFillEl = document.getElementById('capacity-fill');

    // Simulation Controls
    const btnSendSingle = document.getElementById('btn-send-single');
    const btnSendBurst = document.getElementById('btn-send-burst');
    const btnReset = document.getElementById('btn-reset');

    // Status Banner
    const statusBanner = document.getElementById('latest-status-banner');
    const bannerTitle = document.getElementById('banner-title');
    const bannerDetail = document.getElementById('banner-detail');
    const bannerIcon = document.querySelector('.status-indicator-icon');

    // Queue Elements
    const queueTrack = document.getElementById('queue-track');
    const emptyQueueMsg = document.getElementById('empty-queue-msg');
    const queueSizeBadge = document.getElementById('queue-size-badge');

    // History Elements
    const historyTbody = document.getElementById('history-tbody');

    // -------------------------------------------------------------
    // Polling & State Management
    // -------------------------------------------------------------
    let pollInterval = null;
    let isRequestInProgress = false;
    let currentConfig = { maxRequests: 5, windowSeconds: 10 };

    /**
     * Fetch the live state from the Java backend (GET /api/state).
     * Automatically purges expired requests on backend and syncs UI.
     */
    async function fetchState() {
        try {
            const response = await fetch(API_STATE, {
                method: 'GET',
                headers: { 'Accept': 'application/json' }
            });

            if (!response.ok) {
                throw new Error(`HTTP error! status: ${response.status}`);
            }

            const state = await response.json();
            setBackendOnline(true);
            renderState(state);
        } catch (err) {
            console.warn('Failed to fetch state from backend:', err.message);
            setBackendOnline(false);
        }
    }

    /**
     * Send a single HTTP request to the backend rate limiter (POST /api/request).
     */
    async function sendSingleRequest() {
        if (isRequestInProgress) return;
        isRequestInProgress = true;
        btnSendSingle.disabled = true;

        try {
            const response = await fetch(API_REQUEST, {
                method: 'POST',
                headers: { 'Accept': 'application/json' }
            });

            // Read JSON payload even for 429 Too Many Requests
            const data = await response.json();
            setBackendOnline(true);

            // Update status banner based on result
            updateStatusBanner(data);

            // Render updated state if included, otherwise fetch state
            if (data.state) {
                renderState(data.state);
            } else {
                await fetchState();
            }
        } catch (err) {
            console.error('Request failed:', err);
            setBackendOnline(false);
            showErrorBanner('Network Error: Could not reach Java backend server.');
        } finally {
            isRequestInProgress = false;
            btnSendSingle.disabled = false;
        }
    }

    /**
     * Send 5 rapid sequential HTTP requests to simulate burst traffic.
     * Demonstrates real rate limiting in action as queue fills up.
     */
    async function sendBurstRequests() {
        if (isRequestInProgress) return;
        isRequestInProgress = true;
        btnSendBurst.disabled = true;
        btnSendSingle.disabled = true;

        const burstCount = 5;
        let lastData = null;

        for (let i = 1; i <= burstCount; i++) {
            try {
                const response = await fetch(API_REQUEST, {
                    method: 'POST',
                    headers: { 'Accept': 'application/json' }
                });

                lastData = await response.json();
                updateStatusBanner(lastData);
                if (lastData.state) {
                    renderState(lastData.state);
                }

                // Small delay between burst requests for visual demonstration
                if (i < burstCount) {
                    await new Promise(resolve => setTimeout(resolve, 80));
                }
            } catch (err) {
                console.error(`Burst request #${i} failed:`, err);
                break;
            }
        }

        isRequestInProgress = false;
        btnSendBurst.disabled = false;
        btnSendSingle.disabled = false;
        await fetchState();
    }

    /**
     * Apply new configuration (POST /api/config).
     * Validates inputs and resets simulation on backend.
     */
    async function applyConfiguration(e) {
        e.preventDefault();

        const maxRequests = parseInt(maxRequestsInput.value, 10);
        const windowSeconds = parseInt(windowSecondsInput.value, 10);

        if (isNaN(maxRequests) || maxRequests < 1 || maxRequests > 20) {
            alert('Max Requests must be an integer between 1 and 20.');
            return;
        }

        if (isNaN(windowSeconds) || windowSeconds < 1 || windowSeconds > 60) {
            alert('Time Window must be an integer between 1 and 60 seconds.');
            return;
        }

        btnApplyConfig.disabled = true;

        try {
            const response = await fetch(API_CONFIG, {
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                    'Accept': 'application/json'
                },
                body: JSON.stringify({ maxRequests, windowSeconds })
            });

            const data = await response.json();

            if (!response.ok) {
                alert(`Error updating config: ${data.error || 'Unknown error'}`);
                return;
            }

            currentConfig = { maxRequests, windowSeconds };
            showNoticeBanner('Configuration Applied', `Max Limit: ${maxRequests} requests | Window: ${windowSeconds}s. Simulation reset cleanly.`);

            if (data.state) {
                renderState(data.state);
            } else {
                await fetchState();
            }
        } catch (err) {
            console.error('Failed to update config:', err);
            alert('Network error while applying configuration.');
        } finally {
            btnApplyConfig.disabled = false;
        }
    }

    /**
     * Reset simulation counters and queue (POST /api/reset).
     */
    async function resetSimulation() {
        if (isRequestInProgress) return;

        btnReset.disabled = true;

        try {
            const response = await fetch(API_RESET, {
                method: 'POST',
                headers: { 'Accept': 'application/json' }
            });

            const data = await response.json();

            showNoticeBanner('Simulation Reset', 'Queue, statistics, and history cleared. Configuration preserved.');

            if (data.state) {
                renderState(data.state);
            } else {
                await fetchState();
            }
        } catch (err) {
            console.error('Failed to reset simulation:', err);
        } finally {
            btnReset.disabled = false;
        }
    }

    // -------------------------------------------------------------
    // DOM Rendering Functions
    // -------------------------------------------------------------

    /**
     * Renders the complete server state onto the dashboard.
     */
    function renderState(state) {
        if (!state) return;

        const config = state.config || currentConfig;
        const stats = state.stats || {};
        const queue = state.queue || [];
        const history = state.history || [];

        // Update config inputs if changed remotely
        if (config.maxRequests) {
            currentConfig.maxRequests = config.maxRequests;
            if (document.activeElement !== maxRequestsInput) {
                maxRequestsInput.value = config.maxRequests;
            }
        }
        if (config.windowSeconds) {
            currentConfig.windowSeconds = config.windowSeconds;
            if (document.activeElement !== windowSecondsInput) {
                windowSecondsInput.value = config.windowSeconds;
            }
        }

        // 1. Statistics Cards
        statTotalEl.textContent = stats.totalRequests ?? 0;
        statAcceptedEl.textContent = stats.acceptedRequests ?? 0;
        statBlockedEl.textContent = stats.blockedRequests ?? 0;
        statActiveEl.textContent = stats.activeRequests ?? 0;

        const maxReq = stats.maxRequests || currentConfig.maxRequests;
        const activeReq = stats.activeRequests ?? 0;
        statCapacitySubEl.textContent = `Capacity: ${activeReq}/${maxReq}`;

        // Capacity Progress Bar
        const utilizationPct = maxReq > 0 ? Math.min(100, Math.round((activeReq / maxReq) * 100)) : 0;
        capacityPercentageEl.textContent = `${utilizationPct}%`;
        capacityFillEl.style.width = `${utilizationPct}%`;

        if (utilizationPct >= 100) {
            capacityFillEl.style.background = 'linear-gradient(90deg, #ef4444, #dc2626)';
        } else if (utilizationPct >= 75) {
            capacityFillEl.style.background = 'linear-gradient(90deg, #f59e0b, #d97706)';
        } else {
            capacityFillEl.style.background = 'linear-gradient(90deg, #3b82f6, #10b981)';
        }

        // 2. Queue Visualization (ArrayDeque FIFO)
        renderQueue(queue, maxReq, config.windowSeconds);

        // 3. Request History Table
        renderHistory(history);
    }

    /**
     * Renders the active requests in ArrayDeque.
     */
    function renderQueue(queue, maxLimit, windowSec) {
        queueSizeBadge.textContent = `${queue.length}/${maxLimit} Active`;

        if (queue.length === 0) {
            queueTrack.innerHTML = '';
            queueTrack.appendChild(emptyQueueMsg);
            emptyQueueMsg.style.display = 'block';
            return;
        }

        emptyQueueMsg.style.display = 'none';
        queueTrack.innerHTML = '';

        queue.forEach((item, index) => {
            // Create card element
            const card = document.createElement('div');
            card.className = 'queue-card-item';
            if (item.isFront) card.classList.add('is-front');
            if (item.isRear) card.classList.add('is-rear');

            // Top row with Req ID and badges
            const topRow = document.createElement('div');
            topRow.className = 'card-top-row';

            const idTag = document.createElement('span');
            idTag.className = 'request-id-tag';
            idTag.textContent = `#${item.requestId}`;
            topRow.appendChild(idTag);

            if (item.isFront) {
                const frontBadge = document.createElement('span');
                frontBadge.className = 'tag-badge tag-front';
                frontBadge.textContent = 'FRONT';
                topRow.appendChild(frontBadge);
            } else if (item.isRear) {
                const rearBadge = document.createElement('span');
                rearBadge.className = 'tag-badge tag-rear';
                rearBadge.textContent = 'REAR';
                topRow.appendChild(rearBadge);
            }

            card.appendChild(topRow);

            // Metrics: Age and Remaining time
            const metrics = document.createElement('div');
            metrics.className = 'card-metrics';

            const ageRow = document.createElement('div');
            ageRow.className = 'metric-row';
            ageRow.innerHTML = `<span>Age:</span> <span class="metric-value">${item.ageSeconds.toFixed(1)}s</span>`;

            const remRow = document.createElement('div');
            remRow.className = 'metric-row';
            remRow.innerHTML = `<span>Remaining:</span> <span class="metric-value">${item.remainingSeconds.toFixed(1)}s</span>`;

            metrics.appendChild(ageRow);
            metrics.appendChild(remRow);
            card.appendChild(metrics);

            // Countdown progress bar (Remaining / Window)
            const countdownContainer = document.createElement('div');
            countdownContainer.className = 'card-countdown';

            const track = document.createElement('div');
            track.className = 'countdown-bar-track';

            const fill = document.createElement('div');
            fill.className = 'countdown-bar-fill';
            // Remaining percentage: 100% when new, 0% when about to expire
            const remainingPct = Math.max(0, Math.min(100, (item.remainingSeconds / windowSec) * 100));
            fill.style.width = `${remainingPct}%`;

            if (remainingPct <= 25) {
                fill.classList.add('critical');
            } else if (remainingPct <= 50) {
                fill.classList.add('expiring-soon');
            }

            track.appendChild(fill);
            countdownContainer.appendChild(track);
            card.appendChild(countdownContainer);

            queueTrack.appendChild(card);

            // Add arrow divider between cards (except after the last card)
            if (index < queue.length - 1) {
                const arrow = document.createElement('div');
                arrow.className = 'card-arrow-divider';
                arrow.innerHTML = '➔';
                queueTrack.appendChild(arrow);
            }
        });
    }

    /**
     * Renders the recent requests table.
     */
    function renderHistory(history) {
        if (!history || history.length === 0) {
            historyTbody.innerHTML = `
                <tr class="no-history-row">
                    <td colspan="5">No requests processed yet. Click "Send Request" above.</td>
                </tr>
            `;
            return;
        }

        historyTbody.innerHTML = '';

        history.forEach(item => {
            const tr = document.createElement('tr');

            const isAccepted = item.status === 'ACCEPTED';
            const statusClass = isAccepted ? 'pill-accepted' : 'pill-blocked';
            const statusIcon = isAccepted ? '✓' : '✗';
            const httpCode = item.httpCode || (isAccepted ? 200 : 429);

            tr.innerHTML = `
                <td><code>#${item.requestId}</code></td>
                <td>${escapeHtml(item.timestamp || '-')}</td>
                <td><code>${httpCode} ${isAccepted ? 'OK' : 'Too Many Requests'}</code></td>
                <td>
                    <span class="pill-badge ${statusClass}">
                        ${statusIcon} ${item.status}
                    </span>
                </td>
                <td style="color: var(--text-secondary); font-size: 0.8125rem;">
                    ${escapeHtml(item.message || '')}
                </td>
            `;

            historyTbody.appendChild(tr);
        });
    }

    /**
     * Updates the status banner with the result of a request.
     */
    function updateStatusBanner(data) {
        statusBanner.className = 'status-banner';

        if (data.status === 'ACCEPTED') {
            statusBanner.classList.add('status-accepted-banner');
            bannerIcon.textContent = '✅';
            bannerTitle.textContent = `Request #${data.requestId} ACCEPTED (HTTP 200)`;
            bannerDetail.textContent = data.message || 'Request passed through rate limiter sliding window.';
        } else if (data.status === 'BLOCKED') {
            statusBanner.classList.add('status-blocked-banner');
            bannerIcon.textContent = '🚫';
            bannerTitle.textContent = `Request #${data.requestId} BLOCKED (HTTP 429)`;
            bannerDetail.textContent = data.message || 'Rate limit capacity exceeded for the active sliding window.';
        }
    }

    function showNoticeBanner(title, detail) {
        statusBanner.className = 'status-banner status-idle';
        bannerIcon.textContent = 'ℹ️';
        bannerTitle.textContent = title;
        bannerDetail.textContent = detail;
    }

    function showErrorBanner(message) {
        statusBanner.className = 'status-banner status-blocked-banner';
        bannerIcon.textContent = '⚠️';
        bannerTitle.textContent = 'Backend Error';
        bannerDetail.textContent = message;
    }

    function setBackendOnline(isOnline) {
        if (isOnline) {
            connectionStatusEl.textContent = 'Backend Connected (Java 17+)';
            statusDotEl.style.backgroundColor = 'var(--green-accepted)';
            statusDotEl.style.boxShadow = '0 0 8px var(--green-accepted)';
        } else {
            connectionStatusEl.textContent = 'Backend Disconnected';
            statusDotEl.style.backgroundColor = 'var(--red-blocked)';
            statusDotEl.style.boxShadow = '0 0 8px var(--red-blocked)';
        }
    }

    function escapeHtml(str) {
        if (!str) return '';
        return str
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#039;');
    }

    // -------------------------------------------------------------
    // Event Listeners & Initialization
    // -------------------------------------------------------------
    function init() {
        btnSendSingle.addEventListener('click', sendSingleRequest);
        btnSendBurst.addEventListener('click', sendBurstRequests);
        btnReset.addEventListener('click', resetSimulation);
        configForm.addEventListener('submit', applyConfiguration);

        // Initial fetch
        fetchState();

        // Automatic Expiration Polling: Every 500ms
        // Purges expired requests in backend and updates live visualization
        pollInterval = setInterval(fetchState, 500);
    }

    // Initialize when DOM is ready
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }

})();
