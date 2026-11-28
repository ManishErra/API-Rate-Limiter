#!/usr/bin/env bash
# ======================================================================
# API Rate Limiter Simulator - Startup Script for Linux / macOS
# ======================================================================

set -e

# Change to the directory containing this script
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

echo "======================================================================"
echo "         API RATE LIMITER SIMULATOR (Java DSA Mini-Project)           "
echo "======================================================================"
echo ""

# 1. Check for Java
if ! command -v java >/dev/null 2>&1; then
    echo "[ERROR] 'java' command not found. Please install Java 17 or higher."
    exit 1
fi

# 2. Check for javac
if ! command -v javac >/dev/null 2>&1; then
    echo "[ERROR] 'javac' compiler not found. Please install a JDK (Java 17+)."
    exit 1
fi

echo "[1/3] Java environment verified:"
java -version 2>&1 | head -n 1
echo ""

# 3. Clean and prepare build directory
echo "[2/3] Cleaning previous build and compiling Java source files..."
rm -rf out
mkdir -p out
javac -encoding UTF-8 -d out $(find src/main/java tests -name "*.java")
echo "[OK] Compilation successful!"
echo ""

# 4. Run Core DSA & Security Tests
echo "[3/3] Running RateLimiter Core DSA and security test suite (12 tests)..."
java -cp out tests.RateLimiterTest
echo ""

# 5. Start HTTP Server
echo "======================================================================"
echo "Starting Java HTTP Server on http://localhost:8080 ..."
echo "Open your web browser and navigate to:"
echo ""
echo "          http://localhost:8080"
echo ""
echo "Press Ctrl+C in this terminal to stop the server."
echo "======================================================================"
echo ""

java -cp out com.ratelimiter.Main 8080
