#!/usr/bin/env python3
"""Copy each companion app's newest APK into a release of THIS repo (BeyondStride) and list them in
status/app-releases.json, which BeyondStride's Apps tab → ⬆️ App updates reads. The phone talks only to this repo.

The app list (release prefix + APK name) is read from AppUpdates.kt, so there's one list to keep up to date.
Apps are still built by their own workflows in the apps repo; this only copies finished APKs (public releases)."""
import json, os, re, sys, time, urllib.request, urllib.error

SRC = "michealsizemore1/ChatGPT-The-Master-App"
DST = os.environ.get("GITHUB_REPOSITORY", "michealsizemore1/beyondstride")
TOKEN = os.environ["GH_TOKEN"]
KT = "app/src/main/java/io/github/michealsizemore1/beyondstride/run/AppUpdates.kt"
OUT = "status/app-releases.json"

def api(url, method="GET", data=None, ctype="application/json", raw=False, accept="application/vnd.github+json"):
    if not url.startswith("http"): url = "https://api.github.com" + url
    body = data if isinstance(data, (bytes, type(None))) else json.dumps(data).encode()
    req = urllib.request.Request(url, data=body, method=method, headers={
        "Authorization": "Bearer " + TOKEN, "Accept": accept, "User-Agent": "beyondstride-app-mirror",
        **({"Content-Type": ctype} if body is not None else {})})
    for tries in range(4):
        try:
            with urllib.request.urlopen(req, timeout=300) as r:
                b = r.read()
                return b if raw else (json.loads(b) if b else {})
        except urllib.error.HTTPError as e:
            if e.code in (404, 422) or tries == 3: raise
        except Exception:
            if tries == 3: raise
        time.sleep(5 * (tries + 1))

apps = re.findall(r'Rel\("([^"]+)",\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)"\)', open(KT).read())
want = {prefix: (name, asset) for _, name, prefix, asset in apps}
# watch apps installed from BeyondStride's watch Settings (Updater.WATCH_APPS)
want.update({"bookshelf-watch-": ("Bookshelf watch", "Bookshelf-Watch.apk"), "encore-watch-": ("Encore watch", "Encore-Watch.apk")})
print(len(want), "apps in AppUpdates.kt")

# newest public release with the APK for every prefix in the apps repo
best = {}
for page in range(1, 8):
    rels = api(f"/repos/{SRC}/releases?per_page=100&page={page}")
    for rel in rels:
        if rel.get("draft") or rel.get("prerelease"): continue
        tag = rel["tag_name"]
        for prefix, (name, asset) in want.items():
            if not tag.startswith(prefix): continue
            n = tag[len(prefix):]
            if not n.isdigit(): continue
            n = int(n)
            if best.get(prefix, (0,))[0] >= n: continue
            a = next((x for x in rel.get("assets", []) if x["name"] == asset), None)
            if a: best[prefix] = (n, a)
    if len(rels) < 100 or len(best) == len(want): break

try: cur = json.load(open(OUT))
except Exception: cur = {}
cur.setdefault("apps", {})
changed = False; failed = []
for prefix, (n, a) in sorted(best.items()):
    have = cur["apps"].get(prefix, {})
    if have.get("n", 0) >= n: continue
    name, asset = want[prefix]; tag = f"{prefix}{n}"
    print(f"copy {name} {tag} ({a['size']//1024} KB)")
    try:
        data = api(a["url"], raw=True, accept="application/octet-stream")
        if len(data) != a["size"]: raise RuntimeError(f"size {len(data)} != {a['size']}")
        try:
            rel = api(f"/repos/{DST}/releases", "POST", {"tag_name": tag, "target_commitish": "main", "name": f"{name} {n}",
                      "body": f"Copy of {name} {n} for BeyondStride's ⬆️ App updates.", "make_latest": "false"})
        except urllib.error.HTTPError as e:
            if e.code != 422: raise
            rel = api(f"/repos/{DST}/releases/tags/{tag}")
        for x in rel.get("assets", []):
            if x["name"] == asset: api(x["url"], "DELETE")
        up = rel["upload_url"].split("{")[0] + "?name=" + asset
        api(up, "POST", data, ctype="application/vnd.android.package-archive")
        old = have.get("tag")
        cur["apps"][prefix] = {"name": name, "n": n, "tag": tag, "size": a["size"],
                               "url": f"https://github.com/{DST}/releases/download/{tag}/{asset}"}
        changed = True
        # the copy it replaces is no longer needed
        if old and old != tag:
            try:
                r = api(f"/repos/{DST}/releases/tags/{old}"); api(r["url"], "DELETE")
                api(f"/repos/{DST}/git/refs/tags/{old}", "DELETE")
            except Exception as e: print("  couldn't remove", old, e)
    except Exception as e:
        print("  FAILED", tag, e); failed.append(tag)

if changed:
    cur["updated"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    json.dump(cur, open(OUT, "w"), indent=1, sort_keys=True); open(OUT, "a").write("\n")
print("changed" if changed else "nothing new", "· failed:", failed)
sys.exit(1 if failed and not changed else 0)
