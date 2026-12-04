package com.sdnext.runpod.data

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RunPodClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: RunPodClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = RunPodClient(baseUrl = server.url("/graphql").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `rankGpuTypes prioritizes RTX 4090 and filters price and stock`() {
        val raw = """
            [
              {"id":"NVIDIA RTX A5000","displayName":"RTX A5000","memoryInGb":24,"secureCloud":true,"communityCloud":true,"securePrice":0.44,"communityPrice":0.29,"lowestPrice":{"stockStatus":"High"}},
              {"id":"NVIDIA GeForce RTX 4090","displayName":"RTX 4090","memoryInGb":24,"secureCloud":true,"communityCloud":true,"securePrice":0.69,"communityPrice":0.49,"lowestPrice":{"stockStatus":"Medium"}},
              {"id":"NVIDIA H100 80GB HBM3","displayName":"H100","memoryInGb":80,"secureCloud":true,"communityCloud":false,"securePrice":3.99,"communityPrice":null,"lowestPrice":{"stockStatus":"High"}},
              {"id":"NVIDIA RTX A4000","displayName":"RTX A4000","memoryInGb":16,"secureCloud":true,"communityCloud":true,"securePrice":0.25,"communityPrice":0.17,"lowestPrice":{"stockStatus":"High"}},
              {"id":"NVIDIA L40S","displayName":"L40S","memoryInGb":48,"secureCloud":true,"communityCloud":false,"securePrice":0.99,"communityPrice":null,"lowestPrice":{"stockStatus":"Out of stock"}}
            ]
        """.trimIndent()
        val arr = Json.parseToJsonElement(raw).jsonArray
        val ranked = client.rankGpuTypes(arr, minVramGb = 24, maxPriceUsd = 2.50, cloudType = "ALL")

        assertEquals(2, ranked.size)
        assertEquals("NVIDIA GeForce RTX 4090", ranked[0].id)
        assertEquals(0.49, ranked[0].pricePerHr, 0.001)
        assertEquals("COMMUNITY", ranked[0].cloudType)
        assertEquals("NVIDIA RTX A5000", ranked[1].id)
    }

    @Test
    fun `createPod injects deploy-sdnext script and WebDAV env`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":{"podFindAndDeployOnDemand":{"id":"pod123xyz","name":"sdnext-webui"}}}""")
        )
        val cfg = AppConfig(
            runpodApiKey = "rp_test",
            hfToken = "hf_secret",
            webdavEnabled = true,
            webdavPass = "davpass99",
            idleShutdownMinutes = 45
        )
        val gpu = GpuCandidate("NVIDIA GeForce RTX 4090", "RTX 4090", 24, 0.59, "COMMUNITY", "High")
        val res = client.createPod(cfg, gpu)

        assertTrue(res.isSuccess)
        assertEquals("pod123xyz", res.getOrNull())

        val recorded = server.takeRequest()
        val reqBody = recorded.body.readUtf8()
        assertTrue(reqBody.contains("deploy-sdnext.sh"))
        assertTrue(reqBody.contains("POD_WEBDAV_ENABLED"))
        assertTrue(reqBody.contains("davpass99"))
        assertTrue(reqBody.contains("7860/http,7861/http,22/tcp"))
    }

    @Test
    fun `probeWebUi distinguishes booting 502 from ready 200`() = runTest {
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(MockResponse().setResponseCode(200))

        val url = server.url("/").toString()
        assertEquals(WebUiProbeState.BOOTING, client.probeWebUi(url))
        assertEquals(WebUiProbeState.READY, client.probeWebUi(url))
    }

    @Test
    fun `sanitizeApiKey strips env prefix quotes Bearer and whitespace`() {
        assertEquals("rpa_ABC123", RunPodClient.sanitizeApiKey("  RUNPOD_API_KEY=\"Bearer rpa_ABC123\"\n"))
        assertEquals("rp_XYZ", RunPodClient.sanitizeApiKey("'rp_XYZ '\t"))
        assertEquals("rpa_123", RunPodClient.sanitizeApiKey("Bearer rpa_123"))
    }

    @Test
    fun `verifyApiKey returns account id on 200 and clear message on 401`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":{"myself":{"id":"usr_test_42"}}}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{}}""")
        )

        val ok = client.verifyApiKey("Bearer rpa_valid")
        assertTrue(ok.isSuccess)
        assertEquals("usr_test_42", ok.getOrNull())
        val firstReq = server.takeRequest()
        assertEquals("Bearer rpa_valid", firstReq.getHeader("Authorization"))

        val fail = client.verifyApiKey("rpa_bad")
        assertTrue(fail.isFailure)
        val msg = fail.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected friendly 401 message, got: $msg", msg.contains("401 Unauthorized"))
        assertTrue("Expected permission hint, got: $msg", msg.contains("Read+Write"))
    }

    @Test
    fun `stripAnsi parseSseLogData and extractBootPhase handle RunPod logs cleanly`() {
        val rawJson = """{"source":"container","line":"\u001B[32m[INFO] [installer] Installing PyTorch\u001B[0m","ts":"2026-12-04T00:34:10.123456Z"}"""
        val entry = client.parseSseLogData(rawJson, "evt-1")
        assertEquals("evt-1", entry?.id)
        assertEquals("00:34:10", entry?.timestamp)
        assertEquals("container", entry?.source)
        assertEquals("[INFO] [installer] Installing PyTorch", entry?.message)

        val exitEntry = client.parseSseLogData("""{"source":"system","line":"container exited with code 4","ts":"2026-12-04T00:37:21Z"}""")
        val lines = listOfNotNull(entry, exitEntry)
        assertEquals("Error: container exited with code 4", RunPodClient.extractBootPhase(lines))
    }

    @Test
    fun `streamPodLogs parses SSE stream and stops on 403 auth error`() = runTest {
        val sseClient = RunPodClient(
            baseUrl = server.url("/graphql").toString(),
            logsBaseUrl = server.url("/v2").toString()
        )
        val sseBody = buildString {
            append("id: evt-1\n")
            append("data: {\"source\":\"system\",\"line\":\"start container\",\"ts\":\"2026-12-04T00:34:06Z\"}\n\n")
            append("id: evt-2\n")
            append("data: {\"source\":\"container\",\"line\":\"[INFO] [repo] Cloning SD.Next\",\"ts\":\"2026-12-04T00:34:09Z\"}\n\n")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )

        val events = sseClient.streamPodLogs("rpa_key", "pod_abc", tail = 50)
            .take(3)
            .toList()

        val entries = events.filterIsInstance<PodLogEvent.Entry>().map { it.line }
        assertEquals(2, entries.size)
        assertEquals("system", entries[0].source)
        assertEquals("start container", entries[0].message)
        assertEquals("container", entries[1].source)
        assertEquals("[INFO] [repo] Cloning SD.Next", entries[1].message)

        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        val authEvents = mutableListOf<PodLogEvent>()
        sseClient.streamPodLogs("rpa_bad", "pod_abc").collect { authEvents += it }
        val err = authEvents.filterIsInstance<PodLogEvent.Error>().first()
        assertTrue(err.isAuthError)
        assertTrue(err.message.contains("403"))
    }

    @Test
    fun `filterPodLogLines filters container system and error entries cleanly`() {
        val info = PodLogLine("1", "17:00:31", "container", "[INFO] [venv] Using existing virtualenv")
        val warn = PodLogLine("2", "17:00:32", "container", "[WARN] [installer] Attempt 1/2 failed")
        val pyErr = PodLogLine("3", "17:00:32", "container", "ModuleNotFoundError: No module named 'launch'")
        val sys = PodLogLine("4", "17:00:36", "system", "container exited with code 4")
        val all = listOf(info, warn, pyErr, sys)

        assertEquals(4, filterPodLogLines(all, PodLogFilter.ALL).size)
        assertEquals(3, filterPodLogLines(all, PodLogFilter.CONTAINER).size)
        assertEquals(1, filterPodLogLines(all, PodLogFilter.SYSTEM).size)
        assertEquals(listOf(warn, pyErr, sys), filterPodLogLines(all, PodLogFilter.ERRORS))
    }

    @Test
    fun `encodeRcloneConfigIfNeeded encodes raw ini and cleans base64`() {
        val rawIni = "[gdrive]\ntype = drive\nscope = drive\n"
        val encoded = RunPodClient.encodeRcloneConfigIfNeeded(rawIni)
        val decoded = String(java.util.Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        assertEquals("[gdrive]\ntype = drive\nscope = drive\n", decoded)

        assertEquals("YWJjZGVm", RunPodClient.encodeRcloneConfigIfNeeded("  YWJj\n ZGVm \t"))
        assertEquals("", RunPodClient.encodeRcloneConfigIfNeeded("   "))
    }

    @Test
    fun `model profile recommendedVolumeGb scales above approxDiskGb`() {
        assertEquals(50, ModelProfile.MINIMAL.recommendedVolumeGb)
        assertEquals(100, ModelProfile.CORE.recommendedVolumeGb)
        assertEquals(150, ModelProfile.FLUX.recommendedVolumeGb)
        assertEquals(180, ModelProfile.VIDEO.recommendedVolumeGb)
        assertEquals(400, ModelProfile.FULL.recommendedVolumeGb)
        ModelProfile.entries.forEach { profile ->
            assertTrue(
                "${profile.id} volume ${profile.recommendedVolumeGb} should exceed approxDiskGb ${profile.approxDiskGb}",
                profile.recommendedVolumeGb >= profile.approxDiskGb + 20
            )
        }
    }
}
