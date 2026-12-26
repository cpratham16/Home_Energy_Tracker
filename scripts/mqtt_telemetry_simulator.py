#!/usr/bin/env python3
"""Publish synthetic household energy telemetry to Mosquitto.

This script is a software test publisher. It does not read a real meter, test
sensor accuracy, or validate electrical safety. It is intended to verify the
MQTT -> Ingestion Service -> Kafka -> Usage Service -> InfluxDB software path.

See docs/MQTT.md for provisioning and usage.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import math
import os
import random
import signal
import sys
import time
import threading
import uuid
from typing import Any

try:
    import paho.mqtt.client as mqtt
except ImportError as exc:  # pragma: no cover - environment setup message
    raise SystemExit(
        'Missing dependency. Install with: python -m pip install "paho-mqtt==2.1.0"'
    ) from exc


def utc_timestamp() -> str:
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Publish synthetic energy telemetry over MQTT")
    parser.add_argument("--host", default="localhost", help="MQTT broker host (default: localhost)")
    parser.add_argument("--port", type=int, default=1883, help="MQTT broker port (default: 1883)")
    parser.add_argument("--home-key", required=True, help="Registered household key used in the MQTT topic")
    parser.add_argument("--device-key", required=True, help="Registered device key used in the MQTT topic")
    parser.add_argument("--count", type=int, default=20, help="Number of telemetry messages; 0 means until Ctrl+C")
    parser.add_argument("--interval", type=float, default=5.0, help="Seconds between messages (minimum 1 second)")
    parser.add_argument("--initial-energy-wh", type=float, default=12000.0, help="Synthetic cumulative meter baseline in Wh")
    parser.add_argument("--seed", type=int, default=42, help="Random seed for reproducible synthetic values")
    parser.add_argument("--client-id", default=None, help="MQTT client ID; generated when omitted")
    return parser


def synthetic_power_w(sample_index: int, rng: random.Random) -> float:
    """Create a repeatable base load with a periodic simulated appliance load."""
    base_load = 75.0
    appliance_load = 650.0 if 4 <= sample_index % 16 <= 9 else 0.0
    small_variation = rng.uniform(-8.0, 8.0)
    return max(15.0, base_load + appliance_load + small_variation)


def publish_and_wait(client: mqtt.Client, topic: str, payload: dict[str, Any], qos: int, retain: bool = False) -> None:
    result = client.publish(topic, json.dumps(payload, separators=(",", ":")), qos=qos, retain=retain)
    if result.rc != mqtt.MQTT_ERR_SUCCESS:
        raise RuntimeError(f"MQTT publish failed immediately with code {result.rc} for topic {topic}")
    result.wait_for_publish(timeout=10)
    if not result.is_published():
        raise TimeoutError(f"Timed out waiting for MQTT publish acknowledgement for {topic}")


def main() -> int:
    args = build_parser().parse_args()
    if args.count < 0:
        raise SystemExit("--count must be 0 or a positive integer")
    if args.interval < 1.0:
        raise SystemExit("--interval must be at least 1 second to keep simulator behaviour bounded")
    if args.initial_energy_wh < 0:
        raise SystemExit("--initial-energy-wh cannot be negative")

    home_key = str(uuid.UUID(args.home_key))
    device_key = str(uuid.UUID(args.device_key))
    if not os.getenv("MQTT_PASSWORD"):
        raise SystemExit("Set MQTT_PASSWORD to the provisioned device password")

    telemetry_topic = f"homes/{home_key}/devices/{device_key}/telemetry"
    availability_topic = f"homes/{home_key}/devices/{device_key}/availability"
    client_id = args.client_id or f"het-simulator-{device_key}-{uuid.uuid4().hex[:8]}"
    rng = random.Random(args.seed)

    client = mqtt.Client(
        callback_api_version=mqtt.CallbackAPIVersion.VERSION2,
        client_id=client_id,
        protocol=mqtt.MQTTv5,
    )
    client.username_pw_set(device_key, os.environ["MQTT_PASSWORD"])
    client.reconnect_delay_set(min_delay=1, max_delay=8)
    client.max_queued_messages_set(16)
    connected = threading.Event()
    failed = threading.Event()

    def on_connect(client, userdata, flags, reason, properties):
        if reason.is_failure:
            failed.set()
        else:
            client.publish(availability_topic, json.dumps({"status": "online", "updatedAt": utc_timestamp()}),
                           qos=1, retain=True)
        connected.set()

    def on_publish(client, userdata, mid, reason, properties):
        if reason.is_failure:
            failed.set()

    client.on_connect = on_connect
    client.on_publish = on_publish
    client.on_disconnect = lambda *_: connected.clear()
    client.will_set(
        availability_topic,
        payload=json.dumps({"status": "offline", "reason": "unexpected_disconnect"}),
        qos=1,
        retain=True,
    )

    stopped = False

    def stop_handler(_signum: int, _frame: Any) -> None:
        nonlocal stopped
        stopped = True

    signal.signal(signal.SIGINT, stop_handler)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, stop_handler)

    try:
        print(f"Connecting to MQTT broker {args.host}:{args.port} as {client_id}")
        client.connect(args.host, args.port, keepalive=15)
        client.loop_start()
        if not connected.wait(10) or failed.is_set():
            raise RuntimeError("MQTT connection refused or timed out")
        print(f"Publishing synthetic telemetry to {telemetry_topic}")

        cumulative_wh = args.initial_energy_wh
        previous_power_w: float | None = None
        published = 0

        while not stopped and (args.count == 0 or published < args.count):
            if not connected.wait(30) or failed.is_set():
                raise RuntimeError("MQTT unavailable or publish denied")
            power_w = synthetic_power_w(published, rng)
            voltage_v = rng.uniform(228.0, 236.0)
            power_factor = rng.uniform(0.90, 0.99)
            current_a = power_w / (voltage_v * power_factor)

            if previous_power_w is not None:
                average_power_w = (previous_power_w + power_w) / 2.0
                cumulative_wh += average_power_w * args.interval / 3600.0

            # The sinusoid adds mild repeatable variation to the base voltage profile.
            frequency_hz = 50.0 + 0.03 * math.sin(published / 5.0)
            payload = {
                "schemaVersion": 1,
                "eventId": str(uuid.uuid4()),
                "measuredAt": utc_timestamp(),
                "powerW": round(power_w, 3),
                "energyWhTotal": round(cumulative_wh, 4),
                "voltageV": round(voltage_v, 2),
                "currentA": round(current_a, 4),
                "frequencyHz": round(frequency_hz, 3),
                "powerFactor": round(power_factor, 3),
                "rssiDbm": rng.randint(-72, -48),
                "firmwareVersion": "simulator-1.0"
            }
            publish_and_wait(client, telemetry_topic, payload, 1)
            if failed.is_set():
                raise RuntimeError("MQTT publish denied")
            published += 1
            previous_power_w = power_w
            print(
                f"[{published}] id={payload['eventId']} power={payload['powerW']} W, "
                f"energy_total={payload['energyWhTotal']} Wh, "
                f"voltage={payload['voltageV']} V"
            )

            if args.count == 0 or published < args.count:
                deadline = time.monotonic() + args.interval
                while not stopped and time.monotonic() < deadline:
                    time.sleep(min(0.2, max(0.0, deadline - time.monotonic())))

        publish_and_wait(
            client,
            availability_topic,
            {"status": "offline", "updatedAt": utc_timestamp(), "reason": "simulator_stopped"},
            1,
            retain=True,
        )
        print(f"Finished. Published {published} synthetic telemetry messages.")
        return 0
    except (OSError, RuntimeError, TimeoutError) as exc:
        print(f"Simulator error: {exc}", file=sys.stderr)
        return 1
    finally:
        try:
            client.disconnect()
            client.loop_stop()
        except Exception:
            pass


if __name__ == "__main__":
    raise SystemExit(main())
