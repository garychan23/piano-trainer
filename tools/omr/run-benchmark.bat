@echo off
rem Compares Audiveris with homr and oemer on your PDFs. homr/oemer are optional and large
rem (they pull in PyTorch / ONNX); install them first with:
rem    .venv\Scripts\python -m pip install homr oemer
cd /d "%~dp0"
set "SHEETS=%~1"
if "%SHEETS%"=="" set "SHEETS=D:\Claude Projects\Piano App\Sheet Music"
.venv\Scripts\python -m pianotrainer_omr bench "%SHEETS%" -o bench-results
echo Results: %~dp0bench-results\bench.md
pause
