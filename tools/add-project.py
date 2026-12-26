#!/usr/bin/env python3
"""Adds one of the developer's public GitHub repositories to the "More from Dynamic Mack" list.

    tools/add-project.py https://github.com/mayank-sarathe/SomeRepo [--tag "Open source"] [--accent blue|coral]

It reads the repository's name and description with the `gh` command, appends an entry to docs/projects.json and copies that file to
ui/src/main/assets/projects.json (the copy that ships inside the app; a unit test checks the two are identical). After you commit and push
to main, browsers pick the new list up with their next filter-list update; no app release is needed. Edit the entry's text by hand in
docs/projects.json if you want more than the repository description (headline, body, points, note), then run this tool with --sync.

Rules the app enforces, so the tool enforces them too: the repository must be public and owned by mayank-sarathe, at most 8 projects,
plain text only. A project gets a letter tile unless it names a drawing that is bundled in the app ("art": "mackdex" or "visionpath").
"""
import argparse, json, os, re, shutil, subprocess, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "docs", "projects.json")
COPY = os.path.join(ROOT, "ui", "src", "main", "assets", "projects.json")
OWNER = "mayank-sarathe"

def sync():
    json.load(open(SRC, encoding="utf-8"))  # must still be valid JSON
    shutil.copyfile(SRC, COPY)
    print("copied docs/projects.json to", os.path.relpath(COPY, ROOT))

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("url", nargs="?", help="https://github.com/%s/<repo>" % OWNER)
    ap.add_argument("--tag", default="Open source")
    ap.add_argument("--accent", default="blue", choices=["blue", "coral"])
    ap.add_argument("--sync", action="store_true", help="only copy docs/projects.json into the app's assets")
    a = ap.parse_args()
    if a.sync or not a.url:
        return sync()
    m = re.fullmatch(r"https://github\.com/%s/([A-Za-z0-9._-]+)/?" % re.escape(OWNER), a.url.strip())
    if not m: sys.exit("The link must be https://github.com/%s/<repo>" % OWNER)
    repo = m.group(1)
    info = json.loads(subprocess.run(["gh", "api", "repos/%s/%s" % (OWNER, repo)], check=True, capture_output=True, text=True).stdout)
    if info.get("private"): sys.exit("%s is a private repository. List a public one (for a private project, make a public showcase repository)." % repo)
    data = json.load(open(SRC, encoding="utf-8"))
    pid = re.sub(r"[^a-z0-9-]+", "-", repo.lower()).strip("-")[:32]
    if any(p["id"] == pid for p in data["projects"]): sys.exit("%s is already on the list" % repo)
    if len(data["projects"]) >= 8: sys.exit("The list is full (8 projects). Remove one from docs/projects.json first.")
    desc = (info.get("description") or "").strip()
    if not desc: sys.exit("%s has no description on GitHub. Add one there, or write the entry by hand." % repo)
    data["projects"].append({
        "id": pid, "name": info["name"], "tag": a.tag, "accent": a.accent, "art": None,
        "headline": desc[:140], "body": "", "points": [],
        "links": [{"label": "See %s on GitHub" % info["name"][:20], "url": info["html_url"]}],
    })
    with open(SRC, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2); f.write("\n")
    print("added", info["name"], "to docs/projects.json")
    sync()

if __name__ == "__main__":
    main()
