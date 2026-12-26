from dependencies import Path, P, path, json
import zipfile, subprocess, hashlib
import re


def resolve(x):
    return str(path(x[1:-1])) if x.startswith("[") else D[x[1:-1]] if x.startswith("{") else x


D = {k: resolve(v["client"]) for k, v in P["data"].items()}
D.update(
    SIDE="client",
    MINECRAFT_JAR=str(Path("client.jar").absolute()),
    BINPATCH=str(Path("client.lzma").absolute()),
    MOJMAPS=str(Path("official.txt").absolute()),
)
for p in P["processors"]:
    if "client" not in p.get("sides", ["client"]) or "DOWNLOAD_MOJMAPS" in p["args"]:
        continue
    jar = path(p["jar"])
    manifest = zipfile.ZipFile(jar).read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
    main = re.search("Main-Class: ([^\r\n]+)", manifest)[1]
    args = [
        "java",
        "-XX:TieredStopAtLevel=1",
        "-Xmx2000m",
        "-cp",
        ":".join(map(str, [jar] + list(map(path, p["classpath"])))),
        main,
        *map(resolve, p["args"]),
    ]
    print(main, flush=True)
    subprocess.run(args, check=True)
    if "MERGE_MAPPING" in args:
        args[args.index(D["MERGED_MAPPINGS"])] = "./moj.tsrg"
        subprocess.run(args + ["--methods", "--fields"], check=True)
for k in ["MC_SLIM", "MC_EXTRA", "PATCHED"]:
    print(k, hashlib.sha1(Path(D[k]).read_bytes()).hexdigest(), D[k + "_SHA"])
Path("map.json").write_text(json.dumps(D))
Path("renamer-jar.txt").write_text(str(path("net.minecraftforge:ForgeAutoRenamingTool:0.1.22:all")))
