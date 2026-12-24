@echo off
rem Stops whatever is listening on port 8080 (the backend).
for /f "tokens=5" %%p in ('netstat -ano ^| findstr /R /C:":8080 .*LISTENING"') do (
  taskkill /F /PID %%p >nul 2>nul
  echo Stopped backend, PID %%p
)
