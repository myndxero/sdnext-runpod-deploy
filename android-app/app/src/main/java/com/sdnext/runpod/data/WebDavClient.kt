package com.sdnext.runpod.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

class WebDavClient(
    private val httpClient: OkHttpClient = defaultClient()
) {

    fun basicAuthHeader(user: String, pass: String): String = Credentials.basic(user, pass)

    suspend fun listFolder(
        baseUrl: String,
        subpath: String,
        user: String,
        pass: String
    ): Result<List<RemoteMediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = baseUrl.trimEnd('/')
            val cleanSub = subpath.trim('/')
            val targetUrl = if (cleanSub.isEmpty()) "$cleanBase/" else "$cleanBase/$cleanSub/"
            val propfindXml = """
                <?xml version="1.0" encoding="utf-8" ?>
                <D:propfind xmlns:D="DAV:">
                  <D:prop>
                    <D:getcontentlength/>
                    <D:getlastmodified/>
                    <D:resourcetype/>
                  </D:prop>
                </D:propfind>
            """.trimIndent()

            val req = Request.Builder()
                .url(targetUrl)
                .header("Authorization", Credentials.basic(user, pass))
                .header("Depth", "1")
                .method("PROPFIND", propfindXml.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 404) return@use emptyList()
                if (!resp.isSuccessful && resp.code != 207) {
                    error("WebDAV PROPFIND HTTP ${resp.code}")
                }
                parseMultiStatus(body, cleanSub)
            }
        }
    }

    suspend fun listAllOutputs(
        baseUrl: String,
        user: String,
        pass: String
    ): Result<List<RemoteMediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val results = mutableListOf<RemoteMediaItem>()
            val queue = ArrayDeque<String>()
            queue += "outputs"
            val visited = mutableSetOf<String>()

            while (queue.isNotEmpty() && visited.size < 40) {
                val folder = queue.removeFirst()
                if (!visited.add(folder)) continue
                val entries = listFolder(baseUrl, folder, user, pass).getOrDefault(emptyList())
                for (item in entries) {
                    if (item.isDirectory) {
                        val childPath = if (folder.isEmpty()) item.name else "$folder/${item.name}"
                        queue += childPath.trim('/')
                    } else if (item.isImage || item.isVideo) {
                        results += item
                    }
                }
            }
            results.sortedByDescending { it.name }
        }
    }

    suspend fun downloadToDeviceGallery(
        context: Context,
        baseUrl: String,
        item: RemoteMediaItem,
        user: String,
        pass: String
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val url = resolveUrl(baseUrl, item.href)
            val req = Request.Builder()
                .url(url)
                .header("Authorization", Credentials.basic(user, pass))
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("WebDAV download HTTP ${resp.code}")
                val stream = resp.body?.byteStream() ?: error("Empty WebDAV response body")
                GallerySaver.saveStream(context, stream, item.name, GallerySaver.guessMime(item.name)).getOrThrow()
            }
        }
    }

    suspend fun uploadFromUri(
        context: Context,
        baseUrl: String,
        targetFolder: String,
        fileName: String,
        sourceUri: Uri,
        user: String,
        pass: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                ?: error("Cannot read selected file")
            val cleanBase = baseUrl.trimEnd('/')
            val cleanFolder = targetFolder.trim('/')
            val encodedName = fileName.replace(" ", "%20")
            val url = if (cleanFolder.isEmpty()) "$cleanBase/$encodedName" else "$cleanBase/$cleanFolder/$encodedName"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", Credentials.basic(user, pass))
                .put(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code !in listOf(200, 201, 204)) {
                    error("WebDAV upload HTTP ${resp.code}")
                }
            }
        }
    }

    suspend fun fetchTextTail(
        baseUrl: String,
        filePath: String,
        user: String,
        pass: String,
        maxBytes: Long = 131_072L
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = baseUrl.trimEnd('/')
            val cleanPath = filePath.trimStart('/')
            val url = "$cleanBase/$cleanPath"
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Range", "bytes=-$maxBytes")
                .get()
            if (user.isNotBlank() || pass.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(user, pass))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 404) error("$cleanPath not created on pod yet (404)")
                if (resp.code == 416) return@use ""
                if (!resp.isSuccessful && resp.code != 206) {
                    error("WebDAV log read HTTP ${resp.code}")
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val slice = if (bytes.size > maxBytes.toInt()) {
                    bytes.copyOfRange(bytes.size - maxBytes.toInt(), bytes.size)
                } else {
                    bytes
                }
                String(slice, Charsets.UTF_8)
            }
        }
    }

    fun resolveUrl(baseUrl: String, href: String): String {
        if (href.startsWith("http://") || href.startsWith("https://")) return href
        val cleanBase = baseUrl.trimEnd('/')
        val cleanHref = if (href.startsWith("/")) href else "/$href"
        return "$cleanBase$cleanHref"
    }

    internal fun parseMultiStatus(xml: String, requestedFolder: String): List<RemoteMediaItem> {
        if (xml.isBlank()) return emptyList()
        val items = mutableListOf<RemoteMediaItem>()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val responseNodes = doc.getElementsByTagNameNS("*", "response")
        val normReq = "/${requestedFolder.trim('/')}/".replace("//", "/")

        for (i in 0 until responseNodes.length) {
            val respElem = responseNodes.item(i) as? Element ?: continue
            val currentHref = firstTagText(respElem, "href")
            if (currentHref.isBlank()) continue
            val currentSize = firstTagText(respElem, "getcontentlength").toLongOrNull() ?: 0L
            val currentMod = firstTagText(respElem, "getlastmodified")
            val isCollection = respElem.getElementsByTagNameNS("*", "collection").length > 0

            val decodedPath = runCatching {
                URLDecoder.decode(currentHref, "UTF-8")
            }.getOrDefault(currentHref)
            val normHref = "/" + decodedPath.substringAfter("://").substringAfter("/", decodedPath)
                .trimStart('/')
            val trimmed = normHref.trimEnd('/')
            val selfTrimmed = normReq.trimEnd('/')
            if (trimmed.isNotEmpty() && trimmed != selfTrimmed) {
                val name = trimmed.substringAfterLast('/')
                if (name.isNotBlank()) {
                    items += RemoteMediaItem(
                        href = currentHref,
                        name = name,
                        folder = requestedFolder,
                        sizeBytes = currentSize,
                        lastModified = currentMod,
                        isDirectory = isCollection || currentHref.endsWith("/")
                    )
                }
            }
        }
        return items
    }

    private fun firstTagText(parent: Element, localName: String): String {
        val list = parent.getElementsByTagNameNS("*", localName)
        if (list.length == 0) return ""
        return list.item(0)?.textContent?.trim().orEmpty()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
