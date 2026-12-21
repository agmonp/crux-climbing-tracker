@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0app\install_desktop_shortcut.ps1"
if errorlevel 1 pause
