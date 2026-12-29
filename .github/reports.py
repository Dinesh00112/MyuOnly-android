"""Opens an issue for each report the app left at its ntfy.sh topic. Anyone can write there, so nothing in it is trusted.

  reports.py             opens the issues, with the gh command
  reports.py --dry-run   only prints them
"""
import json, re, subprocess, sys, urllib.request

TOPIC = "myuonly-reports-981b4cf929d1eec0"  # the same as in ReportPage.kt
MOST = 20  # issues in one run, so a flood stays small
LABEL = "from-app"
DRY = "--dry-run" in sys.argv


def gh(*words, given=None):
    return subprocess.run(["gh", *words], input=given, capture_output=True, text=True, encoding="utf-8", check=True).stdout


def clean(value, most):
    """Plain text without control characters."""
    if not isinstance(value, str):
        return ""
    return re.sub(r"[^\S\n]+", " ", "".join(c for c in value.replace("\r\n", "\n") if c == "\n" or c.isprintable())).strip()[:most]


def issue(message):
    """The title, body and label for a message, or None when the app did not write it."""
    try:
        report = json.loads(message["message"])
        kind = {"bug": "bug", "idea": "enhancement"}[report["kind"]]
    except (KeyError, TypeError, ValueError):
        return None
    text = clean(report.get("text"), 1000)
    if not text or not re.fullmatch(r"\w{1,40}", str(message.get("id"))):
        return None
    first = text.split("\n")[0]
    title = first if len(first) <= 70 else first[:69].rstrip() + "…"
    about = ", ".join(f"{name} {re.sub(r'[^\w .()+-]', '', clean(report.get(key), 60))}" for name, key in (("μOnly", "app"), ("Android", "android"), ("phone", "phone")))
    # In a code block nobody is notified by an @name, and nothing is a link or a picture.
    fence = "`" * max([3] + [len(run) + 1 for run in re.findall("`+", text)])
    return title, f"{fence}text\n{text}\n{fence}\n\nSent from the app: {about}\n\n<!-- report:{message['id']} -->", kind


def main():
    with urllib.request.urlopen(f"https://ntfy.sh/{TOPIC}/json?poll=1&since=12h", timeout=60) as answer:
        messages = [json.loads(line) for line in answer.read(5_000_000).decode("utf-8").splitlines() if line.strip()]
    found = [(m["id"], made) for m in messages if m.get("event") == "message" and (made := issue(m))]
    if not found:
        return print("Nothing new")
    issues = [] if DRY else json.loads(gh("issue", "list", "--label", LABEL, "--state", "all", "--limit", "500", "--json", "body"))
    known = {mark[1] for one in issues if (mark := re.search(r"<!-- report:(\w+) -->\s*$", one["body"]))}
    opened, seen = 0, set()
    for key, (title, body, kind) in found:
        text = body.split("<!--")[0]
        if key in known or text in seen:
            continue
        seen.add(text)
        if opened == MOST:
            print("The rest waits for the next run")
            break
        if DRY:
            print(title, body, kind, sep="\n", end="\n\n")
        else:
            if not opened:
                gh("label", "create", LABEL, "--force", "--color", "0B7F74", "--description", "Sent from the app, without an account")
            print(gh("issue", "create", "--title", title, "--body-file", "-", "--label", kind, "--label", LABEL, given=body).strip())
        opened += 1


if __name__ == "__main__":
    main()
