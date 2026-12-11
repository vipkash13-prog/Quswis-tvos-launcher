#!/usr/bin/env python3
"""Deletes preview (pre-release) releases older than two days, together with their tags.

Never touched: official releases (not pre-release, or tagged like v1.0.224), anything whose tag starts with
"approved", drafts, and the two newest previews. With dry run on (the default) it only lists what would go.

Usage: cleanup_previews.py OWNER/REPO DRY_RUN(true|false)
Needs the gh command with a token in GH_TOKEN.
"""
import datetime
import json
import os
import re
import subprocess
import sys

KEEP_NEWEST = 2
MIN_AGE = datetime.timedelta(days=2)
OFFICIAL_TAG = re.compile(r"^v\d+(\.\d+)+$")


def gh(*args):
    return subprocess.run(["gh", "api", *args], check=True, capture_output=True, text=True).stdout


def when(text):
    return datetime.datetime.fromisoformat(text.replace("Z", "+00:00"))


def human(size):
    return "%.1f ميغا" % (size / 1024 / 1024)


def main():
    repo, dry = sys.argv[1], sys.argv[2].strip().lower() != "false"
    pages, page = [], 1
    while True:
        batch = json.loads(gh("repos/%s/releases?per_page=100&page=%d" % (repo, page)))
        pages += batch
        if len(batch) < 100:
            break
        page += 1
    now = datetime.datetime.now(datetime.timezone.utc)

    kept, previews = [], []
    for r in pages:
        tag = r.get("tag_name") or ""
        if r.get("draft"):
            kept.append((r, "مسودة"))
        elif not r.get("prerelease") or OFFICIAL_TAG.match(tag):
            kept.append((r, "إصدار رسمي"))
        elif tag.lower().startswith("approved"):
            kept.append((r, "يبدأ بـ approved"))
        else:
            previews.append(r)

    previews.sort(key=lambda r: when(r["created_at"]), reverse=True)
    for r in previews[:KEEP_NEWEST]:
        kept.append((r, "من أحدث معاينتين"))
    delete = []
    for r in previews[KEEP_NEWEST:]:
        if now - when(r["created_at"]) >= MIN_AGE:
            delete.append(r)
        else:
            kept.append((r, "عمره أقل من يومين"))

    total = sum(a.get("size", 0) for r in delete for a in r.get("assets", []))
    lines = ["## تنظيف إصدارات التجربة", "",
             ("**تجربة بدون حذف**: هذه قائمة ما كان سينحذف فقط." if dry else "**حذف فعلي.**"), "",
             "### %s (%d إصدار، %s)" % ("سينحذف" if dry else "انحذف", len(delete), human(total)), ""]
    failures = []
    for r in delete:
        tag = r["tag_name"]
        size = sum(a.get("size", 0) for a in r.get("assets", []))
        line = "- `%s` — %s — %d ملف — %s" % (tag, r["created_at"][:10], len(r.get("assets", [])), human(size))
        if not dry:
            try:
                gh("-X", "DELETE", "repos/%s/releases/%d" % (repo, r["id"]))
                try:
                    gh("-X", "DELETE", "repos/%s/git/refs/tags/%s" % (repo, tag))
                except subprocess.CalledProcessError as e:
                    line += " (الإصدار انحذف، والوسم لم ينحذف: %s)" % e.stderr.strip()[:120]
            except subprocess.CalledProcessError as e:
                failures.append(tag)
                line += " — فشل الحذف: %s" % e.stderr.strip()[:120]
        lines.append(line)
    lines += ["", "### باقٍ ولن يُلمس (%d)" % len(kept), ""]
    for r, why in sorted(kept, key=lambda k: k[0]["created_at"], reverse=True):
        lines.append("- `%s` — %s — %s" % (r["tag_name"], r["created_at"][:10], why))

    text = "\n".join(lines) + "\n"
    print(text)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(text)
    if failures:
        sys.exit("فشل حذف %d إصدار: %s" % (len(failures), ", ".join(failures)))


if __name__ == "__main__":
    main()
