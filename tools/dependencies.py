from pathlib import Path
import json

P, F, V = [json.load(open(x + ".json")) for x in ("profile", "forge", "vanilla")]
libraries = Path("libraries").absolute()


def path(c):
    n, _, ext = c.partition("@")
    g, a, v, *t = n.split(":")
    return libraries / g.replace(".", "/") / a / v / ("-".join([a, v] + t) + "." + (ext or "jar"))


def valid(a):
    return "rules" not in a or any(
        r.get("os", {}).get("name") == "linux" and r["action"] == "allow" for r in a["rules"]
    )
