"""Run Lumi against test activities and Settings on a disposable emulator."""

import argparse
import io
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageChops, ImageStat


CAPTURE_APP = "com.capture.chaoxing"
CAPTURE_ACTIVITY = f"{CAPTURE_APP}/.MainActivity"
SERVICE = f"{CAPTURE_APP}/.CaptureService"
MOCK_APP = "com.chaoxing.mobile"
MOCK_ACTIVITY = f"{MOCK_APP}/.MockReviewActivity"
MOCK_TAG = "MockChaoxingReview"
READER_APP = "com.capture.testreader"
READER_ACTIVITY = f"{READER_APP}/.TestReaderActivity"
READER_TAG = "LumiTestReader"
MEDIA = "content://media/external/images/media"
ALBUM_PREFIX = "Pictures/学习通自测/批次-"
GENERIC_ALBUM = "Pictures/Lumi截图/通用截图/"
GENERIC_BATCH_PREFIX = GENERIC_ALBUM + "批次-"
ROW = re.compile(r"_id=(\d+), _display_name=([^,]+), relative_path=([^,]+), _size=(\d+)")
START_COLOR = (47, 98, 198)
STOP_COLOR = (133, 55, 64)
CALIBRATION_COLOR = (52, 68, 90)
CLOSE_COLOR = (73, 80, 96)
GENERIC_COLOR = (112, 72, 169)
MOCK_NEXT_COLOR = (64, 147, 235)
READER_NEXT_COLOR = (47, 140, 130)
READER_MARKERS = ((163, 62, 99), (133, 83, 136), (136, 88, 61))
PANEL_COLOR = (20, 35, 56)
TITLE_BACKDROP = (232, 241, 251)
ANSWER_BACKDROP = (239, 230, 249)
SPINNER_COLOR = (127, 152, 169)
CASES = ("fast", "loading-start", "delayed", "blank", "spinner-timeout",
         "no-answer", "answer-disappears", "title-transient", "switch",
         "no-flip", "jump", "retry", "last", "stop",
         "unknown", "unknown-once", "unknown-stable", "unknown-load", "ocr-bad", "ocr-unanchored")
READER_CASES = ("generic-auto", "generic-auto-switch")
EXTRA_CASES = ("ocr", "coordinate", "overlay-close", "generic") + READER_CASES
COUNTER_FALLBACK = {"unknown", "unknown-once", "unknown-stable", "unknown-load", "ocr-bad", "ocr-unanchored"}


class TestDevice:
    def __init__(self, adb: str, serial: str):
        if not serial.startswith("emulator-"):
            raise RuntimeError("Select a disposable emulator serial such as emulator-5554.")
        self.adb = [adb, "-s", serial]
        if self.run("shell", "getprop", "ro.kernel.qemu").strip() != "1":
            raise RuntimeError("ADB target is not reporting an emulator.")

    def run_bytes(self, *args, data=None, timeout=24, check=True):
        result = subprocess.run([*self.adb, *map(str, args)], input=data, capture_output=True, timeout=timeout)
        if check and result.returncode:
            raise RuntimeError(f"adb {args!r}: {result.stderr.decode('utf-8', 'replace')}")
        return result.stdout

    def run(self, *args, **kwargs):
        return self.run_bytes(*args, **kwargs).decode("utf-8", "replace")

    def screenshot(self):
        screenshot = self.run_bytes("exec-out", "screencap", "-p")
        with Image.open(io.BytesIO(screenshot)) as image:
            return image.convert("RGB")

    def overlay_region(self):
        image = self.screenshot()
        return image.crop((0, 0, int(image.width * 0.75), int(image.height * 0.56)))

    def find_button(self, label):
        panel_region = self.overlay_region()
        start = color_box(panel_region, START_COLOR)
        stop = color_box(panel_region, STOP_COLOR)
        if label == "停止":
            location = stop
        elif label == "关闭":
            location = color_box(panel_region, CLOSE_COLOR, tolerance=0)
        elif label == "截图":
            location = color_box(panel_region, GENERIC_COLOR, tolerance=0)
        elif label == "自动截图" and not stop:
            location = start
        elif label == "定位":
            location = color_box(panel_region, CALIBRATION_COLOR)
        elif label == "保存位置" and start and start[3] < panel_region.height * (0.23 / 0.56):
            location = start
        elif (label == "开始" and not stop) or (label in {"截当前题并继续", "截当前页并继续"} and stop):
            location = start
        else:
            location = None
        if location:
            left, top, right, bottom = location
            if right - left >= 14 and bottom - top >= 10:
                return (left + right) // 2, (top + bottom) // 2

    def tap(self, label):
        point = wait_for(lambda: self.find_button(label), f"button {label}", 30)
        self.run("shell", "input", "tap", *point)

    def assert_overlay_absent(self, seconds):
        def overlay_is_absent():
            panel = color_box(self.overlay_region(), PANEL_COLOR)
            return not panel or (panel[2] - panel[0]) * (panel[3] - panel[1]) < 40

        wait_for(overlay_is_absent, "floating panel to disappear", 3)

        def absent():
            assert overlay_is_absent(), "The floating panel reappeared while closed."
        assert_during(absent, seconds)

    def assert_overlay_idle(self, seconds):
        def idle():
            region = self.overlay_region()
            assert color_box(region, START_COLOR) and not color_box(region, STOP_COLOR), (
                "Reopening the floating panel must leave it ready for a new manual start.")

        assert_during(idle, seconds)

    def activity_nodes(self):
        path = "/sdcard/capture-app-test-window.xml"
        result = self.run("shell", "uiautomator", "dump", path, check=False, timeout=15)
        if "dumped to" not in result:
            return []
        try:
            xml = self.run_bytes("exec-out", "cat", path)
            return ET.fromstring(xml).iter("node")
        finally:
            self.run("shell", "rm", "-f", path)

    def reopen_overlay(self):
        def open_button():
            nodes = list(self.activity_nodes())
            if not any(node.attrib.get("text") == "悬浮窗已关闭" for node in nodes):
                return None
            for node in nodes:
                if node.attrib.get("text") != "开启悬浮窗" or node.attrib.get("enabled") != "true":
                    continue
                coordinates = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib["bounds"])
                if coordinates:
                    left, top, right, bottom = map(int, coordinates.groups())
                    return (left + right) // 2, (top + bottom) // 2

        point = wait_for(open_button, "off status and enabled in-app overlay button", 20)
        self.run("shell", "input", "tap", *point)

    def launch_settings(self):
        self.run("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS")

        def settings_focused():
            result = self.run("shell", "dumpsys", "window")
            return any("mCurrentFocus=" in line and "com.android.settings/" in line
                       for line in result.splitlines())

        wait_for(settings_focused, "Android Settings window", 10)

    def tap_activity_control(self, label):
        def find_enabled_control():
            for node in self.activity_nodes():
                if (node.get("package") == CAPTURE_APP and node.get("text") == label
                        and node.get("enabled") == "true" and node.get("clickable") == "true"):
                    return node_center(node)

        point = wait_for(find_enabled_control, f"in-app button {label}", 20)
        self.run("shell", "input", "tap", *point)

    def generic_toggle(self):
        def find_toggle():
            candidates = [
                node for node in self.activity_nodes()
                if node.get("package") == CAPTURE_APP and node.get("checkable") == "true"
                and node.get("enabled") == "true"
            ]
            for node in candidates:
                if "通用截图" in (node.get("text", ""), node.get("content-desc", "")):
                    return node
            return candidates[0] if len(candidates) == 1 else None

        # An XML node can be falsey when it has no children.
        return wait_for(lambda: (node,) if (node := find_toggle()) is not None else None,
                        "generic screenshot switch", 20)[0]

    def set_generic_enabled(self, enabled):
        node = self.generic_toggle()
        if (node.get("checked") == "true") != enabled:
            self.run("shell", "input", "tap", *node_center(node))
            wait_for(lambda: (self.generic_toggle().get("checked") == "true") == enabled,
                     "new generic screenshot switch state", 20)

    def count_editor(self):
        def find_editor():
            editors = [node for node in self.activity_nodes()
                       if node.get("package") == CAPTURE_APP and node.get("class") == "android.widget.EditText"]
            if editors:
                point = node_center(editors[0])
                text = editors[0].get("text", "")
                if point and text.isdigit():
                    return point, text

        return wait_for(find_editor, "batch-count editor", 20)

    def set_count(self, count):
        point, text = self.count_editor()
        if text == count:
            return
        self.run("shell", "input", "tap", *point)
        self.run("shell", "input", "keyevent", "KEYCODE_MOVE_END", *["KEYCODE_DEL"] * len(text))
        self.run("shell", "input", "text", count)
        self.run("shell", "input", "keyevent", "KEYCODE_BACK")
        wait_for(lambda: self.count_editor()[1] == count, f"batch count {count}", 10)
        self.tap_activity_control("保存设置")

    def capture_service_bound(self):
        services = self.run("shell", "dumpsys", "activity", "services", CAPTURE_APP)
        return "ServiceRecord" in services and SERVICE in services and "app=ProcessRecord" in services

    def overlay_closed(self):
        settings = self.run("shell", "run-as", CAPTURE_APP, "cat",
                            "shared_prefs/capture_preferences.xml", check=False)
        return 'name="overlay_enabled" value="false"' in settings

    def stop_batch(self):
        def stop_when_visible():
            if self.find_button("开始"):
                return True
            point = self.find_button("停止")
            if point:
                self.run("shell", "input", "tap", *point)
            return False

        wait_for(stop_when_visible, "stopped overlay", 10)

    def calibrate_next(self, next_color=MOCK_NEXT_COLOR, first_row=0.84):
        def mock_button_center():
            image = self.screenshot()
            bottom = int(image.height * first_row)
            button = color_box(image.crop((0, bottom, image.width, image.height)), next_color)
            if button:
                left, top, right, lower = button
                return (left + right) // 2, bottom + (top + lower) // 2

        target = wait_for(mock_button_center, "mock next button", 25)
        self.tap("定位")
        wait_for(lambda: self.find_button("保存位置"), "coordinate picker", 25)
        self.run("shell", "input", "tap", *target)
        self.tap("保存位置")

    def launch(self, scenario, question):
        self.run("shell", "am", "force-stop", MOCK_APP)
        status = self.run("shell", "am", "start", "-n", MOCK_ACTIVITY,
                          "--es", "scenario", scenario, "--ei", "question", question)
        if "Error" in status:
            raise RuntimeError(status)

    def launch_reader(self, slow_second_page=False):
        self.run("shell", "am", "force-stop", READER_APP)
        extra = ("--ez", "slow_second_page", "true") if slow_second_page else ()
        status = self.run("shell", "am", "start", "-W", "-n", READER_ACTIVITY, *extra)
        if "Error" in status:
            raise RuntimeError(status)

    def return_to_reader(self):
        status = self.run("shell", "am", "start", "-W", "--activity-reorder-to-front", "-n", READER_ACTIVITY)
        if "Error" in status:
            raise RuntimeError(status)

    def reader_events(self):
        lines = self.run("logcat", "-d", "-v", "raw", "-s", f"{READER_TAG}:I").splitlines()
        starts = [index for index, line in enumerate(lines) if line == "reader ready"]
        return lines[starts[-1] + 1:] if starts else []

    def events(self, scenario, question):
        lines = self.run("logcat", "-d", "-v", "raw", "-s", f"{MOCK_TAG}:I").splitlines()
        marker = f"ready scenario={scenario} question={question}"
        starts = [index for index, line in enumerate(lines) if line == marker]
        return lines[starts[-1] + 1:] if starts else []

    def media(self, prefix=ALBUM_PREFIX):
        output = self.run("shell", "content", "query", "--uri", MEDIA,
                          "--projection", "_id:_display_name:relative_path:_size")
        return {int(row_id): (name, relative, int(size)) for row_id, name, relative, size in ROW.findall(output)
                if relative.startswith(prefix)}


def node_center(node):
    location = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if location:
        left, top, right, bottom = map(int, location.groups())
        if right > left and bottom > top:
            return (left + right) // 2, (top + bottom) // 2


def wait_for(read, description, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = read()
        if value:
            return value
        time.sleep(0.35)
    raise AssertionError(f"Timed out waiting for {description}.")


def assert_during(check, seconds):
    deadline = time.monotonic() + seconds
    while True:
        check()
        if time.monotonic() >= deadline:
            return
        time.sleep(0.35)


def color_box(image, target, tolerance=3):
    difference = ImageChops.difference(image, Image.new("RGB", image.size, target))
    keep = [255] * (tolerance + 1) + [0] * (255 - tolerance)
    red, green, blue = (channel.point(keep) for channel in difference.split())
    return ImageChops.multiply(ImageChops.multiply(red, green), blue).getbbox()


def verify_rendered_image(device, relative, scenario, question, file_name):
    assert re.fullmatch(re.escape(ALBUM_PREFIX) + r"\d{8}-\d{6}-\d{3}/", relative), relative
    data = device.run_bytes("exec-out", "cat", f"/sdcard/{relative}{file_name}")
    marker_question = 498 if scenario == "unknown-stable" and question == 499 else question
    target = tuple(20 + 28 * ((marker_question >> shift) & 7) for shift in (6, 3, 0))
    with Image.open(io.BytesIO(data)) as image:
        assert image.format == "PNG", (scenario, question, image.format)
        marker_region = image.crop((int(image.width * 0.83), int(image.height * 0.16),
                                    int(image.width * 0.95), int(image.height * 0.34))).convert("RGB")
        overlay_region = image.crop((0, 0, int(image.width * 0.75), int(image.height * 0.56))).convert("RGB")
        spinner_region = image.crop((int(image.width * 0.46), int(image.height * 0.48),
                                     int(image.width * 0.54), int(image.height * 0.57))).convert("RGB")
        title_region = image.crop((0, 0, image.width, int(image.height * 0.12))).convert("RGB")
        answer_region = image.crop((0, int(image.height * 0.59), image.width, int(image.height * 0.80))).convert("RGB")
    marker = color_box(marker_region, target)
    rendered = bool(marker and (marker[2] - marker[0]) * (marker[3] - marker[1]) >= 12)
    spinner_frame = scenario in {"spinner-timeout", "unknown-load", "switch"} and question == 499
    unrendered = spinner_frame or (scenario in {"blank", "retry"} and question == 499)
    assert rendered != unrendered, (scenario, question, "unexpected question render state")
    spinner = color_box(spinner_region, SPINNER_COLOR)
    spinner_visible = bool(spinner and (spinner[2] - spinner[0]) * (spinner[3] - spinner[1]) >= 40)
    assert spinner_visible == spinner_frame, (scenario, question, "wrong spinner state")
    if scenario in {"no-answer", "answer-disappears"}:
        answer_visible = scenario == "answer-disappears" and question == 499
        assert bool(color_box(answer_region, ANSWER_BACKDROP)) == answer_visible, (
            scenario, question, "wrong answer panel visibility in PNG")
    if scenario == "title-transient":
        assert bool(color_box(title_region, TITLE_BACKDROP)) == (question == 499), (
            scenario, question, "wrong title visibility in PNG")
    panel = color_box(overlay_region, PANEL_COLOR)
    assert not panel or (panel[2] - panel[0]) * (panel[3] - panel[1]) < 12, (
        scenario, question, "screenshot contains the floating panel")


def validate(device, baseline, expected_questions, expected_clicks, scenario, start, *, image_scenario=None):
    result = [(key, *value) for key, value in sorted(device.media().items()) if key not in baseline]
    names = [row[1] for row in result]
    assert len(names) == len(expected_questions) and len(set(names)) == len(names), (scenario, names, expected_questions)
    for index, (question, name) in enumerate(zip(expected_questions, names), 1):
        fallback = f"批次第{index:04}张.png"
        if scenario == "ocr-unanchored" and question == 499:
            # OCR metadata can itself be wrong. The marker below verifies the pictured question.
            acceptable_names = {fallback, "495.png"}
        elif (scenario == "unknown"
              or (scenario == "ocr-unanchored" and question == 498)
              or (scenario in COUNTER_FALLBACK and question == 499)
              or (scenario == "no-flip" and index == 2)):
            acceptable_names = {fallback}
        else:
            acceptable_names = {f"{question:03}.png"}
        assert name in acceptable_names, (scenario, name, acceptable_names)
    assert len({row[2] for row in result}) == 1 and all(row[3] > 0 for row in result), result
    logs = device.events(scenario, start)
    clicks = [int(line.rsplit("=", 1)[1]) for line in logs if line.startswith("tap count=")]
    assert clicks == expected_clicks, (scenario, clicks, expected_clicks, logs)
    for row, question in zip(result, expected_questions):
        verify_rendered_image(device, row[2], image_scenario or scenario, question, row[1])
    return result


def exercise(device, scenario):
    if scenario == "overlay-close":
        exercise_overlay_close(device)
        return
    if scenario == "generic":
        exercise_generic(device)
        return
    if scenario in READER_CASES:
        exercise_generic_auto(device, switch_after_first=scenario == "generic-auto-switch")
        return
    if scenario == "fast":
        expected_questions, expected_clicks = list(range(353, 373)), list(range(353, 372))
    elif scenario in {"loading-start", "last"}:
        expected_questions, expected_clicks = [500], []
    elif scenario in {"delayed", "ocr", "coordinate", "no-answer", "answer-disappears", "title-transient"}:
        expected_questions, expected_clicks = [499, 500], [499]
    elif scenario == "no-flip":
        expected_questions, expected_clicks = [499, 499, 500], [499, 499]
    elif scenario == "jump":
        expected_questions, expected_clicks = [498, 500], [498]
    elif scenario == "stop":
        expected_questions, expected_clicks = [353], [353]
    else:
        expected_questions, expected_clicks = [498, 499, 500], [498, 499]
    start = expected_questions[0]
    baseline = device.media()
    device.launch(scenario, start)
    if scenario == "coordinate":
        device.calibrate_next()
    device.tap("开始")
    if scenario in {"stop", "switch"}:
        wait_for(lambda: any(line.startswith("tap count=") for line in device.events(scenario, start)),
                 "first mock next click", 30)
    if scenario == "stop":
        device.stop_batch()
        device.run("shell", "am", "start", "-n", MOCK_ACTIVITY, "--es", "control", "restore")
    if scenario == "switch":
        device.run("shell", "input", "keyevent", "KEYCODE_HOME")
        time.sleep(1)
        assert device.find_button("停止") is None, "Capture overlay is visible outside the target app."
        validate(device, baseline, [start], [start], scenario, start)
        device.run("shell", "am", "start", "-W", "-n", MOCK_ACTIVITY, "--es", "control", "keep")
        wait_for(lambda: device.find_button("截当前题并继续"), "paused overlay after leaving app", 45)
        validate(device, baseline, [start], [start], scenario, start)
        device.tap("截当前题并继续")
        wait_for(lambda: "tap count=2 from=499" in device.events(scenario, start),
                 "manual capture saving the spinner and tapping next", 8)
    wait_for(lambda: device.find_button("开始"), "finished or stopped overlay", 120 if scenario == "fast" else 45)
    result = validate(device, baseline, expected_questions, expected_clicks, scenario, start)
    print(f"PASS {scenario}: saved={len(result)} clicks={len(expected_clicks)} "
          f"first={result[0][1]} last={result[-1][1]}", flush=True)


def exercise_overlay_close(device):
    scenario = "spinner-timeout"
    start = 498
    baseline = device.media()
    device.launch(scenario, start)
    device.tap("开始")
    wait_for(lambda: "blank question=499 spinner=true" in device.events(scenario, start),
             "second question loading after the first save and tap", 30)

    # A frame request can hide the control between locating it and sending the test touch.
    def close_when_visible():
        if device.overlay_closed():
            return True
        point = device.find_button("关闭")
        if point:
            device.run("shell", "input", "tap", *point)
        return False

    wait_for(close_when_visible, "running overlay close button", 8)
    device.run("shell", "am", "start", "-W", "-n", MOCK_ACTIVITY, "--es", "control", "restore")
    device.assert_overlay_absent(4)
    validate(device, baseline, [498], [498], scenario, start)

    activity = f"{CAPTURE_APP}/.MainActivity"
    key = "enabled_accessibility_services"
    current_services = device.run("shell", "settings", "get", "secure", key).strip()
    services_without_capture = [service for service in current_services.split(":") if service != SERVICE]
    if services_without_capture:
        device.run("shell", "settings", "put", "secure", key, ":".join(services_without_capture))
    else:
        device.run("shell", "settings", "delete", "secure", key)
    device.run("shell", "am", "force-stop", CAPTURE_APP)
    device.run("shell", "am", "start", "-W", "-n", activity)
    device.run("shell", "settings", "put", "secure", key, current_services)
    device.run("shell", "settings", "put", "secure", "accessibility_enabled", "1")
    wait_for(device.capture_service_bound, "rebound accessibility service", 20)
    device.run("shell", "am", "start", "-W", "-n", MOCK_ACTIVITY, "--es", "control", "keep")
    device.assert_overlay_absent(3)
    validate(device, baseline, [498], [498], scenario, start)

    device.run("shell", "am", "start", "-W", "-n", activity)
    device.reopen_overlay()
    device.run("shell", "am", "start", "-W", "-n", MOCK_ACTIVITY, "--es", "control", "keep")
    wait_for(lambda: device.find_button("开始"), "restored idle overlay", 20)
    fresh_baseline = device.media()
    device.assert_overlay_idle(4)
    validate(device, baseline, [498], [498], scenario, start)

    device.tap("开始")
    wait_for(lambda: "tap count=2 from=499" in device.events(scenario, start), "explicit new batch click", 20)
    wait_for(lambda: device.find_button("开始"), "fresh batch completion", 20)
    validate(device, fresh_baseline, [499, 500], [498, 499], scenario, start, image_scenario="overlay-close")
    print("PASS overlay-close: preserved 498.png across service restart; "
          "manual reopening stayed idle and an explicit new batch saved 499.png and 500.png", flush=True)


def verify_settings_capture(device, media, reference):
    name, relative, length = media
    assert relative == GENERIC_ALBUM and name.lower().endswith(".png") and length > 0, media
    screenshot = device.run_bytes("exec-out", "cat", f"/sdcard/{relative}{name}")
    with Image.open(io.BytesIO(screenshot)) as png:
        assert png.format == "PNG", png.format
        image = png.convert("RGB")
    panel = image.crop((0, 0, int(image.width * 0.75), int(image.height * 0.56)))
    for color in (PANEL_COLOR, GENERIC_COLOR, CLOSE_COLOR):
        found = color_box(panel, color, tolerance=0)
        assert not found or (found[2] - found[0]) * (found[3] - found[1]) < 40, (
            "Settings PNG contains Lumi overlay pixels", color, found)

    # The saved PNG may exclude system bars. Align the Settings body against the bare screen.
    assert image.width == reference.width and image.height <= reference.height, (image.size, reference.size)
    top, bottom = image.height * 12 // 100, image.height * 77 // 100
    body = image.crop((0, top, image.width, bottom)).resize((64, 100), Image.Resampling.BILINEAR)
    best_error = float("inf")
    for offset in range(reference.height - image.height + 1):
        expected = reference.crop((0, top + offset, reference.width, bottom + offset)).resize(
            body.size, Image.Resampling.BILINEAR)
        error = sum(ImageStat.Stat(ImageChops.difference(body, expected)).mean) / 3
        best_error = min(best_error, error)
        if error < 1:
            break
    assert best_error < 2, ("Saved PNG does not match the visible Settings body", best_error)


def exercise_generic(device):
    def launch_app():
        device.run("shell", "am", "start", "-W", "-n", CAPTURE_ACTIVITY)

    def assert_counts(generic, review):
        assert device.media(GENERIC_ALBUM) == generic, "Generic PNG saved without a screenshot tap."
        assert device.media() == review, "Generic mode changed the batch screenshot album."

    launch_app()
    initial_enabled = device.generic_toggle().get("checked") == "true"
    baseline = device.media(GENERIC_ALBUM)
    batch_baseline = device.media()
    try:
        device.set_generic_enabled(False)
        device.launch_settings()
        device.assert_overlay_absent(2)
        assert_counts(baseline, batch_baseline)
        reference = device.screenshot()

        launch_app()
        device.set_generic_enabled(True)
        device.assert_overlay_absent(1.5)
        assert_counts(baseline, batch_baseline)
        device.launch_settings()
        wait_for(lambda: device.find_button("截图"), "generic overlay in Android Settings", 20)
        assert_during(lambda: assert_counts(baseline, batch_baseline), 2)

        device.tap("截图")
        saved = wait_for(lambda: {row_id: row for row_id, row in device.media(GENERIC_ALBUM).items()
                                  if row_id not in baseline and row[2] > 0},
                         "generic Settings PNG", 25)
        assert len(saved) == 1, saved
        verify_settings_capture(device, next(iter(saved.values())), reference)
        committed = {**baseline, **saved}
        wait_for(lambda: device.find_button("截图"), "generic overlay after saving", 10)
        assert_during(lambda: assert_counts(committed, batch_baseline), 2)

        launch_app()
        device.assert_overlay_absent(1.5)
        device.tap_activity_control("关闭悬浮窗")
        device.launch_settings()
        device.assert_overlay_absent(2)
        device.launch("fast", 353)
        device.assert_overlay_absent(2)
        assert_counts(committed, batch_baseline)

        launch_app()
        device.tap_activity_control("开启悬浮窗")
        wait_for(lambda: device.generic_toggle().get("checked") == "true",
                 "generic mode preserved when reopening", 10)
        device.assert_overlay_absent(1.5)
        device.launch_settings()
        wait_for(lambda: device.find_button("截图"), "restored generic overlay", 20)
        device.launch("fast", 353)
        wait_for(lambda: device.find_button("开始"), "restored batch overlay", 20)
        assert_during(lambda: assert_counts(committed, batch_baseline), 2)
    finally:
        launch_app()
        device.set_generic_enabled(initial_enabled)
    print("PASS generic: opt-in only, one Settings PNG without the overlay, "
          "in-app close and reopen applied to both modes", flush=True)


def exercise_generic_auto(device, switch_after_first=False):
    def launch_app():
        device.run("shell", "am", "start", "-W", "-n", CAPTURE_ACTIVITY)

    def latest_batch():
        return [row for row_id, row in sorted(device.media(GENERIC_BATCH_PREFIX).items())
                if row_id not in previous_batches and row[2] > 0]

    launch_app()
    initial_enabled = device.generic_toggle().get("checked") == "true"
    initial_count = device.count_editor()[1]
    previous_batches = device.media(GENERIC_BATCH_PREFIX)
    previous_review = device.media()
    previous_manual_ids = set(device.media(GENERIC_ALBUM)) - set(previous_batches)
    try:
        device.set_generic_enabled(True)
        device.set_count("3")
        device.launch_reader(slow_second_page=switch_after_first)
        wait_for(lambda: "shown page=1" in device.reader_events(), "reader page 1", 15)
        wait_for(lambda: device.find_button("截图"), "generic panel in test reader", 20)
        device.calibrate_next(READER_NEXT_COLOR, 0.72)
        assert not latest_batch(), "A batch was saved before pressing auto screenshot."
        device.tap("自动截图")
        if switch_after_first:
            wait_for(lambda: "shown page=2" in device.reader_events(), "first Next and visible reader page 2", 20)
            launch_app()

            def check_paused():
                events = device.reader_events()
                assert [name for name, _, _ in latest_batch()] == ["0001.png"], latest_batch()
                assert [event for event in events if event.startswith("tap count=")] == ["tap count=1 from=1"], events

            device.assert_overlay_absent(2)
            assert_during(check_paused, 4)
            device.return_to_reader()
            wait_for(lambda: device.find_button("截当前页并继续"), "paused overlay on returning to same reader", 15)
            check_paused()
            device.tap("截当前页并继续")
        wait_for(lambda: len(latest_batch()) >= 3, "three automatic screenshots", 45)
        wait_for(lambda: device.find_button("自动截图"), "generic batch ended", 15)

        def check_counts():
            assert len(latest_batch()) == 3, latest_batch()
            assert [event for event in device.reader_events() if event.startswith("tap count=")] == [
                "tap count=1 from=1", "tap count=2 from=2"
            ], device.reader_events()
            assert device.media() == previous_review, "Generic batch wrote into the review album."
            assert set(device.media(GENERIC_ALBUM)) - set(device.media(GENERIC_BATCH_PREFIX)) == previous_manual_ids, (
                "Generic batch wrote a manual screenshot."
            )

        assert_during(check_counts, 2)
        frames = latest_batch()
        assert [name for name, _, _ in frames] == ["0001.png", "0002.png", "0003.png"], frames
        assert len({relative for _, relative, _ in frames}) == 1, frames
        for page, (name, relative, _) in enumerate(frames):
            screenshot = device.run_bytes("exec-out", "cat", f"/sdcard/{relative}{name}")
            with Image.open(io.BytesIO(screenshot)) as png:
                assert png.format == "PNG", png.format
                image = png.convert("RGB")
            content = image.crop((int(image.width * 0.51), int(image.height * 0.40),
                                  int(image.width * 0.82), int(image.height * 0.63)))
            marker = color_box(content, READER_MARKERS[page], tolerance=0)
            assert marker and (marker[2] - marker[0]) * (marker[3] - marker[1]) >= 100, (
                f"Unexpected reader page in {name}", marker
            )
            assert not color_box(image, PANEL_COLOR, tolerance=0), f"Lumi overlay visible in {name}"
    finally:
        launch_app()
        device.set_count(initial_count)
        device.set_generic_enabled(initial_enabled)
    case = "generic-auto-switch" if switch_after_first else "generic-auto"
    detail = " after pausing and restoring the same reader window" if switch_after_first else ""
    print(f"PASS {case}: saved reader pages 1, 2, 3 as 0001–0003.png with two Next taps{detail}", flush=True)


def run(args):
    device = TestDevice(args.adb, args.serial)
    activities = device.run("shell", "dumpsys", "package", MOCK_APP)
    if "Package [com.chaoxing.mobile]" in activities and "MockReviewActivity" not in activities:
        raise RuntimeError("The emulator already has another app using the learning app package ID.")
    apks = [args.capture_apk, args.mock_apk]
    if set(READER_CASES).intersection(args.cases):
        if not args.reader_apk:
            raise ValueError("Generic automatic cases require --reader-apk.")
        apks.append(args.reader_apk)
    for apk in apks:
        device.run("install", "-r", apk, timeout=100)
    keys = ("enabled_accessibility_services", "accessibility_enabled")
    old = {key: device.run("shell", "settings", "get", "secure", key).strip() for key in keys}
    stay_on = device.run("shell", "settings", "get", "global", "stay_on_while_plugged_in").strip()
    enabled = [service for service in old[keys[0]].replace("null", "").split(":") if service]
    if SERVICE not in enabled:
        enabled.append(SERVICE)
    try:
        device.run("shell", "svc", "power", "stayon", "true")
        device.run("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        device.run("shell", "wm", "dismiss-keyguard")
        device.run("shell", "am", "start", "-W", "-n", f"{CAPTURE_APP}/.MainActivity")
        if device.overlay_closed():
            device.reopen_overlay()
        device.run("shell", "settings", "put", "secure", keys[0], ":".join(enabled))
        device.run("shell", "settings", "put", "secure", keys[1], "1")
        for scenario in args.cases:
            exercise(device, scenario)
    finally:
        for key, value in old.items():
            if value == "null":
                device.run("shell", "settings", "delete", "secure", key)
            else:
                device.run("shell", "settings", "put", "secure", key, value)
        if stay_on == "null":
            device.run("shell", "settings", "delete", "global", "stay_on_while_plugged_in")
        else:
            device.run("shell", "settings", "put", "global", "stay_on_while_plugged_in", stay_on)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--capture-apk", required=True, type=Path)
    parser.add_argument("--mock-apk", required=True, type=Path)
    parser.add_argument("--reader-apk", type=Path, help="Required for the optional generic automatic cases.")
    parser.add_argument("--cases", nargs="+", choices=CASES + EXTRA_CASES, default=CASES)
    run(parser.parse_args())
