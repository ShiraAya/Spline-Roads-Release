"""Clean Forge 1.20.1 source build. Linux x86-64, JDK 17, Python 3.10+, curl.
The compiler inputs are from Forge, Mojang and Modrinth. No installed mod or
previous release is used. Generated dependencies stay under build/forge.
"""

from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

sys.dont_write_bytecode = True
from package_mod import package

ROOT = Path(__file__).resolve().parents[1]
TOOLS = ROOT / "tools"
GAME = ROOT / "build" / "forge"
JDK = Path(os.environ.get("JAVA_HOME", "/nonexistent")).resolve()
JAVA = JDK / "bin" / "java"
FORGE = "1.20.1-47.4.20"
MC = "7d22ec1fc932b4fcd0606ad7d076e47c31bb98c9"
CDN = "https://cdn.modrinth.com/data/"
ARTIFACTS = {
    "dh.jar": (
        "Xs0XTOVv/versions/TuyyGndu/DistantHorizonsApi-7.3.0.jar",
        "9b42e91791f255fc99eb178d5118ce486cc944da512e46f1d3b762bf1e4d9db9",
    ),
    "mtr4.jar": (
        "XKPAmI6u/versions/R05lh1Ys/MTR-forge-4.0.5%2B1.20.1.jar",
        "97466eb715ab02f50a7f7e23f920bf9fdd9d5e4bbb12620c06c6751324c66e9a",
    ),
    "mtr3.jar": (
        "XKPAmI6u/versions/YLvg95i9/MTR-forge-1.20.1-3.2.2-hotfix-2.jar",
        "4eafb64a6132ad92b20b7d15c4ea21ebc292b09ec6c4602626d59439854dc1e7",
    ),
    "rubidium.jar": (
        "4ZqxOvjD/versions/VKligEsm/rubidium-mc1.20.1-0.7.1.jar",
        "f281204c19d7ef1eb8ca6181146ac828e87fcfdde7053facaabf71d9ded35c85",
    ),
}


def matches(path, digest):
    if not path.is_file():
        return False
    algo = "sha1" if len(digest) == 40 else "sha256"
    return hashlib.new(algo, path.read_bytes()).hexdigest() == digest


def fetch(job):
    path, url, digest = job
    if matches(path, digest):
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    urls = [url]
    for base in ("maven.minecraftforge.net", "libraries.minecraft.net"):
        if base in url:
            urls.append(url.replace(base, "repo.maven.apache.org/maven2"))
    with tempfile.TemporaryDirectory(dir=GAME) as tmp:
        data = Path(tmp) / path.name
        for link in urls:
            process = subprocess.run(
                [
                    "curl",
                    "-q",
                    "-fsSL",
                    "--proto",
                    "=https",
                    "--proto-redir",
                    "=https",
                    "--retry",
                    "2",
                    "--max-time",
                    "240",
                    "-o",
                    data,
                    link,
                ]
            )
            if not process.returncode and matches(data, digest):
                data.replace(path)
                return
    raise RuntimeError(f"Missing or invalid dependency {path.name} from {url}")


def prepare():
    fetch(
        (
            Path("forge.jar"),
            f"https://maven.minecraftforge.net/net/minecraftforge/forge/{FORGE}/forge-{FORGE}-installer.jar",
            "0ebcf198609f925e0018842a79473ef74fda78534f86d82f2c0fdb26449c1fa4",
        )
    )
    fetch(
        (Path("vanilla.json"), f"https://piston-meta.mojang.com/v1/packages/{MC}/1.20.1.json", MC)
    )
    jobs = {}
    with ZipFile("forge.jar") as install:
        Path("profile.json").write_bytes(install.read("install_profile.json"))
        Path("forge.json").write_bytes(install.read("version.json"))
        Path("client.lzma").write_bytes(install.read("data/client.lzma"))
        import dependencies as deps

        for file, key in (("client.jar", "client"), ("official.txt", "client_mappings")):
            data = deps.V["downloads"][key]
            jobs[Path(file)] = data["url"], data["sha1"]
        for meta in (deps.P, deps.F, deps.V):
            for lib in meta["libraries"]:
                if not deps.valid(lib):
                    continue
                path = deps.path(lib["name"])
                data = lib["downloads"]["artifact"]
                name = "maven/" + path.relative_to(deps.libraries).as_posix()
                if name in install.namelist():
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_bytes(install.read(name))
                jobs[path] = data["url"], data["sha1"]
    for file, (part, digest) in ARTIFACTS.items():
        jobs[Path(file)] = CDN + part, digest
    print("Checking", len(jobs), "dependencies", flush=True)
    with ThreadPoolExecutor(8) as pool:
        list(pool.map(fetch, [(p, *job) for p, job in jobs.items()]))
    with open("setup.log", "w") as log:
        for script in ("install_forge.py", "mappings.py"):
            subprocess.run(
                [sys.executable, TOOLS / script], stdout=log, stderr=subprocess.STDOUT, check=True
            )
            if script == "install_forge.py":
                generated = json.loads(Path("map.json").read_text())
                for key in ("MC_SLIM", "MC_EXTRA", "PATCHED"):
                    if not matches(Path(generated[key]), generated[key + "_SHA"].strip("'")):
                        raise RuntimeError("Forge processor output mismatch for " + key)
        if not matches(
            Path("mojmap-to-srg.tsrg"),
            "bf01911f0269115bbd49b837ddc4514a35f4526b79f65270f2b73e8f649023ca",
        ):
            raise RuntimeError("Unexpected mappings")
        cp = Path("classpath").read_text().split(os.pathsep)
        asm = next(f for f in cp if f.endswith("/asm-9.9.1.jar"))
        subprocess.run([JAVA, "-cp", asm, TOOLS / "Access.java"], check=True, stdout=log)


def main():
    if sys.version_info < (3, 10) or not __debug__ or sys.platform != "linux" or ":" in str(ROOT):
        raise SystemExit("Use Linux x86-64 and Python 3.10+ without -O in a path without colons.")
    if not JAVA.is_file() or 'JAVA_VERSION="17.' not in (JDK / "release").read_text():
        raise SystemExit("Set JAVA_HOME to a JDK 17 installation.")
    GAME.mkdir(parents=True, exist_ok=True)
    os.chdir(GAME)
    os.environ["PATH"] = str(JDK / "bin") + os.pathsep + os.environ["PATH"]
    os.environ["PYTHONDONTWRITEBYTECODE"] = "1"
    prepare()
    inputs = [
        str(GAME / "dev-at.jar"),
        Path("classpath").read_text(),
        *(str(GAME / k) for k in ARTIFACTS),
    ]
    cp = os.pathsep.join(inputs)
    sources = sorted((ROOT / "src/main/java").rglob("*.java"))
    print("Compiling", len(sources), "Java files", flush=True)
    with tempfile.TemporaryDirectory(dir=GAME) as stage:
        out = Path(stage)
        (out / "cp").write_text(cp)
        subprocess.run(
            [
                JDK / "bin/javac",
                "-J-XX:TieredStopAtLevel=1",
                "-J-Xmx2000m",
                "--release",
                "17",
                "-proc:none",
                "-implicit:none",
                "-g",
                "-encoding",
                "UTF-8",
                "-classpath",
                cp,
                "-d",
                out / "classes",
                *sources,
            ],
            check=True,
        )
        package(ROOT, GAME, out, ROOT / "build/libs")


if __name__ == "__main__":
    main()
