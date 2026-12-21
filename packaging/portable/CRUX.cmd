@echo off
setlocal
cd /d "%~dp0"
if not exist "python\pythonw.exe" goto notextracted
start "" "python\pythonw.exe" "app\launch_crux.pyw"
exit /b 0
:notextracted
echo.
echo  CRUX is still inside the ZIP file.
echo  Right-click CRUX-Windows.zip, choose "Extract All", then open CRUX.cmd from the new folder.
echo.
pause
exit /b 1
