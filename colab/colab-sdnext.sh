#!/usr/bin/env bash
###############################################################################
# colab-sdnext.sh — lean SD.next deployer for the Google Colab FREE tier (T4).
#
# Unlike deploy-sdnext.sh (RunPod, full library), this installs ONE "facet"
# so it stays inside Colab's ~80 GB disk / 16 GB VRAM / ~12 GB RAM limits.
#
#   FACET=sdxl|flux|qwen|video  bash colab-sdnext.sh
#
# Facets (approx. download):
#   sdxl   SDXL base 1.0                            ~7 GB    (safe on T4)
#   flux   FLUX.2 klein 4B fp8 + VAE                ~4.5 GB  (safe on T4)
#          (set FLUX_DEV=1 + HF_TOKEN to add gated FLUX.1-dev, 24 GB: needs
#           SDNQ/quantization + offload enabled in the UI to fit a T4)
#   qwen   Qwen-Image 2512 (20B)                    ~45 GB   (EXPERIMENTAL:
#          needs quantization + CPU offload; ~12 GB system RAM is the limit)
#   video  Wan 2.2 TI2V 5B (diffusers)              ~25 GB   (short clips)
#
# Env knobs: FACET, HF_TOKEN, PORT(7860), WORK_DIR(/content),
#   DRIVE_DIR (e.g. /content/drive/MyDrive/SDNext/colab: outputs + config persist
#   there), MODELS_ON_DRIVE=1 (default: models stored in the shared Drive library
#   SDNext/shared/models, downloaded once, reused by every facet/session),
#   SHARED_DIR, DEFAULTS_JSON (extra settings merged into the seeded
#   config; default: $DRIVE_DIR/defaults.json if present), TUNNEL=colab|cloudflared|both|none, EXTRA_ARGS, MODEL_URLS.
#   GRADIO_AUTH ("user:pass": protects UI + API; notebooks prompt for it).
# The notebook mounts Drive for you; this script only reads DRIVE_DIR.
###############################################################################
set -Eeuo pipefail

: "${FACET:=sdxl}"
: "${WORK_DIR:=/content}"
: "${SDNEXT_DIR:=${WORK_DIR}/sdnext}"
: "${SDNEXT_REPO:=https://github.com/vladmandic/sdnext.git}"
: "${SDNEXT_BRANCH:=master}"
: "${PORT:=7860}"
: "${HF_TOKEN:=}"
: "${DRIVE_DIR:=}"
: "${MODELS_ON_DRIVE:=1}"                 # models live in the shared Drive library
: "${SHARED_DIR:=}"                        # default: <parent of DRIVE_DIR>/shared
: "${TUNNEL:=colab}"                       # colab (private, via notebook) | cloudflared (public URL) | both | none
: "${EXTRA_ARGS:=}"
: "${MODEL_URLS:=}"
: "${FLUX_DEV:=0}"
: "${MIN_FREE_GB:=}"

log() { printf '[%(%H:%M:%S)T] %s\n' -1 "$*"; }
die() { log "ERROR: $*"; exit 1; }

# id|kind|source|includes|target_subdir|size_gb|gated
case "$FACET" in
  sdxl)  MODELS=("sdxl-base|file|https://huggingface.co/stabilityai/stable-diffusion-xl-base-1.0/resolve/main/sd_xl_base_1.0.safetensors||Stable-diffusion|7|") ; NEED=20 ;;
  flux)  MODELS=("flux2-klein-4b-fp8|file|https://huggingface.co/black-forest-labs/FLUX.2-klein-4b-fp8/resolve/main/flux-2-klein-4b-fp8.safetensors||Stable-diffusion|4.1|"
                 "flux2-vae|file|https://huggingface.co/Comfy-Org/vae-text-encorder-for-flux-klein-4b/resolve/main/split_files/vae/flux2-vae.safetensors||VAE|0.4|")
         NEED=20
         if [[ "$FLUX_DEV" == 1 ]]; then
           MODELS+=("flux1-dev|file|https://huggingface.co/black-forest-labs/FLUX.1-dev/resolve/main/flux1-dev.safetensors||Stable-diffusion|24|gated"); NEED=45
         fi ;;
  qwen)  MODELS=("qwen-image-2512|hf|Qwen/Qwen-Image-2512|*.safetensors *.json|diffusers/qwen-image-2512|45|") ; NEED=65 ;;
  video) MODELS=("wan22-ti2v-5b|hf|Wan-AI/Wan2.2-TI2V-5B-Diffusers||diffusers/wan22-ti2v-5b|25|") ; NEED=45 ;;
  *) die "unknown FACET '$FACET' (sdxl|flux|qwen|video)" ;;
esac
: "${MIN_FREE_GB:=$NEED}"

log "facet=$FACET work=$WORK_DIR drive=${DRIVE_DIR:-none}"

# --- preflight ---------------------------------------------------------------
command -v nvidia-smi >/dev/null && nvidia-smi --query-gpu=name,memory.total --format=csv,noheader \
  || die "no GPU: Runtime > Change runtime type > T4 GPU"
[[ -z "$SHARED_DIR" && -n "$DRIVE_DIR" ]] && SHARED_DIR="$(dirname "$DRIVE_DIR")/shared"
[[ -n "$DRIVE_DIR" && "$MODELS_ON_DRIVE" == 1 ]] && MIN_FREE_GB=15   # models don't use local disk
free_gb=$(df -BG --output=avail "$WORK_DIR" | tail -1 | tr -dc '0-9')
(( free_gb >= MIN_FREE_GB )) || die "only ${free_gb} GB free, facet needs ~${MIN_FREE_GB} GB"
SUDO=""; [[ $EUID -ne 0 ]] && command -v sudo >/dev/null && SUDO=sudo

# --- system deps ---------------------------------------------------------------
if ! command -v git >/dev/null || ! python3 -c 'import venv, ensurepip' 2>/dev/null; then
  log "installing apt deps"
  $SUDO apt-get update -qq && $SUDO apt-get install -y -qq git python3-venv python3-dev build-essential libgl1 libglib2.0-0 >/dev/null
fi
$SUDO apt-get install -y -qq aria2 >/dev/null 2>&1 || true

# --- clone + install -----------------------------------------------------------
if [[ ! -d "$SDNEXT_DIR/.git" ]]; then
  log "cloning SD.next"
  git clone --depth 1 --branch "$SDNEXT_BRANCH" "$SDNEXT_REPO" "$SDNEXT_DIR"
fi
cd "$SDNEXT_DIR"
VENV="$SDNEXT_DIR/venv"
[[ -x "$VENV/bin/python" ]] || python3 -m venv "$VENV"
if [[ ! -f "$VENV/.installed" ]]; then
  log "running SD.next installer (torch + deps, ~10 min)"
  "$VENV/bin/python" -m pip install -q --upgrade pip wheel
  "$VENV/bin/python" installer.py --use-cuda --skip-extensions
  "$VENV/bin/python" -m pip install -q -U "huggingface_hub[cli]" hf_transfer
  touch "$VENV/.installed"
fi

# --- persistence: Drive for outputs/config, optionally models --------------------
link_to_drive() { # <local path> <drive subpath>
  local loc="$1" dst="${DRIVE_DIR}/$2"
  mkdir -p "$dst"
  if [[ -d "$loc" && ! -L "$loc" ]]; then cp -an "$loc"/. "$dst"/ 2>/dev/null || true; rm -rf "$loc"; fi
  [[ -L "$loc" ]] || ln -s "$dst" "$loc"
}
if [[ -n "$DRIVE_DIR" && -d "$DRIVE_DIR" ]]; then
  link_to_drive "$SDNEXT_DIR/outputs" "outputs/$FACET"
  for f in config.json ui-config.json styles.csv; do   # restore saved settings
    [[ -f "$DRIVE_DIR/$f" ]] && cp -f "$DRIVE_DIR/$f" "$SDNEXT_DIR/$f"
  done
  if [[ "$MODELS_ON_DRIVE" == 1 ]]; then   # shared model library (all envs/facets)
    mkdir -p "$SHARED_DIR/models"/{Stable-diffusion,VAE,Lora,embeddings,diffusers}
    if [[ -d "$SDNEXT_DIR/models" && ! -L "$SDNEXT_DIR/models" ]]; then cp -an "$SDNEXT_DIR/models"/. "$SHARED_DIR/models"/ 2>/dev/null || true; rm -rf "$SDNEXT_DIR/models"; fi
    [[ -L "$SDNEXT_DIR/models" ]] || ln -s "$SHARED_DIR/models" "$SDNEXT_DIR/models"
    log "model library: $SHARED_DIR/models"
  fi
else
  log "no DRIVE_DIR: outputs/settings will be lost when the runtime ends"
fi

# --- models --------------------------------------------------------------------
export HF_HUB_ENABLE_HF_TRANSFER=1
[[ -n "$HF_TOKEN" ]] && export HF_TOKEN
fetch_file() { # url dest
  local url="$1" dest="$2"
  [[ -s "$dest" ]] && { log "have $(basename "$dest")"; return 0; }
  mkdir -p "$(dirname "$dest")"
  local auth=""; [[ -n "$HF_TOKEN" && "$url" == *huggingface.co* ]] && auth="Authorization: Bearer $HF_TOKEN"
  if command -v aria2c >/dev/null; then
    aria2c -x8 -s8 -c -q ${auth:+--header="$auth"} -d "$(dirname "$dest")" -o "$(basename "$dest")" "$url" || { rm -f "$dest"; return 1; }
  else
    curl -fL --retry 3 -C - ${auth:+-H "$auth"} -o "$dest" "$url" || { rm -f "$dest"; return 1; }
  fi
}
for m in "${MODELS[@]}"; do
  IFS='|' read -r id kind src inc sub size gated <<<"$m"
  [[ "$gated" == gated && -z "$HF_TOKEN" ]] && { log "SKIP $id: gated, set HF_TOKEN (and accept license on HF)"; continue; }
  dest="$SDNEXT_DIR/models/$sub"
  log "model $id (~${size} GB)"
  if [[ "$kind" == file ]]; then
    fetch_file "$src" "$dest/$(basename "$src")" || log "WARN: $id failed"
  else
    args=("$src" --local-dir "$dest")
    [[ -n "$inc" ]] && { for p in $inc; do args+=(--include "$p"); done; }
    "$VENV/bin/hf" download "${args[@]}" || log "WARN: $id failed"
  fi
done
for u in $MODEL_URLS; do fetch_file "$u" "$SDNEXT_DIR/models/Stable-diffusion/$(basename "${u%%\?*}")" || log "WARN: $u failed"; done

# --- first-boot default settings -------------------------------------------------
# Seeded ONLY if no config.json exists (a Drive-restored one always wins).
# Override with your own JSON: DEFAULTS_JSON=/path/to/file.json (merged on top).
if [[ ! -f "$SDNEXT_DIR/config.json" ]]; then
  log "seeding default config.json for facet=$FACET"
  FACET="$FACET" DEFAULTS_JSON="${DEFAULTS_JSON:-${DRIVE_DIR:+$DRIVE_DIR/defaults.json}}" \
  "$VENV/bin/python" - "$SDNEXT_DIR/config.json" <<'PY'
import json, os, sys
facet = os.environ["FACET"]
cfg = {
    "cuda_dtype": "FP16",                 # T4 has no bf16 support
    "diffusers_vae_tiling": True,
    "diffusers_vae_slicing": True,
    "diffusers_offload_mode": "balanced", # fit 16 GB VRAM
    "samples_filename_pattern": "[seq]-[date]-[model_name]-[seed]",
}
per = {
    "sdxl":  {"sd_model_checkpoint": "sd_xl_base_1.0.safetensors"},
    "flux":  {"sd_model_checkpoint": "flux-2-klein-4b-fp8.safetensors", "sd_vae": "flux2-vae.safetensors"},
    "qwen":  {"sd_model_checkpoint": "diffusers/qwen-image-2512", "diffusers_offload_mode": "sequential"},
    "video": {"sd_model_checkpoint": "diffusers/wan22-ti2v-5b", "diffusers_offload_mode": "sequential"},
}
cfg.update(per.get(facet, {}))
extra = os.environ.get("DEFAULTS_JSON", "")
if extra and os.path.isfile(extra):
    cfg.update(json.load(open(extra)))
    print("merged overrides from", extra)
json.dump(cfg, open(sys.argv[1], "w"), indent=2)
PY
fi

# --- tunnel --------------------------------------------------------------------
if [[ "$TUNNEL" == cloudflared || "$TUNNEL" == both ]]; then
  [[ -x /tmp/cloudflared ]] || curl -fsSL -o /tmp/cloudflared https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64
  chmod +x /tmp/cloudflared
  nohup /tmp/cloudflared tunnel --url "http://localhost:${PORT}" --no-autoupdate >/tmp/cloudflared.log 2>&1 &
  ( for _ in $(seq 60); do
      url=$(grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' /tmp/cloudflared.log | head -1 || true)
      [[ -n "$url" ]] && { echo; echo "=========== OPEN: $url ==========="; echo; break; }; sleep 2
    done ) &
fi

# --- periodic settings backup to Drive -----------------------------------------
if [[ -n "$DRIVE_DIR" && -d "$DRIVE_DIR" ]]; then
  ( while sleep 300; do
      for f in config.json ui-config.json styles.csv; do [[ -f "$SDNEXT_DIR/$f" ]] && cp -f "$SDNEXT_DIR/$f" "$DRIVE_DIR/$f"; done
    done ) &
fi

# --- launch (foreground: keeps the notebook cell alive = keeps the runtime) -----
log "starting SD.next on :$PORT"
AUTH_ARGS=()
if [[ -n "${GRADIO_AUTH:-}" ]]; then
  AUTH_ARGS=(--gradio-auth "$GRADIO_AUTH" --api-auth "$GRADIO_AUTH")   # user:pass for UI + API
  log "login enabled for UI and API"
else
  log "WARNING: no GRADIO_AUTH set; anyone with the tunnel URL has full access"
fi
# shellcheck disable=SC2086
exec "$VENV/bin/python" launch.py --use-cuda --listen --port "$PORT" --api-log "${AUTH_ARGS[@]}" $EXTRA_ARGS
