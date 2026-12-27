# Study-Plans · 每日学习计划

一套基于 **Java 原生后端 + 原生前端** 的交互式学习计划网站。支持多用户注册登录、自定义学习计划、不限区间的学习日历、错题本与番茄钟专注计时，零第三方依赖，开箱即用。

---

## 功能一览

| 模块 | 说明 |
|---|---|
| 用户系统 | 注册 / 登录 / 退出，登录状态保持 7 天；密码 PBKDF2-HMAC-SHA256 加盐存储；连续 5 次输错密码锁定 1 分钟；每人数据完全隔离 |
| 制定学习计划 | 注册后自行填写：学习目标、科目（6 门预设 + 自定义）、每科学习内容、每周学习日、计划天数、每日目标；提交后按规则生成任务，可随时重新设置 |
| 今日计划 | 进度环、任务打卡、任务增删改、科目筛选 |
| 学习日历 | 按月查询，可自由翻到任意历史或未来月份，点击日期查看当天任务 |
| 数据统计 | 连续打卡、完成率、累计时长、近 7 日柱状图、科目时长环形图与明细 |
| 专注计时 | 番茄钟（25 / 45 分钟、休息 5 分钟），可关联任务，结束后自动打卡 |
| 错题本 | 任务项「记错题」或页内添加；记录题目、我的答案、正确答案、错因、来源、难度；答案默认收起便于自测，支持筛选、搜索、复习计数、标记已掌握 |

---

## 技术栈

- **后端**：纯 JDK 27（`com.sun.net.httpserver`），自写 JSON 解析器与持久化，**不需要 Maven / Gradle / 任何第三方库**
- **前端**：原生 HTML / CSS / JavaScript，无框架、无构建步骤
- **数据**：本地 JSON 文件持久化，每用户独立目录 `data/users/<用户ID>/`

---

## 快速开始

### 1. 获取代码

**方式 A：下载 ZIP（无需 Git）**
1. 打开本仓库页面，点击绿色 **< > Code** → **Download ZIP**
2. 解压到任意目录（建议路径不含空格，如 `D:\学习\Web\Study-Plans`）

**方式 B：Git 克隆（便于后续更新）**

```bash
git clone https://github.com/HYYH925/Study-Plans.git
```

### 2. 环境要求

| 需要 | 说明 |
|---|---|
| **JDK 27 及以上** | 无需 Maven、Gradle 或任何依赖库 |
| 现代浏览器 | Chrome / Edge 等 |

本机已装免安装版 JDK 27（`C:\Program Files\Java\latest\jdk-27`），Windows 启动脚本会自动优先使用它，无需配置环境变量。

换电脑时先验证：

```bash
java -version
javac -version
```

若版本低于 27，请安装 JDK 27 或更高版本，**并删除 `build\classes` 目录**让脚本重新编译（低版本 JDK 无法运行 JDK 27 编译出的 class 文件）。

### 3. 启动

**Windows**：双击项目根目录的 `run.bat`，自动完成「编译 → 启动服务 → 打开浏览器」。

**Git Bash / Linux / macOS**：

```bash
bash run.sh
```

**手动命令**（便于查看端口日志）：

```bash
javac -encoding UTF-8 -d build/classes src/com/studyplan/*.java
java -Dstdout.encoding=UTF-8 -cp build/classes com.studyplan.StudyPlanServer
```

启动后访问：**http://localhost:8765**

- 默认端口 `8765`，被占用时自动顺延到 `8766`、`8767`……以控制台打印的地址为准
- 控制台窗口保持打开，关闭即停止服务

---

## 首次使用

1. **注册**：用户名 2–20 字符，密码至少 6 位
2. **制定学习计划**：填目标 → 选科目（可自定义名称、颜色、图标）→ 填每科学习内容（标题、类型、时长、优先级）→ 选每周学习日与计划天数（7–365 天）；页面底部实时预览将生成的任务数。想快速体验可点「使用示例数据」
3. **进入主页面**，使用今日计划、日历、统计、专注计时、错题本

主页面顶部「计划设置」可随时重新填写，上次内容会自动预填。

---

## 注意事项

1. **必须通过 `http://localhost:8765` 访问**
   不能直接双击 `web/index.html` 打开 —— 页面数据全部来自 Java 后端，脱离服务会提示「加载失败」。

2. **改了 Java 源码后要删掉 `build\classes` 再启动**
   `run.bat` 仅在 `StudyPlanServer.class` 不存在时才编译，否则直接运行旧字节码：

   ```bash
   rm -rf build/classes          # Windows CMD: rmdir /s /q build\classes
   ```

3. **数据不随代码上传到 GitHub**
   所有账号、计划、错题保存在 `data/`，已被 `.gitignore` 忽略。换电脑或重装时请手动备份、复制该目录。

4. **后续更新代码**

   ```bash
   git pull
   rm -rf build/classes          # 有 Java 源码变动时重新编译
   ```

---

## 运行测试

需要 Python 3，先启动服务，再执行：

```bash
python test-auth.py       # 认证、会话、限流、数据隔离
python test-setup.py      # 计划填写校验、生成规则、任务 CRUD、统计
python test-mistakes.py   # 错题本 CRUD、筛选搜索、复习与掌握状态
```

共 305 项自动化测试。

---

## 目录结构

```
Study-Plans/
├── run.bat                    # Windows 一键启动
├── run.sh                     # Git Bash / Linux / macOS 启动
├── src/com/studyplan/
│   ├── StudyPlanServer.java   # HTTP 路由、认证拦截、静态资源
│   ├── UserStore.java         # 用户与会话管理、密码哈希
│   ├── DataStore.java         # 计划生成、任务 CRUD、统计
│   ├── MistakeStore.java      # 错题本存储与查询
│   └── Json.java              # 零依赖 JSON 解析与序列化
├── web/
│   ├── index.html             # 登录/填写/主应用页面
│   ├── css/app.css
│   ├── js/app.js
│   └── assets/                # 配图
├── data/                      # 运行时生成（不纳入版本控制）
├── test-auth.py
├── test-setup.py
├── test-mistakes.py
└── .gitignore
```
