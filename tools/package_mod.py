from zipfile import ZipFile, ZIP_DEFLATED, ZipInfo
import hashlib, subprocess


def content(d):
    return {x.relative_to(d).as_posix(): x.read_bytes() for x in d.rglob("*") if x.is_file()}


def write(p, items):
    with ZipFile(p, "w") as z:
        for k, v in items.items():
            z.writestr(ZipInfo(k), v, compress_type=ZIP_DEFLATED)


def package(root, g, d, out):
    java = "java"
    c = content(d / "classes")
    write(d / "dev.jar", dict(sorted(c.items())))
    libs = [a for f in (d / "cp").read_text().split(":") for a in ("--lib", f)]
    with (d / "remap.log").open("w") as log:
        subprocess.run(
            [
                java,
                "-XX:TieredStopAtLevel=1",
                "-XX:ActiveProcessorCount=3",
                "-Xmx1600m",
                "-jar",
                (g / "renamer-jar.txt").read_text(),
                "--input",
                d / "dev.jar",
                "--output",
                (d / "srg.jar").resolve(),
                "--names",
                g / "mojmap-to-srg.tsrg",
                "--threads",
                "3",
                "--strip-sigs",
                *libs,
            ],
            stdout=log,
            stderr=subprocess.STDOUT,
            check=True,
        )
    with ZipFile(d / "srg.jar") as z:
        classes = {k: z.read(k) for k in z.namelist() if k.endswith(".class")}
    assert classes.keys() == c.keys() and all(
        k.startswith("com/sora/splineroads/") and v[:8] == bytes.fromhex("cafebabe0000003d")
        for k, v in classes.items()
    )
    ver = next(
        line.split("'")[1]
        for line in (root / "build.gradle").read_text().splitlines()
        if line.startswith("version = ")
    )
    items = {
        "META-INF/MANIFEST.MF": (
            "Manifest-Version: 1.0\r\nImplementation-Version: " + ver + "\r\n\r\n"
        ).encode("ascii")
    }
    r = content(root / "src/main/resources")
    r["META-INF/THIRD_PARTY_NOTICES.md"] = (root / "THIRD_PARTY_NOTICES.md").read_bytes()
    r.update(
        {"META-INF/licenses/" + k: v for k, v in content(root / "THIRD_PARTY_LICENSES").items()}
    )
    items.update(sorted(r.items()))
    items.update(sorted(classes.items()))
    out.mkdir(parents=True, exist_ok=True)
    f = out / ("splineroads-" + ver + ".jar")
    write(f, items)
    with ZipFile(f) as z:
        assert z.testzip() is None and len(z.namelist()) == len(items)
    print(f, f.stat().st_size, hashlib.sha256(f.read_bytes()).hexdigest(), len(classes))
