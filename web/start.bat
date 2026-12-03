@echo off
setlocal
cd /d "%~dp0"

echo ==========================================
echo   ClassScoreBoard v2 - Local Web Server
echo ==========================================

if not exist "node_modules\" (
    echo Installing dependencies...
    call npm install
    if errorlevel 1 (
        echo npm install failed.
        pause
        exit /b 1
    )
)

echo Opening http://localhost:3000 in your browser...
start "" /b cmd /c "timeout /t 3 /nobreak >nul && start http://localhost:3000"

echo Starting Next.js dev server (Press Ctrl+C to stop)...
call npm run dev
