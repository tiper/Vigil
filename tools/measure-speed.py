#!/usr/bin/env python3
"""Measures how long Vigil takes to start, and to show a camera after opening it.

    python3 tools/measure-speed.py

Needs ffmpeg, and one Android 10 or newer device or emulator: with more than one connected, name
it in ANDROID_SERIAL. benchmark/README.md says how to read the numbers.
"""
import glob
import json
import os
import socket
import statistics
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RESULTS = os.path.join(ROOT, "benchmark/build/outputs/connected_android_test_additional_output")
DEVICE_PORT = 8654  # where BenchmarkCamera says the camera is


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_for(port: int, camera: subprocess.Popen) -> None:
    while camera.poll() is None:
        try:
            socket.create_connection(("127.0.0.1", port), timeout=1).close()
            return
        except OSError:
            time.sleep(0.5)
    sys.exit("The fake camera didn't start")


def main() -> None:
    rtsp = free_port()
    camera = subprocess.Popen(
        [sys.executable, os.path.join(ROOT, "tools/fake-camera/fake_camera.py"), "--no-onvif", "--port", str(free_port()), "--rtsp-port", str(rtsp)],
        stdout=subprocess.DEVNULL,
    )
    try:
        wait_for(rtsp, camera)
        # Over adb, so that Wi-Fi isn't measured too.
        subprocess.run(["adb", "reverse", f"tcp:{DEVICE_PORT}", f"tcp:{rtsp}"], check=True, stdout=subprocess.DEVNULL)
        started = time.time()
        if subprocess.run(["./gradlew", ":benchmark:connectedBenchmarkAndroidTest"], cwd=ROOT).returncode != 0:
            sys.exit("Nothing measured: Gradle says why above")
    finally:
        camera.terminate()
        # Unchecked: it fails when the device is gone, which mustn't hide why.
        subprocess.run(["adb", "reverse", "--remove", f"tcp:{DEVICE_PORT}"], stderr=subprocess.DEVNULL)

    fresh = [path for path in glob.glob(f"{RESULTS}/**/*-benchmarkData.json", recursive=True) if os.path.getmtime(path) >= started]
    if not fresh:
        sys.exit("Gradle passed but left no results")
    for path in fresh:
        with open(path) as f:
            results = json.load(f)
        build = results["context"]["build"]
        print(f"\n{build['brand']} {build['model']}, Android API {build['version']['sdk']}\n")
        print(f"{'ms':<34}{'median':>8}{'middle half':>16}{'all':>16}{'runs':>6}")
        for benchmark in results["benchmarks"]:
            for metric, values in benchmark["metrics"].items():
                runs = values["runs"]
                low, middle, high = statistics.quantiles(runs, n=4, method="inclusive")
                print(f"{benchmark['name'] + ' ' + metric:<34}{middle:>8.0f}{f'{low:.0f}-{high:.0f}':>16}{f'{min(runs):.0f}-{max(runs):.0f}':>16}{len(runs):>6}")


if __name__ == "__main__":
    main()
