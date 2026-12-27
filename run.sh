#!/usr/bin/env bash
# ============================================================
#  每日学习计划 一键启动（Git Bash / Linux / macOS）
# ============================================================
set -e
cd "$(dirname "$0")"

if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  JAVA="$JAVA_HOME/bin/java"
  JAVAC="$JAVA_HOME/bin/javac"
elif [ -x "/c/Program Files/Java/latest/jdk-27/bin/javac.exe" ]; then
  JAVA="/c/Program Files/Java/latest/jdk-27/bin/java.exe"
  JAVAC="/c/Program Files/Java/latest/jdk-27/bin/javac.exe"
else
  JAVA="java"
  JAVAC="javac"
fi

if [ ! -f "build/classes/com/studyplan/StudyPlanServer.class" ]; then
  echo "[1/2] 正在编译 Java 源码..."
  mkdir -p build/classes
  "$JAVAC" -encoding UTF-8 -d build/classes src/com/studyplan/*.java
else
  echo "[1/2] 已编译，跳过编译步骤。"
fi

echo "[2/2] 启动服务..."
exec "$JAVA" -Dstdout.encoding=UTF-8 -cp build/classes com.studyplan.StudyPlanServer "$@"
