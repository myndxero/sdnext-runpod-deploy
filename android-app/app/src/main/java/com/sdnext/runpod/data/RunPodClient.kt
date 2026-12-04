package com.sdnext.runpod.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class RunPodClient(
    private val baseUrl: String = "https://api.runpod.io/graphql",
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchMyPods(apiKey: String): Result<List<RunPodPod>> = withContext(Dispatchers.IO) {
        runCatching {
            val query = """
                query MyPods {
                  myself {
                    pods {
                      id
                      name
                      desiredStatus
                      costPerHr
                      gpuCount
                      imageName
                      machine {
                        gpuDisplayName
                      }
                      runtime {
                        uptimeInSeconds
                        gpus {
                          id
                          gpuUtilPercent
                          memoryUtilPercent
                        }
                      }
                    }
                  }
                }
            """.trimIndent()
            val root = executeGraphQl(apiKey, query, null)
            val pods = root["data"]?.jsonObject
                ?.get("myself")?.jsonObject
                ?.get("pods")?.jsonArray
                ?: JsonArray(emptyList())
            pods.map { elem ->
                val obj = elem.jsonObject
                val runtime = obj["runtime"] as? JsonObject
                val gpus = runtime?.get("gpus") as? JsonArray
                val firstGpu = gpus?.firstOrNull()?.jsonObject
                val machine = obj["machine"] as? JsonObject
                RunPodPod(
                    id = obj["id"]?.jsonPrimitive?.content.orEmpty(),
                    name = obj["name"]?.jsonPrimitive?.content.orEmpty(),
                    desiredStatus = obj["desiredStatus"]?.jsonPrimitive?.content ?: "UNKNOWN",
                    gpuDisplayName = machine?.get("gpuDisplayName")?.jsonPrimitive?.content ?: "GPU",
                    gpuCount = obj["gpuCount"]?.jsonPrimitive?.intOrNull ?: 1,
                    costPerHr = obj["costPerHr"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    uptimeSeconds = runtime?.get("uptimeInSeconds")?.jsonPrimitive?.intOrNull ?: 0,
                    gpuUtilPercent = firstGpu?.get("gpuUtilPercent")?.jsonPrimitive?.intOrNull,
                    memoryUtilPercent = firstGpu?.get("memoryUtilPercent")?.jsonPrimitive?.intOrNull,
                    imageName = obj["imageName"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        }
    }

    suspend fun fetchAvailableGpus(
        apiKey: String,
        minVramGb: Int,
        maxPriceUsd: Double,
        cloudType: String
    ): Result<List<GpuCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val query = """
                query GpuTypes {
                  gpuTypes {
                    id
                    displayName
                    memoryInGb
                    secureCloud
                    communityCloud
                    securePrice
                    communityPrice
                    lowestPrice(input: {gpuCount: 1}) {
                      minimumBidPrice
                      uninterruptablePrice
                      stockStatus
                    }
                  }
                }
            """.trimIndent()
            val root = executeGraphQl(apiKey, query, null)
            val types = root["data"]?.jsonObject?.get("gpuTypes")?.jsonArray ?: JsonArray(emptyList())
            rankGpuTypes(types, minVramGb, maxPriceUsd, cloudType)
        }
    }

    internal fun rankGpuTypes(
        gpuTypes: JsonArray,
        minVramGb: Int,
        maxPriceUsd: Double,
        cloudType: String
    ): List<GpuCandidate> {
        val cloudUpper = cloudType.uppercase()
        val candidates = mutableListOf<Triple<GpuCandidate, Int, Int>>()

        for (elem in gpuTypes) {
            val g = elem.jsonObject
            val mem = g["memoryInGb"]?.jsonPrimitive?.intOrNull ?: 0
            if (mem < minVramGb) continue

            val lp = g["lowestPrice"] as? JsonObject
            val stock = lp?.get("stockStatus")?.jsonPrimitive?.content ?: "Unknown"
            if (stock.lowercase() in setOf("out of stock", "none", "unavailable")) continue

            val secCloud = g["secureCloud"]?.jsonPrimitive?.booleanOrNull == true
            val comCloud = g["communityCloud"]?.jsonPrimitive?.booleanOrNull == true
            val secPrice = g["securePrice"]?.jsonPrimitive?.doubleOrNull
            val comPrice = g["communityPrice"]?.jsonPrimitive?.doubleOrNull
            val unintPrice = lp?.get("uninterruptablePrice")?.jsonPrimitive?.doubleOrNull

            val (price, chosenCloud) = when (cloudUpper) {
                "SECURE" -> if (secCloud && secPrice != null) secPrice to "SECURE" else null to null
                "COMMUNITY" -> if (comCloud && comPrice != null) comPrice to "COMMUNITY" else null to null
                else -> {
                    val opts = mutableListOf<Pair<Double, String>>()
                    if (secCloud && secPrice != null) opts += secPrice to "SECURE"
                    if (comCloud && comPrice != null) opts += comPrice to "COMMUNITY"
                    if (opts.isEmpty() && unintPrice != null) opts += unintPrice to "ALL"
                    opts.minByOrNull { it.first } ?: (null to null)
                }
            }

            if (price == null || chosenCloud == null || price <= 0.0 || price > maxPriceUsd) continue

            val id = g["id"]?.jsonPrimitive?.content.orEmpty()
            val display = g["displayName"]?.jsonPrimitive?.content ?: id
            val prio = PRIORITY_ORDER.indexOf(id).let { if (it >= 0) it else 999 }
            val stockRank = when (stock.lowercase()) {
                "high" -> 0
                "medium" -> 1
                "low" -> 2
                else -> 3
            }
            candidates += Triple(
                GpuCandidate(
                    id = id,
                    displayName = display,
                    memoryInGb = mem,
                    pricePerHr = price,
                    cloudType = chosenCloud,
                    stockStatus = stock.ifBlank { "Available" }
                ),
                prio,
                stockRank
            )
        }

        return candidates.sortedWith(
            compareBy<Triple<GpuCandidate, Int, Int>> { it.second }
                .thenBy { it.third }
                .thenBy { it.first.pricePerHr }
        ).map { it.first }
    }

    suspend fun createPod(config: AppConfig, gpu: GpuCandidate): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val envPairs = mutableListOf(
                "PORT" to "7860",
                "MODEL_PROFILE" to config.modelProfile,
                "DRIVE_ENABLED" to if (config.driveEnabled) "1" else "0",
                "DRIVE_REMOTE" to "gdrive",
                "DRIVE_ROOT" to config.driveRoot,
                "POD_WEBDAV_ENABLED" to if (config.webdavEnabled) "1" else "0",
                "POD_WEBDAV_PORT" to "7861",
                "POD_WEBDAV_USER" to config.webdavUser,
                "IDLE_SHUTDOWN_MINUTES" to config.idleShutdownMinutes.toString()
            )
            if (config.webdavEnabled && config.webdavPass.isNotBlank()) {
                envPairs += "POD_WEBDAV_PASS" to config.webdavPass
            }
            if (config.rcloneConfigB64.isNotBlank()) envPairs += "RCLONE_CONFIG_B64" to config.rcloneConfigB64
            if (config.hfToken.isNotBlank()) envPairs += "HF_TOKEN" to config.hfToken
            if (config.civitaiToken.isNotBlank()) envPairs += "CIVITAI_TOKEN" to config.civitaiToken
            if (config.gradioAuth.isNotBlank()) envPairs += "GRADIO_AUTH" to config.gradioAuth
            if (config.apiAuth.isNotBlank()) envPairs += "API_AUTH" to config.apiAuth

            val dockerArgs = "bash -c 'curl -fsSL ${config.deployScriptUrl} -o /workspace/deploy-sdnext.sh && chmod +x /workspace/deploy-sdnext.sh && exec /workspace/deploy-sdnext.sh'"

            val variables = buildJsonObject {
                put("input", buildJsonObject {
                    put("cloudType", gpu.cloudType)
                    put("gpuCount", 1)
                    put("volumeInGb", config.podVolumeGb)
                    put("containerDiskInGb", config.podContainerDiskGb)
                    put("minVcpuCount", 4)
                    put("minMemoryInGb", 16)
                    put("gpuTypeId", gpu.id)
                    put("name", config.podName)
                    put("imageName", config.podImage)
                    put("dockerArgs", dockerArgs)
                    put("ports", "7860/http,7861/http,22/tcp")
                    put("volumeMountPath", "/workspace")
                    if (config.networkVolumeId.isNotBlank()) {
                        put("networkVolumeId", config.networkVolumeId)
                    }
                    if (config.datacenterId.isNotBlank()) {
                        put("dataCenterId", config.datacenterId)
                    }
                    put("env", buildJsonArray {
                        envPairs.forEach { (k, v) ->
                            add(buildJsonObject {
                                put("key", k)
                                put("value", v)
                            })
                        }
                    })
                })
            }

            val mutation = """
                mutation CreatePod(${'$'}input: PodFindAndDeployOnDemandInput!) {
                  podFindAndDeployOnDemand(input: ${'$'}input) {
                    id
                    name
                  }
                }
            """.trimIndent()

            val root = executeGraphQl(config.runpodApiKey, mutation, variables)
            val podId = root["data"]?.jsonObject
                ?.get("podFindAndDeployOnDemand")?.jsonObject
                ?.get("id")?.jsonPrimitive?.content.orEmpty()
            require(podId.isNotBlank()) { "RunPod did not return a pod ID" }
            podId
        }
    }

    suspend fun resumePod(apiKey: String, podId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val mutation = """
                mutation ResumePod(${'$'}input: PodResumeInput!) {
                  podResume(input: ${'$'}input) {
                    id
                    desiredStatus
                  }
                }
            """.trimIndent()
            val vars = buildJsonObject {
                put("input", buildJsonObject {
                    put("podId", podId)
                    put("gpuCount", 1)
                })
            }
            executeGraphQl(apiKey, mutation, vars)
            Unit
        }
    }

    suspend fun stopPod(apiKey: String, podId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val mutation = """
                mutation StopPod(${'$'}input: PodStopInput!) {
                  podStop(input: ${'$'}input) {
                    id
                    desiredStatus
                  }
                }
            """.trimIndent()
            val vars = buildJsonObject {
                put("input", buildJsonObject { put("podId", podId) })
            }
            executeGraphQl(apiKey, mutation, vars)
            Unit
        }
    }

    suspend fun terminatePod(apiKey: String, podId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val mutation = """
                mutation TerminatePod(${'$'}input: PodTerminateInput!) {
                  podTerminate(input: ${'$'}input)
                }
            """.trimIndent()
            val vars = buildJsonObject {
                put("input", buildJsonObject { put("podId", podId) })
            }
            executeGraphQl(apiKey, mutation, vars)
            Unit
        }
    }

    suspend fun probeWebUi(url: String, gradioAuth: String = ""): WebUiProbeState = withContext(Dispatchers.IO) {
        try {
            val reqBuilder = Request.Builder().url(url).get()
            if (gradioAuth.contains(":")) {
                val (u, p) = gradioAuth.split(":", limit = 2)
                reqBuilder.header("Authorization", Credentials.basic(u, p))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                when (resp.code) {
                    in 200..399 -> WebUiProbeState.READY
                    401 -> WebUiProbeState.AUTH_REQUIRED
                    404, 502, 503, 504 -> WebUiProbeState.BOOTING
                    else -> WebUiProbeState.BOOTING
                }
            }
        } catch (_: Exception) {
            WebUiProbeState.UNREACHABLE
        }
    }

    suspend fun verifyApiKey(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = sanitizeApiKey(apiKey)
            val root = executeGraphQl(clean, "{ myself { id } }", null)
            val id = root["data"]?.jsonObject?.get("myself")?.jsonObject?.get("id")?.jsonPrimitive?.content.orEmpty()
            require(id.isNotBlank()) { "Authenticated, but RunPod returned an empty account ID." }
            id
        }
    }

    private fun executeGraphQl(apiKey: String, query: String, variables: JsonObject?): JsonObject {
        val cleanKey = sanitizeApiKey(apiKey)
        require(cleanKey.isNotBlank()) { "RUNPOD_API_KEY is empty. Add it in Settings." }
        val payload = buildJsonObject {
            put("query", JsonPrimitive(query))
            if (variables != null) put("variables", variables)
        }
        val req = Request.Builder()
            .url(baseUrl)
            .header("Authorization", "Bearer $cleanKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                error("RunPod HTTP ${resp.code} Unauthorized — check your API key in Settings (use an active rpa_... / rp_... key with Read+Write / All permissions).")
            }
            if (!resp.isSuccessful) {
                error("RunPod HTTP ${resp.code}: ${body.take(300)}")
            }
            val parsed = json.parseToJsonElement(body).jsonObject
            val errors = parsed["errors"] as? JsonArray
            if (errors != null && errors.isNotEmpty()) {
                val msg = errors.firstOrNull()?.jsonObject?.get("message")?.jsonPrimitive?.content ?: body
                error("RunPod API error: $msg")
            }
            return parsed
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun sanitizeApiKey(raw: String): String {
            var s = raw.trim()
            if (s.startsWith("RUNPOD_API_KEY=", ignoreCase = true)) {
                s = s.substringAfter('=').trim()
            }
            s = s.trim('"', '\'', ' ')
            if (s.startsWith("Bearer ", ignoreCase = true)) {
                s = s.substring(7).trim()
            }
            return s.replace(Regex("\\s+"), "")
        }

        private val PRIORITY_ORDER = listOf(
            "NVIDIA GeForce RTX 4090",
            "NVIDIA RTX 6000 Ada Generation",
            "NVIDIA L40S",
            "NVIDIA L40",
            "NVIDIA A40",
            "NVIDIA RTX A6000",
            "NVIDIA GeForce RTX 3090",
            "NVIDIA RTX A5000",
            "NVIDIA L4",
            "NVIDIA H100 80GB HBM3",
            "NVIDIA H100 PCIe",
            "NVIDIA A100-SXM4-80GB",
            "NVIDIA A100 80GB PCIe",
            "NVIDIA RTX 4000 Ada Generation",
            "NVIDIA RTX A4000"
        )

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
