package com.studyplan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 用户与登录会话。
 * 密码使用 PBKDF2-HMAC-SHA256 加盐哈希后保存，不存明文。
 */
public final class UserStore {

  public static final int ITERATIONS = 120_000;
  public static final int KEY_LENGTH = 256;
  public static final long SESSION_TTL_MS = 7L * 24 * 60 * 60 * 1000;

  private static final int MAX_FAILED = 5;
  private static final long LOCK_MS = 60_000L;

  public static final class User {
    public String id;
    public String username;
    public String displayName;
    public String salt;
    public String hash;
    public long createdAt;

    public Json.Obj toPublicJson() {
      return Json.obj()
          .put("id", id)
          .put("username", username)
          .put("displayName", displayName)
          .put("createdAt", createdAt);
    }
  }

  public record Session(String token, String userId, long expiresAt) {}

  private final Path dir;
  private final Path usersFile;
  private final Path sessionsFile;
  private final Map<String, User> byName = new LinkedHashMap<>();
  private final Map<String, User> byId = new LinkedHashMap<>();
  private final Map<String, Session> sessions = new LinkedHashMap<>();
  private final Map<String, long[]> failures = new LinkedHashMap<>();
  private final SecureRandom random = new SecureRandom();

  public UserStore(Path dataDir) {
    this.dir = dataDir;
    this.usersFile = dataDir.resolve("users.json");
    this.sessionsFile = dataDir.resolve("sessions.json");
    load();
  }

  // ------------------------------------------------------------------ 校验规则

  /** 校验用户名，合法返回 null，否则返回错误提示。 */
  public static String checkUsername(String name) {
    if (name == null || name.isEmpty()) {
      return "请输入用户名";
    }
    if (name.length() < 2 || name.length() > 20) {
      return "用户名需为 2 到 20 个字符";
    }
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (Character.isWhitespace(c) || Character.isISOControl(c)) {
        return "用户名不能包含空格或控制字符";
      }
      if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"'
          || c == '<' || c == '>' || c == '|') {
        return "用户名不能包含 / \\ : * ? \" < > | 等字符";
      }
    }
    return null;
  }

  public static String checkPassword(String pwd) {
    if (pwd == null || pwd.isEmpty()) {
      return "请输入密码";
    }
    if (pwd.length() < 6) {
      return "密码至少 6 位";
    }
    if (pwd.length() > 64) {
      return "密码不要超过 64 位";
    }
    return null;
  }

  private static String key(String username) {
    return username.toLowerCase(Locale.ROOT);
  }

  // ------------------------------------------------------------------ 注册与登录

  /** 注册新用户。成功返回用户，失败抛出 IllegalArgumentException（message 为提示文案）。 */
  public synchronized User register(String username, String password, String displayName) {
    String name = username == null ? "" : username.trim();
    String err = checkUsername(name);
    if (err != null) {
      throw new IllegalArgumentException(err);
    }
    if (checkPassword(password) != null) {
      throw new IllegalArgumentException(checkPassword(password));
    }
    if (byName.containsKey(key(name))) {
      throw new IllegalArgumentException("该用户名已被注册");
    }

    User u = new User();
    u.id = "u" + System.currentTimeMillis() + "-" + (random.nextInt(900) + 100);
    u.username = name;
    String dn = displayName == null ? "" : displayName.trim();
    u.displayName = dn.isEmpty() ? name : (dn.length() > 20 ? dn.substring(0, 20) : dn);
    byte[] salt = new byte[16];
    random.nextBytes(salt);
    u.salt = Base64.getEncoder().encodeToString(salt);
    u.hash = Base64.getEncoder().encodeToString(hash(password, salt));
    u.createdAt = System.currentTimeMillis();

    byName.put(key(name), u);
    byId.put(u.id, u);
    save();
    return u;
  }

  /** 登录。成功返回用户，失败抛出 IllegalArgumentException。 */
  public synchronized User login(String username, String password) {
    String name = username == null ? "" : username.trim();
    if (name.isEmpty() || password == null || password.isEmpty()) {
      throw new IllegalArgumentException("请输入用户名和密码");
    }

    long[] f = failures.get(key(name));
    if (f != null && f[1] > System.currentTimeMillis()) {
      long sec = (f[1] - System.currentTimeMillis()) / 1000 + 1;
      throw new IllegalArgumentException("登录失败次数过多，请 " + sec + " 秒后再试");
    }

    User u = byName.get(key(name));
    boolean ok = false;
    if (u != null) {
      byte[] salt = Base64.getDecoder().decode(u.salt);
      byte[] expected = Base64.getDecoder().decode(u.hash);
      byte[] actual = hash(password, salt);
      ok = MessageDigest.isEqual(expected, actual);
    }

    if (!ok) {
      // 无论用户是否存在都算一次失败，避免通过响应时间或文案探测用户名
      int count = (f == null ? 0 : (int) f[0]) + 1;
      long lockUntil = count >= MAX_FAILED ? System.currentTimeMillis() + LOCK_MS : 0L;
      failures.put(key(name), new long[] {count, lockUntil});
      if (count >= MAX_FAILED) {
        throw new IllegalArgumentException("登录失败次数过多，请 1 分钟后再试");
      }
      throw new IllegalArgumentException("用户名或密码不正确");
    }

    failures.remove(key(name));
    return u;
  }

  private static byte[] hash(String password, byte[] salt) {
    try {
      KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH);
      SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
      return factory.generateSecret(spec).getEncoded();
    } catch (Exception ex) {
      throw new IllegalStateException("密码哈希失败：" + ex.getMessage(), ex);
    }
  }

  // ------------------------------------------------------------------ 会话

  public synchronized Session createSession(User u) {
    byte[] raw = new byte[32];
    random.nextBytes(raw);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    Session s = new Session(token, u.id, System.currentTimeMillis() + SESSION_TTL_MS);
    sessions.put(token, s);
    saveSessions();
    return s;
  }

  public synchronized User userByToken(String token) {
    if (token == null || token.isEmpty()) {
      return null;
    }
    Session s = sessions.get(token);
    if (s == null) {
      return null;
    }
    if (s.expiresAt() < System.currentTimeMillis()) {
      sessions.remove(token);
      saveSessions();
      return null;
    }
    return byId.get(s.userId());
  }

  public synchronized void removeSession(String token) {
    if (token != null && sessions.remove(token) != null) {
      saveSessions();
    }
  }

  public synchronized int userCount() {
    return byId.size();
  }

  /** 每个用户一份独立的数据目录。 */
  public Path dataFileFor(User u) {
    return dir.resolve("users").resolve(u.id).resolve("plan.json");
  }

  /** 每个用户一份独立的错题本。 */
  public Path mistakeFileFor(User u) {
    return dir.resolve("users").resolve(u.id).resolve("mistakes.json");
  }

  // ------------------------------------------------------------------ 持久化

  private void load() {
    try {
      if (Files.exists(usersFile)) {
        String text = Files.readString(usersFile, StandardCharsets.UTF_8);
        if (!text.isBlank()) {
          Json.Obj root = Json.parseObj(text);
          for (Json.Val v : root.arr("users").items()) {
            if (!(v instanceof Json.Obj o)) {
              continue;
            }
            User u = new User();
            u.id = o.str("id", "");
            u.username = o.str("username", "");
            u.displayName = o.str("displayName", u.username);
            u.salt = o.str("salt", "");
            u.hash = o.str("hash", "");
            u.createdAt = o.lng("createdAt");
            if (u.id.isEmpty() || u.username.isEmpty() || u.salt.isEmpty() || u.hash.isEmpty()) {
              continue;
            }
            byName.put(key(u.username), u);
            byId.put(u.id, u);
          }
        }
      }
    } catch (Exception ex) {
      System.err.println("[用户] 读取用户文件失败：" + ex.getMessage());
    }

    try {
      if (Files.exists(sessionsFile)) {
        String text = Files.readString(sessionsFile, StandardCharsets.UTF_8);
        if (!text.isBlank()) {
          Json.Obj root = Json.parseObj(text);
          long now = System.currentTimeMillis();
          List<Json.Val> items = new ArrayList<>(root.arr("sessions").items());
          for (Json.Val v : items) {
            if (!(v instanceof Json.Obj o)) {
              continue;
            }
            String token = o.str("token", "");
            String uid = o.str("userId", "");
            long exp = o.lng("expiresAt");
            // 过期会话直接丢弃；用户已不存在的也丢弃
            if (token.isEmpty() || uid.isEmpty() || exp < now || !byId.containsKey(uid)) {
              continue;
            }
            sessions.put(token, new Session(token, uid, exp));
          }
        }
      }
    } catch (Exception ex) {
      System.err.println("[用户] 读取会话文件失败：" + ex.getMessage());
    }
  }

  private void save() {
    try {
      Json.Arr arr = Json.arr();
      for (User u : byId.values()) {
        arr.add(Json.obj()
            .put("id", u.id)
            .put("username", u.username)
            .put("displayName", u.displayName)
            .put("salt", u.salt)
            .put("hash", u.hash)
            .put("createdAt", u.createdAt));
      }
      Files.createDirectories(dir);
      Files.writeString(usersFile, Json.write(Json.obj().put("users", arr)), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      System.err.println("[用户] 保存用户文件失败：" + ex.getMessage());
    }
  }

  private void saveSessions() {
    try {
      Json.Arr arr = Json.arr();
      for (Session s : sessions.values()) {
        arr.add(Json.obj()
            .put("token", s.token())
            .put("userId", s.userId())
            .put("expiresAt", s.expiresAt()));
      }
      Files.createDirectories(dir);
      Files.writeString(sessionsFile, Json.write(Json.obj().put("sessions", arr)), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      System.err.println("[用户] 保存会话文件失败：" + ex.getMessage());
    }
  }
}
