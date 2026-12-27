#!/usr/bin/env python3
"""Builds and platform-signs all 9 call banner RRO overlays into app/src/car/assets/overlay_call_*.apk."""
import os
import re
import shutil
import subprocess
import sys
import tempfile

EXPECTED_CERT = "c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8"
VARIANTS = ["a9_141", "a9_101", "a9_80", "a9_72", "swi68r46", "swi68", "swi165", "swi133r22", "swi133"]

here = os.path.dirname(os.path.abspath(__file__))
repo = os.path.abspath(os.path.join(here, "..", ".."))


def find_sdk():
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(env)
        if val and os.path.isdir(val):
            return val
    local = os.environ.get("LOCALAPPDATA")
    if local:
        cand = os.path.join(local, "Android", "Sdk")
        if os.path.isdir(cand):
            return cand
    raise SystemExit("Android SDK not found (set ANDROID_HOME)")


def find_keys():
    env_keys = os.environ.get("KEYS")
    if env_keys and os.path.isfile(os.path.join(env_keys, "platform.pk8")):
        return os.path.join(env_keys, "platform.pk8"), os.path.join(env_keys, "platform.x509.pem")
    cert = os.path.join(repo, "keys", "platform.x509.pem")
    for pk8 in (
        os.path.join(repo, "keys", "platform.pk8"),
        os.path.abspath(os.path.join(repo, "..", "MG4Radio", "keys", "platform.pk8")),
    ):
        if os.path.isfile(pk8) and os.path.isfile(cert):
            return pk8, cert
    raise SystemExit("Platform signing key (platform.pk8) not found; set KEYS env var")


def main():
    sdk = find_sdk()
    bt_dir = os.path.join(sdk, "build-tools")
    versions = sorted(d for d in os.listdir(bt_dir) if os.path.isdir(os.path.join(bt_dir, d)))
    bt = os.path.join(bt_dir, versions[-1])
    aj = os.path.join(sdk, "platforms", "android-28", "android.jar")
    aapt2 = os.path.join(bt, "aapt2.exe" if os.name == "nt" else "aapt2")
    zipalign = os.path.join(bt, "zipalign.exe" if os.name == "nt" else "zipalign")
    apksigner = os.path.join(bt, "apksigner.bat" if os.name == "nt" else "apksigner")
    pk8, cert = find_keys()

    subprocess.check_call([sys.executable, os.path.join(here, "gen.py")])

    assets = os.path.join(repo, "app", "src", "car", "assets")
    os.makedirs(assets, exist_ok=True)

    for v in VARIANTS:
        out_dir = tempfile.mkdtemp(prefix=f"call_ov_{v}_")
        try:
            b = os.path.join(here, "build", v)
            vdir = os.path.join(here, v)
            stub_zip = os.path.join(out_dir, "stub.zip")
            stub_apk = os.path.join(out_dir, "stub.apk")
            res_zip = os.path.join(out_dir, "res.zip")
            unsigned = os.path.join(out_dir, "unsigned.apk")
            aligned = os.path.join(out_dir, "aligned.apk")
            dest = os.path.join(assets, f"overlay_call_{v}.apk")

            subprocess.check_call([aapt2, "compile", "--dir", os.path.join(b, "res"), "-o", stub_zip])
            subprocess.check_call([
                aapt2, "link", "-o", stub_apk,
                "--manifest", os.path.join(b, "AndroidManifest.xml"),
                "-I", aj,
                "--stable-ids", os.path.join(b, "stable-ids.txt"),
                stub_zip,
            ])
            subprocess.check_call([aapt2, "compile", "--dir", os.path.join(vdir, "res"), "-o", res_zip])
            subprocess.check_call([
                aapt2, "link", "-o", unsigned,
                "--manifest", os.path.join(vdir, "AndroidManifest.xml"),
                "-I", aj, "-I", stub_apk,
                res_zip,
                "--min-sdk-version", "28",
                "--target-sdk-version", "28",
            ])
            subprocess.check_call([zipalign, "-f", "4", unsigned, aligned])
            subprocess.check_call([
                apksigner, "sign",
                "--key", pk8, "--cert", cert,
                "--v1-signing-enabled", "true",
                "--v2-signing-enabled", "true",
                "--v3-signing-enabled", "false",
                "--out", dest,
                aligned,
            ])
            idsig = dest + ".idsig"
            if os.path.exists(idsig):
                os.remove(idsig)
            sig = subprocess.check_output([apksigner, "verify", "--print-certs", dest], text=True)
            certs = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([a-f0-9]+)", sig)
            if certs != [EXPECTED_CERT]:
                raise SystemExit(f"{v}: unexpected certificate {certs}")
            print(f"built & verified {os.path.relpath(dest, repo)} ({os.path.getsize(dest)} bytes)")
        finally:
            shutil.rmtree(out_dir, ignore_errors=True)

    print("All app/src/car/assets/overlay_call_*.apk updated.")


if __name__ == "__main__":
    main()
