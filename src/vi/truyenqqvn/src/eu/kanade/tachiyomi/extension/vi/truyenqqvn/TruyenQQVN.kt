package eu.kanade.tachiyomi.extension.vi.truyenqqvn

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.source.SMangaUpdate
import keiyoushi.utils.asJsoup
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.seconds

@Source
abstract class TruyenQQVN : KeiSource() {
    // The site answers 429 after a few quick searches in a row.
    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(1, 5.seconds) { it.host == baseUrl.toHttpUrl().host && it.encodedPath.startsWith("/tim-kiem") }
            .rateLimit(1, 1.seconds) { it.host == baseUrl.toHttpUrl().host }
    }

    // When the site moves it usually redirects the old domain to the new one.
    override suspend fun fetchBaseUrls(client: OkHttpClient): List<String> {
        val finalUrl = client.get(baseUrl, Fetch.DOCUMENT, CacheControl.FORCE_NETWORK).use { it.request.url }
        if (finalUrl.host == baseUrl.toHttpUrl().host || "truyenqq" !in finalUrl.host) return emptyList()
        return listOf("${finalUrl.scheme}://${finalUrl.host}")
    }

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList("$baseUrl/truyen-hot?page=$page")

    override suspend fun getLatestUpdates(page: Int): MangasPage = getMangaList("$baseUrl/truyen-moi?page=$page")

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/tim-kiem".toHttpUrl().newBuilder()
            .addQueryParameter("s", query.trim())
            .addQueryParameter("page", page.toString())
            .build()
        return getMangaList(url.toString())
    }

    private suspend fun getMangaList(url: String): MangasPage {
        val document = client.get(url, Fetch.DOCUMENT).asJsoup()
        // The main list cards have an .info block; the carousels above it share the .item class.
        val mangas = document.select("div.item:has(.info h3 a)").map { element ->
            val anchor = element.selectFirst(".info h3 a")!!
            SManga.create().apply {
                setUrlWithoutDomain(anchor.absUrl("href"))
                title = anchor.text()
                thumbnail_url = element.selectFirst(".cover img")?.absUrl("src")
            }
        }
        val hasNextPage = document.select(".pagination a.btn-page").any { it.text() == "❭" }
        return MangasPage(mangas, hasNextPage)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        val slug = url.pathSegments.firstOrNull()?.takeIf { it.isNotEmpty() && it !in reservedPaths } ?: return null
        if (url.pathSegments.size > 2) return null

        val mangaPath = "/$slug"
        return parseDetails(client.get("$baseUrl$mangaPath", Fetch.DOCUMENT).asJsoup())
            .apply { this.url = mangaPath }
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val document = client.get(getMangaUrl(manga), Fetch.DOCUMENT).asJsoup()
        return SMangaUpdate(parseDetails(document), parseChapters(document))
    }

    private fun parseDetails(document: Document): SManga = SManga.create().apply {
        title = document.selectFirst("h1[itemprop=name]")!!.text()
        thumbnail_url = document.selectFirst(".book-info .poster img")?.absUrl("src")

        val meta = document.select(".book-meta .line-content").associate { line ->
            line.selectFirst(".title")?.text()?.removeSuffix(":")?.trim().orEmpty() to line.selectFirst(".result")
        }
        author = meta["Tác giả"]?.text()?.takeUnless { it.equals("Đang Cập Nhật", true) }
        genre = meta["Thể loại"]?.select("a")?.joinToString { it.text() }
        status = parseStatus(meta["Trạng thái"]?.text())

        val altNames = meta["Tên khác"]?.text()?.takeUnless { it.isBlank() }
        val summary = document.selectFirst("[itemprop=description]")?.text()
        description = listOfNotNull(altNames?.let { "Tên khác: $it" }, summary).joinToString("\n\n")
    }

    private fun parseStatus(status: String?): Int {
        val text = status?.lowercase() ?: return SManga.UNKNOWN
        return when {
            "hoàn thành" in text || "full" in text -> SManga.COMPLETED
            "tạm ngưng" in text -> SManga.ON_HIATUS
            "đang" in text -> SManga.ONGOING
            else -> SManga.UNKNOWN
        }
    }

    private fun parseChapters(document: Document): List<SChapter> = document.select(".reading-list .item").mapNotNull { item ->
        val anchor = item.selectFirst("a.chapter-name") ?: return@mapNotNull null
        SChapter.create().apply {
            setUrlWithoutDomain(anchor.absUrl("href"))
            name = anchor.text()
            date_upload = parseRelativeDate(item.selectFirst(".item-time")?.text())
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(getChapterUrl(chapter), Fetch.DOCUMENT, CacheControl.FORCE_NETWORK).asJsoup()
        return document.select(".reading-content img[data-src]")
            .map { it.absUrl("data-src") }
            .distinct()
            .mapIndexed { index, url -> Page(index, imageUrl = url) }
    }

    private fun parseRelativeDate(text: String?): Long {
        val match = relativeDateRegex.find(text?.lowercase() ?: return 0L) ?: return 0L
        val amount = match.groupValues[1].toLong()
        val now = ZonedDateTime.now(zone)
        val date = when (match.groupValues[2]) {
            "giây" -> now.minusSeconds(amount)
            "phút" -> now.minusMinutes(amount)
            "giờ" -> now.minusHours(amount)
            "ngày" -> now.minusDays(amount)
            "tuần" -> now.minusWeeks(amount)
            "tháng" -> now.minusMonths(amount)
            "năm" -> now.minusYears(amount)
            else -> return 0L
        }
        return date.toInstant().toEpochMilli()
    }

    private companion object {
        val zone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
        val relativeDateRegex = Regex("""(\d+)\s*(giây|phút|giờ|ngày|tuần|tháng|năm)\s*trước""")
        val reservedPaths = setOf(
            "the-loai", "tim-kiem", "truyen-moi", "truyen-hot", "dang-nhap",
            "tai-khoan", "contact", "tos", "media", "images", "theme",
        )
    }
}
