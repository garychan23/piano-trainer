@echo off
rem One-time setup of the Piano Trainer PDF converter on Windows.
rem Needs: Python 3.11+ (python.org, tick "Add python.exe to PATH") and Audiveris 5.11+
rem (https://github.com/Audiveris/audiveris/releases, the Windows installer).
cd /d "%~dp0"
where python >nul 2>nul || (echo Python isn't installed or isn't on PATH. Install it from https://www.python.org/downloads/ & pause & exit /b 1)
if not exist .venv python -m venv .venv || (pause & exit /b 1)
.venv\Scripts\python -m pip install --upgrade pip
.venv\Scripts\python -m pip install -r requirements.txt || (pause & exit /b 1)
.venv\Scripts\python -c "from pianotrainer_omr.convert import find_audiveris; print('Audiveris found:', find_audiveris()[0])" || echo Audiveris wasn't found. Install it, then run setup.bat again.
echo.
echo Setup finished. Double-click start-converter.bat to let the phone convert PDFs,
echo or convert-sheet-music.bat to convert your whole Sheet Music folder at once.
pause
