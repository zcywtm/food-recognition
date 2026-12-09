@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul

echo [1/2] Compiling Java sources...
if not exist "out" mkdir "out"
dir /s /b "src\*.java" > "%TEMP%\fitness_java_sources.txt"
javac -encoding UTF-8 -d "out" @"%TEMP%\fitness_java_sources.txt"
if errorlevel 1 (
    echo.
    echo [ERROR] Java compilation failed. Please verify JDK 23 is installed.
    pause
    exit /b 1
)

echo [2/2] Launching Java Swing Desktop App...
java -cp "out" app.ui.FitnessDesktopApp
if errorlevel 1 (
    echo.
    echo [ERROR] Desktop app exited with an error.
    pause
)
