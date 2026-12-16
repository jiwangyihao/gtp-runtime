#!/usr/bin/env python3
"""GTP 设备验收入口（Python 3.10+，仅标准库）。

只操作明确指定的正数 fixture 用户；不安装、清除或删除应用/用户，不获取 root。
运行期间请勿操作设备或由其他入口启动 fixture、修改模块配置。
modules 仅证明探针的模块加载/作用域，不证明任何 hook backend 效果。
所有等待有截止时间，日志不清空，回调原始行不去重。
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET


TARGET = "io.github.community.gtp.cg1.target"
PEER = "io.github.community.gtp.d1.peer"
PACKAGES = (TARGET, PEER)
PROBE = "io.github.community.gtp.scope.probe"
PROBE_SHA256 = "b9b89a8fac774927f8d94d9a0210b808be99741bd2ad70f97a1445466e97ef68"
HARNESS = "io.github.community.gtp.d1.harness"
REMOTE_DIR = "/data/local/tmp/gtp-community-fixtures"
REMOTE_UI = "/sdcard/gtp-device-regression-ui.xml"
FILTERS = ("Cg1Target:I", "GtpD1Peer:I", "GtpScopeProbe:I", "BProcessManager:D",
           "PineXposed:I", "AndroidRuntime:E", "*:S")
LOG_LINE = re.compile(
    r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d+)\s+(\d+)\s+(\d+)\s+([VDIWEF])\s+([^:]+):\s?(.*)$"
)
SESSION = re.compile(
    r"^SESSION package=(\S+) user=(\d+) process=(\S+) bpid=(\d+) buid=(\d+) generation=(\d+)$"
)
CALLBACK = re.compile(r"^SCOPE_CALLBACK package=(\S+) process=(\S+) pid=(\d+) count=(\d+)$")


class RegressionError(RuntimeError):
    """观察到的契约不满足，或无法安全继续。"""


def json_write(path: Path, value: object) -> None:
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def positive_user(value: str) -> int:
    if not re.fullmatch(r"[1-9][0-9]*", value) or int(value) > 2147483647:
        raise argparse.ArgumentTypeError("user 必须是 Java int 范围内的正整数，禁止 0")
    return int(value)


def arguments() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="通过真实 Activity、Service、窗口和 SESSION 验收两个 fixture-only 用户。",
        epilog="设备必须已解锁；请勿并发操作。输出目录须为空。modules 会恢复原总开关、probe 开关及 scopes。",
    )
    parser.add_argument("--adb", required=True, help="明确的 adb 可执行文件路径")
    parser.add_argument("--serial", required=True, help="明确设备序列号，不自动选择设备")
    parser.add_argument("--out", required=True, type=Path, help="本轮独占的新结果目录或空目录")
    parser.add_argument("--host", default="top.jwyihao.gtp.runtime", help="宿主包名")
    parser.add_argument("--users", required=True, type=positive_user, nargs=2, metavar=("USER_A", "USER_B"),
                        help="两个已存在、互不相等、仅安装两个 fixture 的正用户")
    parser.add_argument("--mode", choices=("fixture", "modules"), default="fixture", help="默认 fixture；modules 需要已安装唯一 probe")
    args = parser.parse_args()
    if args.users[0] == args.users[1]:
        parser.error("--users 必须互不相等")
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+", args.host):
        parser.error("--host 不是安全的 Android 包标识符")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.:-]*", args.serial):
        parser.error("--serial 含不支持的字符")
    executable = Path(args.adb).expanduser().resolve()
    if not executable.is_file():
        parser.error("--adb 必须指向已有可执行文件，不从 PATH 猜测")
    args.adb = str(executable)
    args.out = args.out.expanduser().resolve()
    if args.out.exists() and (not args.out.is_dir() or any(args.out.iterdir())):
        parser.error("--out 必须是新目录或空目录；不会覆盖或删除既有结果")
    args.out.mkdir(parents=True, exist_ok=True)
    # 独占占位，防止另一个进程同时采用同一输出目录。
    try:
        with (args.out / "result.json").open("x", encoding="utf-8") as stream:
            stream.write('{"status":"initializing"}\n')
    except FileExistsError:
        parser.error("--out 已被另一轮占用")
    return args


class Runner:
    def __init__(self, args: argparse.Namespace):
        self.args = args
        self.out = args.out
        self.sequence = 0
        self.round_sequence = 0
        self.safe_users = False
        self.original = None
        self.restore_user = args.users[0]
        self.module_dirty = False
        self.previous = {}
        self.generations = {}
        self.uids = {}
        self.result = {
            "status": "running", "mode": args.mode, "host": args.host,
            "serial": args.serial, "users": args.users, "assertions": [],
            "rounds": [], "commands": [], "errors": [], "restoration": {},
            "limitations": [
                "observedUid 是 Process.myUid 的投影视图，不是 Kernel UID。",
                "只观察本轮 Activity/Service/窗口及进程会话，不证明真实游戏兼容性。",
                "模块模式仅证明模块加载/作用域，不证明任何 hook backend 效果。",
                "零回调结论限定于本轮启动到窗口及 Service 就绪后的有界日志观察期。",
                "必须独占设备交互和模块配置；不安装或验证 probe APK 内容。",
            ],
            "expectedProbeSha256": PROBE_SHA256,
            "probeArtifactHashVerified": False,
        }
        self.save()

    def save(self) -> None:
        # 临时文件仅位于本轮独占目录；替换属于本轮的 result.json。
        temporary = self.out / "result.pending.json"
        json_write(temporary, self.result)
        temporary.replace(self.out / "result.json")

    def check(self, name: str, condition: bool, observed: object) -> None:
        self.result["assertions"].append({"name": name, "passed": bool(condition), "observed": observed})
        self.save()
        if not condition:
            raise RegressionError(f"契约失败：{name}；观察值：{observed}")

    def adb(self, *parts: str, timeout: float = 30) -> str:
        self.sequence += 1
        stem = f"command-{self.sequence:04d}"
        argv = [self.args.adb, "-s", self.args.serial, *parts]
        record = {"argv": argv, "timeoutSeconds": timeout, "stdout": stem + ".stdout",
                  "stderr": stem + ".stderr", "status": "running"}
        self.result["commands"].append(record)
        json_write(self.out / (stem + ".argv.json"), record)
        self.save()
        try:
            completed = subprocess.run(argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                       timeout=timeout, shell=False, check=False)
            stdout, stderr = completed.stdout, completed.stderr
            record.update(status="completed", returncode=completed.returncode)
        except (subprocess.TimeoutExpired, OSError) as error:
            stdout = getattr(error, "stdout", None) or b""
            stderr = getattr(error, "stderr", None) or b""
            if isinstance(stdout, str):
                stdout = stdout.encode("utf-8")
            if isinstance(stderr, str):
                stderr = stderr.encode("utf-8")
            (self.out / record["stdout"]).write_bytes(stdout)
            (self.out / record["stderr"]).write_bytes(stderr)
            record.update(status="failed", error=str(error))
            json_write(self.out / (stem + ".argv.json"), record)
            self.save()
            raise RegressionError(f"adb 命令失败/超时，见 {stem}.argv.json：{error}") from error
        (self.out / record["stdout"]).write_bytes(stdout)
        (self.out / record["stderr"]).write_bytes(stderr)
        json_write(self.out / (stem + ".argv.json"), record)
        self.save()
        if completed.returncode != 0:
            raise RegressionError(f"adb 退出码 {completed.returncode}，见 {stem}.stderr：{stderr.decode('utf-8', 'replace')}")
        return stdout.decode("utf-8", "replace")

    def device_date(self) -> str:
        value = self.adb("shell", "date", "+%m-%d_%H:%M:%S", timeout=10).strip()
        if not re.fullmatch(r"\d\d-\d\d_\d\d:\d\d:\d\d", value):
            raise RegressionError(f"设备 date 返回格式异常：{value!r}")
        return value.replace("_", " ") + ".000"

    def fresh_marker(self) -> str:
        previous = self.device_date()
        deadline = time.monotonic() + 6
        while time.monotonic() < deadline:
            time.sleep(0.2)
            current = self.device_date()
            if current != previous:
                return current
        raise RegressionError("设备 date 在限定时间内未前进，无法隔离本轮日志")

    def d1(self, op: str, user: int | None = None, package: str | None = None) -> str:
        if op not in ("snapshot", "stop"):
            raise RegressionError("拒绝未授权的 D1 操作")
        parts = ["shell", "am", "instrument", "-w", "-e", "op", op]
        if op == "stop":
            if not self.safe_users or user not in self.args.users or package not in PACKAGES:
                raise RegressionError("停止操作缺少 fixture-only 快照授权")
            parts += ["-e", "user", str(user), "-e", "pkg", package]
        parts.append(f"{HARNESS}/{HARNESS}.D1Instrumentation")
        text = self.adb(*parts, timeout=60)
        self.check(f"D1 {op} 完成", f"D1_OK op={op}" in text and f"END op={op} status=ok" in text
                   and "D1_ERROR" not in text and "status=error" not in text and "shortMsg=" not in text, text)
        self.check("D1 宿主匹配", f"BEGIN op={op} host={self.args.host}" in text, self.args.host)
        if op == "stop":
            self.check("停止指定 fixture 用户", f"STOP user={user} pkg={package}" in text,
                       {"user": user, "package": package})
        return text

    def preflight(self) -> None:
        # 必须是第一个设备命令；之后各冷启动另取新秒边界。
        self.result["deviceStartTime"] = self.device_date()
        self.save()
        text = self.d1("snapshot")
        rows = re.findall(r"USER_STATE user=(\d+) apps=([^\r\n ]*) packages=([^\r\n ]*)", text)
        for user in self.args.users:
            matches = [(apps, packages) for found, apps, packages in rows if int(found) == user]
            allowed = set(PACKAGES) | ({PROBE} if self.args.mode == "modules" else set())
            self.check(f"用户 {user} 仅含两个普通 fixture 及本轮测试模块", bool(matches) and all(
                set(filter(None, apps.split(','))) == set(filter(None, packages.split(',')))
                and set(PACKAGES) <= set(filter(None, packages.split(','))) <= allowed
                for apps, packages in matches), matches)
            if any(PROBE in packages.split(',') for _, packages in matches):
                module_rows = re.findall(
                    rf"INSTALLATION user={user} pkg={re.escape(PROBE)} .*? flags=(\d+)(?: |$)", text)
                self.check(f"用户 {user} 的 probe 为全用户可见模块记录",
                           bool(module_rows) and all(int(flags) & 4 for flags in module_rows), module_rows)
        self.safe_users = True
        self.result["fixtureOnlyUsersConfirmed"] = True
        self.save()

    def stop_pair(self, user: int) -> None:
        for package in PACKAGES:
            self.d1("stop", user, package)

    def process_map(self) -> dict[int, str]:
        text = self.adb("shell", "ps", "-A", "-o", "PID,NAME", timeout=15)
        rows = text.splitlines()
        if not rows or rows[0].split() != ["PID", "NAME"]:
            raise RegressionError("ps 不支持所需 PID,NAME 格式，拒绝猜测进程归属")
        result = {}
        for line in rows[1:]:
            fields = line.split(maxsplit=1)
            if len(fields) != 2 or not fields[0].isdigit():
                raise RegressionError(f"ps 行格式异常：{line}")
            result[int(fields[0])] = fields[1]
        return result

    def logs(self, marker: str) -> tuple[str, list[dict]]:
        # -d 有界快照；多次轮询每次重新解析完整快照，绝不追加或去重 callback。
        raw = self.adb("logcat", "-d", "-v", "threadtime", "-T", marker, *FILTERS, timeout=20)
        rows = []
        for line in raw.splitlines():
            match = LOG_LINE.match(line)
            if match:
                stamp, pid, tid, level, tag, message = match.groups()
                rows.append({"time": stamp, "pid": int(pid), "tid": int(tid), "level": level,
                             "tag": tag.strip(), "message": message, "raw": line})
        return raw, rows

    def window(self, stem: str, ready: str) -> bool:
        report = self.adb("shell", "uiautomator", "dump", REMOTE_UI, timeout=20)
        if f"UI hierchary dumped to: {REMOTE_UI}" not in report and f"UI hierarchy dumped to: {REMOTE_UI}" not in report:
            raise RegressionError(f"uiautomator 未确认本次 dump，拒绝读取可能过期的 XML：{report}")
        local = self.out / f"{stem}-ui-{self.sequence:04d}.xml"
        self.adb("pull", REMOTE_UI, str(local), timeout=20)
        root = ET.parse(local).getroot()
        return ready in [node.attrib.get("text", "") for node in root.iter()]

    def observe(self, label: str, user: int, package: str, expected: dict[str, int] | None = None) -> dict:
        self.round_sequence += 1
        stem = f"round-{self.round_sequence:02d}-{label}"
        item = {"label": label, "user": user, "package": package, "status": "running"}
        self.result["rounds"].append(item)
        self.save()
        self.stop_pair(user)
        marker = self.fresh_marker()
        baseline = self.process_map()
        item.update(logcatSince=marker, baselineProcesses=baseline)
        self.save()
        launch = self.adb("shell", "am", "start", "-W", "-n",
                          f"{self.args.host}/top.jwyihao.gtp.runtime.MainActivity",
                          "--es", "pkg", package, "--ei", "userId", str(user), timeout=45)
        self.check(f"{label} 启动命令未报告错误", not re.search(r"(?im)^\s*(?:Error:|Exception)", launch), launch)
        prefix = "TARGET_READY " if package == TARGET else "PEER_READY "
        deadline = time.monotonic() + 60
        ready = None
        while time.monotonic() < deadline:
            raw, rows = self.logs(marker)
            candidates = [r for r in rows if r["message"].startswith(prefix) and r["pid"] not in baseline]
            if candidates:
                ready = candidates[-1]
                connected = any(r["pid"] == ready["pid"] and
                                f"SERVICE_CONNECTED component=ComponentInfo{{{package}/" in r["message"]
                                for r in rows)
                if connected and self.window(stem, ready["message"]):
                    break
            time.sleep(0.5)
        else:
            item["status"] = "failed"
            self.check(f"{label} Activity READY、Service 回调和真实窗口在截止前全部就绪", False,
                       {"ready": ready, "logcatSince": marker})
        # 给启动阶段的重复加载/崩溃留出观察期，再取完整日志；不能在第一条回调处提前成功。
        time.sleep(2)
        raw, rows = self.logs(marker)
        (self.out / f"{stem}.log").write_text(raw, encoding="utf-8")
        current = self.process_map()
        candidates = [r for r in rows if r["message"].startswith(prefix) and r["pid"] not in baseline]
        item["readyLines"] = candidates
        self.check(f"{label} 本轮 Activity 恰好一次 READY", len(candidates) == 1, candidates)
        ready = candidates[0]
        fields = dict(re.findall(r"(\w+)=([^ ]+)", ready["message"]))
        required = {"hook": "ORIGINAL", "provider": "PROVIDER_OK", "peer": "PEER_PROVIDER_OK"} if package == TARGET else {
            "provider": "PEER_PROVIDER_OK", "target": "PROVIDER_OK"}
        self.check(f"{label} READY Provider 与原始方法结果", all(fields.get(k) == v for k, v in required.items())
                   and "error:" not in ready["message"].lower() and "=none" not in ready["message"].lower(), ready)
        self.check(f"{label} READY 数值字段有效", all(re.fullmatch(r"[0-9]+", fields.get(k, "")) is not None
                   for k in ("count", "uid", "appUid")), fields)
        count, observed_uid, app_uid = (int(fields[k]) for k in ("count", "uid", "appUid"))
        sessions = {}
        pids = {}
        for fixture in PACKAGES:
            matches = []
            for row in rows:
                match = SESSION.fullmatch(row["message"]) if row["tag"] == "BProcessManager" else None
                if match and match[1] == fixture and int(match[2]) == user:
                    matches.append({"package": match[1], "user": int(match[2]), "process": match[3],
                                    "bpid": int(match[4]), "buid": int(match[5]), "generation": int(match[6]),
                                    "raw": row["raw"]})
            self.check(f"{label} {fixture} 本用户唯一新 SESSION", len(matches) == 1, matches)
            session = matches[0]
            self.check(f"{label} {fixture} SESSION 进程和身份有效", session["process"] == fixture
                       and session["buid"] > 0 and session["generation"] > 0, session)
            key = (user, fixture)
            self.check(f"{label} {fixture} generation 未复用", session["generation"] not in self.generations.get(key, []), session)
            self.generations.setdefault(key, []).append(session["generation"])
            candidates_pid = [pid for pid, name in current.items() if name == fixture and pid not in baseline]
            self.check(f"{label} {fixture} 唯一新真实进程", len(candidates_pid) == 1, candidates_pid)
            pids[fixture] = candidates_pid[0]
            sessions[fixture] = session
            previous_uid = self.uids.get(key)
            self.check(f"{label} {fixture} 本用户 buid 稳定", previous_uid is None or previous_uid == session["buid"], session)
            self.uids[key] = session["buid"]
            other_user = next(u for u in self.args.users if u != user)
            other_uid = self.uids.get((other_user, fixture))
            self.check(f"{label} {fixture} 跨用户 buid 隔离", other_uid is None or other_uid != session["buid"],
                       {"user": user, "buid": session["buid"], "otherUser": other_user, "otherBuid": other_uid})
        self.check(f"{label} READY PID/appUid 关联指定用户 SESSION", ready["pid"] == pids[package]
                   and app_uid == sessions[package]["buid"], {"ready": ready, "session": sessions[package], "pids": pids})
        self.check(f"{label} 同一真实进程 Service 已连接", any(r["pid"] == pids[package] and
                   f"SERVICE_CONNECTED component=ComponentInfo{{{package}/" in r["message"] for r in rows), pids)
        self.check(f"{label} 实际前台窗口仍为本轮 READY", self.window(stem, ready["message"]), ready["message"])
        relevant = [r for r in rows if r["pid"] in pids.values()]
        crashes = [r for r in relevant if "FATAL EXCEPTION" in r["message"]]
        self.check(f"{label} 本轮两个测试进程没有 FATAL EXCEPTION", not crashes, crashes)
        errors = [r for r in relevant if "error:" in r["message"].lower() or "=none" in r["message"].lower()]
        self.check(f"{label} 本轮测试进程没有 error: 或 =none", not errors, errors)
        key = (user, package)
        previous = self.previous.get(key)
        self.check(f"{label} launchCount 正数且较该 user:package 上次恰好加一", count > 0 and
                   (previous is None or count == previous + 1), {"previous": previous, "launchCount": count})
        self.previous[key] = count
        callbacks = [r for r in rows if r["tag"] == "GtpScopeProbe" and r["message"].startswith("SCOPE_CALLBACK")]
        item.update(sessions=sessions, pids=pids, observedUid=observed_uid, appUid=app_uid,
                    launchCount=count, callbackLines=callbacks, logFile=f"{stem}.log")
        self.save()
        if expected is not None:
            for fixture in PACKAGES:
                # 保留所有原始行。重复 count=1 或同 PID 的 1、1、2 均失败。
                selected = []
                for row in callbacks:
                    match = CALLBACK.fullmatch(row["message"])
                    belongs = row["pid"] == pids[fixture]
                    if belongs:
                        self.check(f"{label} callback 格式及 PID/package/process 归属", match is not None
                                   and match[1] == fixture and match[2] == fixture
                                   and int(match[3]) == row["pid"], row)
                        selected.append(row)
                    elif match and match[1] == fixture and row["pid"] not in baseline:
                        self.check(f"{label} 没有无法关联 SESSION 的新 fixture callback", False, row)
                self.check(f"{label} {fixture} 实际 callback 行数严格为 {expected[fixture]}",
                           len(selected) == expected[fixture], selected)
                for row in selected:
                    self.check(f"{label} selected-only callback count=1", CALLBACK.fullmatch(row["message"])[4] == "1", row)
        item["status"] = "passed"
        self.save()
        return item

    def module_state(self, op: str = "module-state", user: int | None = None, **values) -> dict:
        if not self.safe_users:
            raise RegressionError("模块操作前必须确认 fixture-only 用户")
        user = self.args.users[0] if user is None else user
        if user not in self.args.users or op not in ("module-state", "set-module-master", "set-module-enabled", "set-module-scope"):
            raise RegressionError("拒绝越界模块请求")
        request = {"op": op, "user": user, "acknowledgeTestOnly": True, **values}
        if op in ("set-module-enabled", "set-module-scope"):
            request["package"] = PROBE
        if op == "set-module-scope" and any(scope not in (f"{user}:{TARGET}", f"{user}:{PEER}") for scope in values["scopes"]):
            raise RegressionError("协议仅允许 request.user 的两个 fixture scope")
        name = f"request-{uuid.uuid4().hex}.json"
        local = self.out / name
        json_write(local, request)
        remote = f"{REMOTE_DIR}/{name}"
        self.adb("shell", "mkdir", "-p", REMOTE_DIR, timeout=10)
        self.adb("push", str(local), remote, timeout=20)
        if op != "module-state":
            # 调用可能已执行但回执丢失；必须在调用前记录恢复义务。
            self.module_dirty = True
        text = self.adb("shell", "am", "instrument", "-w", "-e", "request", remote,
                        f"{HARNESS}/{HARNESS}.CommunityInstrumentation", timeout=60)
        receipts = [json.loads(line) for line in re.findall(r"GTP_ACCEPTANCE_RESULT=(\{[^\r\n]*\})", text)]
        self.check(f"{op} 存在一致的完整回执", bool(receipts) and all(row == receipts[0] for row in receipts), receipts)
        receipt = receipts[0]
        remote_result = receipt.get("resultPath", "")
        safe_path = rf"/(?:storage/emulated/[0-9]+|sdcard)/Android/data/{re.escape(self.args.host)}/files/community-acceptance-results/result-[A-Za-z0-9_-]+\.json"
        self.check(f"{op} 回执结果路径受限", isinstance(remote_result, str) and re.fullmatch(safe_path, remote_result) is not None, remote_result)
        digest = receipt.get("sha256", "")
        self.check(f"{op} 回执 SHA256 格式", isinstance(digest, str) and re.fullmatch(r"[a-f0-9]{64}", digest) is not None, digest)
        evidence_path = self.out / f"evidence-{name}"
        self.adb("pull", remote_result, str(evidence_path), timeout=20)
        payload = evidence_path.read_bytes()
        self.check(f"{op} 实际结果文件 SHA256 匹配", hashlib.sha256(payload).hexdigest() == digest,
                   {"file": evidence_path.name, "actualSha256": hashlib.sha256(payload).hexdigest(), "receipt": receipt})
        evidence = json.loads(payload)
        self.check(f"{op} 完整证据执行成功", evidence.get("op") == op and evidence.get("status") == "ok", evidence)
        state = evidence.get("moduleState")
        valid = isinstance(state, dict) and type(state.get("masterEnabled")) is bool and isinstance(state.get("modules"), list)
        self.check(f"{op} moduleState 完整", valid, state)
        modules = state["modules"]
        self.check(f"{op} 唯一模块为测试 probe", len(modules) == 1 and isinstance(modules[0], dict)
                   and modules[0].get("package") == PROBE, modules)
        probe = modules[0]
        self.check(f"{op} probe 开关和 scopes 类型完整", type(probe.get("enabled")) is bool
                   and type(probe.get("enabledReadback")) is bool and isinstance(probe.get("scopes"), list)
                   and all(isinstance(scope, str) for scope in probe["scopes"]), probe)
        return state

    def configure(self, master: bool, enabled: bool, scopes: list[str]) -> None:
        # 先关闭总开关，再修改配置，最后恢复本矩阵行指定的总开关。
        state = self.module_state("set-module-master", enabled=False)
        self.check("配置阶段总开关已关闭", state["masterEnabled"] is False, state)
        state = self.module_state("set-module-enabled", enabled=enabled)
        self.check("probe 单开关读回", state["modules"][0]["enabled"] == enabled, state)
        state = self.module_state("set-module-scope", scopes=scopes)
        self.check("probe scopes 读回", sorted(state["modules"][0]["scopes"]) == sorted(scopes), state)
        state = self.module_state("set-module-master", enabled=master)
        self.check("矩阵完整模块配置读回", state["masterEnabled"] == master
                   and state["modules"][0]["enabled"] == enabled
                   and sorted(state["modules"][0]["scopes"]) == sorted(scopes), state)

    def fixtures(self) -> None:
        for iteration in (1, 2):
            for user in self.args.users:
                for package in PACKAGES:
                    self.observe(f"fixture-{iteration}-u{user}-{'target' if package == TARGET else 'peer'}", user, package)

    def modules(self) -> None:
        state = self.module_state()
        scopes = state["modules"][0]["scopes"]
        owners = set()
        for scope in scopes:
            match = re.fullmatch(r"([1-9][0-9]*):(.+)", scope)
            self.check("原 scopes 可安全恢复且仅属于本轮 fixture", match is not None
                       and int(match[1]) in self.args.users and match[2] in PACKAGES, scope)
            owners.add(int(match[1]))
        self.check("原 scopes 符合单用户写入协议，可精确恢复", len(owners) <= 1 and len(scopes) == len(set(scopes)), scopes)
        self.restore_user = next(iter(owners), self.args.users[0])
        self.original = state
        self.result["originalModuleState"] = state
        self.save()
        first, second = self.args.users
        target_scope, peer_scope = [f"{first}:{TARGET}"], [f"{first}:{PEER}"]
        matrix = [
            ("master-off", False, True, target_scope, first, TARGET, 0, 0),
            ("selected-target", True, True, target_scope, first, TARGET, 1, 0),
            ("peer-accesses-selected-target", True, True, target_scope, first, PEER, 1, 0),
            ("other-user-target", True, True, target_scope, second, TARGET, 0, 0),
            ("probe-off", True, False, target_scope, first, TARGET, 0, 0),
            ("empty-scope", True, True, [], first, TARGET, 0, 0),
            ("selected-peer", True, True, peer_scope, first, PEER, 0, 1),
            ("selected-peer-restart", True, True, peer_scope, first, PEER, 0, 1),
        ]
        previous_peer = None
        for label, master, enabled, selected, user, package, target_count, peer_count in matrix:
            self.configure(master, enabled, selected)
            item = self.observe(label, user, package, {TARGET: target_count, PEER: peer_count})
            if label == "selected-peer":
                previous_peer = item
            elif label == "selected-peer-restart":
                self.check("peer 再次冷启动 PID 和 SESSION generation 均新鲜",
                           item["pids"][PEER] != previous_peer["pids"][PEER]
                           and item["sessions"][PEER]["generation"] != previous_peer["sessions"][PEER]["generation"],
                           {"before": previous_peer["pids"], "after": item["pids"]})

    def restore(self) -> None:
        failures = []
        if self.module_dirty and self.original is not None:
            original_probe = self.original["modules"][0]
            operations = [
                ("safetyMasterOff", "set-module-master", self.args.users[0], {"enabled": False}),
                ("probeScopes", "set-module-scope", self.restore_user, {"scopes": original_probe["scopes"]}),
                ("probeEnabled", "set-module-enabled", self.args.users[0], {"enabled": original_probe["enabled"]}),
                ("masterEnabled", "set-module-master", self.args.users[0], {"enabled": self.original["masterEnabled"]}),
            ]
            for name, op, user, values in operations:
                try:
                    state = self.module_state(op, user=user, **values)
                    actual = state["masterEnabled"] if op == "set-module-master" else state["modules"][0][
                        "scopes" if op == "set-module-scope" else "enabled"]
                    wanted = values["scopes"] if op == "set-module-scope" else values["enabled"]
                    matched = sorted(actual) == sorted(wanted) if op == "set-module-scope" else actual == wanted
                    self.check(f"恢复 {name} 读回", matched, {"expected": wanted, "actual": actual})
                    self.result["restoration"][name] = {"status": "restored", "observed": actual}
                except Exception as error:
                    failures.append({"item": name, "error": str(error), "expected": values})
                    self.result["restoration"][name] = {"status": "failed", "error": str(error)}
                self.save()
            try:
                final = self.module_state()
                self.check("最终完整模块配置恢复", final == self.original, {"expected": self.original, "actual": final})
                self.result["restoration"]["finalModuleState"] = final
            except Exception as error:
                failures.append({"item": "finalModuleState", "error": str(error)})
        if self.safe_users:
            # 即使模块恢复的某一步失败，也分别尝试停止每个测试包，不吞异常。
            for user in self.args.users:
                for package in PACKAGES:
                    name = f"stop:{user}:{package}"
                    try:
                        self.d1("stop", user, package)
                        self.result["restoration"][name] = {"status": "stopped"}
                    except Exception as error:
                        failures.append({"item": name, "error": str(error)})
                        self.result["restoration"][name] = {"status": "failed", "error": str(error)}
                    self.save()
        self.result["restoration"]["failures"] = failures
        self.save()
        if failures:
            raise RegressionError("恢复/停止失败，未恢复或未确认项：" + json.dumps(failures, ensure_ascii=False))

    def run(self) -> int:
        try:
            self.preflight()
            if self.args.mode == "fixture":
                self.fixtures()
            else:
                self.modules()
        except (Exception, KeyboardInterrupt) as error:
            self.result["errors"].append({"phase": "execution", "type": type(error).__name__, "message": str(error)})
        finally:
            try:
                self.restore()
            except (Exception, KeyboardInterrupt) as error:
                self.result["errors"].append({"phase": "restoration", "type": type(error).__name__, "message": str(error)})
            self.result["status"] = "failed" if self.result["errors"] else "passed"
            for item in self.result["rounds"]:
                if item["status"] == "running":
                    item["status"] = "failed"
            self.save()
        print(f"验收{ '通过' if self.result['status'] == 'passed' else '失败' }：{self.out / 'result.json'}")
        for error in self.result["errors"]:
            print(f"{error['phase']}：{error['message']}", file=sys.stderr)
        return 0 if self.result["status"] == "passed" else 1


def main() -> int:
    args = arguments()
    try:
        return Runner(args).run()
    except Exception as error:
        # 初始化/结果介质故障不冒充完整验收；已有文件和命令证据保留。
        print(f"无法完成验收或保存结果：{error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
