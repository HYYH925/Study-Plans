@echo off
rem ============================================================
rem  Study-Plans one-click launcher (Windows)
rem ============================================================
setlocal
chcp 65001 >nul
cd /d "%~dp0"

set "JAVA_EXE=java"
set "JAVAC_EXE=javac"
if exist "C:\Program Files\Java\latest\jdk-27\bin\java.exe" (
  set "JAVA_EXE=C:\Program Files\Java\latest\jdk-27\bin\java.exe"
  set "JAVAC_EXE=C:\Program Files\Java\latest\jdk-27\bin\javac.exe"
)

if not exist "build\classes\com\studyplan\StudyPlanServer.class" (
  echo [1/2] Compiling Java sources...
  if not exist "build\classes" mkdir "build\classes"
  "%JAVAC_EXE%" -encoding UTF-8 -d build\classes src\com\studyplan\*.java
  if errorlevel 1 (
    echo Compilation failed. Please install JDK 27 or higher.
    pause
    exit /b 1
  )
) else (
  echo [1/2] Already compiled, skipping compile step.
)

echo [2/2] Starting server...
"%JAVA_EXE%" -Dstdout.encoding=UTF-8 -cp build\classes com.studyplan.StudyPlanServer --open
pause
