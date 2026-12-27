package com.studyplan;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 每日学习计划 —— 入口。
 * 只用 JDK 自带的 HttpServer，不引入任何第三方依赖。
 */
public final class StudyPlanServer {

  private static final int DEFAULT_PORT = 8765;
  private static final int MAX_PORT_RETRY = 20;
  private static final String COOKIE_NAME = "sp_session";
  private static final int COOKIE_MAX_AGE = 7 * 24 * 3600;

  private StudyPlanServer() {}

  public static void main(String[] args) throws IOException {
    Path base = Paths.get(System.getProperty("studyplan.home", ".")).toAbsolutePath().normalize();
    Path webRoot = base.resolve(System.getProperty("studyplan.web", "web")).normalize();
    Path dataDir = base.resolve(System.getProperty("studyplan.data", "data")).normalize();
    int wantPort = Integer.parseInt(System.getProperty("studyplan.port", String.valueOf(DEFAULT_PORT)));

    if (!Files.isDirectory(webRoot)) {
      System.err.println("找不到前端目录：" + webRoot);
      System.err.println("请在项目根目录下运行，或用 -Dstudyplan.home=项目路径 指定。");
      System.exit(1);
    }

    Files.createDirectories(dataDir);
    UserStore users = new UserStore(dataDir);
    Map<String, DataStore> stores = new ConcurrentHashMap<>();
    Map<String, MistakeStore> mistakeStores = new ConcurrentHashMap<>();

    HttpServer server = null;
    int port = wantPort;
    for (int i = 0; i <= MAX_PORT_RETRY; i++) {
      try {
        port = wantPort + i;
        server = HttpServer.create(new InetSocketAddress(port), 0);
        break;
      } catch (IOException ex) {
        if (i == MAX_PORT_RETRY) {
          throw ex;
        }
        System.out.println("端口 " + port + " 已被占用，尝试 " + (port + 1));
      }
    }
    if (server == null) {
      throw new IOException("无法绑定端口");
    }
    final HttpServer running = server;

    ExecutorService pool = Executors.newFixedThreadPool(8);
    server.setExecutor(pool);
    server.createContext("/api/", new ApiHandler(users, stores, mistakeStores));
    server.createContext("/", new StaticHandler(webRoot));
    server.start();

    System.out.println();
    System.out.println("  ============================================");
    System.out.println("   每日学习计划 已启动");
    System.out.println("   浏览器访问： http://localhost:" + port);
    System.out.println("   前端目录：   " + webRoot);
    System.out.println("   数据目录：   " + dataDir);
    System.out.println("   已注册用户： " + users.userCount() + " 人");
    System.out.println("   按 Ctrl + C 停止服务");
    System.out.println("  ============================================");
    System.out.println();

    for (String a : args) {
      if ("--open".equals(a)) {
        openBrowser("http://localhost:" + port);
      }
    }

    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      running.stop(0);
      pool.shutdown();
    }));
  }

  private static void openBrowser(String url) {
    try {
      java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
    } catch (Exception ex) {
      System.out.println("自动打开浏览器失败，请手动访问：" + url);
    }
  }

  // ------------------------------------------------------------------ API

  private static final class ApiHandler implements HttpHandler {

    private final UserStore users;
    private final Map<String, DataStore> stores;
    private final Map<String, MistakeStore> mistakeStores;

    ApiHandler(UserStore users, Map<String, DataStore> stores, Map<String, MistakeStore> mistakeStores) {
      this.users = users;
      this.stores = stores;
      this.mistakeStores = mistakeStores;
    }

    private DataStore storeFor(UserStore.User u) {
      DataStore s = stores.get(u.id);
      if (s == null) {
        synchronized (stores) {
          s = stores.get(u.id);
          if (s == null) {
            s = new DataStore(users.dataFileFor(u));
            stores.put(u.id, s);
          }
        }
      }
      return s;
    }

    private MistakeStore mistakesFor(UserStore.User u) {
      MistakeStore s = mistakeStores.get(u.id);
      if (s == null) {
        synchronized (mistakeStores) {
          s = mistakeStores.get(u.id);
          if (s == null) {
            s = new MistakeStore(users.mistakeFileFor(u));
            mistakeStores.put(u.id, s);
          }
        }
      }
      return s;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
      try {
        addCommonHeaders(ex);
        if ("OPTIONS".equals(ex.getRequestMethod())) {
          ex.sendResponseHeaders(204, -1);
          ex.close();
          return;
        }

        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());

        Json.Obj result;
        int status = 200;

        // ---------------- 公开接口
        switch (path) {
          case "/api/health" -> {
            result = Json.obj().put("ok", true);
            sendJson(ex, 200, result);
            return;
          }

          case "/api/auth/register" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            try {
              UserStore.User u = users.register(
                  body.str("username", ""), body.str("password", ""), body.str("displayName", ""));
              UserStore.Session s = users.createSession(u);
              // 注册后立即为该用户生成计划数据
              storeFor(u);
              setSessionCookie(ex, s.token());
              sendJson(ex, 200, Json.obj().put("ok", true).put("user", u.toPublicJson()));
            } catch (IllegalArgumentException e) {
              sendJson(ex, 400, Json.obj().put("error", e.getMessage()));
            }
            return;
          }

          case "/api/auth/login" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            try {
              UserStore.User u = users.login(body.str("username", ""), body.str("password", ""));
              UserStore.Session s = users.createSession(u);
              setSessionCookie(ex, s.token());
              sendJson(ex, 200, Json.obj().put("ok", true).put("user", u.toPublicJson()));
            } catch (IllegalArgumentException e) {
              sendJson(ex, 401, Json.obj().put("error", e.getMessage()));
            }
            return;
          }

          case "/api/auth/logout" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            users.removeSession(readCookie(ex));
            clearSessionCookie(ex);
            sendJson(ex, 200, Json.obj().put("ok", true));
            return;
          }

          case "/api/auth/me" -> {
            if (!requireGet(ex, method)) {
              return;
            }
            UserStore.User u = users.userByToken(readCookie(ex));
            if (u == null) {
              sendJson(ex, 401, Json.obj().put("error", "未登录"));
            } else {
              sendJson(ex, 200, Json.obj().put("ok", true).put("user", u.toPublicJson()));
            }
            return;
          }

          default -> {
            // 继续走需要登录的接口
          }
        }

        // ---------------- 需要登录的接口
        UserStore.User user = users.userByToken(readCookie(ex));
        if (user == null) {
          sendJson(ex, 401, Json.obj().put("error", "请先登录"));
          return;
        }
        DataStore store = storeFor(user);

        switch (path) {
          case "/api/bootstrap" -> {
            if (!requireGet(ex, method)) {
              return;
            }
            result = store.bootstrap().put("user", user.toPublicJson());
          }

          case "/api/overview" -> {
            if (!requireGet(ex, method)) {
              return;
            }
            result = store.overview();
          }

          case "/api/day" -> {
            if (!requireGet(ex, method)) {
              return;
            }
            String date = query.get("date");
            if (date == null || date.isBlank()) {
              date = store.today().toString();
            }
            result = store.day(date);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/calendar" -> {
            if (!requireGet(ex, method)) {
              return;
            }
            String month = query.get("month");
            if (month == null || month.isBlank()) {
              month = store.today().toString().substring(0, 7);
            }
            result = store.calendar(month);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/task/toggle" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = store.toggle(body.str("id", ""));
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/task/add" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = store.add(body);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/task/update" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = store.update(body);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/task/delete" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = store.remove(body.str("id", ""));
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/setup" -> {
            if ("GET".equals(method)) {
              result = store.bootstrap();
              break;
            }
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = store.applySetup(body);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/setup/demo" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            result = store.seedDemo();
          }

          // ---------------- 错题本
          case "/api/mistakes" -> {
            if (!requireGet(ex, method)) {
              return;
            }
            result = mistakesFor(user).list(
                query.getOrDefault("subject", ""),
                query.getOrDefault("status", "all"),
                query.getOrDefault("q", ""));
          }

          case "/api/mistakes/add" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            if (!hasSubject(store, body.str("subject", "").trim())) {
              sendJson(ex, 400, Json.obj().put("error", "请选择科目"));
              return;
            }
            result = mistakesFor(user).add(body);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/mistakes/update" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            String sub = body.str("subject", "").trim();
            if (!sub.isEmpty() && !hasSubject(store, sub)) {
              sendJson(ex, 400, Json.obj().put("error", "未知的科目"));
              return;
            }
            result = mistakesFor(user).update(body);
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/mistakes/delete" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = mistakesFor(user).remove(body.str("id", ""));
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/mistakes/master" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = mistakesFor(user).setMastered(body.str("id", ""), body.b("mastered"));
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/mistakes/review" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            Json.Obj body = readJsonBody(ex);
            if (body == null) {
              sendJson(ex, 400, Json.obj().put("error", "请求体不是合法的 JSON"));
              return;
            }
            result = mistakesFor(user).review(body.str("id", ""));
            if (result.has("error")) {
              status = 400;
            }
          }

          case "/api/mistakes/clear" -> {
            if (!requirePost(ex, method)) {
              return;
            }
            result = mistakesFor(user).clear();
          }

          default -> {
            status = 404;
            result = Json.obj().put("error", "接口不存在：" + path);
          }
        }

        sendJson(ex, status, result);
      } catch (Exception ex2) {
        try {
          sendJson(ex, 500, Json.obj().put("error", "服务器内部错误：" + ex2.getMessage()));
        } catch (IOException ignored) {
          // 响应已发出时无法再写，忽略
        }
      } finally {
        ex.close();
      }
    }

    private boolean requireGet(HttpExchange ex, String method) throws IOException {
      if ("GET".equals(method)) {
        return true;
      }
      sendJson(ex, 405, Json.obj().put("error", "该接口只支持 GET"));
      return false;
    }

    private boolean hasSubject(DataStore store, String id) {
      if (id == null || id.isEmpty()) {
        return false;
      }
      for (DataStore.Subject s : store.subjects()) {
        if (s.id().equals(id)) {
          return true;
        }
      }
      return false;
    }

    private boolean requirePost(HttpExchange ex, String method) throws IOException {
      if ("POST".equals(method)) {
        return true;
      }
      sendJson(ex, 405, Json.obj().put("error", "该接口只支持 POST"));
      return false;
    }

    private Json.Obj readJsonBody(HttpExchange ex) throws IOException {
      byte[] raw = ex.getRequestBody().readAllBytes();
      String body = new String(raw, StandardCharsets.UTF_8);
      if (body.isBlank()) {
        return Json.obj();
      }
      try {
        return Json.parseObj(body);
      } catch (Exception e) {
        return null;
      }
    }

    private String readCookie(HttpExchange ex) {
      String header = ex.getRequestHeaders().getFirst("Cookie");
      if (header == null || header.isEmpty()) {
        return null;
      }
      for (String part : header.split(";")) {
        String kv = part.trim();
        int i = kv.indexOf('=');
        if (i <= 0) {
          continue;
        }
        if (COOKIE_NAME.equals(kv.substring(0, i).trim())) {
          return kv.substring(i + 1).trim();
        }
      }
      return null;
    }

    private void setSessionCookie(HttpExchange ex, String token) {
      ex.getResponseHeaders().add("Set-Cookie",
          COOKIE_NAME + "=" + token + "; HttpOnly; Path=/; Max-Age=" + COOKIE_MAX_AGE + "; SameSite=Lax");
    }

    private void clearSessionCookie(HttpExchange ex) {
      ex.getResponseHeaders().add("Set-Cookie",
          COOKIE_NAME + "=; HttpOnly; Path=/; Max-Age=0; SameSite=Lax");
    }
  }

  // ------------------------------------------------------------------ 静态资源

  private static final class StaticHandler implements HttpHandler {

    private final Path root;

    StaticHandler(Path root) {
      this.root = root;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
      try {
        String p = ex.getRequestURI().getPath();
        if (p == null || p.isEmpty() || "/".equals(p)) {
          p = "/index.html";
        }
        String rel = p.startsWith("/") ? p.substring(1) : p;
        Path target = root.resolve(rel).normalize();

        if (!target.startsWith(root) || !Files.isRegularFile(target)) {
          byte[] body = "404 Not Found".getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
          ex.sendResponseHeaders(404, body.length);
          try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
          }
          return;
        }

        byte[] body = Files.readAllBytes(target);
        ex.getResponseHeaders().add("Content-Type", mimeOf(target));
        ex.getResponseHeaders().add("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) {
          os.write(body);
        }
      } catch (Exception e) {
        byte[] body = ("500 " + e.getMessage()).getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(500, body.length);
        try (OutputStream os = ex.getResponseBody()) {
          os.write(body);
        }
      } finally {
        ex.close();
      }
    }
  }

  // ------------------------------------------------------------------ 工具

  private static void addCommonHeaders(HttpExchange ex) {
    ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
    ex.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    ex.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
  }

  private static void sendJson(HttpExchange ex, int status, Json.Obj obj) throws IOException {
    byte[] body = Json.write(obj).getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
    ex.getResponseHeaders().add("Cache-Control", "no-store");
    ex.sendResponseHeaders(status, body.length);
    try (OutputStream os = ex.getResponseBody()) {
      os.write(body);
    }
  }

  private static Map<String, String> parseQuery(String raw) {
    Map<String, String> map = new LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) {
      return map;
    }
    for (String kv : raw.split("&")) {
      if (kv.isEmpty()) {
        continue;
      }
      int i = kv.indexOf('=');
      if (i < 0) {
        map.put(decode(kv), "");
      } else {
        map.put(decode(kv.substring(0, i)), decode(kv.substring(i + 1)));
      }
    }
    return map;
  }

  private static String decode(String s) {
    try {
      return URLDecoder.decode(s, StandardCharsets.UTF_8);
    } catch (Exception e) {
      return s;
    }
  }

  private static String mimeOf(Path p) {
    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
    if (n.endsWith(".html") || n.endsWith(".htm")) {
      return "text/html; charset=utf-8";
    }
    if (n.endsWith(".css")) {
      return "text/css; charset=utf-8";
    }
    if (n.endsWith(".js") || n.endsWith(".mjs")) {
      return "text/javascript; charset=utf-8";
    }
    if (n.endsWith(".json")) {
      return "application/json; charset=utf-8";
    }
    if (n.endsWith(".svg")) {
      return "image/svg+xml";
    }
    if (n.endsWith(".png")) {
      return "image/png";
    }
    if (n.endsWith(".jpg") || n.endsWith(".jpeg")) {
      return "image/jpeg";
    }
    if (n.endsWith(".webp")) {
      return "image/webp";
    }
    if (n.endsWith(".ico")) {
      return "image/x-icon";
    }
    if (n.endsWith(".woff2")) {
      return "font/woff2";
    }
    return "application/octet-stream";
  }
}
