@echo off
rem Starts the AI Resume Analyzer backend (Spring Boot, port 8080).
rem Must run from the project folder because the H2 database is ./data/resume-analyzer
cd /d "%~dp0"
if not exist logs mkdir logs

rem Already running? then do nothing.
netstat -ano | findstr /R /C:":8080 .*LISTENING" >nul 2>nul
if %errorlevel%==0 (
  echo Backend already running on port 8080.
  exit /b 0
)

rem Start Ollama (AI engine) if it is not already running.
if /I not "%AI_PROVIDER%"=="openai" (
  tasklist /FI "IMAGENAME eq ollama.exe" 2>nul | find /I "ollama.exe" >nul
  if errorlevel 1 (
    where ollama >nul 2>nul
    if not errorlevel 1 start "" /B ollama serve >nul 2>nul
  )
)

rem Build the jar if it does not exist yet.
if not exist target\Analyzer-0.0.1-SNAPSHOT.jar call "%~dp0rebuild-backend.bat"

java -jar target\Analyzer-0.0.1-SNAPSHOT.jar --server.port=8080 >> logs\backend.log 2>&1
