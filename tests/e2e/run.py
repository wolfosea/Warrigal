"""First pass: install, start, and record what appears."""
import glob
import sys
import time

import phone


def main():
    apk = sorted(glob.glob("apk/**/*x86_64*.apk", recursive=True))[0]
    phone.adb("install", "-g", apk, check=True)
    phone.adb("shell", "pm", "grant", phone.PACKAGE, "android.permission.POST_NOTIFICATIONS")
    phone.adb("shell", "monkey", "-p", phone.PACKAGE, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(20)
    phone.tap("Skip", 60)
    phone.tap("Individual", 30)
    phone.shot("chats")
    phone.tap("Groups")
    phone.shot("groups")
    phone.tap("New group")
    phone.shot("newgroup")
    phone.tap("Cancel")
    phone.back()
    phone.tap("Settings")
    phone.shot("settings")
    for page in range(3):
        phone.swipe_up()
        phone.shot(f"settings{page}")
    for _ in range(6):
        phone.adb("shell", "input", "swipe", "500", "600", "500", "1800", "200")
    if phone.tap(".*(Network|Interfaces).*", 5, required=False):
        phone.shot("network")
    if phone.tap(".*Manage.*Interfaces.*", 5, required=False):
        phone.shot("interfaces")
        if phone.tap("Add.*", 5, required=False):
            phone.shot("add")
            if phone.tap(".*TCP.*", 5, required=False):
                phone.shot("tcp")


if __name__ == "__main__":
    try:
        main()
    finally:
        phone.shot("end")
        (phone.OUT / "logcat.txt").write_text(phone.adb("logcat", "-d")[-800_000:])
        if phone.crashes():
            print(phone.crashes())
            sys.exit(1)
