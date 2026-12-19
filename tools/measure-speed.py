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
SETTLE_S = 300  # how long to wait for the computer and the device to calm down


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


def device() -> str:
    """The one device to measure on, so that adb and Gradle both use it."""
    if os.environ.get("ANDROID_SERIAL"):
        return os.environ["ANDROID_SERIAL"]
    found = subprocess.run(["adb", "get-serialno"], capture_output=True, text=True)
    if found.returncode != 0:
        sys.exit("Connect one device, or name it in ANDROID_SERIAL")
    return found.stdout.strip()


def busy(adb: list[str], timeout: float = 60) -> list[str]:
    """What has as much work as processors, by its 1-minute load average: a device that busy can miss the benchmark's 4 s for a picture."""
    found = []
    if os.getloadavg()[0] >= os.cpu_count():
        found.append("this computer")
    load = subprocess.run([*adb, "shell", "cat /proc/loadavg && nproc"], capture_output=True, text=True, check=True, timeout=timeout).stdout.split()
    if float(load[0]) >= int(load[-1]):
        found.append("the device")
    return found


def settle(adb: list[str]) -> None:
    deadline = time.monotonic() + SETTLE_S
    try:
        if found := busy(adb):
            print(f"Waiting up to {SETTLE_S // 60} minutes for {' and '.join(found)} to be less busy", file=sys.stderr)
        while found and deadline - time.monotonic() > 15:
            time.sleep(15)
            found = busy(adb, timeout=min(60, deadline - time.monotonic()))
    except subprocess.TimeoutExpired as late:
        # Out of time to wait: found still says what was busy last.
        if late.timeout == 60:
            sys.exit("The device didn't say how busy it is within a minute: is adb still connected?")
    if found:
        print(f"Measuring anyway, though {' and '.join(found)} stayed busy: expect noisy numbers, or none", file=sys.stderr)


def main() -> None:
    serial = device()
    adb = ["adb", "-s", serial]
    rule = f"tcp:{DEVICE_PORT}"
    listed = subprocess.run([*adb, "reverse", "--list"], capture_output=True, text=True, check=True).stdout.split()
    if rule in listed:
        sys.exit(f"Something else already uses {rule} on the device: see adb reverse --list")
    gradle = {"cwd": ROOT, "env": {**os.environ, "ANDROID_SERIAL": serial}}
    # Built first, so that the build is over before settle() judges how busy this computer is.
    if subprocess.run(["./gradlew", ":androidApp:packageBenchmark", ":benchmark:packageBenchmark"], **gradle).returncode != 0:
        sys.exit("Nothing measured: Gradle says why above")
    # Before the fake camera starts and the port is taken, so neither is held while it waits.
    settle(adb)
    rtsp = free_port()
    camera = subprocess.Popen(
        # Only RTSP, and only on this computer: adb reverse is the one way in.
        [sys.executable, os.path.join(ROOT, "tools/fake-camera/fake_camera.py"), "--bind", "127.0.0.1", "--port", "0", "--rtsp-port", str(rtsp)],
        stdout=subprocess.DEVNULL,
    )
    reversed_port = False
    try:
        # RTSP opens once its streams are drawn, so the camera doesn't still work while Vigil is measured.
        wait_for(rtsp, camera)
        # Over adb, so that Wi-Fi isn't measured too.
        subprocess.run([*adb, "reverse", "--no-rebind", rule, f"tcp:{rtsp}"], check=True, stdout=subprocess.DEVNULL)
        reversed_port = True
        started = time.time()
        if subprocess.run(["./gradlew", ":benchmark:connectedBenchmarkAndroidTest"], **gradle).returncode != 0:
            sys.exit("Nothing measured: Gradle says why above")
    finally:
        camera.terminate()
        # Unchecked: it fails when the device is gone, which mustn't hide why.
        if reversed_port and subprocess.run([*adb, "reverse", "--remove", rule], stderr=subprocess.DEVNULL).returncode != 0:
            print(f"Couldn't remove adb reverse {rule} from {serial}", file=sys.stderr)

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
