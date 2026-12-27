#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""注册登录、会话与权限测试。"""
import http.cookiejar
import json
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8765"
PASS = 0
FAIL = 0


def check(desc, ok, detail=""):
    global PASS, FAIL
    if ok:
        PASS += 1
        print(f"  PASS  {desc}")
    else:
        FAIL += 1
        print(f"  FAIL  {desc}  >> {detail}")


def make_client():
    jar = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


def call(opener, path, body=None, method=None):
    data = None
    headers = {}
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with opener.open(req, timeout=30) as r:
            raw = r.read().decode("utf-8", errors="replace")
            try:
                return r.status, json.loads(raw) if raw else {}, r.headers
            except Exception:
                return r.status, {"raw": raw[:200]}, r.headers
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw), e.headers
        except Exception:
            return e.code, {"raw": raw[:200]}, e.headers


SUFFIX = str(int(time.time()) % 100000)
USER_A = f"alice{SUFFIX}"

print("== 未登录访问 ==")
anon = make_client()
for path in ["/api/auth/me", "/api/bootstrap", "/api/overview", "/api/day?date=2026-12-27",
             "/api/calendar?month=2026-12", "/api/setup"]:
    st, body, _ = call(anon, path)
    check(f"未登录 {path.split('?')[0]} 返回 401", st == 401, f"{st} {body}")
st, body, _ = call(anon, "/api/task/add",
                   {"date": "2026-12-27", "title": "x", "subject": "algo", "kind": "学习", "minutes": 30})
check("未登录添加任务返回 401", st == 401, str(st))
st, body, _ = call(anon, "/api/setup", {"subjects": [], "templates": [], "weekdays": [1], "days": 7})
check("未登录提交计划返回 401", st == 401, str(st))
st, body, _ = call(anon, "/api/setup/demo", {})
check("未登录生成示例数据返回 401", st == 401, str(st))
st, body, _ = call(anon, "/api/health")
check("健康检查公开可访问", st == 200, str(st))
st, body, _ = call(anon, "/")
check("首页公开可访问", st == 200, str(st))

print("== 注册校验 ==")
anon = make_client()
cases = [
    ("用户名过短", {"username": "a", "password": "password123"}),
    ("用户名过长", {"username": "x" * 21, "password": "password123"}),
    ("密码过短", {"username": f"user{SUFFIX}", "password": "123"}),
    ("用户名含空格", {"username": f"has space{SUFFIX}", "password": "password123"}),
    ("用户名含非法字符", {"username": f"bad/char{SUFFIX}", "password": "password123"}),
    ("空用户名", {"username": "", "password": "password123"}),
]
for name, payload in cases:
    st, body, _ = call(anon, "/api/auth/register", payload)
    check(f"注册：{name}被拒绝", st == 400, f"{st} {body}")

print("== 注册并自动登录 ==")
alice = make_client()
st, body, hdr = call(alice, "/api/auth/register",
                     {"username": USER_A, "password": "password123", "displayName": "小艾"})
check("注册成功", st == 200 and body.get("ok") is True, f"{st} {body}")
check("返回用户信息", body.get("user", {}).get("username") == USER_A, str(body.get("user")))
check("昵称已保存", body.get("user", {}).get("displayName") == "小艾", str(body.get("user")))
check("响应不含密码字段", "password" not in json.dumps(body) and "hash" not in json.dumps(body))
cookie = hdr.get("Set-Cookie") or ""
check("下发会话 Cookie", "sp_session" in cookie, cookie)
check("Cookie 为 HttpOnly", "HttpOnly" in cookie, cookie)
check("Cookie 限制路径", "Path=/" in cookie, cookie)

st, body, _ = call(alice, "/api/auth/me")
check("注册后已登录", st == 200 and body["user"]["username"] == USER_A, f"{st} {body}")

print("== 重复注册 ==")
other = make_client()
st, body, _ = call(other, "/api/auth/register", {"username": USER_A, "password": "anotherpwd"})
check("同名注册被拒绝", st == 400, f"{st} {body}")
st, body, _ = call(other, "/api/auth/register", {"username": USER_A.upper(), "password": "anotherpwd"})
check("用户名不区分大小写", st == 400, f"{st} {body}")

print("== 登录 ==")
bob = make_client()
st, body, _ = call(bob, "/api/auth/login", {"username": USER_A, "password": "wrongpass"})
check("错误密码返回 401", st == 401, f"{st} {body}")
check("错误提示不泄露用户是否存在", "不正确" in body.get("error", ""), body.get("error", ""))
st, body, _ = call(bob, "/api/auth/login", {"username": "no_such_user_xyz", "password": "whatever"})
check("不存在用户同样返回 401", st == 401, f"{st} {body}")

st, body, hdr = call(bob, "/api/auth/login", {"username": USER_A, "password": "password123"})
check("正确密码登录成功", st == 200 and body.get("ok") is True, f"{st} {body}")
check("登录下发新 Cookie", "sp_session" in (hdr.get("Set-Cookie") or ""), str(hdr.get("Set-Cookie")))
st, body, _ = call(bob, "/api/auth/me")
check("登录后可访问业务接口", st == 200, str(st))

print("== 退出登录 ==")
st, body, _ = call(alice, "/api/auth/logout", {})
check("退出成功", st == 200, str(st))
st, body, _ = call(alice, "/api/overview")
check("退出后业务接口返回 401", st == 401, str(st))
st, body, _ = call(alice, "/api/auth/me")
check("退出后 me 返回 401", st == 401, str(st))
st, body, _ = call(bob, "/api/auth/me")
check("另一个会话不受影响", st == 200, str(st))

print("== 伪造 Cookie ==")
fake = make_client()
req = urllib.request.Request(BASE + "/api/overview", headers={"Cookie": "sp_session=forged_token_123"})
try:
    with fake.open(req, timeout=10) as r:
        st = r.status
except urllib.error.HTTPError as e:
    st = e.code
check("伪造 Cookie 被拒绝", st == 401, str(st))

print("== 登录失败限流 ==")
brute = make_client()
last = ""
for i in range(6):
    st, body, _ = call(brute, "/api/auth/login", {"username": f"brute{SUFFIX}", "password": "wrong"})
    last = body.get("error", "")
check("连续失败后触发限流", "次数过多" in last, last)

print()
print(f"  通过 {PASS} 项，失败 {FAIL} 项")
print(f"  测试账号：{USER_A}（密码 password123）")
sys.exit(1 if FAIL else 0)
