from dependencies import Path, F, V, path, valid, json
import zipfile, subprocess
import re

D = json.load(open("map.json"))


def mapping():
    srg = open(D["MERGED_MAPPINGS"]).read().splitlines()[1:]
    moj = open("moj.tsrg").read().splitlines()[1:]
    classes = {ln.split()[0]: ln.split()[1] for ln in srg if not ln.startswith("\t")}
    files = [open(n + ".tsrg", "w") for n in ["srg-to-mojmap", "mojmap-to-srg"]]
    for f in files:
        print("tsrg2 left right", file=f)
    for a, b in zip(srg, moj, strict=True):
        if a.startswith("\t\t"):
            continue
        x, y = a.split(), b.split()
        assert x[:-1] == y[:-1], (x, y)
        if not a.startswith("\t"):
            prefix = ""
        else:
            prefix = "\t"
        mid = (
            " "
            if len(x) == 2
            else " "
            + re.sub(r"L([^;]+);", lambda m: "L" + classes.get(m[1], m[1]) + ";", x[1])
            + " "
        )
        for f, u, v in [(files[0], x, y), (files[1], y, x)]:
            print(prefix + u[-1] + mid + v[-1], file=f)


def classpaths():
    fver = "1.20.1-47.4.20"
    ll = [path(a["name"]) for x in [F, V] for a in x["libraries"] if valid(a)]
    mods = [
        path("net.minecraftforge:" + m + ":" + fver)
        for m in ["fmlcore", "javafmllanguage", "lowcodelanguage", "mclanguage"]
    ]
    u = path("net.minecraftforge:forge:" + fver + ":universal")
    Path("classpath").write_text(
        ":".join(map(str, [Path("dev.jar").absolute(), *mods, *ll, Path(D["MC_EXTRA"])]))
    )
    with zipfile.ZipFile("joined.jar", "w", zipfile.ZIP_STORED) as z:
        for src in [D["MC_SRG"], D["PATCHED"], u]:
            with zipfile.ZipFile(src) as inp:
                for name in inp.namelist():
                    if name.endswith(".class") and (src != D["MC_SRG"] or name not in patched):
                        z.writestr(name, inp.read(name))


def remap(src, dst, libs):
    cmd = [
        "java",
        "-Xmx2200m",
        "-XX:TieredStopAtLevel=1",
        "-jar",
        Path("renamer-jar.txt").read_text(),
        "--input",
        str(src),
        "--output",
        str(Path(dst).absolute()),
        "--names",
        "srg-to-mojmap.tsrg",
        "--threads",
        "3",
        "--strip-sigs",
    ]
    for lib in libs:
        cmd += ["--lib", lib]
    subprocess.run(cmd, check=True)


if __name__ == "__main__":
    patched = set(zipfile.ZipFile(D["PATCHED"]).namelist())
    mapping()
    classpaths()
    ll = Path("classpath").read_text().split(":")[1:]
    remap("joined.jar", "dev.jar", ll)
