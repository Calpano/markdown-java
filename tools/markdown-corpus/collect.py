#!/usr/bin/env python3
"""Collects Markdown files from random GitHub repositories, for the tests of portable-text-markdown.

    python3 -I collect.py OUT [count] [seed]

One file from each repository that GitHub finds to be under a permissive licence. OUT must not exist. For each
file, OUT/files/<owner>__<repo>/ has the file, the repository's licence and, where it has one, its NOTICE;
OUT/manifest.json says where it is from, at which commit, and why it may be passed on.

Rather too strict than too lax: a repository is left out when anything hints at a second licence. It is no
legal advice: that the owner of a repository had the right to its content, nobody can check from outside.

Needs the GitHub CLI, logged in. What is downloaded is data: nothing in it is run.
"""
import base64, concurrent.futures, datetime, hashlib, json, pathlib, random, re, subprocess, sys, threading, time
import urllib.parse, urllib.request

# SPDX id: share of the searches. No copyleft (GPL, LGPL, AGPL, MPL, EPL), no CC-BY-SA, nothing "NOASSERTION".
LICENCES = {"MIT": 50, "Apache-2.0": 25, "BSD-3-Clause": 8, "BSD-2-Clause": 4, "ISC": 4, "CC0-1.0": 4, "Unlicense": 3, "0BSD": 2}
# A sentence each licence has, as a second look at what GitHub found.
SAYS = {"MIT": "permission is hereby granted, free of charge", "Apache-2.0": "apache license",
        "BSD-3-Clause": "redistribution and use in source and binary forms", "BSD-2-Clause": "redistribution and use in source and binary forms",
        "ISC": "permission to use, copy, modify, and", "CC0-1.0": "cc0", "Unlicense": "free and unencumbered software",
        "0BSD": "permission to use, copy, modify, and"}
OTHER_LICENCE = re.compile(r"\b[AL]?GPL|GNU (\w+ )*(General )?Public Licen|Mozilla Public|\bMPL\b|CC[- ]BY|Creative ?Commons|"
                           r"non-?commercial|all rights reserved|proprietary|copyleft|share-?alike|dual.licen", re.I)
LICENCE_FILE = re.compile(r"^(licen[sc]e|copying|unlicense)([-._].*)?$", re.I)
# Two licences side by side are fine where both are on the list.
FINE_LICENCE_FILE = re.compile(r"^(licen[sc]e|copying|unlicense)([-._](mit|apache|apache-2\.0|apache2|bsd|txt|md|rst))*$", re.I)
NOT_THEIRS = re.compile(r"(^|/)(vendor|vendors|node_modules|third[-_]?party|external|externals|deps|bower_components|pods|submodules|lib|libs)/", re.I)
NOT_CONTENT = re.compile(r"(^|/)(licen[sc]e|copying|notice|unlicense|code[-_]of[-_]conduct|third[-_]party.*)[^/]*$", re.I)
MIN, MAX = 300, 60_000

lock = threading.Lock()


def api(path, **params):
    args = ["gh", "api", "-X", "GET", path]
    for k, v in params.items():
        args += ["-f", f"{k}={v}"]
    done = subprocess.run(args, capture_output=True, text=True, timeout=60)
    if done.returncode:
        raise IOError(done.stderr.strip()[:200])
    return json.loads(done.stdout)


def raw(repo, sha, path):
    url = f"https://raw.githubusercontent.com/{repo}/{sha}/{urllib.parse.quote(path)}"
    with urllib.request.urlopen(url, timeout=30) as r:
        return r.read(2_000_000)


def candidate(found, rnd):
    """The entry of the manifest and the files to write, or why there is none."""
    repo = found["full_name"]
    licence = api(f"repos/{repo}/license")
    spdx = (licence.get("license") or {}).get("spdx_id")
    if spdx not in LICENCES:
        return f"licence {spdx}"
    if "/" in licence["path"]:
        return "licence not at the root"
    text = base64.b64decode(licence["content"])
    if SAYS[spdx] not in " ".join(text.decode("utf-8", "replace").lower().split()):
        return "licence text is not what GitHub says"
    sha = api(f"repos/{repo}/commits", per_page=1)[0]["sha"]
    tree = api(f"repos/{repo}/git/trees/{sha}", recursive=1)
    if tree.get("truncated"):
        return "tree too large to look through"
    blobs = {t["path"]: t for t in tree["tree"] if t["type"] == "blob" and t["mode"] != "120000"}
    licences = [p for p in blobs if LICENCE_FILE.match(p.rsplit("/", 1)[-1])]
    if any("/" not in p and not FINE_LICENCE_FILE.match(p) for p in licences) or any(p.upper().startswith("LICENSES/") for p in blobs):
        return "several licences at the root"
    own = {p.rsplit("/", 1)[0] + "/" for p in licences if "/" in p}
    paths = sorted(p for p, t in blobs.items() if p.lower().endswith((".md", ".markdown")) and MIN <= t.get("size", 0) <= MAX
                   and not NOT_THEIRS.search(p) and not NOT_CONTENT.search(p) and not any(p.startswith(d) for d in own))
    if not paths:
        return "no Markdown file that fits"
    readme = next((p for p in blobs if re.fullmatch(r"readme(\.\w+)?", p, re.I)), None)
    if readme and OTHER_LICENCE.search(raw(repo, sha, readme).decode("utf-8", "replace")):
        return "README hints at another licence"
    path = rnd.choice(paths)
    content = raw(repo, sha, path)
    try:
        source = content.decode("utf-8")
    except UnicodeDecodeError:
        return "not UTF-8"
    if OTHER_LICENCE.search(source):
        return "file hints at another licence"
    folder = repo.replace("/", "__")
    files = {path.rsplit("/", 1)[-1]: content, "LICENSE.txt": text}
    notice = next((p for p in blobs if re.fullmatch(r"notice(\.(txt|md))?", p, re.I)), None)
    if notice:
        files["NOTICE.txt"] = raw(repo, sha, notice)
    return {"file": f"files/{folder}/{path.rsplit('/', 1)[-1]}", "repository": f"https://github.com/{repo}", "commit": sha, "path": path,
            "url": f"https://github.com/{repo}/blob/{sha}/{urllib.parse.quote(path)}", "licence": spdx,
            "licenceFile": f"files/{folder}/LICENSE.txt", "licenceUrl": f"https://github.com/{repo}/blob/{sha}/{urllib.parse.quote(licence['path'])}",
            "redistributable": True, "conditions": "none" if spdx in ("CC0-1.0", "Unlicense", "0BSD") else
            "keep the licence text" + (" and NOTICE" if notice else "") + " with the file",
            "bytes": len(content), "sha256": hashlib.sha256(content).hexdigest(),
            "downloaded": datetime.date.today().isoformat()}, files


def main():
    out = pathlib.Path(sys.argv[1])
    count = int(sys.argv[2]) if len(sys.argv) > 2 else 200
    seed = int(sys.argv[3]) if len(sys.argv) > 3 else 1
    out.mkdir(parents=True)
    rnd = random.Random(seed)
    seen, hashes, entries, refused = set(), set(), [], {}

    def take(found, r):
        try:
            got = candidate(found, r)
        except Exception as e:  # one repository that cannot be read is no reason to stop
            got = f"error: {type(e).__name__}"
        with lock:
            if isinstance(got, str):
                refused[got] = refused.get(got, 0) + 1
            elif len(entries) < count and got[0]["sha256"] not in hashes:
                entry, files = got
                hashes.add(entry["sha256"])
                folder = (out / entry["file"]).parent
                folder.mkdir(parents=True)
                for name, content in files.items():
                    (folder / name).write_bytes(content)
                entries.append(entry)

    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        while len(entries) < count:
            started = time.time()
            licence = rnd.choices(list(LICENCES), list(LICENCES.values()))[0]
            days = 30 if licence in ("MIT", "Apache-2.0") else 365
            day = datetime.date(2012, 1, 1) + datetime.timedelta(rnd.randrange(5200))
            query = f"license:{licence.lower()} stars:>=10 fork:false created:{day}..{day + datetime.timedelta(days)}"
            try:
                pages = max(1, min(1000, api("search/repositories", q=query, per_page=1)["total_count"]) // 50)
                found = api("search/repositories", q=query, per_page=50, page=rnd.randint(1, pages))["items"]
            except IOError as e:
                print("search:", e, file=sys.stderr)
                time.sleep(20)
                continue
            fresh = [f for f in found if f["full_name"] not in seen]
            chosen = rnd.sample(fresh, min(8, len(fresh)))
            seen.update(f["full_name"] for f in chosen)
            list(pool.map(lambda a: take(*a), [(f, random.Random(rnd.random())) for f in chosen]))
            print(len(entries), licence, day, flush=True)
            time.sleep(max(0, 4.2 - (time.time() - started)))  # 30 searches a minute, two a round

    entries.sort(key=lambda e: e["file"].lower())
    (out / "manifest.json").write_text(json.dumps(entries, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("left out:", json.dumps(refused, indent=2))


main()
