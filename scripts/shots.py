"""Скриншоты реального UI собранного APK: шапка, настройки, диалог обновления."""
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

os.makedirs("shots", exist_ok=True)


def sh(cmd):
    return subprocess.run(cmd, shell=True, capture_output=True, text=True, check=False).stdout


def dump():
    for _ in range(3):
        sh("adb shell uiautomator dump /sdcard/ui.xml")
        sh("adb pull /sdcard/ui.xml /tmp/ui.xml")
        try:
            return ET.parse("/tmp/ui.xml").getroot()
        except (OSError, ET.ParseError):
            time.sleep(2)
    return None


def all_nodes(root):
    return list(root.iter("node")) if root is not None else []


def center(node):
    nums = re.findall(r"\d+", node.get("bounds") or "")
    if len(nums) != 4:
        return None
    return ((int(nums[0]) + int(nums[2])) // 2, (int(nums[1]) + int(nums[3])) // 2)


def find(root, needle):
    needle = needle.lower()
    for n in all_nodes(root):
        hay = ((n.get("content-desc") or "") + " " + (n.get("text") or "")).lower()
        if needle in hay and center(n):
            return n
    return None


def tap(root, needle):
    node = find(root, needle)
    if not node:
        return False
    x, y = center(node)
    sh(f"adb shell input tap {x} {y}")
    return True


def shot(name):
    with open(f"shots/{name}.png", "wb") as f:
        f.write(subprocess.run("adb exec-out screencap -p", shell=True,
                               capture_output=True, check=False).stdout)
    print("saved", name)


def dismiss_system_dialog(root):
    for label in ("Разрешить", "While using", "Allow", "Понятно", "OK"):
        for n in all_nodes(root):
            pkg = n.get("package") or ""
            text = (n.get("text") or "")
            if (("permissioncontroller" in pkg or "packageinstaller" in pkg)
                    and label.lower() in text.lower() and center(n)):
                x, y = center(n)
                sh(f"adb shell input tap {x} {y}")
                time.sleep(1.5)
                return True
    return False


root = dump()
if root is not None and dismiss_system_dialog(root):
    root = dump()

shot("01_main")

root = dump()
print("шапка:", [n.get("text") for n in all_nodes(root)
                 if (n.get("text") or "").startswith("Nova")])

if tap(root, "Настройки"):
    time.sleep(2.5)
    root = dump()
    shot("02_settings")
    print("настройки:", [n.get("text") for n in all_nodes(root)
                         if (n.get("text") or "").startswith("Nova")])
    for _ in range(4):
        if find(root, "Проверить обновления"):
            break
        sh("adb shell input swipe 540 1500 540 700 250")
        time.sleep(1)
        root = dump()
    if tap(root, "Проверить обновления"):
        time.sleep(9)
        shot("03_update_dialog")
        root = dump()
        print("диалог:", [n.get("text") for n in all_nodes(root) if n.get("text")])
