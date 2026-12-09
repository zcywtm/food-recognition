@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul

echo [1/3] Checking .env configuration...
if not exist ".env" if not exist "..\.env" (
    if exist ".env.example" (
        copy /Y ".env.example" ".env" >nul
        echo Created java\.env from .env.example. Please fill in GOOGLE_API_KEY.
        pause
    )
)

echo [2/3] Compiling Java sources...
if not exist "out" mkdir "out"
dir /s /b "src\*.java" > "%TEMP%\fitness_java_sources.txt"
javac -encoding UTF-8 -d "out" @"%TEMP%\fitness_java_sources.txt"
if errorlevel 1 (
    echo.
    echo [ERROR] Java compilation failed. Please verify JDK 23 is installed.
    pause
    exit /b 1
)

echo [3/3] Starting server and opening http://127.0.0.1:8000/ui ...
echo Press Ctrl+C or close this window to stop the server.
echo.
start "" cmd /c "timeout /t 2 /nobreak >nul & start http://127.0.0.1:8000/ui"
java -cp "out" app.Main %*
if errorlevel 1 (
    echo.
    echo [INFO] Server stopped or failed (port 8000 might already be in use).
    pause
)
