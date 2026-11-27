#!/usr/bin/env python3
"""Static checks that replace a full local Gradle build.

Local builds of this project are slow (Compose + AGP + PaddleOCR), so CI verifies the
things that actually break a build *before* spending minutes on Gradle:

  * AIDL files sit at a path that matches their `package` + interface name.
  * Kotlin/Java sources sit under a directory matching their declared package.
  * Declaration files are not empty and have balanced braces/brackets/parens.
  * No references to the pre-rename `com.akslabs.circletosearch` package remain.
  * Every `R.string.*`/`R.drawable.*` referenced in Kotlin exists in resources.
  * No merge-conflict markers are committed.

Exit code 1 on any finding; each finding is printed as a GitHub error annotation.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OLD_PACKAGE = "com.akslabs.circletosearch"
EXPECTED_APP_ID = "dm1sh.CircleToSearch"

problems: list[str] = []


def fail(msg: str) -> None:
    problems.append(msg)


def strip_code(text: str) -> str:
    """Remove strings, chars and comments so brace counting is meaningful."""
    out = []
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        if c == '"' and text.startswith('"""', i):
            end = text.find('"""', i + 3)
            i = n if end < 0 else end + 3
            out.append('""')
            continue
        if c == '"':
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == '"':
                    i += 1
                    break
                i += 1
            out.append('""')
            continue
        if c == "'":
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == "'":
                    i += 1
                    break
                i += 1
            out.append("''")
            continue
        if text.startswith("//", i):
            end = text.find("\n", i)
            i = n if end < 0 else end
            continue
        if text.startswith("/*", i):
            end = text.find("*/", i + 2)
            i = n if end < 0 else end + 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def check_aidl() -> None:
    for path in sorted(ROOT.glob("app/src/*/aidl/**/*.aidl")):
        text = path.read_text(encoding="utf-8")
        pkg = re.search(r"^\s*package\s+([\w.]+)\s*;", text, re.M)
        iface = re.search(r"\binterface\s+(\w+)", text)
        if not pkg or not iface:
            fail(f"{path.relative_to(ROOT)}: missing package or interface declaration")
            continue
        expected = Path(*pkg.group(1).split(".")) / f"{iface.group(1)}.aidl"
        actual = path.relative_to(path.parents[len(path.parents) - 1 - list(path.parts).index('aidl')])
        if Path(actual) != expected:
            fail(f"AIDL path {actual} must be {expected} (package {pkg.group(1)})")


def check_source_layout() -> None:
    for java_root in ROOT.glob("app/src/*/java"):
        base = java_root
        for path in sorted(base.rglob("*.kt")) + sorted(base.rglob("*.java")):
            text = path.read_text(encoding="utf-8", errors="replace")
            m = re.search(r"^\s*package\s+([\w.]+)", text, re.M)
            if not m:
                continue
            expected_dir = Path(*m.group(1).split("."))
            actual_dir = path.parent.relative_to(base)
            if actual_dir == expected_dir:
                continue
            # Files that deliberately declare a library package (e.g. to extend the
            # androidx.compose icon sets) legitimately live in our tree; anything
            # claiming our own package must match its directory.
            declared = m.group(1)
            if declared.startswith(("androidx.", "com.google.", "kotlin.")):
                continue
            fail(
                f"{path.relative_to(ROOT)}: declared package {declared} does not match "
                f"directory app/src/*/java/{expected_dir}"
            )


def check_balance() -> None:
    for ext in ("*.kt", "*.java"):
        for path in sorted(ROOT.glob("app/src/main/java/**/" + ext)):
            text = path.read_text(encoding="utf-8", errors="replace")
            if not text.strip():
                fail(f"{path.relative_to(ROOT)}: file is empty")
                continue
            code = strip_code(text)
            for opener, closer in (("{", "}"), ("(", ")"), ("[", "]")):
                delta = code.count(opener) - code.count(closer)
                if delta != 0:
                    fail(
                        f"{path.relative_to(ROOT)}: unbalanced {opener}{closer} "
                        f"(difference {delta:+d}) - looks like a truncated or broken edit"
                    )


def check_old_package() -> None:
    for path in ROOT.rglob("*"):
        if not path.is_file() or ".git" in path.parts:
            continue
        if path.suffix in {".png", ".jpg", ".webp", ".onnx", ".ttf", ".so", ".jar", ".keystore"}:
            continue
        if path.resolve() == Path(__file__).resolve():
            continue  # this file names the old package on purpose
        try:
            text = path.read_text(encoding="utf-8", errors="strict")
        except (UnicodeDecodeError, OSError):
            continue
        if OLD_PACKAGE in text:
            fail(f"{path.relative_to(ROOT)}: still references {OLD_PACKAGE}")


def check_application_id() -> None:
    build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    for key in ("applicationId", "namespace"):
        m = re.search(rf'{key}\s*=\s*"([^"]+)"', build)
        if not m:
            fail(f"app/build.gradle.kts: {key} not found")
        elif m.group(1) != EXPECTED_APP_ID:
            fail(f"app/build.gradle.kts: {key} is {m.group(1)!r}, expected {EXPECTED_APP_ID!r}")


SIGNING_SECRETS = {
    "ANDROID_KEYSTORE_BASE64",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD",
}


def check_release_signing() -> None:
    """The release workflow and app/build.gradle.kts must agree on the signing contract."""
    release = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
    build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

    for secret in re.findall(r"secrets\.([A-Z0-9_]+)", release):
        if secret not in SIGNING_SECRETS:
            fail(f".github/workflows/release.yml: unexpected secret {secret}")

    for env_name in ("KEYSTORE_FILE", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD"):
        if env_name not in build:
            fail(f"app/build.gradle.kts: signing env {env_name} is never read")
        if f"{env_name}:" not in release:
            fail(f".github/workflows/release.yml: signing env {env_name} is never set")

    if "signingConfigs" not in build or "signingConfig = signingConfigs" not in build:
        fail("app/build.gradle.kts: the release build type has no signing config")


def check_version_consistency() -> None:
    """versionName/versionCode, the README and the newest CHANGELOG entry must agree."""
    build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    changelog = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    readme = (ROOT / "README.md").read_text(encoding="utf-8")

    name = re.search(r'versionName\s*=\s*versionNameOverride\s*\?:\s*"([^"]+)"', build)
    code = re.search(r'versionCode\s*=\s*versionCodeOverride\s*\?:\s*(\d+)', build)
    if not name or not code:
        fail("app/build.gradle.kts: versionName/versionCode defaults not found")
        return
    version, version_code = name.group(1), int(code.group(1))

    heading = re.search(r"^## v?([0-9]+\.[0-9]+\.[0-9]+)", changelog, re.MULTILINE)
    if not heading:
        fail("CHANGELOG.md: no '## vX.Y.Z' heading found")
        return
    if heading.group(1) != version:
        fail(
            f"CHANGELOG.md: newest entry is {heading.group(1)!r} but "
            f"app/build.gradle.kts says {version!r} (bump both, and bump versionCode)",
        )

    if f"`{version}`" not in readme:
        fail(f"README.md: does not mention the current version name {version!r}")
    if f"`{version_code}`" not in readme:
        fail(f"README.md: does not mention the current version code {version_code}")


def check_resources() -> None:
    res = ROOT / "app/src/main/res"
    defined_strings: set[str] = set()
    defined_drawables: set[str] = set()
    for values in res.glob("values*/**/*.xml"):
        for name in re.findall(r'<string\s+name="([^"]+)"', values.read_text(encoding="utf-8")):
            defined_strings.add(name)
    for d in res.iterdir():
        if d.is_dir() and d.name.startswith("drawable"):
            for f in d.iterdir():
                defined_drawables.add(f.name.split(".")[0])
    if not defined_strings:
        fail("no string resources found; resource check cannot run")
        return

    referenced: dict[str, set[str]] = {"string": set(), "drawable": set()}
    for path in ROOT.glob("app/src/main/java/**/*.kt"):
        text = path.read_text(encoding="utf-8", errors="replace")
        for kind in referenced:
            # `android.R.drawable.foo` is the platform namespace, not ours.
            for m in re.finditer(rf"(?<!\w)R\.{kind}\.(\w+)", text):
                if text[max(0, m.start() - 8):m.start()] == "android.":
                    continue
                referenced[kind].add(m.group(1))
    for name in sorted(referenced["string"] - defined_strings):
        if not name.startswith(("abc_", "mtrl_", "material", "androidx_", "m3c_")):
            fail(f"R.string.{name} is referenced but not defined")
    for name in sorted(referenced["drawable"] - defined_drawables):
        if not name.startswith(("abc_", "mtrl_", "material", "androidx_", "m3c_")):
            fail(f"R.drawable.{name} is referenced but not defined")


def check_conflict_markers() -> None:
    for path in ROOT.rglob("*"):
        if not path.is_file() or ".git" in path.parts:
            continue
        if path.suffix in {".png", ".jpg", ".webp", ".onnx", ".ttf", ".so", ".jar", ".keystore"}:
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except (UnicodeDecodeError, OSError):
            continue
        for i, line in enumerate(text.splitlines(), 1):
            if line.startswith(("<<<<<<< ", ">>>>>>> ")) or line.rstrip() == "=======":
                fail(f"{path.relative_to(ROOT)}:{i}: merge conflict marker")
                break


def main() -> int:
    check_aidl()
    check_source_layout()
    check_balance()
    check_old_package()
    check_application_id()
    check_release_signing()
    check_version_consistency()
    check_resources()
    check_conflict_markers()

    if problems:
        for p in problems:
            print(f"::error::{p}")
        print(f"\n{len(problems)} problem(s) found", file=sys.stderr)
        return 1
    print("All static checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
