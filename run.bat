@echo off
rem ============================================================
rem  每日学习计划 一键启动（Windows）
rem ============================================================
setlocal
cd /d "%~dp0"

set "JAVA_EXE=java"
if exist "C:\Program Files\Java\latest\jdk-27\bin\java.exe" (
  set "JAVA_EXE=C:\Program Files\Java\latest\jdk-27\bin\java.exe"
  set "JAVAC_EXE=C:\Program Files\Java\latest\jdk-27\bin\javac.exe"
) else (
  set "JAVAC_EXE=javac"
)

if not exist "build\classes\com\studyplan\StudyPlanServer.class" (
  echo [1/2] 正在编译 Java 源码...
  if not exist "build\classes" mkdir "build\classes"
  "%JAVAC_EXE%" -encoding UTF-8 -d build\classes src\com\studyplan\*.java
  if errorlevel 1 (
    echo 编译失败，请确认已安装 JDK ^(javac^)。
    pause
    exit /b 1
  )
) else (
  echo [1/2] 已编译，跳过编译步骤。
)

echo [2/2] 启动服务...
"%JAVA_EXE%" -Dstdout.encoding=UTF-8 -cp build\classes com.studyplan.StudyPlanServer --open
pause
