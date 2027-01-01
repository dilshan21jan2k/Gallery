#!/usr/bin/env python3
"""Publishes a version of Gallery.

    tools/release.py 1.0.22 Gallery-1.0.22.apk

This usually runs on GitHub: the finished app waits in the branch "upload", and "Publish a version" under Actions
(.github/workflows/publish.yml) publishes it when somebody who may do that presses the button.
Needs the GitHub program "gh", signed in. Every release carries the app and updates.json, which Gallery reads once a
day (android/app/src/main/java/com/surge/gallery/data/Updates.kt). What is new comes from CHANGELOG.md.
With --files FOLDER nothing is published: the files are only written there.
"""
import argparse, hashlib, json, pathlib, re, shutil, subprocess, sys, tempfile

REPO = "dilshan21jan2k/Gallery"
HERE = pathlib.Path(__file__).resolve().parent.parent


def news(version):
    """The points under "## 1.0.22"."""
    text = (HERE / "CHANGELOG.md").read_text(encoding="utf-8")
    part = re.search(r"^## %s\n(.*?)(?=^## |\Z)" % re.escape(version), text, re.M | re.S)
    if not part:
        sys.exit(f"CHANGELOG.md doesn't say what is new in {version}")
    return [line[2:].strip() for line in part[1].splitlines() if line.startswith("- ")]


def gh(*args, **more):
    return subprocess.run(["gh", *args, "--repo", REPO], check=True, text=True, **more)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("version")
    p.add_argument("file", type=pathlib.Path)
    p.add_argument("--files", type=pathlib.Path)
    a = p.parse_args()
    if not re.fullmatch(r"\d+(\.\d+){1,3}", a.version):
        sys.exit("The version has to look like 1.0.22")
    notes = news(a.version)
    if not a.files:
        old = json.loads(gh("release", "list", "--json", "tagName", capture_output=True).stdout)
        if any(r["tagName"] == a.version for r in old):
            sys.exit(f"{a.version} is published already")

    work = a.files or pathlib.Path(tempfile.mkdtemp())
    work.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(a.file, work / "Gallery.apk")
    body = a.file.read_bytes()
    sha = hashlib.sha256(body).hexdigest()
    about = {"version": a.version, "size": len(body), "sha256": sha, "notes": notes}
    (work / "updates.json").write_text(json.dumps(about, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    text = "\n".join(f"- {n}" for n in notes) + f"\n\n| File | SHA-256 |\n|---|---|\n| Gallery.apk | `{sha}` |\n"
    (work / "notes.md").write_text(text, encoding="utf-8")
    if a.files:
        return print(f"Written to {work}")
    # First hidden, then all at once: nobody meets a release without its files.
    gh("release", "create", a.version, str(work / "Gallery.apk"), str(work / "updates.json"), "--draft", "--title", f"Gallery {a.version}", "--notes-file", str(work / "notes.md"))
    gh("release", "edit", a.version, "--draft=false", "--latest")
    print(f"https://github.com/{REPO}/releases/tag/{a.version}")


if __name__ == "__main__":
    main()
