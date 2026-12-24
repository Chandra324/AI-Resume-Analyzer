@echo off
rem Default provider is Ollama (free, local). For OpenAI:  set AI_PROVIDER=openai  and  set OPENAI_API_KEY=sk-...
if /I "%AI_PROVIDER%"=="openai" if "%OPENAI_API_KEY%"=="" (
  echo AI_PROVIDER=openai needs OPENAI_API_KEY set.
  exit /b 1
)
if /I not "%AI_PROVIDER%"=="openai" (
  where ollama >nul 2>nul
  if errorlevel 1 (
    echo Ollama is not installed. Get it from https://ollama.com/download then run:  ollama pull llama3.2
    exit /b 1
  )
)
where mvn >nul 2>nul
if %errorlevel%==0 (
  mvn spring-boot:run
) else (
  "%USERPROFILE%\.m2\wrapper\dists\apache-maven-3.9.16\56ba1f9f\bin\mvn.cmd" spring-boot:run
)
