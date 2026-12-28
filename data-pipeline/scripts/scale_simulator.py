"""계근기 시뮬레이터 (docs/mqtt-api-contract.md §0, §6).

트럭 목록을 읽어 scale/{processorId}/{scaleId}/reading 으로 QoS 1 발행하면서 현장의 문제를 섞는다.

    pip install -r data-pipeline/requirements.txt
    # 트럭 한 대
    python data-pipeline/scripts/scale_simulator.py --processor 30 --scale 7 --plate 12가3456 --gross 15200 --tare 14000 \\
        --measured-at 2027-05-03T10:35:00+09:00
    # 여러 대 + 문제 주입 (CSV 머리글: processorId,scaleId,plate,grossKg,tareKg,measuredAt)
    python data-pipeline/scripts/scale_simulator.py --plan trucks.csv --rate 50 --duplicate 0.1 --late 0.05 --delayed 0.05 --broken 0.03 --invalid 0.03

주입하는 문제 (비율은 트럭 수 기준, 정상 메시지는 빠지지 않고 추가로 보낸다):
    --duplicate  같은 messageId 를 한 번 더 (QoS 1 재전송)
    --late       이미 단 트럭을 다시 단 옛 측정값이 새 messageId 로 뒤늦게 도착 (순서 역전)
    --delayed    정상 메시지를 맨 끝까지 붙잡았다가 보냄 (지연)
    --broken     깨진 JSON
    --invalid    빈 차가 더 무거운 값 (tareKg > grossKg)
앱이 꺼진 구간은 시뮬레이터를 돌리는 동안 앱을 껐다 켜면 된다 (./gradlew mqttExperiment 가 자동으로 한다).
"""
import argparse
import csv
import json
import random
import sys
import time
import uuid
from datetime import datetime, timedelta

import paho.mqtt.client as mqtt

PLAN_FIELDS = ("processorId", "scaleId", "plate", "grossKg", "tareKg", "measuredAt")


def body(truck, message_id, **changes):
    values = {
        "messageId": message_id, "scaleId": int(truck["scaleId"]), "plate": truck["plate"],
        "grossKg": float(truck["grossKg"]), "tareKg": float(truck["tareKg"]), "measuredAt": truck["measuredAt"],
    }
    values.update(changes)
    return json.dumps(values, ensure_ascii=False)


def build_messages(trucks, args, rng):
    """보낼 순서대로 (kind, messageId, truck, payload) 목록. 같은 트럭의 추가 메시지는 항상 정상 메시지보다 뒤에 온다."""
    slots = []  # (순서 값, kind, messageId, truck, payload)
    end = len(trucks)
    for i, truck in enumerate(trucks):
        message_id = str(uuid.uuid4())
        delayed = rng.random() < args.delayed
        at = end + rng.random() if delayed else i
        payload = body(truck, message_id)
        slots.append((at, "delayed" if delayed else "normal", message_id, truck, payload))
        if rng.random() < args.duplicate:
            slots.append((at + 0.5 + rng.random() * 20, "duplicate", message_id, truck, payload))
        if rng.random() < args.late:
            earlier = (datetime.fromisoformat(truck["measuredAt"]) - timedelta(minutes=1)).isoformat()
            late_id = str(uuid.uuid4())
            slots.append((at + 0.5 + rng.random() * 20, "late", late_id, truck, body(truck, late_id, measuredAt=earlier)))
        if rng.random() < args.broken:
            broken_id = str(uuid.uuid4())
            slots.append((i + rng.random(), "broken", broken_id, truck, body(truck, broken_id)[:-10]))
        if rng.random() < args.invalid:
            invalid_id = str(uuid.uuid4())
            slots.append((i + rng.random(), "invalid", invalid_id, truck,
                          body(truck, invalid_id, grossKg=float(truck["tareKg"]), tareKg=float(truck["grossKg"]))))
    slots.sort(key=lambda s: s[0])
    return [s[1:] for s in slots]


def read_trucks(args):
    if args.plan:
        with open(args.plan, encoding="utf-8", newline="") as f:
            return list(csv.DictReader(f))
    values = (args.processor, args.scale, args.plate, args.gross, args.tare, args.measured_at)
    if any(v is None for v in values):
        sys.exit("--plan 또는 --processor --scale --plate --gross --tare --measured-at 을 모두 주세요.")
    return [dict(zip(PLAN_FIELDS, values))]


def main():
    p = argparse.ArgumentParser(description="계근기 MQTT 시뮬레이터")
    p.add_argument("--host", default="localhost")
    p.add_argument("--port", type=int, default=1883)
    p.add_argument("--username")
    p.add_argument("--password")
    p.add_argument("--plan", help="트럭 목록 CSV")
    p.add_argument("--processor", type=int)
    p.add_argument("--scale", type=int)
    p.add_argument("--plate")
    p.add_argument("--gross", type=float)
    p.add_argument("--tare", type=float)
    p.add_argument("--measured-at")
    p.add_argument("--rate", type=float, default=10, help="초당 메시지 수")
    for name in ("duplicate", "late", "delayed", "broken", "invalid"):
        p.add_argument("--" + name, type=float, default=0.0, help="비율 0 ~ 1")
    p.add_argument("--seed", type=int, default=1, help="문제를 섞는 위치의 난수 씨앗 (messageId 는 매번 새로)")
    p.add_argument("--log", help="보낸 기록 CSV (kind,messageId,publishedAt)")
    args = p.parse_args()

    messages = build_messages(read_trucks(args), args, random.Random(args.seed))
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id="scale-simulator-" + uuid.uuid4().hex[:8])
    client.max_inflight_messages_set(100)
    if args.username:
        client.username_pw_set(args.username, args.password)
    client.connect(args.host, args.port)
    client.loop_start()

    counts, sent, waiting = {}, [], []
    start = time.monotonic()
    for i, (kind, message_id, truck, payload) in enumerate(messages):
        time.sleep(max(0.0, start + i / args.rate - time.monotonic()))
        published_at = time.time()
        waiting.append(client.publish(f"scale/{truck['processorId']}/{truck['scaleId']}/reading", payload.encode("utf-8"), qos=1))
        sent.append((kind, message_id, f"{published_at:.6f}"))
        counts[kind] = counts.get(kind, 0) + 1
    for info in waiting:
        info.wait_for_publish(timeout=30)
    unconfirmed = sum(not info.is_published() for info in waiting)
    client.disconnect()
    client.loop_stop()

    if args.log:
        with open(args.log, "w", encoding="utf-8", newline="") as f:
            writer = csv.writer(f)
            writer.writerow(("kind", "messageId", "publishedAt"))
            writer.writerows(sent)
    print(json.dumps({"sent": len(sent), "unconfirmed": unconfirmed, "seconds": round(time.monotonic() - start, 1), **counts}))
    if unconfirmed:
        sys.exit("브로커가 받았다고 확인하지 않은 메시지가 있습니다: %d건" % unconfirmed)


if __name__ == "__main__":
    main()
