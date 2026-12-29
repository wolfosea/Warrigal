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
    for step in range(12):
        phone.shot(f"start{step}")
        if phone.find("How will this phone be used.*"):
            break
        for choice in ["Skip.*", "Get started", "Continue", "Next", "Finish.*", "Done", "Start .*", "Not now", "Allow.*"]:
            if phone.tap(choice, seconds=1, required=False):
                break
        time.sleep(3)


if __name__ == "__main__":
    try:
        main()
    finally:
        phone.shot("end")
        (phone.OUT / "logcat.txt").write_text(phone.adb("logcat", "-d")[-800_000:])
        if phone.crashes():
            print(phone.crashes())
            sys.exit(1)
