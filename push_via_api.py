"""通过 GitHub API 推送本地 commit（git push 走不通时的兜底）。"""
import base64
import json
import subprocess
import sys

REPO = "liyuanhu56/fawntavern"
BRANCH = "main"
ROOT = "/storage/emulated/0/2/fawntavern"


def git(*args):
    return subprocess.run(
        ["git", "-C", ROOT, *args],
        capture_output=True, text=True, check=True,
    ).stdout


def api(method, path, body, token):
    import urllib.request
    url = f"https://api.github.com/repos/{REPO}{path}"
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", f"token {token}")
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "harness")
    if data:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=120) as resp:
        raw = resp.read()
    return json.loads(raw) if raw else {}


def main():
    remote_sha, commit_sha = sys.argv[1], sys.argv[2]
    token = subprocess.run(
        ["gh", "auth", "token"], capture_output=True, text=True, check=True
    ).stdout.strip()

    # diff 的基线用本地父提交（远端 sha 是 API 造的 commit，本地对象库没有）
    local_base = git("rev-parse", commit_sha + "^").strip()
    out = git("diff", "--name-status", local_base, commit_sha)
    changes = []
    for line in out.splitlines():
        if not line.strip():
            continue
        parts = line.split("\t")
        status = parts[0]
        if status.startswith("D"):
            changes.append(("D", parts[1]))
        else:
            changes.append((status, parts[-1]))

    base_tree = api("GET", f"/git/trees/{remote_sha}?recursive=1", None, token)
    by_path = {
        e["path"]: {"path": e["path"], "mode": e["mode"], "type": e["type"], "sha": e["sha"]}
        for e in base_tree.get("tree", [])
        if e["type"] == "blob"
    }

    for status, path in changes:
        if status == "D":
            by_path.pop(path, None)
            continue
        with open(f"{ROOT}/{path}", "rb") as f:
            content = f.read()
        blob = api("POST", "/git/blobs", {
            "content": base64.b64encode(content).decode(),
            "encoding": "base64",
        }, token)
        mode = by_path.get(path, {}).get("mode", "100644")
        if path.endswith(".sh"):
            mode = "100755"
        by_path[path] = {"path": path, "mode": mode, "type": "blob", "sha": blob["sha"]}
        print("uploaded", path)

    tree = api("POST", "/git/trees", {"tree": list(by_path.values())}, token)
    message = git("log", "-1", "--format=%B", commit_sha).strip()
    new_commit = api("POST", "/git/commits", {
        "message": message or "update",
        "tree": tree["sha"],
        "parents": [remote_sha],
    }, token)
    api("PATCH", f"/git/refs/heads/{BRANCH}", {
        "sha": new_commit["sha"],
        "force": False,
    }, token)
    print("pushed", new_commit["sha"])


if __name__ == "__main__":
    main()
