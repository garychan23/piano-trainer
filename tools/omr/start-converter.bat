@echo off
rem Lets the Piano Trainer app send PDFs to this PC. Keep this window open while importing.
rem The first time, Windows asks whether to allow Python on networks: allow Private networks.
cd /d "%~dp0"
.venv\Scripts\python -m pianotrainer_omr serve --port 8765
pause
