"""GPS 시뮬레이터 (docs/w7-api-contract.md §6).

운반자 계정으로 로그인해 그날 CONFIRMED 배차의 경로(차고 → 정지점 → 처리시설)를 따라 차량을 움직이며 POST /api/tracking/batch 로 보낸다.
표준 라이브러리만 쓴다.

    python data-pipeline/scripts/gps_simulator.py --vehicles 10 --duration 60
    # 문제 주입: 중복 10% · 순서 역전 10% · 지연 5%, 15초 뒤 브로커를 30초 멈춤
    python data-pipeline/scripts/gps_simulator.py --vehicles 100 --batch 3 --duplicate 0.1 --reorder 0.1 --delay 0.05 --broker-outage 15:30

    --interval   점 하나를 찍는 간격(초). --batch N 이면 N 점을 모아 한 번에 보낸다
    --duplicate  이미 보낸 점을 다음 요청에 또 넣는다
    --reorder    점 하나를 붙잡았다가 다음 요청 뒤에 보낸다 (새 점보다 늦게 도착)
    --delay      점을 --delay-seconds 만큼 붙잡았다가 보낸다
    --osrm       OSRM 주소를 주면 직선 대신 도로 경로를 따라간다
    --broker-outage 시작:길이(초)  그동안 Kafka 컨테이너를 멈춘다 (docker stop / start)
실패(503 · 연결 끊김)한 점은 버리지 않고 다음 요청에 함께 다시 보낸다 (실제 단말의 동작).
"""
import argparse
import csv
import http.client
import json
import math
import random
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from datetime import date, datetime, timedelta, timezone

SEOUL = timezone(timedelta(hours=9))
MAX_BATCH = 100


def request(url, path, token=None, body=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body).encode("utf-8")
    with urllib.request.urlopen(urllib.request.Request(url + path, data=data, headers=headers), timeout=30) as r:
        return json.load(r)


def km(a, b):
    """짧은 거리라 평면 근사로 충분하다."""
    return math.hypot((b[0] - a[0]) * 111.195, (b[1] - a[1]) * 111.195 * math.cos(math.radians(a[0])))


def heading(a, b):
    return round(math.degrees(math.atan2((b[1] - a[1]) * math.cos(math.radians(a[0])), b[0] - a[0])) % 360, 1)


def route_of(dispatch, osrm):
    points = [dispatch["vehicle"]["depot"]] + dispatch["stops"] + [dispatch["processor"]]
    path = [(p["lat"], p["lng"]) for p in points if p.get("lat") is not None and p.get("lng") is not None]
    if osrm and len(path) > 1:
        coords = ";".join(f"{lng},{lat}" for lat, lng in path)
        geometry = request(osrm, f"/route/v1/driving/{coords}?overview=full&geometries=geojson")["routes"][0]["geometry"]
        path = [(lat, lng) for lng, lat in geometry["coordinates"]]
    return path


class Vehicle(threading.Thread):
    def __init__(self, dispatch, args, token, offset, start, stats):
        super().__init__(daemon=True)
        self.id = dispatch["vehicle"]["id"]
        self.path = route_of(dispatch, args.osrm)
        self.args, self.token, self.offset, self.begin, self.stats = args, token, offset, start, stats
        self.rng = random.Random(args.seed * 100003 + self.id)
        self.speed = self.rng.uniform(25, 60)
        self.travelled = self.rng.uniform(0, 5)
        self.outgoing, self.held = [], []  # 보낼 점, (보낼 수 있는 시각, 점)
        self.connection = None

    def position(self):
        """경로 위의 지금 위치. 끝에 닿으면 처음부터 다시 돈다."""
        total = sum(km(a, b) for a, b in zip(self.path, self.path[1:]))
        if total == 0:
            return self.path[0], 0.0
        left = self.travelled % total
        for a, b in zip(self.path, self.path[1:]):
            step = km(a, b)
            if step and left <= step:
                t = left / step
                return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t), heading(a, b)
            left -= step
        return self.path[-1], 0.0

    def measure(self, at):
        """at = 찍기로 한 시각(monotonic). 전송이 막혀 밀린 점을 몰아서 만들 때 지금 시각을 쓰면 여러 점의 recordedAt 이 같아진다."""
        (lat, lng), direction = self.position()
        noise = self.args.noise / 111_195
        now = datetime.now(SEOUL) + timedelta(seconds=min(0.0, at - time.monotonic()))
        self.travelled += self.speed * self.args.interval / 3600
        return {"recordedAt": now.isoformat(timespec="milliseconds"), "lat": round(lat + self.rng.gauss(0, noise), 7),
                "lng": round(lng + self.rng.gauss(0, noise), 7), "speedKmh": round(max(0, self.speed + self.rng.gauss(0, 3)), 1),
                "heading": direction}

    def run(self):
        ticks = int(self.args.duration / self.args.interval)
        for i in range(ticks):
            at = self.begin + self.offset + i * self.args.interval
            time.sleep(max(0.0, at - time.monotonic()))
            point = self.measure(at)
            dice = self.rng.random()
            if dice < self.args.reorder:
                self.held.append((0, point))  # 다음 요청이 나간 바로 뒤에
            elif dice < self.args.reorder + self.args.delay:
                self.held.append((time.monotonic() + self.args.delay_seconds, point))
            else:
                self.outgoing.append(point)
            if (i + 1) % self.args.batch == 0:
                self.flush()
                ready = [p for at, p in self.held if at <= time.monotonic()]
                self.held = [(at, p) for at, p in self.held if at > time.monotonic()]
                self.outgoing += ready
                if ready and not self.outgoing_failed:
                    self.flush()
        self.outgoing += [p for _, p in self.held]
        deadline = time.monotonic() + 60
        while self.outgoing and time.monotonic() < deadline:
            if not self.flush():
                time.sleep(1)
        self.stats.unsent(len(self.outgoing))

    outgoing_failed = False

    def flush(self):
        """보낼 점을 최대 100개씩 보낸다. 실패하면 그대로 남겨 두고 False."""
        while self.outgoing:
            chunk, seen = [], set()
            rest = []
            for p in self.outgoing:  # 한 요청 안의 같은 시각은 서버가 거절하므로 나눠 보낸다
                if len(chunk) < MAX_BATCH and p["recordedAt"] not in seen:
                    seen.add(p["recordedAt"])
                    chunk.append(p)
                else:
                    rest.append(p)
            status, body, ms = self.post({"vehicleId": self.id, "points": chunk})
            self.stats.add(self.id, status, ms, chunk if status == 202 else [], body)
            self.outgoing_failed = status != 202
            if status != 202:
                return False
            self.outgoing = rest
            again = [p for p in chunk if self.rng.random() < self.args.duplicate]
            if again:
                self.stats.duplicated(len(again))
                self.held += [(0, p) for p in again]
        return True

    def post(self, body):
        started = time.perf_counter()
        try:
            if self.connection is None:
                self.connection = http.client.HTTPConnection(urllib.parse.urlparse(self.args.url).netloc, timeout=30)
            self.connection.request("POST", "/api/tracking/batch", json.dumps(body),
                                    {"Content-Type": "application/json", "Authorization": "Bearer " + self.token})
            response = self.connection.getresponse()
            text = response.read()
            return response.status, json.loads(text or "{}"), (time.perf_counter() - started) * 1000
        except (OSError, http.client.HTTPException):
            self.connection = None
            return 0, {}, (time.perf_counter() - started) * 1000


class Stats:
    def __init__(self):
        self.lock = threading.Lock()
        self.requests, self.accepted, self.rejected, self.duplicates, self.left = [], [], 0, 0, 0

    def add(self, vehicle, status, ms, points, body):
        with self.lock:
            self.requests.append((time.time(), vehicle, status, ms))
            rejected = {r["index"] for r in body.get("rejected", [])} if status == 202 else set()
            self.rejected += len(rejected)
            self.accepted += [(vehicle, p["recordedAt"]) for i, p in enumerate(points) if i not in rejected]

    def duplicated(self, n):
        with self.lock:
            self.duplicates += n

    def unsent(self, n):
        with self.lock:
            self.left += n


def percentile(values, p):
    values = sorted(values)
    return round(values[max(0, math.ceil(len(values) * p) - 1)], 1) if values else None


def outage(spec, container, begin):
    start, length = (float(v) for v in spec.split(":"))
    time.sleep(max(0.0, begin + start - time.monotonic()))
    subprocess.run(["docker", "stop", "-t", "5", container], check=True, capture_output=True)
    stopped = time.time()
    time.sleep(length)
    subprocess.run(["docker", "start", container], check=True, capture_output=True)
    return stopped, time.time()


def main():
    p = argparse.ArgumentParser(description="GPS 시뮬레이터")
    p.add_argument("--url", default="http://localhost:8080")
    p.add_argument("--email", default="transporter@recycle.com")
    p.add_argument("--password", default="1234")
    p.add_argument("--date", default=date.today().isoformat())
    p.add_argument("--vehicles", type=int, default=10)
    p.add_argument("--interval", type=float, default=5.0)
    p.add_argument("--batch", type=int, default=1)
    p.add_argument("--duration", type=float, default=60)
    p.add_argument("--noise", type=float, default=5.0, help="GPS 오차 표준편차(m)")
    for name in ("duplicate", "reorder", "delay"):
        p.add_argument("--" + name, type=float, default=0.0, help="비율 0 ~ 1")
    p.add_argument("--delay-seconds", type=float, default=15.0)
    p.add_argument("--osrm", help="예: http://localhost:5000")
    p.add_argument("--broker-outage", metavar="시작:길이")
    p.add_argument("--broker-container", default="recycle-kafka")
    p.add_argument("--seed", type=int, default=1)
    p.add_argument("--log", help="요청 기록 CSV (at,vehicleId,status,ms), 받아들여진 점은 같은 이름의 .points.csv")
    args = p.parse_args()

    token = request(args.url, "/api/auth/login", body={"email": args.email, "password": args.password})["accessToken"]
    dispatches = [d for d in request(args.url, "/api/dispatches?date=" + args.date, token) if d["status"] == "CONFIRMED"]
    if len(dispatches) < args.vehicles:
        sys.exit(f"{args.date} 의 CONFIRMED 배차가 {len(dispatches)}건뿐입니다 (차량 {args.vehicles}대 필요).")

    stats, begin = Stats(), time.monotonic() + 0.5
    threads = [Vehicle(d, args, token, i * args.interval / args.vehicles, begin, stats) for i, d in enumerate(dispatches[:args.vehicles])]
    for t in threads:  # 차량마다 출발 시각을 간격 안에 고르게 흩는다
        t.start()
    window = outage(args.broker_outage, args.broker_container, begin) if args.broker_outage else None
    for t in threads:
        t.join()

    if args.log:
        with open(args.log, "w", encoding="utf-8", newline="") as f:
            csv.writer(f).writerows([("at", "vehicleId", "status", "ms")] + [(f"{a:.3f}", v, s, f"{ms:.2f}") for a, v, s, ms in stats.requests])
        with open(args.log + ".points.csv", "w", encoding="utf-8", newline="") as f:
            csv.writer(f).writerows([("vehicleId", "recordedAt")] + stats.accepted)
    ok = [r[3] for r in stats.requests if r[2] == 202]
    by_status = {}
    for r in stats.requests:
        by_status[str(r[2])] = by_status.get(str(r[2]), 0) + 1
    print(json.dumps({"vehicles": args.vehicles, "requests": len(stats.requests), "status": by_status, "acceptedPoints": len(stats.accepted),
                      "uniquePoints": len(set(stats.accepted)), "rejectedPoints": stats.rejected, "injectedDuplicates": stats.duplicates,
                      "unsentPoints": stats.left, "p50": percentile(ok, .5), "p95": percentile(ok, .95), "p99": percentile(ok, .99),
                      "max": percentile(ok, 1), "outage": window}))


if __name__ == "__main__":
    main()
