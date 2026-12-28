"""Generate the offline viewer from the tested crafting station layouts."""
import csv
import json

from tools.version import full_display_version


def generate(root, work, out, pages, version):
    layouts, pool, ids = {}, [], {}
    with (work / "layouts.csv").open() as rows:
        for key, count, *values in csv.reader(rows):
            size, scale, header = key.split("/")
            runs = layouts.setdefault(size, {}).setdefault(scale, {}).setdefault(header, [])
            entry = tuple(map(int, values))
            if entry not in ids:
                ids[entry] = len(pool)
                pool.append(entry)
            if runs and runs[-1][1] == ids[entry]:
                runs[-1][0] = int(count)
            else:
                runs.append([int(count), ids[entry]])
    with (work / "metrics.csv").open() as rows:
        metrics = {key: list(map(int, values)) for key, *values in csv.reader(rows)}
    if not metrics or any(layouts[size][scale][h][-1][0] != 1024
                          for size in layouts for scale in layouts[size] for h in ("0", "10")):
        raise ValueError("Incomplete preview data")
    html = (root / "template/preview.html").read_text(encoding="utf-8").replace("@VERSION@", full_display_version(version))
    for token, payload in (("@DATA@", layouts), ("@POOL@", pool), ("@METRICS@", metrics)):
        html = html.replace(token, json.dumps(payload, separators=(",", ":")))
    preview = out.with_name(out.stem + "-preview.html")
    (work / preview.name).write_bytes(html.replace("\r\n", "\n").encode("utf-8"))
    (work / preview.name).replace(preview)
    pages.mkdir(parents=True, exist_ok=True)
    (pages / "index.html").write_bytes(preview.read_bytes())
    print(preview, len(metrics) * 2 * 1024, "layouts")
