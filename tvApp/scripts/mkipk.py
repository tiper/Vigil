#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Packs the app directory and the service directory into one .ipk (bare ar member names, as
webOS's installer expects): python3 mkipk.py <app dir> <service dir>
VIGIL_VERSION, which a release sets from its tag, replaces the version the manifests carry."""
import gzip, io, json, os, sys, tarfile
from pathlib import Path

app_dir, service_dir = Path(sys.argv[1]), Path(sys.argv[2])
pkg = Path(__file__).resolve().parent.parent / "pkg"
app = json.loads((pkg / "appinfo.json").read_text())
ver = app["version"] = os.environ.get("VIGIL_VERSION") or app["version"]
aid = app["id"]
sid = json.loads((service_dir / "services.json").read_text())["id"]

def tgz(entries):
    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf, mode="wb", mtime=0) as gz:
        with tarfile.open(fileobj=gz, mode="w", format=tarfile.GNU_FORMAT) as t:
            for name, data, mode in entries:
                ti = tarfile.TarInfo(name)
                if data is None:
                    ti.type, ti.mode = tarfile.DIRTYPE, 0o755
                    t.addfile(ti)
                else:
                    ti.size, ti.mode = len(data), mode
                    t.addfile(ti, io.BytesIO(data))
    return buf.getvalue()

entries, size = [], 0
def tree(base, sources, executable=()):
    global size
    parts = base.strip("./").split("/")
    for i in range(1, len(parts) + 1):
        d = "./" + "/".join(parts[:i])
        if (d, None, 0) not in entries:
            entries.append((d, None, 0))
    for src in sources:
        for p in sorted(src.rglob("*")):
            rel = p.relative_to(src)
            if p.is_dir():
                entries.append((f"{base}/{rel}", None, 0))
            elif not p.name.endswith(".map"):
                data = p.read_bytes()
                if src == pkg and p.name == "appinfo.json":
                    data = json.dumps(app, indent=2).encode()
                elif src == service_dir and p.name == "package.json":
                    data = json.dumps({**json.loads(data), "version": ver}, indent=2).encode()
                size += len(data)
                entries.append((f"{base}/{rel}", data, 0o755 if p.name in executable else 0o644))

tree(f"./usr/palm/applications/{aid}", [pkg, app_dir], executable={app["main"]})
tree(f"./usr/palm/services/{sid}", [service_dir])
info = json.dumps({"app": aid, "id": aid, "loc_name": app["title"], "package_format_version": 2,
                   "vendor": app["vendor"], "version": ver, "services": [sid]}, indent=2).encode()
tree(f"./usr/palm/packages/{aid}", [])
entries.append((f"./usr/palm/packages/{aid}/packageinfo.json", info, 0o644))
data = tgz(entries)
control = (f"Package: {aid}\nVersion: {ver}\nSection: misc\nPriority: optional\nArchitecture: arm\n"
           f"Installed-Size: {size // 1024 + 1}\nMaintainer: tiper\nDescription: {app['title']}\n"
           "webOS-Package-Format-Version: 2\nwebOS-Packager-Version: x.y.x\n").encode()
ctl = tgz([("./control", control, 0o644)])

def member(name, d):
    return f"{name:<16}{0:<12}{0:<6}{0:<6}{'100644':<8}{len(d):<10}`\n".encode() + d + (b"\n" if len(d) % 2 else b"")

out = app_dir.parent / f"{aid}_{ver}_arm.ipk"
out.write_bytes(b"!<arch>\n" + member("debian-binary", b"2.0\n") + member("control.tar.gz", ctl) + member("data.tar.gz", data))
print(out, out.stat().st_size)
