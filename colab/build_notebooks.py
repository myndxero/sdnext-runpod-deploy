#!/usr/bin/env python3
"""Regenerate colab/sdnext_<facet>.ipynb. Each notebook embeds colab-sdnext.sh
(so it works with a PRIVATE repo, no GitHub fetch) and opens the UI through
Colab's private port proxy (only your signed-in Google account can open it).
Run:  python3 colab/build_notebooks.py
"""
import json, pathlib

here = pathlib.Path(__file__).parent
script = (here / "colab-sdnext.sh").read_text()
import re as _re
VERSION = _re.search(r'SCRIPT_VERSION="([^"]+)"', script).group(1)

FACETS = {
    "sdxl": "SDXL (~7 GB)",
    "flux": "FLUX.2 klein 4B fp8 (~4.5 GB)",
    "qwen": "Qwen-Image 2512 (~45 GB, experimental on T4)",
    "video-ltx": "LTX-Video (~29 GB, fast)",
    "video-wan21": "Wan 2.1 T2V 1.3B video (~29 GB)",
    "video-wan22": "Wan 2.2 TI2V 5B video (~34 GB, tight on T4)",
    "video-cogvideox": "CogVideoX 2B video (~14 GB)",
}

DRIVE = '''from google.colab import drive
drive.mount('/content/drive')'''

def config(facet):
    c = f'''import os
os.environ.update(
    FACET="{facet}",
    DRIVE_DIR="/content/drive/MyDrive/SDNext/colab",
    MODELS_ON_DRIVE="1",    # models in MyDrive/SDNext/shared/models (download once)
    TUNNEL="both",          # set by PUBLIC_LINK below
)
PUBLIC_LINK = True          # False = private Colab window only (no public cloudflared URL)
SHOW_PASSWORD = False       # True = print the generated password (else read it from auth.txt on Drive)
os.environ["TUNNEL"] = "both" if PUBLIC_LINK else "colab"
# Optional secrets (Colab key icon, enable notebook access): HF_TOKEN, GRADIO_AUTH ("user:pass").
try:
    from google.colab import userdata
    for k in ("HF_TOKEN", "GRADIO_AUTH"):
        try: os.environ[k] = userdata.get(k)
        except Exception: pass
except ImportError:
    pass

# Default login: if no GRADIO_AUTH secret, generate a random one once and keep it on Drive.
if not os.environ.get("GRADIO_AUTH"):
    import secrets
    af = os.path.join(os.environ["DRIVE_DIR"], "auth.txt")
    os.makedirs(os.path.dirname(af), exist_ok=True)
    if not os.path.isfile(af):
        open(af, "w").write("sdnext:" + secrets.token_urlsafe(12))
    os.environ["GRADIO_AUTH"] = open(af).read().strip()
_u, _p = os.environ["GRADIO_AUTH"].split(":", 1)
print(f"UI/API login  ->  username: {{_u}}   password: " + (_p if SHOW_PASSWORD else "(hidden; see My Drive/SDNext/colab/auth.txt, or set SHOW_PASSWORD = True)"))
'''
    if facet == "flux":
        c += '''
FLUX_DEV = False   # True = also fetch gated FLUX.1-dev (needs HF_TOKEN secret + license accepted)
os.environ["FLUX_DEV"] = "1" if FLUX_DEV else "0"
'''
    return c

LAUNCH = '''import os, subprocess, time, urllib.request, urllib.error
import re
from google.colab import output
from IPython.display import display, HTML

PORT = int(os.environ.get("PORT", "7860"))

# Guard: the script file lives on the runtime, so re-running only this cell would reuse a stale copy.
_want = "__SCRIPT_VERSION__"
_have = open("colab-sdnext.sh").read() if os.path.exists("colab-sdnext.sh") else ""
if f'SCRIPT_VERSION="{_want}"' not in _have:
    raise SystemExit("colab-sdnext.sh is missing or stale. Run the %%writefile cell above first (Runtime > Run all).")

def ready():
    try:
        urllib.request.urlopen(f"http://127.0.0.1:{PORT}/", timeout=1)
        return True
    except urllib.error.HTTPError:
        return True          # 401 etc. still means the server is up
    except Exception:
        return False

proc = subprocess.Popen(["bash", "colab-sdnext.sh"], stdout=subprocess.PIPE,
                        stderr=subprocess.STDOUT, text=True, bufsize=1)
opened = False
pub_shown = False
try:
    for line in proc.stdout:          # streams the log and keeps the cell (runtime) alive
        print(line, end="")
        m = re.search(r"https://[a-z0-9-]+\\.trycloudflare\\.com", line)
        if m and not pub_shown:      # public link: show it and auto-open it
            pub_shown = True
            u = m.group(0)
            display(HTML(f'<h3>Public link (anyone with it can connect): <a href="{u}" target="_blank">{u}</a></h3>'
                         f'<script>window.open("{u}", "_blank");</script>'))
        if not opened and ready() and os.environ.get("TUNNEL", "both") in ("colab", "both"):
            opened = True
            print("\\n>>> SD.next is up, opening the private window (allow popups if blocked)\\n")
            output.serve_kernel_port_as_window(PORT)
except KeyboardInterrupt:
    proc.terminate()
print("server exited with", proc.wait())
'''

def cell(kind, src):
    c = {"cell_type": kind, "metadata": {}, "source": src.splitlines(True)}
    if kind == "code":
        c.update(outputs=[], execution_count=None)
    return c

for facet, desc in FACETS.items():
    cells = [
        cell("markdown", f"# SD.next on Colab: {desc}\n"
             "Runtime > Change runtime type > **T4 GPU**, then **Runtime > Run all**.\n"
             "The UI opens in a private window (only your Google account) and a public link is shown and auto-opened. "
             "Keep the last cell running."),
        cell("code", DRIVE),
        cell("code", config(facet)),
        cell("code", "%%writefile colab-sdnext.sh\n" + script),
        cell("code", LAUNCH.replace("__SCRIPT_VERSION__", VERSION)),
    ]
    nb = {"cells": cells,
          "metadata": {"accelerator": "GPU", "colab": {"provenance": []},
                       "kernelspec": {"name": "python3", "display_name": "Python 3"}},
          "nbformat": 4, "nbformat_minor": 0}
    (here / f"sdnext_{facet}.ipynb").write_text(json.dumps(nb, indent=1))
    print("wrote", f"sdnext_{facet}.ipynb")


# --- one-time "seed the Drive model library" notebook (CPU runtime is enough) ---
SEED_CFG = """import os
os.environ.update(DRIVE_DIR="/content/drive/MyDrive/SDNext/colab", MODELS_ON_DRIVE="1", DOWNLOAD_ONLY="1")
# Edit: which facets to download into My Drive/SDNext/shared/models (sizes in GB: sdxl 7, flux 4.5, qwen 45,
# video-ltx 29, video-wan21 29, video-wan22 34, video-cogvideox 14; ~163 GB total)
FACETS = ["sdxl", "flux", "qwen", "video-ltx", "video-wan21", "video-wan22", "video-cogvideox"]
FLUX_DEV = False    # True = also gated FLUX.1-dev (24 GB; needs HF_TOKEN secret + license accepted)
try:
    from google.colab import userdata
    os.environ["HF_TOKEN"] = userdata.get("HF_TOKEN")
except Exception:
    pass
os.environ["FLUX_DEV"] = "1" if FLUX_DEV else "0"
"""
SEED_RUN = """import subprocess
for f in FACETS:
    print(f"\\n===== {f} =====")
    r = subprocess.run(["bash", "colab-sdnext.sh"], env={**os.environ, "FACET": f})
    print("exit", r.returncode)
"""
cells = [
    cell("markdown", "# Seed the Drive model library (run once)\nDownloads every default model into "
         "`My Drive/SDNext/shared/models` so later notebooks never download them again. "
         "Works on a **CPU runtime** (no GPU needed); resumable, so rerun if it stops."),
    cell("code", DRIVE),
    cell("code", SEED_CFG),
    cell("code", "%%writefile colab-sdnext.sh\n" + script),
    cell("code", SEED_RUN),
]
nb = {"cells": cells, "metadata": {"colab": {"provenance": []}, "kernelspec": {"name": "python3", "display_name": "Python 3"}},
      "nbformat": 4, "nbformat_minor": 0}
(here / "sdnext_seed_models.ipynb").write_text(json.dumps(nb, indent=1))
print("wrote sdnext_seed_models.ipynb")
