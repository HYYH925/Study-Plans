package com.studyplan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 错题本：记录学习中做错的题目，支持随时翻阅、复习和标记掌握。
 * 每个用户一份独立文件。
 */
public final class MistakeStore {

  private static final int MAX_QUESTION = 500;
  private static final int MAX_ANSWER = 300;
  private static final int MAX_REASON = 500;
  private static final int MAX_SOURCE = 100;
  private static final int MAX_MISTAKES = 5000;

  public static final class Mistake {
    public String id;
    public String date;
    public String subject;
    public String taskId;
    public String taskTitle;
    public String question;
    public String myAnswer;
    public String correctAnswer;
    public String reason;
    public String source;
    public int difficulty; // 1 易 / 2 中 / 3 难
    public boolean mastered;
    public int reviewCount;
    public long createdAt;
    public long lastReviewAt;
    public long masteredAt;

    public Json.Obj toJson() {
      return Json.obj()
          .put("id", id)
          .put("date", date)
          .put("subject", subject)
          .put("taskId", taskId == null ? "" : taskId)
          .put("taskTitle", taskTitle == null ? "" : taskTitle)
          .put("question", question)
          .put("myAnswer", myAnswer == null ? "" : myAnswer)
          .put("correctAnswer", correctAnswer == null ? "" : correctAnswer)
          .put("reason", reason == null ? "" : reason)
          .put("source", source == null ? "" : source)
          .put("difficulty", difficulty)
          .put("mastered", mastered)
          .put("reviewCount", reviewCount)
          .put("createdAt", createdAt)
          .put("lastReviewAt", lastReviewAt)
          .put("masteredAt", masteredAt);
    }

    public static Mistake fromJson(Json.Obj o) {
      Mistake m = new Mistake();
      m.id = o.str("id", "");
      m.date = o.str("date", "");
      m.subject = o.str("subject", "");
      m.taskId = o.str("taskId", "");
      m.taskTitle = o.str("taskTitle", "");
      m.question = o.str("question", "");
      m.myAnswer = o.str("myAnswer", "");
      m.correctAnswer = o.str("correctAnswer", "");
      m.reason = o.str("reason", "");
      m.source = o.str("source", "");
      m.difficulty = o.i("difficulty");
      if (m.difficulty < 1 || m.difficulty > 3) {
        m.difficulty = 2;
      }
      m.mastered = o.b("mastered");
      m.reviewCount = Math.max(0, o.i("reviewCount"));
      m.createdAt = o.lng("createdAt");
      m.lastReviewAt = o.lng("lastReviewAt");
      m.masteredAt = o.lng("masteredAt");
      return m;
    }
  }

  private final Path file;
  private final Map<String, Mistake> items = new LinkedHashMap<>();

  public MistakeStore(Path file) {
    this.file = file;
    load();
  }

  public synchronized int size() {
    return items.size();
  }

  // ------------------------------------------------------------------ 读写

  private void load() {
    if (!Files.exists(file)) {
      return;
    }
    try {
      String text = Files.readString(file, StandardCharsets.UTF_8);
      if (text.isBlank()) {
        return;
      }
      Json.Obj root = Json.parseObj(text);
      for (Json.Val v : root.arr("mistakes").items()) {
        if (v instanceof Json.Obj o) {
          Mistake m = Mistake.fromJson(o);
          if (m.id.isEmpty() || m.question.isEmpty()) {
            continue;
          }
          items.put(m.id, m);
        }
      }
    } catch (Exception ex) {
      System.err.println("[错题本] 读取失败：" + ex.getMessage());
      items.clear();
    }
  }

  private void save() {
    try {
      Json.Arr arr = Json.arr();
      for (Mistake m : items.values()) {
        arr.add(m.toJson());
      }
      Json.Obj root = Json.obj().put("version", 1).put("mistakes", arr);
      Path parent = file.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.writeString(file, Json.write(root), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      System.err.println("[错题本] 保存失败：" + ex.getMessage());
    }
  }

  // ------------------------------------------------------------------ 查询

  /**
   * 列出错题。
   *
   * @param subject 科目 id，空表示全部
   * @param status  all / unmastered / mastered
   * @param keyword 关键词，空表示不过滤
   */
  public synchronized Json.Obj list(String subject, String status, String keyword) {
    LocalDate today = LocalDate.now();
    LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    String weekKey = weekStart.toString();

    int total = 0;
    int mastered = 0;
    int thisWeek = 0;
    List<Mistake> matched = new ArrayList<>();

    String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
    String sub = subject == null ? "" : subject.trim();
    String st = status == null || status.isBlank() ? "all" : status.trim();

    for (Mistake m : items.values()) {
      total++;
      if (m.mastered) {
        mastered++;
      }
      if (m.date.compareTo(weekKey) >= 0) {
        thisWeek++;
      }
      if (!sub.isEmpty() && !sub.equals(m.subject)) {
        continue;
      }
      if ("unmastered".equals(st) && m.mastered) {
        continue;
      }
      if ("mastered".equals(st) && !m.mastered) {
        continue;
      }
      if (!kw.isEmpty() && !matches(m, kw)) {
        continue;
      }
      matched.add(m);
    }

    // 未掌握的排前面，其次按记录日期倒序，再按创建时间倒序
    matched.sort(Comparator
        .comparing((Mistake m) -> m.mastered)
        .thenComparing((Mistake m) -> m.date, Comparator.reverseOrder())
        .thenComparing((Mistake m) -> m.createdAt, Comparator.reverseOrder()));

    Json.Arr arr = Json.arr();
    for (Mistake m : matched) {
      arr.add(m.toJson());
    }

    return Json.obj()
        .put("total", total)
        .put("mastered", mastered)
        .put("unmastered", total - mastered)
        .put("thisWeek", thisWeek)
        .put("filtered", matched.size())
        .put("items", arr);
  }

  private static boolean matches(Mistake m, String kw) {
    return contains(m.question, kw)
        || contains(m.myAnswer, kw)
        || contains(m.correctAnswer, kw)
        || contains(m.reason, kw)
        || contains(m.source, kw)
        || contains(m.taskTitle, kw);
  }

  private static boolean contains(String s, String kw) {
    return s != null && s.toLowerCase(Locale.ROOT).contains(kw);
  }

  // ------------------------------------------------------------------ 变更

  private Mistake find(String id) {
    return id == null ? null : items.get(id);
  }

  private static String clip(String s, int max) {
    if (s == null) {
      return "";
    }
    String t = s.trim();
    return t.length() > max ? t.substring(0, max) : t;
  }

  /** 校验字段，合法返回 null，否则返回错误提示。 */
  private static String validate(Json.Obj body) {
    String question = body.str("question", "").trim();
    if (question.isEmpty()) {
      return "请填写题目内容";
    }
    if (question.length() > MAX_QUESTION) {
      return "题目内容不要超过 " + MAX_QUESTION + " 个字";
    }
    if (body.str("myAnswer", "").trim().length() > MAX_ANSWER) {
      return "我的答案不要超过 " + MAX_ANSWER + " 个字";
    }
    if (body.str("correctAnswer", "").trim().length() > MAX_ANSWER) {
      return "正确答案不要超过 " + MAX_ANSWER + " 个字";
    }
    if (body.str("reason", "").trim().length() > MAX_REASON) {
      return "错因分析不要超过 " + MAX_REASON + " 个字";
    }
    if (body.str("source", "").trim().length() > MAX_SOURCE) {
      return "题目来源不要超过 " + MAX_SOURCE + " 个字";
    }
    if (body.str("taskTitle", "").trim().length() > 60) {
      return "关联任务名称不要超过 60 个字";
    }
    String date = body.str("date", "");
    if (!date.isEmpty() && !date.matches("\\d{4}-\\d{2}-\\d{2}")) {
      return "日期格式应为 YYYY-MM-DD";
    }
    return null;
  }

  public synchronized Json.Obj add(Json.Obj body) {
    String err = validate(body);
    if (err != null) {
      return Json.obj().put("error", err);
    }
    if (items.size() >= MAX_MISTAKES) {
      return Json.obj().put("error", "错题本最多保存 " + MAX_MISTAKES + " 道题");
    }

    Mistake m = new Mistake();
    m.id = "m" + System.currentTimeMillis() + "-" + (int) (Math.random() * 1000);
    String date = body.str("date", "").trim();
    m.date = date.isEmpty() ? LocalDate.now().toString() : date;
    m.subject = body.str("subject", "").trim();
    m.taskId = clip(body.str("taskId", ""), 60);
    m.taskTitle = clip(body.str("taskTitle", ""), 60);
    m.question = clip(body.str("question", ""), MAX_QUESTION);
    m.myAnswer = clip(body.str("myAnswer", ""), MAX_ANSWER);
    m.correctAnswer = clip(body.str("correctAnswer", ""), MAX_ANSWER);
    m.reason = clip(body.str("reason", ""), MAX_REASON);
    m.source = clip(body.str("source", ""), MAX_SOURCE);
    int diff = body.i("difficulty");
    m.difficulty = diff >= 1 && diff <= 3 ? diff : 2;
    m.mastered = false;
    m.reviewCount = 0;
    m.createdAt = System.currentTimeMillis();
    m.lastReviewAt = 0L;
    m.masteredAt = 0L;

    items.put(m.id, m);
    save();
    return Json.obj().put("ok", true).put("mistake", m.toJson());
  }

  public synchronized Json.Obj update(Json.Obj body) {
    Mistake m = find(body.str("id", ""));
    if (m == null) {
      return Json.obj().put("error", "错题不存在");
    }
    String err = validate(body);
    if (err != null) {
      return Json.obj().put("error", err);
    }
    String date = body.str("date", "").trim();
    if (!date.isEmpty()) {
      m.date = date;
    }
    m.subject = body.str("subject", m.subject).trim();
    m.taskId = clip(body.str("taskId", m.taskId), 60);
    m.taskTitle = clip(body.str("taskTitle", m.taskTitle), 60);
    m.question = clip(body.str("question", ""), MAX_QUESTION);
    m.myAnswer = clip(body.str("myAnswer", ""), MAX_ANSWER);
    m.correctAnswer = clip(body.str("correctAnswer", ""), MAX_ANSWER);
    m.reason = clip(body.str("reason", ""), MAX_REASON);
    m.source = clip(body.str("source", ""), MAX_SOURCE);
    int diff = body.i("difficulty");
    if (diff >= 1 && diff <= 3) {
      m.difficulty = diff;
    }
    save();
    return Json.obj().put("ok", true).put("mistake", m.toJson());
  }

  public synchronized Json.Obj remove(String id) {
    Mistake m = find(id);
    if (m == null) {
      return Json.obj().put("error", "错题不存在");
    }
    items.remove(id);
    save();
    return Json.obj().put("ok", true).put("id", id);
  }

  /** 标记为已掌握 / 未掌握。 */
  public synchronized Json.Obj setMastered(String id, boolean mastered) {
    Mistake m = find(id);
    if (m == null) {
      return Json.obj().put("error", "错题不存在");
    }
    m.mastered = mastered;
    m.masteredAt = mastered ? System.currentTimeMillis() : 0L;
    save();
    return Json.obj().put("ok", true).put("mistake", m.toJson());
  }

  /** 记录一次复习。 */
  public synchronized Json.Obj review(String id) {
    Mistake m = find(id);
    if (m == null) {
      return Json.obj().put("error", "错题不存在");
    }
    m.reviewCount++;
    m.lastReviewAt = System.currentTimeMillis();
    save();
    return Json.obj().put("ok", true).put("mistake", m.toJson());
  }

  /** 清空全部错题。 */
  public synchronized Json.Obj clear() {
    items.clear();
    save();
    return Json.obj().put("ok", true);
  }
}
