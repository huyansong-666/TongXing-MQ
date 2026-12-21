"""Seed the loopback development stack without copying real user data."""
import datetime as dt
import hashlib
import json
from pathlib import Path
import re
import secrets
import subprocess
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
BASE = "http://127.0.0.1:18080"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
AUTHOR = "同行演示编辑部"


def request(path, method="GET", body=None, token=None, raw=False):
    headers = {}
    if body is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(body, ensure_ascii=False).encode("utf-8")
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(BASE + path, method=method, data=body, headers=headers)
    with OPENER.open(req, timeout=12) as response:
        data = response.read()
    return data if raw else json.loads(data) if data else None


def attach_body(post_id, owner_id, path, data):
    if not all(re.fullmatch(r"[0-9]+", str(value)) for value in (post_id, owner_id)):
        raise ValueError("Expected numeric post and author IDs")
    if not re.fullmatch(r"/demo/notes/[a-z-]+[.]md", path):
        raise ValueError("Unexpected demo content path")
    sha = hashlib.sha256(data).hexdigest()
    statement = (
        f"UPDATE know_posts SET content_url='{path}', content_size={len(data)}, content_sha256='{sha}' "
        f"WHERE id={post_id} AND creator_id={owner_id} AND status='draft'; "
        "SELECT ROW_COUNT();"
    )
    result = subprocess.run(
        ["docker", "compose", "-p", "tongxing-dev", "exec", "-T", "mysql", "sh", "-c",
         'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -u root -N -B "$MYSQL_DATABASE"'],
        cwd=ROOT, input=statement, encoding="utf-8", capture_output=True, timeout=20, check=True,
    )
    if result.stdout.strip() != "1":
        raise RuntimeError("Could not attach the demo body to the new draft")


def main():
    data = json.loads((ROOT / "scripts/demo-content.json").read_text(encoding="utf-8"))
    feed = request("/api/v1/knowposts/feed?page=1&size=50")["items"]
    titles = {post["title"] for post in feed if post["authorNickname"] == AUTHOR}
    activities = {entry["title"] for entry in request("/api/v1/outings")
                  if entry["details"].startswith("仅用于本地报名流程演示")}
    pending_posts = [post for post in data["posts"] if post["title"] not in titles]
    pending_activities = [entry for entry in data["activities"] if entry["title"] not in activities]
    if not pending_posts and not pending_activities:
        print("Demo content already exists.")
        return
    # Confirm static assets are served before adding database records.
    bodies = {post["contentUrl"]: request(post["contentUrl"], raw=True) for post in pending_posts}
    for path, body in bodies.items():
        expected = (ROOT / "tongxing-web/public" / path.lstrip("/")).read_bytes()
        if body != expected:
            raise RuntimeError(f"The running frontend does not include {path}")
    categories = {row["name"]: row["id"] for row in request("/api/v1/categories")}
    phone = "139" + str(secrets.randbelow(10**8)).zfill(8)
    identity = {"identifierType": "PHONE", "identifier": phone}
    code = request("/api/v1/auth/send-code", "POST", dict(identity, scene="REGISTER"))["devCode"]
    account = request("/api/v1/auth/register", "POST",
                      dict(identity, code=code, password=secrets.token_urlsafe(16), agreeTerms=True))
    token = account["token"]["accessToken"]
    owner = account["user"]["id"]
    request("/api/v1/profile", "PATCH", {"nickname": AUTHOR, "bio": "同行项目的演示活动与文章。"}, token)
    for post in pending_posts:
        post_id = request("/api/v1/knowposts/drafts", "POST", token=token)["id"]
        prefix = f"/api/v1/knowposts/{post_id}"
        payload = {field: post[field] for field in ("title", "description", "tags")}
        request(prefix, "PATCH", dict(payload, visible="public", tagId=categories[post["category"]]), token)
        path = post["contentUrl"]
        attach_body(post_id, owner, path, bodies[path])
        request(prefix + "/publish", "POST", token=token)
        print("Published", post["title"])
    zone = dt.timezone(dt.timedelta(hours=8))
    today = dt.datetime.now(zone).date()
    for entry in pending_activities:
        date = today + dt.timedelta(days=max(1, entry["offset"]))
        start = dt.datetime.combine(date, dt.time(entry["hour"], entry["minute"], tzinfo=zone))
        opens = start - dt.timedelta(hours=12) if entry["opensLater"] else None
        payload = {field: entry[field] for field in ("title", "place", "details", "capacity")}
        request("/api/v1/outings", "POST", dict(payload,
                startsAt=int(start.timestamp() * 1000),
                opensAt=int(opens.timestamp() * 1000) if opens else 0), token)
        print("Created", entry["title"])


if __name__ == "__main__":
    main()
