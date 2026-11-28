@echo off
cd /d "%~dp0"
setlocal enabledelayedexpansion

title API Rate Limiter Simulator - Java DSA Mini-Project

echo ======================================================================
echo          API RATE LIMITER SIMULATOR (Java DSA Mini-Project)
echo ======================================================================
echo.

REM 1. Check if Java is installed
java -version >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Java is not installed or not found on PATH.
    echo Please install Java 17 or higher from https://adoptium.net/
    pause
    exit /b 1
)

REM 2. Check if javac is installed
javac -version >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Java Development Kit - JDK javac - not found on PATH.
    echo Please ensure a complete JDK - Java 17 or higher - is installed.
    pause
    exit /b 1
)

echo [1/3] Java environment detected successfully:
java -version 2>&1 | findstr /i "version"
echo.

REM 3. Clean and prepare build directory
echo [2/3] Cleaning previous build and compiling Java source files...
if exist "out" rmdir /s /q "out"
mkdir out

javac -encoding UTF-8 -d out src\main\java\com\ratelimiter\*.java tests\*.java
if errorlevel 1 (
    echo.
    echo [ERROR] Java compilation failed! Please check syntax errors above.
    pause
    exit /b 1
)
echo [OK] Compilation successful!
echo.

REM 4. Execute Core DSA & Security Unit Tests
echo [3/3] Running RateLimiter Core DSA and security test suite - 12 tests...
java -cp out tests.RateLimiterTest
if errorlevel 1 (
    echo.
    echo [ERROR] RateLimiter tests failed!
    pause
    exit /b 1
)
echo.

REM 5. Start the Application Server
echo ======================================================================
echo Starting Java HTTP Server on http://localhost:8080 ...
echo Open your web browser and navigate to:
echo.
echo           http://localhost:8080
echo.
echo Press Ctrl+C in this terminal window to stop the server.
echo ======================================================================
echo.

java -cp out com.ratelimiter.Main 8080

pause
