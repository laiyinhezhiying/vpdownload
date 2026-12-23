@echo off
cd /d "%~dp0"
if exist ".venv\Scripts\python.exe" (
    ".venv\Scripts\python.exe" gui.py
) else (
    python gui.py
)
if errorlevel 1 (
    echo.
    echo Failed to launch. Run: pip install -r requirements.txt
    pause
)
