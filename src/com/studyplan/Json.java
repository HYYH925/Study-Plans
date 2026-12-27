package com.studyplan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零依赖的极简 JSON 读写工具。
 * 之所以不用第三方库，是为了让整个项目只用 JDK 就能编译运行。
 */
public final class Json {

  private Json() {}

  // ------------------------------------------------------------------ 值类型

  public sealed interface Val permits Obj, Arr, Str, Num, Bool, Nul {}

  public static final class Obj implements Val {
    private final Map<String, Val> map = new LinkedHashMap<>();

    public Obj put(String k, Val v) {
      map.put(k, v == null ? new Nul() : v);
      return this;
    }

    public Obj put(String k, String v) {
      return put(k, (Val) (v == null ? new Nul() : new Str(v)));
    }

    public Obj put(String k, long v) {
      return put(k, (Val) new Num(v));
    }

    public Obj put(String k, double v) {
      return put(k, (Val) new Num(v));
    }

    public Obj put(String k, boolean v) {
      return put(k, (Val) new Bool(v));
    }

    public Val get(String k) {
      return map.get(k);
    }

    public boolean has(String k) {
      return map.containsKey(k);
    }

    public String str(String k) {
      Val v = map.get(k);
      return v instanceof Str s ? s.value() : null;
    }

    public String str(String k, String def) {
      String s = str(k);
      return s == null ? def : s;
    }

    public int i(String k) {
      Val v = map.get(k);
      return v instanceof Num n ? (int) Math.round(n.value()) : 0;
    }

    public long lng(String k) {
      Val v = map.get(k);
      return v instanceof Num n ? (long) n.value() : 0L;
    }

    public boolean b(String k) {
      Val v = map.get(k);
      return v instanceof Bool bo && bo.value();
    }

    public Arr arr(String k) {
      Val v = map.get(k);
      return v instanceof Arr a ? a : new Arr();
    }

    public int size() {
      return map.size();
    }

    Map<String, Val> raw() {
      return map;
    }
  }

  public static final class Arr implements Val {
    private final List<Val> list = new ArrayList<>();

    public Arr add(Val v) {
      list.add(v == null ? new Nul() : v);
      return this;
    }

    public Arr add(String v) {
      return add((Val) new Str(v));
    }

    public Arr add(long v) {
      return add((Val) new Num(v));
    }

    public int size() {
      return list.size();
    }

    public Val get(int i) {
      return list.get(i);
    }

    public List<Val> items() {
      return list;
    }

    /** 只保留满足条件的元素，返回自身便于链式调用。 */
    public Arr filter(java.util.function.Predicate<Val> p) {
      list.removeIf(v -> !p.test(v));
      return this;
    }
  }

  public record Str(String value) implements Val {}

  public record Num(double value) implements Val {
    public Num(long v) {
      this((double) v);
    }
  }

  public record Bool(boolean value) implements Val {}

  public record Nul() implements Val {}

  public static Obj obj() {
    return new Obj();
  }

  public static Arr arr() {
    return new Arr();
  }

  public static Val str(String s) {
    return new Str(s);
  }

  // ------------------------------------------------------------------ 序列化

  public static String write(Val v) {
    StringBuilder sb = new StringBuilder(512);
    writeTo(v, sb);
    return sb.toString();
  }

  private static void writeTo(Val v, StringBuilder sb) {
    switch (v) {
      case Obj o -> {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Val> e : o.raw().entrySet()) {
          if (!first) {
            sb.append(',');
          }
          first = false;
          writeString(e.getKey(), sb);
          sb.append(':');
          writeTo(e.getValue(), sb);
        }
        sb.append('}');
      }
      case Arr a -> {
        sb.append('[');
        for (int i = 0; i < a.size(); i++) {
          if (i > 0) {
            sb.append(',');
          }
          writeTo(a.get(i), sb);
        }
        sb.append(']');
      }
      case Str s -> writeString(s.value(), sb);
      case Num n -> {
        double d = n.value();
        if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
          sb.append((long) d);
        } else {
          sb.append(d);
        }
      }
      case Bool b -> sb.append(b.value() ? "true" : "false");
      case Nul ignored -> sb.append("null");
    }
  }

  private static void writeString(String s, StringBuilder sb) {
    sb.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        case '\b' -> sb.append("\\b");
        case '\f' -> sb.append("\\f");
        default -> {
          if (c < 0x20) {
            sb.append(String.format("\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
        }
      }
    }
    sb.append('"');
  }

  // ------------------------------------------------------------------ 反序列化

  public static Val parse(String s) {
    Parser p = new Parser(s);
    Val v = p.value();
    p.skipWs();
    if (p.pos < p.s.length()) {
      throw new IllegalArgumentException("JSON 尾部有多余内容，位置 " + p.pos);
    }
    return v;
  }

  public static Obj parseObj(String s) {
    Val v = parse(s);
    if (v instanceof Obj o) {
      return o;
    }
    throw new IllegalArgumentException("期望 JSON 对象");
  }

  private static final class Parser {
    final String s;
    int pos;

    Parser(String s) {
      this.s = s;
    }

    void skipWs() {
      while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
        pos++;
      }
    }

    char peek() {
      if (pos >= s.length()) {
        throw new IllegalArgumentException("JSON 意外结束");
      }
      return s.charAt(pos);
    }

    Val value() {
      skipWs();
      char c = peek();
      return switch (c) {
        case '{' -> object();
        case '[' -> array();
        case '"' -> new Str(string());
        case 't' -> {
          expect("true");
          yield new Bool(true);
        }
        case 'f' -> {
          expect("false");
          yield new Bool(false);
        }
        case 'n' -> {
          expect("null");
          yield new Nul();
        }
        default -> number();
      };
    }

    private void expect(String word) {
      if (!s.startsWith(word, pos)) {
        throw new IllegalArgumentException("非法字面量，位置 " + pos);
      }
      pos += word.length();
    }

    Obj object() {
      Obj o = new Obj();
      pos++; // {
      skipWs();
      if (peek() == '}') {
        pos++;
        return o;
      }
      while (true) {
        skipWs();
        String key = string();
        skipWs();
        if (peek() != ':') {
          throw new IllegalArgumentException("缺少 ':'，位置 " + pos);
        }
        pos++;
        o.raw().put(key, value());
        skipWs();
        char c = peek();
        if (c == ',') {
          pos++;
          continue;
        }
        if (c == '}') {
          pos++;
          return o;
        }
        throw new IllegalArgumentException("对象格式错误，位置 " + pos);
      }
    }

    Arr array() {
      Arr a = new Arr();
      pos++; // [
      skipWs();
      if (peek() == ']') {
        pos++;
        return a;
      }
      while (true) {
        a.add(value());
        skipWs();
        char c = peek();
        if (c == ',') {
          pos++;
          continue;
        }
        if (c == ']') {
          pos++;
          return a;
        }
        throw new IllegalArgumentException("数组格式错误，位置 " + pos);
      }
    }

    String string() {
      if (peek() != '"') {
        throw new IllegalArgumentException("需要字符串，位置 " + pos);
      }
      pos++;
      StringBuilder sb = new StringBuilder();
      while (true) {
        if (pos >= s.length()) {
          throw new IllegalArgumentException("字符串未闭合");
        }
        char c = s.charAt(pos++);
        if (c == '"') {
          return sb.toString();
        }
        if (c == '\\') {
          if (pos >= s.length()) {
            throw new IllegalArgumentException("转义未完成");
          }
          char e = s.charAt(pos++);
          switch (e) {
            case '"' -> sb.append('"');
            case '\\' -> sb.append('\\');
            case '/' -> sb.append('/');
            case 'n' -> sb.append('\n');
            case 'r' -> sb.append('\r');
            case 't' -> sb.append('\t');
            case 'b' -> sb.append('\b');
            case 'f' -> sb.append('\f');
            case 'u' -> {
              if (pos + 4 > s.length()) {
                throw new IllegalArgumentException("\\u 转义不完整");
              }
              sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
              pos += 4;
            }
            default -> throw new IllegalArgumentException("非法转义 \\" + e);
          }
        } else {
          sb.append(c);
        }
      }
    }

    Num number() {
      int start = pos;
      if (pos < s.length() && (s.charAt(pos) == '-' || s.charAt(pos) == '+')) {
        pos++;
      }
      while (pos < s.length()) {
        char c = s.charAt(pos);
        if (Character.isDigit(c) || c == '.' || c == 'e' || c == 'E' || c == '-' || c == '+') {
          pos++;
        } else {
          break;
        }
      }
      if (start == pos) {
        throw new IllegalArgumentException("非法数字，位置 " + pos);
      }
      try {
        return new Num(Double.parseDouble(s.substring(start, pos)));
      } catch (NumberFormatException ex) {
        throw new IllegalArgumentException("非法数字，位置 " + start);
      }
    }
  }
}
