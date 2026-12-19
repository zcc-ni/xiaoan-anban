@echo off
setlocal
pushd "%~dp0" || exit /b 1
set "PY=%USERPROFILE%\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe"
if not exist "%PY%" set "PY=python"
"%PY%" film.py preview && "%PY%" film.py
if errorlevel 1 (echo Render failed. Check README.md.) else (echo Done. See output\film.mp4)
popd
pause
