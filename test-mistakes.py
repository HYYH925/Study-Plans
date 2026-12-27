#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""错题本接口测试：增删改查、筛选搜索、掌握状态、复习记录、数据隔离。"""
import http.cookiejar
import json
import sys
import time
import urllib.error
import urllib.parse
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

print("== 未登录访问 ==")
anon = make_client()
for path in ["/api/mistakes", "/api/mistakes?status=unmastered"]:
    st, body = call(anon, path)
    check(f"未登录 {path.split('?')[0]} 返回 401", st == 401, f"{st} {body}")
st, body = call(anon, "/api/mistakes/add", {"subject": "algo", "question": "x"})
check("未登录添加错题返回 401", st == 401, str(st))
st, body = call(anon, "/api/mistakes/clear", {})
check("未登录清空错题返回 401", st == 401, str(st))

# 注册并先填写计划（错题需要关联科目）
op = make_client()
st, body = call(op, "/api/auth/register", {"username": f"mk{SUFFIX}", "password": "password123"})
if st != 200:
    print("注册失败：", body)
    sys.exit(1)

st, body = call(op, "/api/setup", {
    "goal": "测试",
    "subjects": [{"id": "algo"}, {"id": "web"}, {"id": "c_py", "name": "Python", "color": "#12A594", "icon": "🐍"}],
    "templates": [
        {"subject": "algo", "title": "刷题", "kind": "练习", "minutes": 45},
        {"subject": "web", "title": "布局", "kind": "学习", "minutes": 45},
        {"subject": "c_py", "title": "爬虫", "kind": "项目", "minutes": 60},
    ],
    "weekdays": [1, 2, 3, 4, 5, 6, 7],
    "days": 3,
})
check("前置：填写计划成功", st == 200, f"{st} {body}")

st, boot = call(op, "/api/bootstrap")
TODAY = boot["today"]

print("== 初始状态 ==")
st, lst = call(op, "/api/mistakes")
check("错题列表可访问", st == 200, str(st))
check("初始为空", lst["total"] == 0 and lst["items"] == [], str(lst))
check("统计字段齐全", all(k in lst for k in ("total", "mastered", "unmastered", "thisWeek", "filtered")),
      str(list(lst.keys())))

print("== 添加校验 ==")
cases = [
    ("空题目", {"subject": "algo", "question": "   "}),
    ("没有题目字段", {"subject": "algo"}),
    ("未知科目", {"subject": "math", "question": "题目"}),
    ("没有科目", {"question": "题目"}),
    ("题目超长", {"subject": "algo", "question": "题" * 501}),
    ("我的答案超长", {"subject": "algo", "question": "q", "myAnswer": "答" * 301}),
    ("正确答案超长", {"subject": "algo", "question": "q", "correctAnswer": "答" * 301}),
    ("错因超长", {"subject": "algo", "question": "q", "reason": "因" * 501}),
    ("来源超长", {"subject": "algo", "question": "q", "source": "源" * 101}),
    ("关联任务超长", {"subject": "algo", "question": "q", "taskTitle": "任" * 61}),
    ("日期格式错误", {"subject": "algo", "question": "q", "date": "2026/12/27"}),
]
for name, payload in cases:
    st, body = call(op, "/api/mistakes/add", payload)
    check(f"添加：{name}被拒绝", st == 400 and "error" in body, f"{st} {body}")

st, lst = call(op, "/api/mistakes")
check("校验失败不产生数据", lst["total"] == 0, str(lst["total"]))

print("== 添加错题 ==")
st, body = call(op, "/api/mistakes/add", {
    "subject": "algo",
    "question": "二分查找中，left = mid 还是 left = mid + 1？",
    "myAnswer": "left = mid",
    "correctAnswer": "left = mid + 1",
    "reason": "区间是左闭右开，mid 已经检查过，必须 +1",
    "source": "洛谷 P2249",
    "difficulty": 3,
    "date": TODAY,
    "taskId": "t123-0",
    "taskTitle": "二分查找专项练习",
})
check("添加成功", st == 200 and body.get("ok") is True, f"{st} {body}")
m1_obj = body["mistake"]
m1 = m1_obj["id"]
check("字段完整", all(k in m1_obj for k in
                     ("id", "date", "subject", "question", "myAnswer", "correctAnswer",
                      "reason", "source", "difficulty", "mastered", "reviewCount", "createdAt")),
      str(list(m1_obj.keys())))
check("题目内容正确", m1_obj["question"].startswith("二分查找"), m1_obj["question"])
check("默认未掌握", m1_obj["mastered"] is False, str(m1_obj["mastered"]))
check("复习次数为 0", m1_obj["reviewCount"] == 0, str(m1_obj["reviewCount"]))
check("难度已保存", m1_obj["difficulty"] == 3, str(m1_obj["difficulty"]))
check("关联任务已保存", m1_obj["taskId"] == "t123-0" and m1_obj["taskTitle"] == "二分查找专项练习",
      f"{m1_obj['taskId']} {m1_obj['taskTitle']}")
check("记录日期正确", m1_obj["date"] == TODAY, m1_obj["date"])

# 不填日期时用今天
st, body = call(op, "/api/mistakes/add", {"subject": "web", "question": "Flex 容器主轴方向怎么改？"})
check("不填日期时用今天", body["mistake"]["date"] == TODAY, body["mistake"]["date"])
check("默认难度为中等", body["mistake"]["difficulty"] == 2, str(body["mistake"]["difficulty"]))
m2 = body["mistake"]["id"]

# 非法难度回落到中等
st, body = call(op, "/api/mistakes/add", {"subject": "web", "question": "第 3 道", "difficulty": 9})
check("非法难度回落为中等", body["mistake"]["difficulty"] == 2, str(body["mistake"]["difficulty"]))
m3 = body["mistake"]["id"]

st, body = call(op, "/api/mistakes/add", {
    "subject": "c_py", "question": "Python 里 list 和 tuple 的区别？",
    "correctAnswer": "list 可变，tuple 不可变", "difficulty": 1})
m4 = body["mistake"]["id"]

st, lst = call(op, "/api/mistakes")
check("共有 4 道错题", lst["total"] == 4, str(lst["total"]))
check("列表返回 4 项", len(lst["items"]) == 4, str(len(lst["items"])))
check("未掌握 4 道", lst["unmastered"] == 4 and lst["mastered"] == 0,
      f"{lst['unmastered']}/{lst['mastered']}")
check("本周新增 4 道", lst["thisWeek"] == 4, str(lst["thisWeek"]))

print("== 筛选与搜索 ==")
st, lst = call(op, "/api/mistakes?subject=algo")
check("按科目筛选", len(lst["items"]) == 1 and lst["items"][0]["subject"] == "algo",
      str([i["subject"] for i in lst["items"]]))
check("筛选不影响总数", lst["total"] == 4, str(lst["total"]))
check("筛选数量正确", lst["filtered"] == 1, str(lst["filtered"]))

st, lst = call(op, "/api/mistakes?subject=web")
check("另一科目筛选", len(lst["items"]) == 2, str(len(lst["items"])))

st, lst = call(op, "/api/mistakes?q=" + urllib.parse.quote("二分"))
check("按题目关键词搜索", len(lst["items"]) == 1 and "二分" in lst["items"][0]["question"],
      str([i["question"][:10] for i in lst["items"]]))
st, lst = call(op, "/api/mistakes?q=" + urllib.parse.quote("洛谷"))
check("按来源搜索", len(lst["items"]) == 1, str(len(lst["items"])))
st, lst = call(op, "/api/mistakes?q=" + urllib.parse.quote("左闭右开"))
check("按错因搜索", len(lst["items"]) == 1, str(len(lst["items"])))
st, lst = call(op, "/api/mistakes?q=" + urllib.parse.quote("不可变"))
check("按正确答案搜索", len(lst["items"]) == 1, str(len(lst["items"])))
st, lst = call(op, "/api/mistakes?q=" + urllib.parse.quote("不存在的关键词"))
check("搜不到时返回空列表", len(lst["items"]) == 0 and lst["total"] == 4, str(lst))
st, lst = call(op, "/api/mistakes?q=" + urllib.parse.quote("python"))
check("搜索不区分大小写", len(lst["items"]) == 1, str(len(lst["items"])))

st, lst = call(op, "/api/mistakes?subject=algo&q=" + urllib.parse.quote("二分"))
check("科目与关键词组合筛选", len(lst["items"]) == 1, str(len(lst["items"])))
st, lst = call(op, "/api/mistakes?subject=web&q=" + urllib.parse.quote("二分"))
check("组合筛选无结果", len(lst["items"]) == 0, str(len(lst["items"])))

print("== 复习记录 ==")
st, body = call(op, "/api/mistakes/review", {"id": m1})
check("复习成功", st == 200 and body["mistake"]["reviewCount"] == 1, f"{st} {body}")
check("记录复习时间", body["mistake"]["lastReviewAt"] > 0, str(body["mistake"]["lastReviewAt"]))
st, body = call(op, "/api/mistakes/review", {"id": m1})
check("再次复习累加", body["mistake"]["reviewCount"] == 2, str(body["mistake"]["reviewCount"]))
st, body = call(op, "/api/mistakes/review", {"id": "no_such_id"})
check("复习不存在的错题返回 400", st == 400, f"{st} {body}")

print("== 掌握状态 ==")
st, body = call(op, "/api/mistakes/master", {"id": m2, "mastered": True})
check("标记掌握成功", st == 200 and body["mistake"]["mastered"] is True, f"{st} {body}")
check("记录掌握时间", body["mistake"]["masteredAt"] > 0, str(body["mistake"]["masteredAt"]))

st, lst = call(op, "/api/mistakes")
check("统计随之更新", lst["mastered"] == 1 and lst["unmastered"] == 3,
      f"{lst['mastered']}/{lst['unmastered']}")

st, lst = call(op, "/api/mistakes?status=unmastered")
check("筛选未掌握", len(lst["items"]) == 3 and all(not i["mastered"] for i in lst["items"]),
      str(len(lst["items"])))
st, lst = call(op, "/api/mistakes?status=mastered")
check("筛选已掌握", len(lst["items"]) == 1 and lst["items"][0]["id"] == m2,
      str([i["id"] for i in lst["items"]]))
st, lst = call(op, "/api/mistakes?status=all")
check("筛选全部", len(lst["items"]) == 4, str(len(lst["items"])))

# 未掌握的应排在前面
st, lst = call(op, "/api/mistakes")
check("未掌握排在已掌握之前", lst["items"][-1]["id"] == m2,
      str([(i["id"], i["mastered"]) for i in lst["items"]]))

st, body = call(op, "/api/mistakes/master", {"id": m2, "mastered": False})
check("取消掌握成功", body["mistake"]["mastered"] is False, str(body["mistake"]))
check("掌握时间清零", body["mistake"]["masteredAt"] == 0, str(body["mistake"]["masteredAt"]))

print("== 编辑 ==")
st, body = call(op, "/api/mistakes/update", {
    "id": m1, "subject": "algo", "question": "改过的题目内容",
    "myAnswer": "改过的我的答案", "correctAnswer": "改过的正确答案",
    "reason": "改过的错因", "source": "改过的来源", "difficulty": 1,
    "taskId": "t999-1", "taskTitle": "改过的任务"})
check("编辑成功", st == 200, f"{st} {body}")
check("内容已更新", body["mistake"]["question"] == "改过的题目内容"
      and body["mistake"]["myAnswer"] == "改过的我的答案"
      and body["mistake"]["reason"] == "改过的错因"
      and body["mistake"]["difficulty"] == 1, json.dumps(body["mistake"], ensure_ascii=False))
check("编辑保留复习次数", body["mistake"]["reviewCount"] == 2, str(body["mistake"]["reviewCount"]))

st, body = call(op, "/api/mistakes/update", {"id": m1, "subject": "algo", "question": ""})
check("编辑空题目被拒绝", st == 400, f"{st} {body}")
st, body = call(op, "/api/mistakes/update", {"id": "nope", "subject": "algo", "question": "x"})
check("编辑不存在的错题返回 400", st == 400, f"{st} {body}")
st, body = call(op, "/api/mistakes/update", {"id": m1, "subject": "math", "question": "x"})
check("编辑成未知科目被拒绝", st == 400, f"{st} {body}")
st, lst = call(op, "/api/mistakes")
check("编辑失败不改变数据", lst["items"][0]["question"] != "x", lst["items"][0]["question"])

print("== 删除 ==")
st, body = call(op, "/api/mistakes/delete", {"id": m3})
check("删除成功", st == 200, f"{st} {body}")
st, lst = call(op, "/api/mistakes")
check("删除后剩 3 道", lst["total"] == 3, str(lst["total"]))
check("被删的错题已消失", all(i["id"] != m3 for i in lst["items"]))
st, body = call(op, "/api/mistakes/delete", {"id": m3})
check("重复删除返回 400", st == 400, f"{st} {body}")

print("== 数据隔离 ==")
op2 = make_client()
st, body = call(op2, "/api/auth/register", {"username": f"mk2{SUFFIX}", "password": "password123"})
check("第二个用户注册成功", st == 200, f"{st} {body}")
st, lst2 = call(op2, "/api/mistakes")
check("新用户错题本为空", lst2["total"] == 0, str(lst2["total"]))
st, body = call(op2, "/api/mistakes/review", {"id": m1})
check("不能复习别人的错题", st == 400, f"{st} {body}")
st, body = call(op2, "/api/mistakes/delete", {"id": m1})
check("不能删除别人的错题", st == 400, f"{st} {body}")
st, body = call(op2, "/api/mistakes/master", {"id": m1, "mastered": True})
check("不能改别人的掌握状态", st == 400, f"{st} {body}")
st, lst = call(op, "/api/mistakes")
check("原用户数据未受影响", lst["total"] == 3, str(lst["total"]))
mine = next(i for i in lst["items"] if i["id"] == m1)
check("错题内容未被篡改", mine["question"] == "改过的题目内容", mine["question"])

print("== 没有科目时的行为 ==")
st, body = call(op2, "/api/mistakes/add", {"subject": "algo", "question": "临时错题"})
check("没有科目时添加被拒绝", st == 400 and "科目" in body.get("error", ""), f"{st} {body}")

st, body = call(op2, "/api/setup", {
    "subjects": [{"id": "algo"}],
    "templates": [{"subject": "algo", "title": "刷题", "kind": "练习", "minutes": 45}],
    "weekdays": [1, 2, 3, 4, 5, 6, 7],
    "days": 3,
})
check("第二个用户填写计划成功", st == 200, f"{st} {body}")
st, body = call(op2, "/api/mistakes/add", {"subject": "algo", "question": "临时错题"})
check("有科目后添加成功", st == 200 and body.get("ok") is True, f"{st} {body}")
st, lst2 = call(op2, "/api/mistakes")
check("第二个用户有 1 道错题", lst2["total"] == 1, str(lst2["total"]))
st, lst = call(op, "/api/mistakes")
check("原用户数据仍为 3 道", lst["total"] == 3, str(lst["total"]))

st, body = call(op2, "/api/mistakes/clear", {})
check("清空成功", st == 200, f"{st} {body}")
st, lst2 = call(op2, "/api/mistakes")
check("清空后为空", lst2["total"] == 0, str(lst2["total"]))
st, lst = call(op, "/api/mistakes")
check("清空不影响其他用户", lst["total"] == 3, str(lst["total"]))

print()
print(f"  通过 {PASS} 项，失败 {FAIL} 项")
print(f"  测试账号：mk{SUFFIX} / mk2{SUFFIX}（密码 password123）")
sys.exit(1 if FAIL else 0)
