package com.example.renderers.epub

import android.content.Context
import android.net.Uri
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.EpubDocumentSession
import com.example.core.rendering.TocItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.DebugError
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.HttpClient
import org.readium.r2.shared.util.http.HttpError
import org.readium.r2.shared.util.http.HttpRequest
import org.readium.r2.shared.util.http.HttpStreamResponse
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.IOException

/**
 * Offline-only HttpClient for Readium so remote requests never leave the device.
 */
private class OfflineOnlyHttpClient : HttpClient {
    override suspend fun stream(request: HttpRequest): Try<HttpStreamResponse, HttpError> {
        return Try.failure(HttpError.Unreachable(DebugError("Offline mode: network disabled")))
    }
}

class EpubDocumentRenderer(
    private val context: Context
) : DocumentRenderer {
    override val rendererId: String = "epub_readium"
    override val displayName: String = "EPUB Reader (Readium)"
    override val supportedFormats: Set<DocumentFormat> = setOf(DocumentFormat.EPUB)

    private val httpClient: HttpClient by lazy { OfflineOnlyHttpClient() }
    private val assetRetriever: AssetRetriever by lazy {
        AssetRetriever(context.contentResolver, httpClient)
    }
    private val publicationOpener: PublicationOpener by lazy {
        PublicationOpener(
            publicationParser = DefaultPublicationParser(
                context = context,
                httpClient = httpClient,
                assetRetriever = assetRetriever,
                pdfFactory = null
            )
        )
    }

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession = withContext(Dispatchers.IO) {
        val uri = Uri.parse(source.uriString)
        val url = uri.toAbsoluteUrl()
            ?: throw IOException("Unsupported EPUB URI: ${source.uriString}")

        val asset = when (val res = assetRetriever.retrieve(url)) {
            is Try.Success -> res.value
            is Try.Failure -> throw IOException("Failed to retrieve EPUB asset: ${res.value.message}")
        }

        val publication = when (val res = publicationOpener.open(asset, allowUserInteraction = false)) {
            is Try.Success -> res.value
            is Try.Failure -> {
                asset.close()
                throw IOException("Failed to open EPUB publication: ${res.value.message}")
            }
        }

        val allLinks = publication.readingOrder + publication.resources + publication.links
        val isProtected = publication.linkWithRel("rights") != null ||
            allLinks.any { link ->
                val href = link.href.toString().lowercase()
                link.properties.otherProperties.containsKey("encrypted") ||
                    href.contains("rights.xml") ||
                    href.contains("license.lcpl") ||
                    href.contains("encryption.xml")
            }

        val toc = flattenToc(publication.tableOfContents)
        val initialLocator = initialPosition.locatorJson?.let { raw ->
            runCatching { Locator.fromJSON(JSONObject(raw)) }.getOrNull()
        }

        EpubSessionImpl(
            source = source,
            format = format,
            detectionReason = detectionReason,
            publication = publication,
            tableOfContents = toc,
            initialLocator = initialLocator,
            isDrmProtected = isProtected
        )
    }

    private fun flattenToc(links: List<Link>, depth: Int = 1): List<TocItem> {
        val out = mutableListOf<TocItem>()
        for (link in links) {
            val title = link.title?.takeIf { it.isNotBlank() } ?: link.href.toString()
            out.add(TocItem(title = title, level = depth, targetId = link.href.toString()))
            if (link.children.isNotEmpty()) {
                out.addAll(flattenToc(link.children, depth + 1))
            }
        }
        return out
    }
}

private class EpubSessionImpl(
    override val source: DocumentSource,
    override val format: DocumentFormat,
    detectionReason: String,
    override val publication: Publication,
    override val tableOfContents: List<TocItem>,
    override val initialLocator: Locator?,
    override val isDrmProtected: Boolean
) : EpubDocumentSession {
    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsPageNavigation = true,
        supportsContinuousScroll = true,
        supportsTableOfContents = tableOfContents.isNotEmpty(),
        supportsTextSelection = !isDrmProtected
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = publication.metadata.title ?: source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = "application/epub+zip",
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        extraDetails = buildMap {
            put("Renderer", "Readium Kotlin Toolkit 3.1.2 (offline)")
            publication.metadata.authors.firstOrNull()?.name?.let { put("Author", it) }
            put("Chapters", publication.readingOrder.size.toString())
            put("DRM Status", if (isDrmProtected) "DRM detected (unsupported)" else "DRM-free")
        }
    )

    override fun close() {
        runCatching { publication.close() }
    }
}
