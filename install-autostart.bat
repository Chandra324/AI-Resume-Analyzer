@echo off
rem Makes the backend start automatically every time you log in to Windows.
set "STARTUP=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
> "%STARTUP%\AI-Resume-Analyzer-backend.vbs" echo CreateObject("WScript.Shell").Run "wscript.exe ""%~dp0start-backend-hidden.vbs""", 0, False
echo Auto-start installed. Backend will start at next login.
echo To remove it run uninstall-autostart.bat
