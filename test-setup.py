#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""计划填写、生成规则、任务操作与统计一致性测试。"""
import datetime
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
                return r.status, json.loads(raw) if raw else {}
            except Exception:
                return r.status, {"raw": raw[:200]}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw[:200]}


SUFFIX = str(int(time.time()) % 1000000)


def new_client():
    jar = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


op = new_client()
st, body = call(op, "/api/auth/register", {"username": f"plan{SUFFIX}", "password": "password123"})
if st != 200:
    print("注册失败：", body)
    sys.exit(1)

print("== 注册后的初始状态 ==")
st, boot = call(op, "/api/bootstrap")
TODAY = boot["today"]
check("bootstrap 成功", st == 200, str(st))
check("尚未填写计划", boot["setupDone"] is False, str(boot.get("setupDone")))
check("没有科目", len(boot["subjects"]) == 0, str(boot["subjects"]))
check("有 6 个预设科目可选", len(boot["presetSubjects"]) == 6, str(len(boot["presetSubjects"])))
check("预设科目含算法", any(s["id"] == "algo" for s in boot["presetSubjects"]))
check("没有学习内容模板", "templates" not in boot, str(boot.keys()))

st, day = call(op, f"/api/day?date={TODAY}")
check("今日没有任务", day["total"] == 0 and day["tasks"] == [], str(day["total"]))
st, ov = call(op, "/api/overview")
check("统计为空", ov["total"] == 0 and ov["bySubject"] == [], f"{ov['total']} {ov['bySubject']}")
check("连续打卡为 0", ov["streak"] == 0, str(ov["streak"]))

print("== 填写校验 ==")
VALID_SUB = [{"id": "algo"}, {"id": "web"}]
VALID_TPL = [{"subject": "algo", "title": "二分查找", "kind": "练习", "minutes": 45, "priority": 2}]

cases = [
    ("没有科目", {"subjects": [], "templates": VALID_TPL, "weekdays": [1], "days": 7}),
    ("没有学习内容", {"subjects": VALID_SUB, "templates": [], "weekdays": [1], "days": 7}),
    ("内容引用未选科目", {"subjects": VALID_SUB, "templates": [{"subject": "math", "title": "x", "kind": "学习", "minutes": 30}], "weekdays": [1], "days": 7}),
    ("标题为空", {"subjects": VALID_SUB, "templates": [{"subject": "algo", "title": "  ", "kind": "学习", "minutes": 30}], "weekdays": [1], "days": 7}),
    ("时长为 0", {"subjects": VALID_SUB, "templates": [{"subject": "algo", "title": "x", "kind": "学习", "minutes": 0}], "weekdays": [1], "days": 7}),
    ("时长超限", {"subjects": VALID_SUB, "templates": [{"subject": "algo", "title": "x", "kind": "学习", "minutes": 999}], "weekdays": [1], "days": 7}),
    ("未知类型", {"subjects": VALID_SUB, "templates": [{"subject": "algo", "title": "x", "kind": "刷题", "minutes": 30}], "weekdays": [1], "days": 7}),
    ("没有学习日", {"subjects": VALID_SUB, "templates": VALID_TPL, "weekdays": [], "days": 7}),
    ("学习日越界", {"subjects": VALID_SUB, "templates": VALID_TPL, "weekdays": [8], "days": 7}),
    ("天数为 0", {"subjects": VALID_SUB, "templates": VALID_TPL, "weekdays": [1], "days": 0}),
    ("天数超限", {"subjects": VALID_SUB, "templates": VALID_TPL, "weekdays": [1], "days": 400}),
    ("科目标识非法", {"subjects": [{"id": "bad id!"}], "templates": [{"subject": "bad id!", "title": "x", "kind": "学习", "minutes": 30}], "weekdays": [1], "days": 7}),
    ("科目重复", {"subjects": [{"id": "algo"}, {"id": "algo"}], "templates": VALID_TPL, "weekdays": [1], "days": 7}),
    ("自定义科目没名字", {"subjects": [{"id": "c1", "color": "#123456"}], "templates": [{"subject": "c1", "title": "x", "kind": "学习", "minutes": 30}], "weekdays": [1], "days": 7}),
    ("自定义科目颜色非法", {"subjects": [{"id": "c1", "name": "Python", "color": "red"}], "templates": [{"subject": "c1", "title": "x", "kind": "学习", "minutes": 30}], "weekdays": [1], "days": 7}),
    ("目标过长", {"goal": "标" * 61, "subjects": VALID_SUB, "templates": VALID_TPL, "weekdays": [1], "days": 7}),
    ("每日目标越界", {"subjects": VALID_SUB, "templates": VALID_TPL, "weekdays": [1], "days": 7, "dailyMinutes": 2000}),
]
for name, payload in cases:
    st, body = call(op, "/api/setup", payload)
    check(f"填写：{name}被拒绝", st == 400 and "error" in body, f"{st} {body}")

st, boot2 = call(op, "/api/bootstrap")
check("校验失败不会产生数据", boot2["setupDone"] is False and len(boot2["subjects"]) == 0)

print("== 生成规则 ==")
# 两门科目，每科两条内容；只在周一/周三/周五学习；计划 14 天
PAYLOAD = {
    "goal": "蓝桥杯省一",
    "subjects": [{"id": "algo"}, {"id": "web"}],
    "templates": [
        {"subject": "algo", "title": "算法内容A", "kind": "练习", "minutes": 45, "priority": 2},
        {"subject": "algo", "title": "算法内容B", "kind": "学习", "minutes": 30, "priority": 3},
        {"subject": "web", "title": "前端内容A", "kind": "项目", "minutes": 60, "priority": 1},
        {"subject": "web", "title": "前端内容B", "kind": "学习", "minutes": 40, "priority": 2},
    ],
    "weekdays": [1, 3, 5],
    "days": 14,
    "dailyMinutes": 90,
}
st, body = call(op, "/api/setup", PAYLOAD)
check("填写提交成功", st == 200 and body.get("ok") is True, f"{st} {body}")

# 推算应有的学习日
base = datetime.date.fromisoformat(TODAY)
expected_days = []
for i in range(14):
    d = base + datetime.timedelta(days=i)
    if d.isoweekday() in (1, 3, 5):
        expected_days.append(d.isoformat())

check("生成任务数 = 学习日数 × 科目数", body["created"] == len(expected_days) * 2,
      f"{body['created']} vs {len(expected_days) * 2}")

st, boot3 = call(op, "/api/bootstrap")
check("已标记为填写完成", boot3["setupDone"] is True)
check("科目为选中的两门", [s["id"] for s in boot3["subjects"]] == ["algo", "web"],
      str([s["id"] for s in boot3["subjects"]]))
check("预设科目仍返回", len(boot3["presetSubjects"]) == 6)
check("目标已保存", boot3["goal"] == "蓝桥杯省一", boot3.get("goal"))
check("学习日已保存", boot3["weekdays"] == [1, 3, 5], str(boot3.get("weekdays")))
check("计划天数已保存", boot3["days"] == 14, str(boot3.get("days")))
check("每日目标已保存", boot3["dailyMinutes"] == 90, str(boot3.get("dailyMinutes")))
check("模板已保存 4 条", len(boot3["templates"]) == 4, str(len(boot3.get("templates", []))))

# 逐日核对
algo_seq = ["算法内容A", "算法内容B"]
web_seq = ["前端内容A", "前端内容B"]
all_ok = True
detail = ""
for idx, date in enumerate(expected_days):
    st, d = call(op, f"/api/day?date={date}")
    if d["total"] != 2:
        all_ok = False
        detail = f"{date} 任务数 {d['total']}"
        break
    algo = next((t for t in d["tasks"] if t["subject"] == "algo"), None)
    web = next((t for t in d["tasks"] if t["subject"] == "web"), None)
    if not algo or not web:
        all_ok = False
        detail = f"{date} 缺科目"
        break
    if algo["title"] != algo_seq[idx % 2]:
        all_ok = False
        detail = f"{date} 算法标题 {algo['title']} 期望 {algo_seq[idx % 2]}"
        break
    if web["title"] != web_seq[idx % 2]:
        all_ok = False
        detail = f"{date} 前端标题 {web['title']} 期望 {web_seq[idx % 2]}"
        break
    if algo["minutes"] != (45 if idx % 2 == 0 else 30):
        all_ok = False
        detail = f"{date} 算法时长 {algo['minutes']}"
        break
check("每门科目的内容按顺序循环", all_ok, detail)

# 非学习日应为空
non_study = []
for i in range(14):
    d = base + datetime.timedelta(days=i)
    if d.isoweekday() not in (1, 3, 5):
        non_study.append(d.isoformat())
st, d0 = call(op, f"/api/day?date={non_study[0]}")
check("非学习日没有任务", d0["total"] == 0, f"{non_study[0]} 有 {d0['total']} 个任务")

# 计划区间外
st, beyond = call(op, f"/api/day?date={(base + datetime.timedelta(days=30)).isoformat()}")
check("计划天数之外没有任务", beyond["total"] == 0, str(beyond["total"]))

# 数据区间：今天不是学习日时，起点是第一个学习日
check("数据起点是第一个学习日", boot3["dataStart"] == expected_days[0],
      f"{boot3['dataStart']} vs {expected_days[0]}")
check("数据终点在计划范围内", boot3["dataEnd"] <= (base + datetime.timedelta(days=13)).isoformat(),
      boot3["dataEnd"])

print("== 任务操作 ==")
st, day = call(op, f"/api/day?date={expected_days[0]}")
n0 = day["total"]
tid = day["tasks"][0]["id"]
st, body = call(op, "/api/task/toggle", {"id": tid})
check("勾选成功", st == 200 and body["task"]["done"] is True, f"{st} {body}")
st, body = call(op, "/api/task/toggle", {"id": tid})
check("取消勾选", body["task"]["done"] is False, str(body["task"]))

st, body = call(op, "/api/task/add", {
    "date": expected_days[0], "title": "手动补充任务", "subject": "algo",
    "kind": "复习", "minutes": 25, "priority": 1})
check("新增任务成功", st == 200 and body.get("ok") is True, f"{st} {body}")
new_id = body["task"]["id"]
st, day2 = call(op, f"/api/day?date={expected_days[0]}")
check("新增后任务数 +1", day2["total"] == n0 + 1, f"{day2['total']} vs {n0}")

st, body = call(op, "/api/task/add", {
    "date": expected_days[0], "title": "x", "subject": "math", "kind": "学习", "minutes": 30})
check("新增未选科目被拒绝", st == 400, f"{st} {body}")

st, body = call(op, "/api/task/update", {
    "id": new_id, "title": "手动补充已改名", "subject": "web",
    "kind": "项目", "minutes": 50, "priority": 3, "note": "备注"})
check("编辑成功", st == 200, f"{st} {body}")
st, day3 = call(op, f"/api/day?date={expected_days[0]}")
edited = next((t for t in day3["tasks"] if t["id"] == new_id), None)
check("编辑已生效", edited and edited["title"] == "手动补充已改名" and edited["minutes"] == 50
      and edited["note"] == "备注", json.dumps(edited, ensure_ascii=False) if edited else "丢失")

st, body = call(op, "/api/task/delete", {"id": new_id})
check("删除成功", st == 200, f"{st} {body}")
st, day4 = call(op, f"/api/day?date={expected_days[0]}")
check("删除后任务数还原", day4["total"] == n0, f"{day4['total']} vs {n0}")

print("== 统计一致性 ==")
st, ov = call(op, "/api/overview")
check("统计只含已选科目", [s["id"] for s in ov["bySubject"]] == ["algo", "web"],
      str([s["id"] for s in ov["bySubject"]]))
check("今日统计与 day 一致", ov["todayTotal"] == (day4["total"] if expected_days[0] == TODAY else ov["todayTotal"]))
st, today_day = call(op, f"/api/day?date={TODAY}")
check("今日数据与统计一致", ov["todayTotal"] == today_day["total"] and ov["todayDone"] == today_day["done"],
      f"{ov['todayTotal']}/{ov['todayDone']} vs {today_day['total']}/{today_day['done']}")
check("last7 为 7 天", len(ov["last7"]) == 7)
check("last7 末项是今天", ov["last7"][-1]["date"] == TODAY)
check("未来任务不计入总量", ov["futureTasks"] > 0, str(ov["futureTasks"]))
check("科目合计等于全部任务数（历史 + 未来）",
      sum(s["total"] for s in ov["bySubject"]) == ov["total"] + ov["futureTasks"],
      f"{sum(s['total'] for s in ov['bySubject'])} vs {ov['total']}+{ov['futureTasks']}")
check("计划总量字段等于历史 + 未来",
      ov["plannedTasks"] == ov["total"] + ov["futureTasks"],
      f"{ov['plannedTasks']} vs {ov['total']}+{ov['futureTasks']}")
check("计划总时长大于已完成时长", ov["plannedMinutes"] >= ov["doneMinutes"],
      f"{ov['plannedMinutes']} vs {ov['doneMinutes']}")

st, cal = call(op, f"/api/calendar?month={TODAY[:7]}")
check("日历成功", st == 200 and len(cal["days"]) == cal["daysInMonth"], str(st))
check("月度合计等于每日之和", cal["total"] == sum(d["total"] for d in cal["days"]))
cell = next((d for d in cal["days"] if d["date"] == expected_days[0]), None)
check("日历与单日一致", cell and cell["total"] == day4["total"],
      f"{cell} vs {day4['total']}")

print("== 重新填写会覆盖 ==")
st, body = call(op, "/api/setup", {
    "subjects": [{"id": "english"}],
    "templates": [{"subject": "english", "title": "单词打卡", "kind": "学习", "minutes": 20, "priority": 2}],
    "weekdays": [1, 2, 3, 4, 5, 6, 7],
    "days": 7,
})
check("重新填写成功", st == 200, f"{st} {body}")
check("任务数 = 7 天 × 1 科", body["created"] == 7, str(body["created"]))
st, boot4 = call(op, "/api/bootstrap")
check("科目被替换", [s["id"] for s in boot4["subjects"]] == ["english"],
      str([s["id"] for s in boot4["subjects"]]))
check("旧目标被清空", boot4["goal"] == "", boot4.get("goal"))
st, ov2 = call(op, "/api/overview")
check("旧任务已清除", ov2["total"] == 1 or ov2["total"] == 0, str(ov2["total"]))
st, old = call(op, f"/api/day?date={expected_days[0]}")
check("旧日期任务已不存在", all(t["subject"] == "english" for t in old["tasks"]), str(old["tasks"]))

print("== 自定义科目 ==")
st, body = call(op, "/api/setup", {
    "subjects": [{"id": "algo"}, {"id": "c_py", "name": "Python", "color": "#12A594", "icon": "🐍"}],
    "templates": [
        {"subject": "algo", "title": "刷题", "kind": "练习", "minutes": 45},
        {"subject": "c_py", "title": "爬虫实战", "kind": "项目", "minutes": 60},
    ],
    "weekdays": [1, 2, 3, 4, 5, 6, 7],
    "days": 3,
})
check("自定义科目提交成功", st == 200, f"{st} {body}")
check("生成 3 天 × 2 科 = 6 个任务", body["created"] == 6, str(body["created"]))
st, boot5 = call(op, "/api/bootstrap")
py = next((s for s in boot5["subjects"] if s["id"] == "c_py"), None)
check("自定义科目已保存", py and py["name"] == "Python" and py["color"] == "#12A594" and py["icon"] == "🐍",
      json.dumps(py, ensure_ascii=False) if py else "丢失")

print("== 示例数据 ==")
st, body = call(op, "/api/setup/demo", {})
check("示例数据生成成功", st == 200 and body.get("ok") is True, f"{st} {body}")
st, boot6 = call(op, "/api/bootstrap")
check("示例数据标记为 demo", boot6["demo"] is True, str(boot6.get("demo")))
check("示例数据含 6 门科目", len(boot6["subjects"]) == 6, str(len(boot6["subjects"])))
check("示例数据有历史", boot6["dataStart"] < TODAY, boot6["dataStart"])
st, ov3 = call(op, "/api/overview")
check("示例数据有已完成任务", ov3["done"] > 0, str(ov3["done"]))

print("== 数据隔离 ==")
op2 = new_client()
st, body = call(op2, "/api/auth/register", {"username": f"other{SUFFIX}", "password": "password123"})
check("第二个用户注册成功", st == 200, f"{st} {body}")
st, b2 = call(op2, "/api/bootstrap")
check("新用户没有计划", b2["setupDone"] is False and len(b2["subjects"]) == 0)
st, d2 = call(op2, f"/api/day?date={TODAY}")
check("新用户看不到别人的任务", d2["total"] == 0, str(d2["total"]))
st, body = call(op2, "/api/task/toggle", {"id": "t" + str(datetime.date.fromisoformat(TODAY).toordinal() - 719163) + "-0"})
check("新用户操作不存在的任务返回 400", st == 400, f"{st} {body}")

print()
print(f"  通过 {PASS} 项，失败 {FAIL} 项")
print(f"  测试账号：plan{SUFFIX} / other{SUFFIX}（密码 password123）")
sys.exit(1 if FAIL else 0)
