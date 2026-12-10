@echo off
rem Converts every PDF in the Sheet Music folder (next to this project) into
rem "Sheet Music\Converted", plus one "Piano Trainer library.zip" to copy to the phone.
cd /d "%~dp0"
set "SHEETS=%~1"
if "%SHEETS%"=="" set "SHEETS=D:\Claude Projects\Piano App\Sheet Music"
.venv\Scripts\python -m pianotrainer_omr batch "%SHEETS%" --skip Hanon.pdf --skip merry_christmas_mr_lawrence.pdf --skip molly_edits_merry_christmas_mr_lawrence.pdf
pause
