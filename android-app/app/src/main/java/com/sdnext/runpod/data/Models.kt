package com.sdnext.runpod.data

import kotlinx.serialization.Serializable

enum class MainTab(val label: String) {
    PODS("Pods"),
    WEBUI("WebUI"),
    GALLERY("Gallery"),
    SETTINGS("Settings")
}

enum class GpuTier(val id: String, val label: String, val minVramGb: Int) {
    AUTO("auto", "Auto (by profile)", 0),
    VRAM_16("16gb", "16 GB+", 16),
    VRAM_24("24gb", "24 GB+", 24),
    VRAM_48("48gb", "48 GB+", 48),
    VRAM_80("80gb", "80 GB+", 80);

    companion object {
        fun fromId(id: String): GpuTier = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ModelProfile(
    val id: String,
    val label: String,
    val recommendedVramGb: Int,
    val approxDiskGb: Int,
    val recommendedVolumeGb: Int
) {
    MINIMAL("minimal", "Minimal (SDXL Base)", 12, 8, 50),
    CORE("core", "Core (SD1.5 + SDXL + FLUX Klein/Schnell)", 24, 28, 100),
    FLUX("flux", "FLUX Suite (1/2/3)", 24, 65, 150),
    VIDEO("video", "Video (Wan 2.2 + Hunyuan)", 48, 78, 180),
    FULL("full", "Full 2026 Library", 48, 290, 400);

    companion object {
        fun fromId(id: String): ModelProfile = entries.firstOrNull { it.id == id } ?: CORE
    }
}

enum class CloudType(val id: String, val label: String) {
    ALL("ALL", "All Clouds"),
    SECURE("SECURE", "Secure Cloud"),
    COMMUNITY("COMMUNITY", "Community Cloud");

    companion object {
        fun fromId(id: String): CloudType = entries.firstOrNull { it.id == id } ?: ALL
    }
}

@Serializable
data class AppConfig(
    val runpodApiKey: String = "",
    val hfToken: String = "",
    val civitaiToken: String = "",
    val gradioAuth: String = "",
    val apiAuth: String = "",
    val rcloneConfigB64: String = "",
    val driveEnabled: Boolean = true,
    val driveRoot: String = "SDNext",
    val defaultGpuTier: String = "auto",
    val maxUsdPerHr: Double = 2.50,
    val cloudType: String = "ALL",
    val modelProfile: String = "core",
    val podName: String = "sdnext-webui",
    val podVolumeGb: Int = 100,
    val podContainerDiskGb: Int = 40,
    val networkVolumeId: String = "",
    val datacenterId: String = "",
    val idleShutdownMinutes: Int = 45,
    val webdavEnabled: Boolean = true,
    val webdavUser: String = "sdnext",
    val webdavPass: String = "",
    val deployScriptUrl: String = "https://raw.githubusercontent.com/myndxero/sdnext-runpod-deploy/main/deploy-sdnext.sh",
    val podImage: String = "runpod/pytorch:2.4.0-py3.11-cuda12.4.1-devel-ubuntu22.04",
    val desktopWebUiMode: Boolean = false,
    val keepScreenOn: Boolean = true,
    val autoHideBarInLandscape: Boolean = true,
    val manualWebUiUrl: String = "",
    val activePodId: String = ""
)

data class GpuCandidate(
    val id: String,
    val displayName: String,
    val memoryInGb: Int,
    val pricePerHr: Double,
    val cloudType: String,
    val stockStatus: String
)

data class RunPodPod(
    val id: String,
    val name: String,
    val desiredStatus: String,
    val gpuDisplayName: String,
    val gpuCount: Int,
    val costPerHr: Double,
    val uptimeSeconds: Int,
    val gpuUtilPercent: Int?,
    val memoryUtilPercent: Int?,
    val imageName: String
) {
    val isRunning: Boolean get() = desiredStatus.equals("RUNNING", ignoreCase = true)
    val webUiUrl: String get() = "https://$id-7860.proxy.runpod.net"
    val webDavUrl: String get() = "https://$id-7861.proxy.runpod.net"
}

enum class WebUiProbeState {
    IDLE,
    BOOTING,
    READY,
    AUTH_REQUIRED,
    UNREACHABLE
}

data class RemoteMediaItem(
    val href: String,
    val name: String,
    val folder: String,
    val sizeBytes: Long,
    val lastModified: String,
    val isDirectory: Boolean
) {
    val isImage: Boolean
        get() = name.lowercase().let {
            it.endsWith(".png") || it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".webp")
        }
    val isVideo: Boolean
        get() = name.lowercase().let {
            it.endsWith(".mp4") || it.endsWith(".webm") || it.endsWith(".gif")
        }
}

enum class PodLogFilter(val id: String, val label: String) {
    ALL("all", "All"),
    CONTAINER("container", "Container"),
    SYSTEM("system", "System"),
    ERRORS("errors", "Errors"),
    SDNEXT_FILE("sdnext_log", "sdnext.log")
}

data class PodLogLine(
    val id: String,
    val timestamp: String,
    val source: String,
    val message: String
) {
    val isError: Boolean
        get() {
            val l = message.lowercase()
            return l.contains("exited with code") ||
                l.contains("[error") ||
                l.contains("error:") ||
                l.contains("modulenotfounderror") ||
                l.contains("traceback") ||
                l.contains("fatal") ||
                l.contains("failed")
        }

    val isWarning: Boolean
        get() {
            val l = message.lowercase()
            return l.contains("[warn") || l.contains("warning")
        }
}

fun filterPodLogLines(lines: List<PodLogLine>, filter: PodLogFilter): List<PodLogLine> = when (filter) {
    PodLogFilter.ALL -> lines
    PodLogFilter.CONTAINER -> lines.filter { it.source != "system" }
    PodLogFilter.SYSTEM -> lines.filter { it.source == "system" }
    PodLogFilter.ERRORS -> lines.filter { it.isError || it.isWarning }
    PodLogFilter.SDNEXT_FILE -> emptyList()
}

