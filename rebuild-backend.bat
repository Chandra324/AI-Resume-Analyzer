@echo off
rem Rebuild the jar after you change the code.
cd /d "%~dp0"
where mvn >nul 2>nul
if %errorlevel%==0 (
  call mvn -DskipTests clean package
) else (
  call "%USERPROFILE%\.m2\wrapper\dists\apache-maven-3.9.16\56ba1f9f\bin\mvn.cmd" -DskipTests clean package
)
