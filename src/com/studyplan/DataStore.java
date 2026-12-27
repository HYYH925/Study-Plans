package com.studyplan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * 数据层：保存用户自己填写的学习计划，并按计划生成每日任务。
 * 计划内容完全来自用户的设置，只有「使用示例数据」时才会生成内置演示内容。
 */
public final class DataStore {

  public static final String[] KINDS = {"学习", "练习", "复习", "项目"};
  private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
  private static final long SEED = 20261227L;

  private static final int MAX_SUBJECTS = 12;
  private static final int MAX_TEMPLATES = 200;
  private static final int MAX_DAYS = 365;

  // ------------------------------------------------------------------ 模型

  public record Subject(String id, String name, String color, String icon, String goal) {}

  public record Quote(String text, String from) {}

  public static final class Task {
    public String id;
    public String date;
    public String title;
    public String subject;
    public String kind;
    public int minutes;
    public boolean done;
    public int priority; // 1 高 / 2 中 / 3 低
    public String note;
    public long doneAt; // epoch millis，0 表示未完成

    public Json.Obj toJson() {
      return Json.obj()
          .put("id", id)
          .put("date", date)
          .put("title", title)
          .put("subject", subject)
          .put("kind", kind)
          .put("minutes", minutes)
          .put("done", done)
          .put("priority", priority)
          .put("note", note == null ? "" : note)
          .put("doneAt", doneAt);
    }

    public static Task fromJson(Json.Obj o) {
      Task t = new Task();
      t.id = o.str("id", "");
      t.date = o.str("date", "");
      t.title = o.str("title", "");
      t.subject = o.str("subject", "algo");
      t.kind = o.str("kind", KINDS[0]);
      t.minutes = Math.max(5, o.i("minutes"));
      t.done = o.b("done");
      t.priority = o.i("priority");
      if (t.priority < 1 || t.priority > 3) {
        t.priority = 2;
      }
      t.note = o.str("note", "");
      t.doneAt = o.lng("doneAt");
      return t;
    }
  }

  /** 一条学习内容模板。 */
  private record Tpl(String subject, String kind, String title, int minutes, int priority) {}

  // ------------------------------------------------------------------ 预设科目与示例内容

  /** 预设科目：填写计划时可以直接勾选。 */
  public static final List<Subject> PRESET_SUBJECTS = List.of(
      new Subject("algo", "算法与数据结构", "#4F7BF5", "🧮", "每天一道题，稳扎稳打"),
      new Subject("clang", "C 语言", "#12A594", "⚙️", "打牢语法与指针"),
      new Subject("web", "Web 前端", "#F59E0B", "🎨", "做出能用的页面"),
      new Subject("english", "英语", "#EC4899", "🔤", "词汇与阅读并进"),
      new Subject("math", "数学与离散", "#8B5CF6", "📐", "公式要自己推一遍"),
      new Subject("contest", "竞赛刷题", "#EF4444", "🏆", "限时训练，赛后补题"));

  private static final Map<String, Subject> PRESET_INDEX = new LinkedHashMap<>();

  static {
    for (Subject s : PRESET_SUBJECTS) {
      PRESET_INDEX.put(s.id(), s);
    }
  }

  private static final List<Tpl> DEMO_POOL = List.of(
      new Tpl("algo", "学习", "二分查找与边界处理", 40, 2),
      new Tpl("algo", "学习", "动态规划：背包问题入门", 50, 1),
      new Tpl("algo", "练习", "洛谷入门题 3 道并写题解", 55, 2),
      new Tpl("algo", "复习", "复盘错题，整理算法模板", 25, 3),
      new Tpl("clang", "学习", "结构体与共用体精讲", 45, 2),
      new Tpl("clang", "练习", "OJ 结构体专题 5 题", 55, 1),
      new Tpl("clang", "复习", "整理 C 语言易错语法清单", 25, 3),
      new Tpl("web", "学习", "Flexbox 与 Grid 布局实战", 45, 2),
      new Tpl("web", "项目", "学习计划页面前端搭建", 60, 1),
      new Tpl("web", "练习", "手写响应式导航栏", 35, 3),
      new Tpl("english", "学习", "核心词汇 60 词 + 听写", 30, 2),
      new Tpl("english", "学习", "长难句精读 2 篇", 35, 2),
      new Tpl("english", "练习", "听力精听训练", 25, 3),
      new Tpl("math", "学习", "离散数学：命题逻辑", 45, 2),
      new Tpl("math", "练习", "高数习题册一节", 55, 1),
      new Tpl("math", "复习", "公式推导与笔记整理", 25, 3),
      new Tpl("contest", "练习", "蓝桥杯真题限时模拟", 105, 1),
      new Tpl("contest", "复习", "赛题补题与题解撰写", 50, 2));

  private static final List<Quote> QUOTES = List.of(
      new Quote("把每天的题量固定下来，比偶尔一次的通宵更有效。", "备赛笔记"),
      new Quote("写不出代码的时候，先把思路用文字写清楚。", "调试心得"),
      new Quote("看懂题解不算学会，关掉题解独立写出来才算。", "刷题准则"),
      new Quote("基础数据结构写熟了，难题就只是它们的组合。", "算法笔记"),
      new Quote("错题本的价值不在记录，而在重做。", "复盘提醒"),
      new Quote("今天不必比昨天强很多，只要不停。", "长期主义"),
      new Quote("限时训练练的是手感，不是知识。", "竞赛经验"),
      new Quote("学完一节就用代码验证一遍，记忆会牢得多。", "学习方法"),
      new Quote("读题慢一点，写代码快一点，调试耐心一点。", "赛场提醒"),
      new Quote("页面写出来给人用，才算真的学会前端。", "项目心得"));

  // ------------------------------------------------------------------ 状态

  private final Path file;
  private final Map<String, Task> tasks = new LinkedHashMap<>();
  private final List<Subject> userSubjects = new ArrayList<>();
  private Json.Obj setup;
  private LocalDate today;
  private LocalDate dataStart;
  private LocalDate dataEnd;

  public DataStore(Path file) {
    this.file = file;
    load();
    refreshRange();
  }

  public synchronized LocalDate today() {
    return today;
  }

  public synchronized boolean setupDone() {
    return setup != null;
  }

  /** 用户自己的科目；还没填写计划时返回空列表。 */
  public synchronized List<Subject> subjects() {
    return new ArrayList<>(userSubjects);
  }

  private Subject subjectOf(String id) {
    for (Subject s : userSubjects) {
      if (s.id().equals(id)) {
        return s;
      }
    }
    return null;
  }

  // ------------------------------------------------------------------ 读写

  private void load() {
    today = LocalDate.now();
    if (!Files.exists(file)) {
      return;
    }
    try {
      String text = Files.readString(file, StandardCharsets.UTF_8);
      if (text.isBlank()) {
        return;
      }
      Json.Obj root = Json.parseObj(text);
      for (Json.Val v : root.arr("tasks").items()) {
        if (v instanceof Json.Obj o) {
          Task t = Task.fromJson(o);
          if (t.id.isEmpty() || t.date.isEmpty() || !isValidDate(t.date)) {
            continue;
          }
          tasks.put(t.id, t);
        }
      }
      Json.Val sv = root.get("setup");
      if (sv instanceof Json.Obj so) {
        userSubjects.clear();
        for (Json.Val v : so.arr("subjects").items()) {
          if (v instanceof Json.Obj o) {
            String id = o.str("id", "");
            String name = o.str("name", "");
            if (id.isEmpty() || name.isEmpty()) {
              continue;
            }
            userSubjects.add(new Subject(
                id, name,
                o.str("color", "#4F7BF5"),
                o.str("icon", "📘"),
                o.str("goal", "每天进步一点")));
          }
        }
        setup = so;
      }
    } catch (Exception ex) {
      System.err.println("[数据] 读取计划文件失败：" + ex.getMessage());
      tasks.clear();
      userSubjects.clear();
      setup = null;
    }
  }

  private void save() {
    try {
      Json.Obj root = Json.obj().put("version", 3).put("savedAt", System.currentTimeMillis());
      Json.Arr arr = Json.arr();
      for (Task t : tasks.values()) {
        arr.add(t.toJson());
      }
      root.put("tasks", arr);
      if (setup != null) {
        root.put("setup", setup);
      }
      Path parent = file.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.writeString(file, Json.write(root), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      System.err.println("[数据] 保存失败：" + ex.getMessage());
    }
  }

  private void refreshRange() {
    dataStart = null;
    dataEnd = null;
    for (Task t : tasks.values()) {
      LocalDate d = LocalDate.parse(t.date);
      if (dataStart == null || d.isBefore(dataStart)) {
        dataStart = d;
      }
      if (dataEnd == null || d.isAfter(dataEnd)) {
        dataEnd = d;
      }
    }
    if (dataStart == null) {
      dataStart = today;
      dataEnd = today;
    }
  }

  // ------------------------------------------------------------------ 填写计划

  /**
   * 保存用户填写的计划并生成任务。
   * 生成规则：从今天起 days 天内，只在学习日安排；每天每门科目一条任务，
   * 该科目的多条学习内容按顺序轮换。
   */
  public synchronized Json.Obj applySetup(Json.Obj body) {
    String goal = body.str("goal", "").trim();
    if (goal.length() > 60) {
      return Json.obj().put("error", "学习目标不要超过 60 个字");
    }

    // ---- 科目
    Json.Arr subArr = body.arr("subjects");
    if (subArr.size() == 0) {
      return Json.obj().put("error", "请至少选择一门科目");
    }
    if (subArr.size() > MAX_SUBJECTS) {
      return Json.obj().put("error", "科目不要超过 " + MAX_SUBJECTS + " 门");
    }

    List<Subject> subs = new ArrayList<>();
    Set<String> ids = new HashSet<>();
    for (Json.Val v : subArr.items()) {
      if (!(v instanceof Json.Obj o)) {
        return Json.obj().put("error", "科目数据格式不正确");
      }
      String id = o.str("id", "").trim();
      if (!id.matches("[a-zA-Z0-9_-]{1,32}")) {
        return Json.obj().put("error", "科目标识不合法");
      }
      if (!ids.add(id)) {
        return Json.obj().put("error", "科目重复：" + id);
      }
      Subject preset = PRESET_INDEX.get(id);
      String name = preset != null ? preset.name() : o.str("name", "").trim();
      if (name.isEmpty()) {
        return Json.obj().put("error", "科目名称不能为空");
      }
      if (name.length() > 20) {
        return Json.obj().put("error", "科目名称不要超过 20 个字");
      }
      String color = preset != null ? preset.color() : o.str("color", "#4F7BF5").trim();
      if (!color.matches("#[0-9a-fA-F]{6}")) {
        return Json.obj().put("error", "科目颜色格式应为 #RRGGBB");
      }
      String icon = preset != null ? preset.icon() : o.str("icon", "📘");
      String subGoal = preset != null ? preset.goal() : o.str("goal", "每天进步一点");
      if (subGoal.length() > 40) {
        subGoal = subGoal.substring(0, 40);
      }
      subs.add(new Subject(id, name, color, icon, subGoal));
    }

    // ---- 学习内容
    Json.Arr tplArr = body.arr("templates");
    if (tplArr.size() == 0) {
      return Json.obj().put("error", "请至少填写一条学习内容");
    }
    if (tplArr.size() > MAX_TEMPLATES) {
      return Json.obj().put("error", "学习内容不要超过 " + MAX_TEMPLATES + " 条");
    }

    Map<String, List<Tpl>> bySubject = new LinkedHashMap<>();
    Json.Arr tplJson = Json.arr();
    for (Json.Val v : tplArr.items()) {
      if (!(v instanceof Json.Obj o)) {
        return Json.obj().put("error", "学习内容格式不正确");
      }
      String subject = o.str("subject", "");
      if (!ids.contains(subject)) {
        return Json.obj().put("error", "学习内容引用了未选择的科目");
      }
      String title = o.str("title", "").trim();
      if (title.isEmpty()) {
        return Json.obj().put("error", "学习内容标题不能为空");
      }
      if (title.length() > 60) {
        return Json.obj().put("error", "学习内容标题不要超过 60 个字");
      }
      String kind = o.str("kind", KINDS[0]);
      if (!Arrays.asList(KINDS).contains(kind)) {
        return Json.obj().put("error", "未知的任务类型");
      }
      int minutes = o.i("minutes");
      if (minutes < 5 || minutes > 600) {
        return Json.obj().put("error", "单条学习内容的时长需在 5 到 600 分钟之间");
      }
      int priority = o.i("priority");
      if (priority < 1 || priority > 3) {
        priority = minutes >= 60 ? 1 : (minutes >= 35 ? 2 : 3);
      }
      Tpl tpl = new Tpl(subject, kind, title, minutes, priority);
      bySubject.computeIfAbsent(subject, k -> new ArrayList<>()).add(tpl);
      tplJson.add(Json.obj()
          .put("subject", subject)
          .put("kind", kind)
          .put("title", title)
          .put("minutes", minutes)
          .put("priority", priority));
    }

    // ---- 学习日
    Json.Arr wdArr = body.arr("weekdays");
    Set<Integer> weekdays = new TreeSet<>();
    for (Json.Val v : wdArr.items()) {
      int w = v instanceof Json.Num n ? (int) Math.round(n.value()) : 0;
      if (w < 1 || w > 7) {
        return Json.obj().put("error", "学习日需为 1 到 7（周一到周日）");
      }
      weekdays.add(w);
    }
    if (weekdays.isEmpty()) {
      return Json.obj().put("error", "请至少选择一个学习日");
    }

    // ---- 计划天数与每日目标
    int days = body.i("days");
    if (days < 1 || days > MAX_DAYS) {
      return Json.obj().put("error", "计划天数需在 1 到 " + MAX_DAYS + " 天之间");
    }
    int dailyMinutes = body.i("dailyMinutes");
    if (dailyMinutes < 0 || dailyMinutes > 1440) {
      return Json.obj().put("error", "每日目标时长需在 0 到 1440 分钟之间");
    }

    // ---- 保存设置
    Json.Arr subJson = Json.arr();
    for (Subject s : subs) {
      subJson.add(Json.obj()
          .put("id", s.id())
          .put("name", s.name())
          .put("color", s.color())
          .put("icon", s.icon())
          .put("goal", s.goal()));
    }
    Json.Arr wdJson = Json.arr();
    for (int w : weekdays) {
      wdJson.add(w);
    }

    Json.Obj newSetup = Json.obj()
        .put("done", true)
        .put("demo", false)
        .put("goal", goal)
        .put("subjects", subJson)
        .put("weekdays", wdJson)
        .put("days", days)
        .put("dailyMinutes", dailyMinutes)
        .put("templates", tplJson)
        .put("startDate", today.toString())
        .put("createdAt", System.currentTimeMillis());

    // ---- 生成任务
    tasks.clear();
    userSubjects.clear();
    userSubjects.addAll(subs);
    setup = newSetup;

    Map<String, Integer> counter = new HashMap<>();
    int created = 0;
    for (int i = 0; i < days; i++) {
      LocalDate d = today.plusDays(i);
      if (!weekdays.contains(d.getDayOfWeek().getValue())) {
        continue;
      }
      int index = 0;
      for (Subject s : subs) {
        List<Tpl> list = bySubject.get(s.id());
        if (list == null || list.isEmpty()) {
          continue;
        }
        int c = counter.getOrDefault(s.id(), 0);
        counter.put(s.id(), c + 1);
        Tpl tpl = list.get(c % list.size());

        Task t = new Task();
        t.id = "t" + d.toEpochDay() + "-" + index;
        t.date = d.toString();
        t.title = tpl.title();
        t.subject = tpl.subject();
        t.kind = tpl.kind();
        t.minutes = tpl.minutes();
        t.priority = tpl.priority();
        t.note = "";
        t.done = false;
        t.doneAt = 0L;
        tasks.put(t.id, t);
        index++;
        created++;
      }
    }

    refreshRange();
    save();
    return Json.obj()
        .put("ok", true)
        .put("created", created)
        .put("dataStart", dataStart.toString())
        .put("dataEnd", dataEnd.toString());
  }

  /** 用内置示例数据生成一份计划（含过去一年的历史记录），供想快速体验的用户使用。 */
  public synchronized Json.Obj seedDemo() {
    tasks.clear();
    userSubjects.clear();
    userSubjects.addAll(PRESET_SUBJECTS);

    LocalDate start = today.minusDays(365);
    LocalDate end = today.plusDays(30);
    Map<String, List<Tpl>> bySubject = new LinkedHashMap<>();
    for (Tpl t : DEMO_POOL) {
      bySubject.computeIfAbsent(t.subject(), k -> new ArrayList<>()).add(t);
    }

    for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
      Random r = new Random(SEED + d.toEpochDay() * 31L);
      boolean weekend = d.getDayOfWeek().getValue() >= 6;
      int count = weekend ? 3 + r.nextInt(2) : 4 + r.nextInt(2);
      int index = 0;
      for (Subject s : PRESET_SUBJECTS) {
        if (index >= count) {
          break;
        }
        List<Tpl> list = bySubject.get(s.id());
        if (list == null || list.isEmpty()) {
          continue;
        }
        Tpl tpl = list.get(r.nextInt(list.size()));
        Task t = new Task();
        t.id = "t" + d.toEpochDay() + "-" + index;
        t.date = d.toString();
        t.title = tpl.title();
        t.subject = tpl.subject();
        t.kind = tpl.kind();
        t.minutes = tpl.minutes();
        t.priority = tpl.priority();
        t.note = "";
        t.done = false;
        t.doneAt = 0L;
        tasks.put(t.id, t);
        index++;
      }
      seedInitialProgress(d, r);
    }

    Json.Arr subJson = Json.arr();
    for (Subject s : PRESET_SUBJECTS) {
      subJson.add(Json.obj().put("id", s.id()).put("name", s.name())
          .put("color", s.color()).put("icon", s.icon()).put("goal", s.goal()));
    }
    Json.Arr tplJson = Json.arr();
    for (Tpl t : DEMO_POOL) {
      tplJson.add(Json.obj().put("subject", t.subject()).put("kind", t.kind())
          .put("title", t.title()).put("minutes", t.minutes()).put("priority", t.priority()));
    }
    Json.Arr wdJson = Json.arr();
    for (int w = 1; w <= 7; w++) {
      wdJson.add(w);
    }

    setup = Json.obj()
        .put("done", true)
        .put("demo", true)
        .put("goal", "示例数据：体验各项功能")
        .put("subjects", subJson)
        .put("weekdays", wdJson)
        .put("days", 30)
        .put("dailyMinutes", 0)
        .put("templates", tplJson)
        .put("startDate", today.toString())
        .put("createdAt", System.currentTimeMillis());

    refreshRange();
    save();
    return Json.obj().put("ok", true).put("created", tasks.size());
  }

  private void seedInitialProgress(LocalDate d, Random r) {
    if (d.isAfter(today)) {
      return;
    }
    List<Task> list = tasksOf(d);
    int doneCount;
    if (d.isBefore(today)) {
      long daysAgo = today.toEpochDay() - d.toEpochDay();
      if (daysAgo <= 6) {
        doneCount = list.size();
      } else if (daysAgo % 9 == 4) {
        doneCount = 0; // 断档日
      } else {
        doneCount = Math.round(list.size() * 0.72f);
      }
    } else {
      doneCount = Math.min(2, list.size());
    }
    long base = d.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    long now = System.currentTimeMillis();
    for (int i = 0; i < doneCount && i < list.size(); i++) {
      Task t = list.get(i);
      t.done = true;
      long ts = base + r.nextInt(11 * 60) * 60_000L;
      t.doneAt = Math.min(ts, now);
    }
  }

  // ------------------------------------------------------------------ 查询

  private List<Task> tasksOf(LocalDate d) {
    List<Task> list = new ArrayList<>();
    String key = d.toString();
    for (Task t : tasks.values()) {
      if (t.date.equals(key)) {
        list.add(t);
      }
    }
    list.sort((a, b) -> {
      if (a.done != b.done) {
        return a.done ? 1 : -1; // 未完成排前面
      }
      if (a.priority != b.priority) {
        return Integer.compare(a.priority, b.priority);
      }
      int ka = kindOrder(a.kind);
      int kb = kindOrder(b.kind);
      if (ka != kb) {
        return Integer.compare(ka, kb);
      }
      return a.id.compareTo(b.id);
    });
    return list;
  }

  private static int kindOrder(String kind) {
    int i = Arrays.asList(KINDS).indexOf(kind);
    return i < 0 ? KINDS.length : i;
  }

  private static int[] countOf(List<Task> list) {
    int total = list.size();
    int done = 0;
    int minutes = 0;
    int doneMinutes = 0;
    for (Task t : list) {
      minutes += t.minutes;
      if (t.done) {
        done++;
        doneMinutes += t.minutes;
      }
    }
    return new int[] {total, done, minutes, doneMinutes};
  }

  private static boolean isValidDate(String s) {
    if (s == null || s.length() != 10) {
      return false;
    }
    try {
      LocalDate.parse(s);
      return true;
    } catch (Exception ex) {
      return false;
    }
  }

  private static boolean isValidMonth(String s) {
    if (s == null || s.length() != 7 || s.charAt(4) != '-') {
      return false;
    }
    try {
      YearMonth.parse(s);
      return true;
    } catch (Exception ex) {
      return false;
    }
  }

  // ------------------------------------------------------------------ 对外 JSON

  private Json.Arr subjectsJson() {
    Json.Arr subs = Json.arr();
    for (Subject s : userSubjects) {
      subs.add(Json.obj()
          .put("id", s.id())
          .put("name", s.name())
          .put("color", s.color())
          .put("icon", s.icon())
          .put("goal", s.goal()));
    }
    return subs;
  }

  public synchronized Json.Obj bootstrap() {
    Json.Arr presets = Json.arr();
    for (Subject s : PRESET_SUBJECTS) {
      presets.add(Json.obj()
          .put("id", s.id())
          .put("name", s.name())
          .put("color", s.color())
          .put("icon", s.icon())
          .put("goal", s.goal()));
    }
    Json.Arr kinds = Json.arr();
    for (String k : KINDS) {
      kinds.add(k);
    }

    Json.Obj out = Json.obj()
        .put("today", today.toString())
        .put("setupDone", setup != null)
        .put("subjects", subjectsJson())
        .put("presetSubjects", presets)
        .put("kinds", kinds)
        .put("dataStart", dataStart.toString())
        .put("dataEnd", dataEnd.toString());

    if (setup != null) {
      out.put("goal", setup.str("goal", ""));
      out.put("demo", setup.b("demo"));
      out.put("days", setup.i("days"));
      out.put("dailyMinutes", setup.i("dailyMinutes"));
      Json.Arr wd = Json.arr();
      for (Json.Val v : setup.arr("weekdays").items()) {
        if (v instanceof Json.Num n) {
          wd.add(Math.round(n.value()));
        }
      }
      out.put("weekdays", wd);
      Json.Arr tpl = Json.arr();
      for (Json.Val v : setup.arr("templates").items()) {
        if (v instanceof Json.Obj o) {
          tpl.add(o);
        }
      }
      out.put("templates", tpl);
    }
    return out;
  }

  /** 任意日期的任务，不受数据区间限制；没有任务的日期返回空列表。 */
  public synchronized Json.Obj day(String dateStr) {
    if (!isValidDate(dateStr)) {
      return Json.obj().put("error", "日期格式应为 YYYY-MM-DD");
    }
    LocalDate d = LocalDate.parse(dateStr);
    List<Task> list = tasksOf(d);
    int[] c = countOf(list);

    Json.Arr arr = Json.arr();
    for (Task t : list) {
      arr.add(t.toJson());
    }

    Quote q = QUOTES.get(Math.floorMod((int) d.toEpochDay(), QUOTES.size()));

    // 找出前后最近的有任务的日期，方便今天没有安排时引导用户
    String nextDate = "";
    String prevDate = "";
    for (Task t : tasks.values()) {
      int cmp = t.date.compareTo(dateStr);
      if (cmp > 0) {
        if (nextDate.isEmpty() || t.date.compareTo(nextDate) < 0) {
          nextDate = t.date;
        }
      } else if (cmp < 0) {
        if (prevDate.isEmpty() || t.date.compareTo(prevDate) > 0) {
          prevDate = t.date;
        }
      }
    }

    return Json.obj()
        .put("date", d.toString())
        .put("weekday", weekdayName(d))
        .put("isToday", d.equals(today))
        .put("isPast", d.isBefore(today))
        .put("isFuture", d.isAfter(today))
        .put("inRange", !d.isBefore(dataStart) && !d.isAfter(dataEnd))
        .put("total", c[0])
        .put("done", c[1])
        .put("minutes", c[2])
        .put("doneMinutes", c[3])
        .put("dailyMinutes", setup == null ? 0 : setup.i("dailyMinutes"))
        .put("nextDate", nextDate)
        .put("prevDate", prevDate)
        .put("tasks", arr)
        .put("quote", Json.obj().put("text", q.text()).put("from", q.from()));
  }

  /** 指定月份每天的完成情况，用于日历；月份可以是任意历史或未来月份。 */
  public synchronized Json.Obj calendar(String monthStr) {
    if (!isValidMonth(monthStr)) {
      return Json.obj().put("error", "月份格式应为 YYYY-MM");
    }
    YearMonth ym = YearMonth.parse(monthStr);
    LocalDate first = ym.atDay(1);
    LocalDate last = ym.atEndOfMonth();
    String prefix = monthStr + "-";

    Map<String, int[]> agg = new HashMap<>();
    for (Task t : tasks.values()) {
      if (!t.date.startsWith(prefix)) {
        continue;
      }
      int[] a = agg.computeIfAbsent(t.date, k -> new int[4]);
      a[0]++;
      a[2] += t.minutes;
      if (t.done) {
        a[1]++;
        a[3] += t.minutes;
      }
    }

    Json.Arr days = Json.arr();
    int monthTotal = 0;
    int monthDone = 0;
    int monthMinutes = 0;
    int activeDays = 0;
    for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
      int[] a = agg.getOrDefault(d.toString(), new int[4]);
      if (a[0] > 0) {
        activeDays++;
      }
      monthTotal += a[0];
      monthDone += a[1];
      monthMinutes += a[2];
      days.add(Json.obj()
          .put("date", d.toString())
          .put("weekday", weekdayName(d))
          .put("total", a[0])
          .put("done", a[1])
          .put("minutes", a[2])
          .put("doneMinutes", a[3]));
    }

    return Json.obj()
        .put("month", monthStr)
        .put("firstDay", first.toString())
        .put("lastDay", last.toString())
        .put("daysInMonth", ym.lengthOfMonth())
        .put("total", monthTotal)
        .put("done", monthDone)
        .put("minutes", monthMinutes)
        .put("activeDays", activeDays)
        .put("days", days);
  }

  /** 统计口径：数据起点到今天为止（未来的计划不计入完成率）。 */
  public synchronized Json.Obj overview() {
    String todayKey = today.toString();
    String startKey = dataStart.toString();

    int total = 0;
    int done = 0;
    int minutes = 0;
    int doneMinutes = 0;
    int futureTasks = 0;

    Map<String, int[]> bySubject = new LinkedHashMap<>();
    for (Subject s : userSubjects) {
      bySubject.put(s.id(), new int[4]);
    }
    Map<String, int[]> byDate = new HashMap<>();

    for (Task t : tasks.values()) {
      if (t.date.compareTo(startKey) < 0) {
        continue;
      }
      if (t.date.compareTo(todayKey) > 0) {
        futureTasks++;
        continue;
      }
      total++;
      minutes += t.minutes;
      int[] d = byDate.computeIfAbsent(t.date, k -> new int[4]);
      d[0]++;
      d[2] += t.minutes;
      if (t.done) {
        done++;
        doneMinutes += t.minutes;
        d[1]++;
        d[3] += t.minutes;
      }
    }

    // 科目统计覆盖整个计划（含未来），这样刚填完计划也能看到计划量
    int plannedTasks = 0;
    int plannedMinutes = 0;
    for (Task t : tasks.values()) {
      if (t.date.compareTo(startKey) < 0) {
        continue;
      }
      plannedTasks++;
      plannedMinutes += t.minutes;
      int[] agg = bySubject.get(t.subject);
      if (agg != null) {
        agg[0]++;
        agg[2] += t.minutes;
        if (t.done) {
          agg[1]++;
          agg[3] += t.minutes;
        }
      }
    }

    Json.Arr subjectArr = Json.arr();
    for (Subject s : userSubjects) {
      int[] agg = bySubject.getOrDefault(s.id(), new int[4]);
      subjectArr.add(Json.obj()
          .put("id", s.id())
          .put("name", s.name())
          .put("color", s.color())
          .put("icon", s.icon())
          .put("total", agg[0])
          .put("done", agg[1])
          .put("minutes", agg[2])
          .put("doneMinutes", agg[3]));
    }

    Json.Arr last7 = Json.arr();
    for (int i = 6; i >= 0; i--) {
      LocalDate d = today.minusDays(i);
      int[] c = byDate.getOrDefault(d.toString(), new int[4]);
      last7.add(Json.obj()
          .put("date", d.toString())
          .put("weekday", weekdayName(d))
          .put("total", c[0])
          .put("done", c[1])
          .put("minutes", c[2])
          .put("doneMinutes", c[3]));
    }

    int[] todayCount = byDate.getOrDefault(todayKey, new int[4]);

    return Json.obj()
        .put("today", todayKey)
        .put("dataStart", startKey)
        .put("dataEnd", dataEnd.toString())
        .put("goal", setup == null ? "" : setup.str("goal", ""))
        .put("streak", streakFrom(byDate))
        .put("total", total)
        .put("done", done)
        .put("minutes", minutes)
        .put("doneMinutes", doneMinutes)
        .put("futureTasks", futureTasks)
        .put("plannedTasks", plannedTasks)
        .put("plannedMinutes", plannedMinutes)
        .put("activeDays", byDate.size())
        .put("todayTotal", todayCount[0])
        .put("todayDone", todayCount[1])
        .put("todayMinutes", todayCount[2])
        .put("todayDoneMinutes", todayCount[3])
        .put("bySubject", subjectArr)
        .put("last7", last7);
  }

  private int streakFrom(Map<String, int[]> byDate) {
    int n = 0;
    LocalDate d = today;
    if (byDate.getOrDefault(d.toString(), new int[4])[1] > 0) {
      n++;
    }
    d = today.minusDays(1);
    while (!d.isBefore(dataStart)) {
      if (byDate.getOrDefault(d.toString(), new int[4])[1] == 0) {
        break;
      }
      n++;
      d = d.minusDays(1);
    }
    return n;
  }

  public synchronized int streak() {
    Map<String, int[]> byDate = new HashMap<>();
    for (Task t : tasks.values()) {
      if (t.done) {
        byDate.computeIfAbsent(t.date, k -> new int[4])[1]++;
      }
    }
    return streakFrom(byDate);
  }

  static String weekdayName(LocalDate d) {
    return WEEKDAYS[d.getDayOfWeek().getValue() - 1];
  }

  // ------------------------------------------------------------------ 变更

  private Task find(String id) {
    return id == null ? null : tasks.get(id);
  }

  public synchronized Json.Obj toggle(String id) {
    Task t = find(id);
    if (t == null) {
      return Json.obj().put("error", "任务不存在");
    }
    t.done = !t.done;
    t.doneAt = t.done ? System.currentTimeMillis() : 0L;
    save();
    return Json.obj().put("ok", true).put("task", t.toJson()).put("streak", streak());
  }

  public synchronized Json.Obj add(Json.Obj body) {
    String date = body.str("date", "");
    String title = body.str("title", "").trim();
    String subject = body.str("subject", "");
    String kind = body.str("kind", KINDS[0]);
    int minutes = body.i("minutes");
    int priority = body.i("priority");
    String note = body.str("note", "").trim();

    if (!isValidDate(date)) {
      return Json.obj().put("error", "日期格式应为 YYYY-MM-DD");
    }
    if (title.isEmpty()) {
      return Json.obj().put("error", "任务标题不能为空");
    }
    if (title.length() > 60) {
      return Json.obj().put("error", "任务标题不要超过 60 个字");
    }
    if (subjectOf(subject) == null) {
      return Json.obj().put("error", "未知的科目");
    }
    if (!Arrays.asList(KINDS).contains(kind)) {
      return Json.obj().put("error", "未知的任务类型");
    }
    if (minutes < 5 || minutes > 600) {
      return Json.obj().put("error", "时长需在 5 到 600 分钟之间");
    }
    if (priority < 1 || priority > 3) {
      priority = minutes >= 60 ? 1 : (minutes >= 35 ? 2 : 3);
    }

    Task t = new Task();
    t.id = "u" + System.currentTimeMillis() + "-" + (int) (Math.random() * 1000);
    t.date = date;
    t.title = title;
    t.subject = subject;
    t.kind = kind;
    t.minutes = minutes;
    t.priority = priority;
    t.note = note.length() > 120 ? note.substring(0, 120) : note;
    t.done = false;
    t.doneAt = 0L;
    tasks.put(t.id, t);
    refreshRange();
    save();
    return Json.obj().put("ok", true).put("task", t.toJson());
  }

  public synchronized Json.Obj update(Json.Obj body) {
    Task t = find(body.str("id", ""));
    if (t == null) {
      return Json.obj().put("error", "任务不存在");
    }
    String title = body.str("title", "").trim();
    if (title.isEmpty()) {
      return Json.obj().put("error", "任务标题不能为空");
    }
    if (title.length() > 60) {
      return Json.obj().put("error", "任务标题不要超过 60 个字");
    }
    String subject = body.str("subject", t.subject);
    if (subjectOf(subject) == null) {
      return Json.obj().put("error", "未知的科目");
    }
    String kind = body.str("kind", t.kind);
    if (!Arrays.asList(KINDS).contains(kind)) {
      return Json.obj().put("error", "未知的任务类型");
    }
    int minutes = body.i("minutes");
    if (minutes < 5 || minutes > 600) {
      return Json.obj().put("error", "时长需在 5 到 600 分钟之间");
    }
    int priority = body.i("priority");
    if (priority < 1 || priority > 3) {
      priority = t.priority;
    }
    String note = body.str("note", "").trim();

    t.title = title;
    t.subject = subject;
    t.kind = kind;
    t.minutes = minutes;
    t.priority = priority;
    t.note = note.length() > 120 ? note.substring(0, 120) : note;
    save();
    return Json.obj().put("ok", true).put("task", t.toJson());
  }

  public synchronized Json.Obj remove(String id) {
    Task t = find(id);
    if (t == null) {
      return Json.obj().put("error", "任务不存在");
    }
    tasks.remove(id);
    refreshRange();
    save();
    return Json.obj().put("ok", true).put("id", id);
  }
}
