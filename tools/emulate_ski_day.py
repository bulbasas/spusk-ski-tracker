"""Feeds a running Android emulator with a short ski day in real time: GPS, barometer, gyroscope.

    python tools/emulate_ski_day.py [console port, default 5554]

Start the recording in the app first. Each run is printed with the numbers the app should show.
"""
import math
import pathlib
import socket
import sys
import time

port = int(sys.argv[1]) if len(sys.argv) > 1 else 5554
console = socket.create_connection(("localhost", port))
console.settimeout(5)


def send(command):
    console.sendall((command + "\n").encode())


send("auth " + (pathlib.Path.home() / ".emulator_console_auth_token").read_text().strip())
time.sleep(0.5)
# the phone stands upright in a pocket: gravity along Y, so a turn is a rotation around Y
send("sensor set acceleration 0:9.81:0")

lat, alt = 46.5, 1500.0
clock = time.time()


def step(speed, climb, yaw=lambda f: 0.0):
    """One second: one GPS fix, 20 gyroscope values."""
    global lat, alt, clock
    lat += speed / 111_195
    alt += climb
    pressure = 1013.25 * (1 - alt / 44330) ** 5.255
    send(f"sensor set pressure {pressure:.3f}")
    send(f"geo fix 11.8 {lat:.7f} {alt:.1f} 10 {speed * 1.943844:.3f}")
    for i in range(20):
        send(f"sensor set gyroscope 0:{yaw(i / 20):.4f}:0")
        clock += 0.05
        time.sleep(max(0.0, clock - time.time()))
    console.recv(65536)


def stand(seconds):
    for _ in range(seconds):
        step(0, 0)


def lift(seconds, climb=3.0):
    for _ in range(seconds):
        step(5, climb)


def run(seconds, vertical, slow, fast, turns, swing=45):
    w = math.pi * turns / seconds
    speeds = [slow + (fast - slow) * math.sin(math.pi * s / seconds) for s in range(seconds)]
    print(f"run: avg {sum(speeds) / seconds * 3.6:.1f} km/h, max {max(speeds) * 3.6:.1f} km/h, "
          f"{vertical} m, {sum(speeds):.0f} m, {turns} turns", flush=True)
    for s, speed in enumerate(speeds):
        step(speed, -vertical / seconds, lambda f: math.radians(swing) * -w * math.sin(w * (s + f)))


stand(10)
lift(40)
stand(5)
run(45, 120, 6, 16, 14)
stand(8)
lift(40)
stand(5)
run(30, 115, 10, 25, 6)
stand(8)
lift(20)
print("done", flush=True)
