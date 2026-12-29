from pathlib import Path
import argparse
import os
import secrets
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile


app = Path(__file__).resolve().parent
workspace = app.parent
sdk = workspace / "sdk"
build_tools = sdk / "android-15"
android_jar = sdk / "android-35" / "android.jar"
parser = argparse.ArgumentParser(description="Build a signed Lumi APK.")
parser.add_argument("java_bin", type=Path)
parser.add_argument("--english-name", action="store_true", help="Use the Lumi Planner application name.")
args = parser.parse_args()
java_bin = args.java_bin
build = app / "build"
build.mkdir(exist_ok=True)
classes = build / "classes"
classes.mkdir(exist_ok=True)
generated = build / "generated"
generated.mkdir(exist_ok=True)


def run(*args, env=None):
    subprocess.run([str(arg) for arg in args], cwd=app, check=True, env=env)


compiled = build / "resources.zip"
run(build_tools / "aapt2.exe", "compile", "--dir", "res", "-o", compiled)
overlay_args = []
if args.english_name:
    overlay = build / "english-name"
    values = overlay / "res" / "values"
    values.mkdir(parents=True, exist_ok=True)
    (values / "name.xml").write_text(
        '<resources><string name="app_name">Lumi Planner</string></resources>',
        encoding="utf-8",
    )
    compiled_name = overlay / "resources.zip"
    run(build_tools / "aapt2.exe", "compile", "--dir", values.parent, "-o", compiled_name)
    overlay_args = ["-R", compiled_name]
unsigned = build / "unsigned.apk"
run(
    build_tools / "aapt2.exe", "link", "-o", unsigned, "-I", android_jar,
    "--manifest", "AndroidManifest.xml", "-A", "assets", "--java", generated, compiled, *overlay_args,
)
run(
    java_bin / "javac.exe", "--release", "8", "-encoding", "UTF-8", "-Xlint:-options",
    "-classpath", android_jar, "-d", classes,
    *sorted((app / "src").rglob("*.java")), *sorted(generated.rglob("*.java")),
)
run(
    java_bin / "java.exe", "-cp", build_tools / "lib" / "d8.jar",
    "com.android.tools.r8.D8", "--release", "--min-api", "26", "--lib", android_jar,
    "--output", build, *sorted(classes.rglob("*.class")),
)
with ZipFile(unsigned, "a", compression=ZIP_DEFLATED) as package:
    package.write(build / "classes.dex", "classes.dex")

aligned = build / "aligned.apk"
run(build_tools / "zipalign.exe", "-f", "4", unsigned, aligned)
password_file = app / "signing-password.txt"
keystore = app / "signing.p12"
if not password_file.exists():
    password_file.write_text(secrets.token_urlsafe(32), encoding="ascii")
signing_environment = dict(os.environ, QINGDAN_KEY_PASSWORD=password_file.read_text(encoding="ascii"))
if not keystore.exists():
    run(
        java_bin / "keytool.exe", "-genkeypair", "-alias", "qingdan",
        "-keyalg", "RSA", "-keysize", "3072", "-validity", "10000",
        "-storetype", "PKCS12", "-keystore", keystore, "-dname", "CN=Qingdan",
        "-storepass:env", "QINGDAN_KEY_PASSWORD", env=signing_environment,
    )
signer = [java_bin / "java.exe", "-jar", build_tools / "lib" / "apksigner.jar"]
signed = build / ("qingdan-english-name.apk" if args.english_name else "qingdan.apk")
run(
    *signer, "sign", "--ks", keystore, "--ks-key-alias", "qingdan",
    "--ks-pass", "env:QINGDAN_KEY_PASSWORD", "--out", signed, aligned,
    env=signing_environment,
)
run(*signer, "verify", "--verbose", signed)
run(build_tools / "zipalign.exe", "-c", "4", signed)
print(signed)
