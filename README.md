# SD.Next RunPod Automated Deployment Suite (`v3.3.0`)

End-to-end automated deployment, **Front-End RunPod GPU Selector & Provisioner**, **Android (Termux + Native Linux Terminal) Control & Storage (`--phone-init`)**, **Google Drive** & **Direct Phone Storage (Android/iOS)** integration, **2026 Model & Extension Suite**, **Real-Time Output Streamer**, **GPU Idle Cost Guard**, and **Self-Healing Supervisor** for [SD.Next (`vladmandic/sdnext`)](https://github.com/vladmandic/sdnext).

---

## What's New & Fixed in `v3.3.0` / `v3.2.0`

1. **Upstream `vladmandic/sdnext` `launch.py` & `installer.py` Pipeline Alignment**:
   - Uses SD.Next's actual entrypoint (`launch.py`) and invokes its full installer workflow (`install_gradio`, `check_torch`, `check_onnx`, `check_transformers`, `check_diffusers`, `install_requirements`, `install_submodules`, `install_extensions`, `update_state`) with native `--uv` acceleration and `--quick` subsequent restarts.
   - Uses SD.Next's current CLI flags (`--auth` instead of legacy `--gradio-auth`, `--medvram` / `--lowvram` instead of `--medvram-sdxl`, and `-f` when running as root).
   - Creates the Python virtual environment with `--system-site-packages` (`VENV_SYSTEM_SITE_PACKAGES=1`) by default so pre-installed CUDA PyTorch wheels on RunPod's `runpod/pytorch:*` containers are reused immediately without a 6 GB re-download.
2. **RunPod Container Start Command SSH & Environment Preservation**:
   - When used as a RunPod Template **Container Start Command**, automatically exports container env vars to `/etc/rp_environment`, provisions `~/.ssh/authorized_keys` from RunPod's `$PUBLIC_KEY`, and starts `/usr/sbin/sshd` so you never lose RunPod SSH or Web Terminal access.
3. **Compact RunPod GraphQL Provisioner Bootstrap**:
   - `--provision` and `--wizard` now inject a compact GitHub `curl` bootstrap into `dockerArgs` instead of an 88 KB base64 blob, avoiding RunPod GraphQL and Docker command-line length limits.
4. **Hardened Shell Error Handling & Cross-Platform Portability**:
   - Scoped `IFS` strictly to `read` calls so array expansions (`${LAUNCH_ARGS[*]}`) never inherit `|` or newline delimiters.
   - Replaced all short-circuit `[[ cond ]] && cmd` expressions with explicit `if ...; then ...; fi` guards so false conditions never trigger `trap ERR` under `set -Euo pipefail`.

---

## Step-by-Step Instructions: Setting Up & Booting on RunPod

You can boot this suite on RunPod in **three ways** depending on your workflow.

### Method A: Paste into RunPod's "Container Start Command" (100% Automatic on Every Boot)

1. Log in to [RunPod](https://www.runpod.io/console/pods) and click **Deploy** (or **Templates** $\rightarrow$ **New Template**).
2. Choose any official RunPod PyTorch image, e.g.:
   ```text
   runpod/pytorch:2.4.0-py3.11-cuda12.4.1-devel-ubuntu22.04
   ```
3. Click **Edit Template** / **Customize Deployment** and set:
   - **Container Start Command**:
     ```bash
     bash -c "curl -fsSL https://raw.githubusercontent.com/myndxero/sdnext-runpod-deploy/main/deploy-sdnext.sh -o /workspace/deploy-sdnext.sh && chmod +x /workspace/deploy-sdnext.sh && exec /workspace/deploy-sdnext.sh"
     ```
   - **Container Disk**: `40 GB`
   - **Volume Disk**: `100 GB` (or attach a **Network Volume** mounted at `/workspace`)
   - **Expose HTTP Ports**: `7860,7861` (`7860` = SD.Next WebUI, `7861` = optional Phone WebDAV server)
   - **Expose TCP Ports**: `22`
4. *(Optional)* Under **Environment Variables**, add any settings you want:
   | Key | Example Value | Purpose |
   | :--- | :--- | :--- |
   | `MODEL_PROFILE` | `core` | `minimal`, `core`, `flux`, `video`, or `full` |
   | `RCLONE_CONFIG_B64` | `W2dkcml2ZV0KdHlw...` | Output of `base64 -w0 ~/.config/rclone/rclone.conf` for automatic Google Drive restore & backup |
   | `HF_TOKEN` | `hf_xxxx` | HuggingFace token (required for gated `flux1-dev` / `flux3-klein`) |
   | `CIVITAI_TOKEN` | `xxxx` | CivitAI API token for custom LoRAs/checkpoints |
   | `GRADIO_AUTH` | `admin:secret123` | Password-protects the public RunPod WebUI (`--auth`) |
   | `IDLE_SHUTDOWN_MINUTES` | `45` | Auto-backs up to Drive/Phone and stops the pod after 45 mins of GPU idle (`<3%`) |
   | `POD_WEBDAV_ENABLED` | `1` | Exposes pod files on port `7861` so iOS **Files** / Android can mount the pod as a drive |
5. Deploy the pod! Once initialization completes, open:
   ```text
   https://<YOUR_POD_ID>-7860.proxy.runpod.net
   ```

---

### Method B: Run Inside an Existing Pod's Web Terminal or SSH

If you already started a RunPod pod with default settings, open the **Web Terminal** (or SSH into the pod) and run:

```bash
curl -fsSL https://raw.githubusercontent.com/myndxero/sdnext-runpod-deploy/main/deploy-sdnext.sh -o /workspace/deploy-sdnext.sh
chmod +x /workspace/deploy-sdnext.sh
/workspace/deploy-sdnext.sh
```

Useful flags when running manually inside the pod:
- **Dry-run first (preview everything without changing disk)**:
  ```bash
  /workspace/deploy-sdnext.sh --dry-run
  ```
- **Interactive Google Drive authorization wizard**:
  ```bash
  /workspace/deploy-sdnext.sh --drive-auth
  ```
- **Update SD.Next and all 14 extensions to latest commits**:
  ```bash
  /workspace/deploy-sdnext.sh --update
  ```
- **Download extra CivitAI / HuggingFace LoRAs on boot**:
  ```bash
  /workspace/deploy-sdnext.sh --lora-urls "civitai://123456 civitai://789012"
  ```

---

### Method C: Front-End Auto-GPU Selector & Provisioner (Run from Your Laptop / PC)

If you want the script itself to query RunPod's live GPU inventory, pick the best available GPU for your budget, and create the pod automatically from your computer:

```bash
git clone https://github.com/myndxero/sdnext-runpod-deploy.git
cd sdnext-runpod-deploy

export RUNPOD_API_KEY="rp_your_api_key_here"

# 1. View live RunPod GPU availability & hourly prices:
./deploy-sdnext.sh --list-gpus --gpu-tier 24gb

# 2. Or launch the interactive TUI wizard:
./deploy-sdnext.sh --wizard

# 3. Or auto-provision a 24GB+ GPU pod directly from the command line:
export RCLONE_CONFIG_B64="$(base64 -w0 ~/.config/rclone/rclone.conf)"
export HF_TOKEN="hf_your_token"
./deploy-sdnext.sh --provision --gpu-tier 24gb --model-profile core --idle-shutdown 45
```

---

## Connecting Your Phone's Storage (Android & iOS)

Run `./deploy-sdnext.sh --phone-setup-guide` anytime for full details.

1. **One-Command Android Setup (`--phone-init`)**:
   - Run `./deploy-sdnext.sh --phone-init` inside **Termux** (or Android's Native Linux Terminal) to automatically install `openssh`/`rclone`/`python`/`termux-tools`, request `/sdcard` permission, create `/sdcard/SDNext/*`, acquire `termux-wake-lock`, generate an Ed25519 SSH key (`PHONE_KEY_B64`), start `sshd` on port `8022`, and save `~/sdnext-workspace/phone-env.sh` ready for `--wizard` or `--provision`.
2. **Pull Models/Inputs from Phone & Push Outputs to Phone (`--phone-host`)**:
   - Install **Tailscale** on your phone (note its `100.x.y.z` IP) and start an SFTP/WebDAV server (**Termux `sshd`** or **Material Files** on Android; **Secure ShellFish** or **FE File Explorer** on iOS).
   - Run:
     ```bash
     TAILSCALE_AUTH_KEY="tskey-auth-xxxx" PHONE_PASS="your-pass" \
     /workspace/deploy-sdnext.sh --phone-host 100.x.y.z --phone-port 8022 --phone-user u0_a245 --phone-path /sdcard/SDNext
     ```
3. **Mount the Pod as a Drive on Your Phone (`--phone-webdav`)**:
   - Run `/workspace/deploy-sdnext.sh --phone-webdav` (or set `POD_WEBDAV_ENABLED=1`).
   - Connect iOS **Files** (*Connect to Server*) or Android **Material Files** to `https://<pod-id>-7861.proxy.runpod.net`.
4. **Peer-to-Peer Syncthing (`SYNCTHING_ENABLED=1`)**:
   - Set `SYNCTHING_ENABLED=1` and `SYNCTHING_PHONE_ID="YOUR-56-CHAR-DEVICE-ID"` to pair automatically with **Syncthing-Fork** (Android) or **Möbius Sync** (iOS).

### Termux vs. Android Native Linux Terminal (AVF)

| Use Case | Termux | Android Native Terminal (Android 15/16+ VM) |
| :--- | :--- | :--- |
| **Control & provision RunPod (`--wizard` / `--provision`)** | **Best** — instant start, low RAM, auto-installs deps via `pkg` | Works well (Debian `aarch64` VM) |
| **Phone Storage SFTP Sync (`--phone-init` + Tailscale)** | **Best** — full `/sdcard/SDNext` access, `termux-wake-lock`, shares Android Tailscale IP | Behind AVF NAT; requires `tailscaled` inside VM or `--phone-webdav` / Syncthing |
| **Local On-Device Inference (no GPU)** | Requires `proot-distro` Debian (Bionic libc lacks PyTorch wheels); CPU-only (`--backend cpu`) | Debian `glibc` works natively for CPU installs (`--backend cpu`), though mobile ARM CPU is very slow for diffusion |


## Google Colab (free tier, T4)

`colab/` has one notebook per facet, each installing a single model family to fit
Colab's ~80 GB disk / 16 GB VRAM: `sdnext_sdxl`, `sdnext_flux`, `sdnext_qwen`
(experimental, needs quantization + offload), `sdnext_video-ltx`, `sdnext_video-wan21`, `sdnext_video-wan22`, `sdnext_video-cogvideox`.
Open a notebook from GitHub in Colab, run the cells, and open the printed
cloudflared URL. Outputs/settings persist to `MyDrive/SDNext/colab`. Everything else
is ephemeral, so each session reinstalls (~10 min). See `colab/colab-sdnext.sh`.

First boot seeds a T4-friendly `config.json` per facet (FP16, VAE tiling/slicing,
offload, default model). It is written only if no config exists, so settings
restored from Drive are never overwritten. Put extra overrides in
`MyDrive/SDNext/colab/defaults.json` (merged on top). Setting key names are
unverified against current SD.next; unknown keys are harmless, fix in the UI.

### Drive layout
One root folder, `My Drive/SDNext/`, split per environment: `colab/` (notebooks),
`runpod/` (deploy-sdnext.sh, `DRIVE_ROOT=SDNext/runpod`), and `local/` (reserved
for running SD.next on your own machine).

### Shared model library
Colab models live in `My Drive/SDNext/shared/models` (symlinked into SD.next as
`models/`), so each model downloads once and every facet/session reuses it;
local disk only holds the install. Outputs go to `colab/outputs/<facet>/`.
Drop your own checkpoints/LoRAs/embeddings into `shared/models/{Stable-diffusion,Lora,embeddings,VAE}`.
First load is slower (read over the Drive mount); set `MODELS_ON_DRIVE=0` for local-disk models.

### Private launch (no public URL)
Each notebook embeds the script (works with a private repo) and opens the UI
through Colab's port proxy (`serve_kernel_port_as_window`), reachable only by
your signed-in Google account. Use **Runtime > Run all**; after the one-time
Drive permission popup it installs and opens the page itself (allow popups).
Optional Colab Secrets: `HF_TOKEN` (gated models), `GRADIO_AUTH` (`user:pass`,
applied to UI + API). `TUNNEL` defaults to `both` (private window + public cloudflared link, auto-opened); set `colab` for private only, `cloudflared` for public only. The public link needs `GRADIO_AUTH` to be safe.
Regenerate notebooks after editing the script: `python3 colab/build_notebooks.py`.

Default login: with no `GRADIO_AUTH` secret, the notebook generates a random
password once, saves it to `My Drive/SDNext/colab/auth.txt`, applies it to the
UI + API and prints it in the config cell's output. A `GRADIO_AUTH` secret overrides it.

### Status / known issues
- **Not yet verified on a real Colab T4.** Model repos and sizes were checked against
  Hugging Face; SD.next setting keys, Video-tab support per model, and Colab's
  proxy window with Gradio are unverified. First run may need tweaks.
- Config-cell flags: `PUBLIC_LINK` (False = private window only), `SHOW_PASSWORD`,
  and env `SDNEXT_COMMIT` (pin SD.next), `EXTENSIONS=1` (adetailer, upscale,
  tagcomplete, images-browser), `MODELS_ON_DRIVE`.
- Qwen-Image (20B) may not fit ~12 GB system RAM; Wan 2.2 5B is tight on a T4.
- Free Colab can disconnect or be restricted for SD web UIs; each session reinstalls (~10 min).
- Some model licenses restrict commercial use; check each model card.

### Hosting the default models on Drive
Run `colab/sdnext_seed_models.ipynb` once (CPU runtime is fine). It downloads every
default model (~163 GB: sdxl, flux, qwen, ltx, wan21, wan22, cogvideox) into
`My Drive/SDNext/shared/models`; the other notebooks then reuse them with no downloads.
It is resumable; edit `FACETS` to choose a subset.
