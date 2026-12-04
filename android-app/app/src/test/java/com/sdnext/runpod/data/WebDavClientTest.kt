package com.sdnext.runpod.data

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavClientTest {

    private val client = WebDavClient()

    @Test
    fun `parseMultiStatus extracts subdirectories and media files without self entry`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/outputs/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/outputs/txt2img-images/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/outputs/00001-flux-sample.png</D:href>
                <D:propstat>
                  <D:prop>
                    <D:getcontentlength>1245184</D:getcontentlength>
                    <D:getlastmodified>Wed, 02 Dec 2026 10:00:00 GMT</D:getlastmodified>
                    <D:resourcetype/>
                  </D:prop>
                </D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val items = client.parseMultiStatus(xml, "outputs")
        assertEquals(2, items.size)

        assertTrue(items[0].isDirectory)
        assertEquals("txt2img-images", items[0].name)

        assertFalse(items[1].isDirectory)
        assertTrue(items[1].isImage)
        assertEquals("00001-flux-sample.png", items[1].name)
        assertEquals(1245184L, items[1].sizeBytes)
    }

    @Test
    fun `fetchTextTail reads partial log content and reports 404 cleanly`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(206).setBody("INFO SD.Next starting\nERROR CUDA failure"))
            server.enqueue(MockResponse().setResponseCode(404))

            val baseUrl = server.url("/").toString()
            val ok = client.fetchTextTail(baseUrl, "sdnext.log", "sdnext", "pass")
            assertTrue(ok.isSuccess)
            assertTrue(ok.getOrThrow().contains("ERROR CUDA failure"))

            val req = server.takeRequest()
            assertEquals("bytes=-131072", req.getHeader("Range"))

            val missing = client.fetchTextTail(baseUrl, "sdnext.log", "sdnext", "pass")
            assertTrue(missing.isFailure)
            assertTrue(missing.exceptionOrNull()?.message.orEmpty().contains("not created on pod yet"))
        } finally {
            server.shutdown()
        }
    }
}
