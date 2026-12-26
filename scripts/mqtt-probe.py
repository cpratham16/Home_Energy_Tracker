"""Broker and QoS checks run only against the disposable integration stack."""
import datetime as dt
import json
import os
import queue
import sys
import uuid

import paho.mqtt.client as mqtt

home, key, other_home, other_key = sys.argv[1:]
password = os.environ["MQTT_PASSWORD"]
topic = f"homes/{home}/devices/{key}/telemetry"


def connect(secret, expected):
    result = queue.Queue()
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, protocol=mqtt.MQTTv5)
    client.username_pw_set(key, secret)
    client.on_connect = lambda c, u, flags, reason, props: result.put(reason.value)
    client.connect("127.0.0.1", 1883)
    client.loop_start()
    code = result.get(timeout=8)
    if code != expected:
        raise RuntimeError(f"Unexpected CONNACK {code}")
    return client


bad = connect("invalid", 135)
bad.disconnect()
bad.loop_stop()
client = connect(password, 0)
acks = queue.Queue()
client.on_publish = lambda c, u, mid, reason, props: acks.put((mid, reason.value))


def publish(payload, target=topic, expected=0):
    data = payload if isinstance(payload, str) else json.dumps(payload)
    info = client.publish(target, data, qos=1)
    mid, code = acks.get(timeout=8)
    if mid != info.mid or code != expected:
        raise RuntimeError(f"Unexpected PUBACK {code} for packet {mid}, expected {expected}")


def reading(index, total):
    instant = dt.datetime.now(dt.timezone.utc) - dt.timedelta(seconds=8-index)
    return dict(schemaVersion=1, eventId=str(uuid.uuid4()), powerW=900,
                measuredAt=instant.isoformat(timespec="milliseconds").replace("+00:00", "Z"),
                energyWhTotal=total)


publish(reading(0, 500), topic.replace(key, other_key), 135)
publish(reading(0, 500), topic.replace(home, other_home), 135)
publish("{bad json")
publish(dict(reading(0, 500), deviceKey=key))
publish(dict(reading(0, 500), powerW=1201))
samples = [reading(i, total) for i, total in enumerate([1000, 1010, 1025])]
for sample in samples + [samples[1]]:
    publish(sample)
client.disconnect()
client.loop_stop()
print(json.dumps([r["eventId"] for r in samples]))
