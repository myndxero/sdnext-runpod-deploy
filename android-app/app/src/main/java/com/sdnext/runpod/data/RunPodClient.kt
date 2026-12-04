package com.sdnext.runpod.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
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
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

sealed interface PodLogEvent {
    data class Entry(val line: PodLogLine) : PodLogEvent
    data class Status(val message: String) : PodLogEvent
    data class Error(val message: String, val isAuthError: Boolean = false) : PodLogEvent
}

class RunPodClient(
    private val baseUrl: String = "https://api.runpod.io/graphql",
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val logsBaseUrl: String = "https://api.runpod.io/v2"
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val streamingHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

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
            if (config.rcloneConfigB64.isNotBlank()) {
                envPairs += "RCLONE_CONFIG_B64" to encodeRcloneConfigIfNeeded(config.rcloneConfigB64)
            }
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

    fun streamPodLogs(
        apiKey: String,
        podId: String,
        source: String? = null,
        tail: Int = 250
    ): Flow<PodLogEvent> = flow {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank() || podId.isBlank()) {
            emit(PodLogEvent.Error("Missing RunPod API key or pod ID."))
            return@flow
        }

        val ctx = currentCoroutineContext()
        var activeCall: Call? = null
        val completionHandle = ctx[Job]?.invokeOnCompletion { activeCall?.cancel() }
        try {
            var lastEventId = ""
            val cleanBase = logsBaseUrl.trimEnd('/')
            var attempt = 0
            while (ctx.isActive) {
                val params = mutableListOf<String>()
                if (!source.isNullOrBlank() && source != "all") {
                    params += "source=$source"
                }
                if (lastEventId.isBlank()) {
                    params += "tail=${tail.coerceIn(0, 5000)}"
                }
                val url = buildString {
                    append("$cleanBase/pods/$podId/logs")
                    if (params.isNotEmpty()) append("?").append(params.joinToString("&"))
                }
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $cleanKey")
                    .header("Accept", "text/event-stream")
                    .header("Cache-Control", "no-cache")
                    .get()
                if (lastEventId.isNotBlank()) {
                    reqBuilder.header("Last-Event-ID", lastEventId)
                }

                val call = streamingHttpClient.newCall(reqBuilder.build())
                activeCall = call
                try {
                    call.execute().use { resp ->
                        if (resp.code == 401 || resp.code == 403) {
                            emit(
                                PodLogEvent.Error(
                                    "RunPod logs HTTP ${resp.code} — API key needs REST v2 / Pods Read access (or check sdnext.log tab via WebDAV).",
                                    isAuthError = true
                                )
                            )
                            return@flow
                        }
                        if (!resp.isSuccessful) {
                            val errBody = resp.body?.string().orEmpty().take(200)
                            emit(
                                PodLogEvent.Error("Log stream HTTP ${resp.code}: ${errBody.ifBlank { resp.message }}")
                            )
                            if (resp.code in 400..499 && resp.code != 408 && resp.code != 429) {
                                return@flow
                            }
                        } else {
                            attempt = 0
                            emit(PodLogEvent.Status("Streaming live container & system logs"))
                            val bodySource = resp.body?.source()
                            var currentId = ""
                            val dataBuf = StringBuilder()

                            suspend fun flushEvent() {
                                if (dataBuf.isNotEmpty()) {
                                    parseSseLogData(dataBuf.toString(), currentId)?.let { entry ->
                                        if (entry.id.isNotBlank()) lastEventId = entry.id
                                        emit(PodLogEvent.Entry(entry))
                                    }
                                    dataBuf.clear()
                                }
                                currentId = ""
                            }

                            while (ctx.isActive && bodySource != null) {
                                val rawLine = bodySource.readUtf8Line() ?: break
                                when {
                                    rawLine.isEmpty() -> flushEvent()
                                    rawLine.startsWith("id:") -> {
                                        if (dataBuf.isNotEmpty()) flushEvent()
                                        currentId = rawLine.substring(3).trim()
                                    }
                                    rawLine.startsWith("data:") -> {
                                        if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                        dataBuf.append(rawLine.substring(5).trimStart())
                                    }
                                }
                            }
                            flushEvent()
                            if (ctx.isActive) {
                                emit(PodLogEvent.Status("Stream ended — reconnecting..."))
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!ctx.isActive) break
                    emit(PodLogEvent.Status("Reconnecting log stream (${e.message ?: "waiting"})..."))
                } finally {
                    activeCall = null
                }
                if (!ctx.isActive) break
                attempt++
                delay((2000L * attempt).coerceAtMost(8000L))
            }
        } finally {
            activeCall?.cancel()
            completionHandle?.dispose()
        }
    }.flowOn(Dispatchers.IO)

    internal fun parseSseLogData(dataJson: String, eventId: String = ""): PodLogLine? {
        val trimmed = dataJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val obj = json.parseToJsonElement(trimmed).jsonObject
            val rawLine = obj["line"]?.jsonPrimitive?.content
                ?: obj["message"]?.jsonPrimitive?.content
                ?: trimmed
            val cleanLine = stripAnsi(rawLine).trimEnd('\r', '\n')
            val src = obj["source"]?.jsonPrimitive?.content?.ifBlank { "container" } ?: "container"
            val ts = obj["ts"]?.jsonPrimitive?.content
                ?: obj["timestamp"]?.jsonPrimitive?.content
                ?: ""
            PodLogLine(
                id = eventId.ifBlank { ts },
                timestamp = formatLogTimestamp(ts),
                source = src,
                message = cleanLine
            )
        }.getOrElse {
            PodLogLine(
                id = eventId,
                timestamp = "",
                source = "container",
                message = stripAnsi(trimmed)
            )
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
        private val ANSI_REGEX = Regex("\u001B\\[[0-9;]*[a-zA-Z]")
        private val TIME_PART_REGEX = Regex("T(\\d{2}:\\d{2}:\\d{2})")
        private val DEPLOY_STAGE_REGEX = Regex("""\[(?:INFO|WARN|ERROR|DEBUG)\s*]\s*\[([^\]]+)]\s*(.+)""")

        fun stripAnsi(raw: String): String = raw.replace(ANSI_REGEX, "")

        fun formatLogTimestamp(ts: String): String {
            if (ts.isBlank()) return ""
            return TIME_PART_REGEX.find(ts)?.groupValues?.getOrNull(1) ?: ts.take(19)
        }

        fun extractBootPhase(lines: List<PodLogLine>): String? {
            if (lines.isEmpty()) return null
            val recent = lines.asReversed()
            for (entry in recent) {
                val msg = entry.message.trim()
                if (msg.isBlank()) continue
                if (msg.contains("Running on local URL", ignoreCase = true) ||
                    msg.contains("Startup time:", ignoreCase = true)
                ) {
                    return "SD.Next UI ready"
                }
                if (msg.contains("container exited with code", ignoreCase = true)) {
                    return "Error: $msg"
                }
                DEPLOY_STAGE_REGEX.find(msg)?.let { m ->
                    val stage = m.groupValues[1].trim()
                    val text = m.groupValues[2].trim()
                    return "[$stage] $text"
                }
                return if (entry.source == "system") "System: $msg" else msg
            }
            return null
        }

        fun encodeRcloneConfigIfNeeded(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith("[")) {
                java.util.Base64.getEncoder().encodeToString((trimmed + "\n").toByteArray(Charsets.UTF_8))
            } else {
                trimmed.replace(Regex("\\s+"), "")
            }
        }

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
