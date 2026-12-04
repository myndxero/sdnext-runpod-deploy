package com.sdnext.runpod.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

class VaultStore(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private fun createEncryptedPrefs(ctx: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(ctx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                ctx,
                "sdnext_runpod_vault",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            ctx.getSharedPreferences("sdnext_runpod_vault_fallback", Context.MODE_PRIVATE)
        }
    }

    fun load(): AppConfig {
        val existingPass = prefs.getString("webdavPass", "").orEmpty()
        val resolvedPass = existingPass.ifBlank {
            generatePassword().also { prefs.edit().putString("webdavPass", it).apply() }
        }
        return AppConfig(
            runpodApiKey = RunPodClient.sanitizeApiKey(prefs.getString("runpodApiKey", "").orEmpty()),
            hfToken = prefs.getString("hfToken", "").orEmpty(),
            civitaiToken = prefs.getString("civitaiToken", "").orEmpty(),
            gradioAuth = prefs.getString("gradioAuth", "").orEmpty(),
            apiAuth = prefs.getString("apiAuth", "").orEmpty(),
            rcloneConfigB64 = prefs.getString("rcloneConfigB64", "").orEmpty(),
            driveEnabled = prefs.getBoolean("driveEnabled", true),
            driveRoot = prefs.getString("driveRoot", "SDNext").orEmpty().ifBlank { "SDNext" },
            defaultGpuTier = prefs.getString("defaultGpuTier", "auto").orEmpty().ifBlank { "auto" },
            maxUsdPerHr = prefs.getFloat("maxUsdPerHr", 2.50f).toDouble(),
            cloudType = prefs.getString("cloudType", "ALL").orEmpty().ifBlank { "ALL" },
            modelProfile = prefs.getString("modelProfile", "core").orEmpty().ifBlank { "core" },
            podName = prefs.getString("podName", "sdnext-webui").orEmpty().ifBlank { "sdnext-webui" },
            podVolumeGb = prefs.getInt("podVolumeGb", 100),
            podContainerDiskGb = prefs.getInt("podContainerDiskGb", 40),
            networkVolumeId = prefs.getString("networkVolumeId", "").orEmpty(),
            datacenterId = prefs.getString("datacenterId", "").orEmpty(),
            idleShutdownMinutes = prefs.getInt("idleShutdownMinutes", 45),
            webdavEnabled = prefs.getBoolean("webdavEnabled", true),
            webdavUser = prefs.getString("webdavUser", "sdnext").orEmpty().ifBlank { "sdnext" },
            webdavPass = resolvedPass,
            deployScriptUrl = prefs.getString(
                "deployScriptUrl",
                "https://raw.githubusercontent.com/myndxero/sdnext-runpod-deploy/main/deploy-sdnext.sh"
            ).orEmpty().ifBlank {
                "https://raw.githubusercontent.com/myndxero/sdnext-runpod-deploy/main/deploy-sdnext.sh"
            },
            podImage = prefs.getString(
                "podImage",
                "runpod/pytorch:2.4.0-py3.11-cuda12.4.1-devel-ubuntu22.04"
            ).orEmpty().ifBlank {
                "runpod/pytorch:2.4.0-py3.11-cuda12.4.1-devel-ubuntu22.04"
            },
            desktopWebUiMode = prefs.getBoolean("desktopWebUiMode", false),
            keepScreenOn = prefs.getBoolean("keepScreenOn", true),
            autoHideBarInLandscape = prefs.getBoolean("autoHideBarInLandscape", true),
            manualWebUiUrl = prefs.getString("manualWebUiUrl", "").orEmpty(),
            activePodId = prefs.getString("activePodId", "").orEmpty()
        )
    }

    fun save(config: AppConfig) {
        prefs.edit()
            .putString("runpodApiKey", RunPodClient.sanitizeApiKey(config.runpodApiKey))
            .putString("hfToken", config.hfToken.trim())
            .putString("civitaiToken", config.civitaiToken.trim())
            .putString("gradioAuth", config.gradioAuth.trim())
            .putString("apiAuth", config.apiAuth.trim())
            .putString("rcloneConfigB64", config.rcloneConfigB64.trim())
            .putBoolean("driveEnabled", config.driveEnabled)
            .putString("driveRoot", config.driveRoot.trim().ifBlank { "SDNext" })
            .putString("defaultGpuTier", config.defaultGpuTier)
            .putFloat("maxUsdPerHr", config.maxUsdPerHr.toFloat())
            .putString("cloudType", config.cloudType)
            .putString("modelProfile", config.modelProfile)
            .putString("podName", config.podName.trim().ifBlank { "sdnext-webui" })
            .putInt("podVolumeGb", config.podVolumeGb)
            .putInt("podContainerDiskGb", config.podContainerDiskGb)
            .putString("networkVolumeId", config.networkVolumeId.trim())
            .putString("datacenterId", config.datacenterId.trim())
            .putInt("idleShutdownMinutes", config.idleShutdownMinutes)
            .putBoolean("webdavEnabled", config.webdavEnabled)
            .putString("webdavUser", config.webdavUser.trim().ifBlank { "sdnext" })
            .putString("webdavPass", config.webdavPass.ifBlank { generatePassword() })
            .putString("deployScriptUrl", config.deployScriptUrl.trim())
            .putString("podImage", config.podImage.trim())
            .putBoolean("desktopWebUiMode", config.desktopWebUiMode)
            .putBoolean("keepScreenOn", config.keepScreenOn)
            .putBoolean("autoHideBarInLandscape", config.autoHideBarInLandscape)
            .putString("manualWebUiUrl", config.manualWebUiUrl.trim())
            .putString("activePodId", config.activePodId.trim())
            .apply()
    }

    fun setActivePodId(podId: String) {
        prefs.edit().putString("activePodId", podId.trim()).apply()
    }

    fun setSyncedFileNames(names: Set<String>) {
        prefs.edit().putStringSet("syncedOutputs", names).apply()
    }

    fun getSyncedFileNames(): Set<String> {
        return prefs.getStringSet("syncedOutputs", emptySet()) ?: emptySet()
    }

    companion object {
        private const val PASS_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"

        fun generatePassword(length: Int = 16): String {
            val rnd = SecureRandom()
            return buildString(length) {
                repeat(length) {
                    append(PASS_CHARS[rnd.nextInt(PASS_CHARS.length)])
                }
            }
        }
    }
}
