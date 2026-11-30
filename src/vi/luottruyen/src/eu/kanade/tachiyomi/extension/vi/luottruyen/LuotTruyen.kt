package eu.kanade.tachiyomi.extension.vi.luottruyen

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.source.SMangaUpdate
import keiyoushi.utils.asJsoup
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CacheControl
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.seconds

@Source
abstract class LuotTruyen : KeiSource() {
    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(2, 1.seconds) { it.host == baseUrl.toHttpUrl().host }
    }

    // The site moves from luottruyenN.com to luottruyen(N+1).com. The old domain sometimes
    // redirects to the new one and sometimes just dies, so probe the next few numbers too.
    override suspend fun fetchBaseUrls(client: OkHttpClient): List<String> {
        val number = domainRegex.matchEntire(baseUrl.toHttpUrl().host)?.groupValues?.get(1)?.toInt()
            ?: return emptyList()
        val candidates = listOf(baseUrl) + (number + 1..number + DOMAIN_PROBE_COUNT).map { "https://luottruyen$it.com" }
        val alive = coroutineScope {
            candidates.map { url -> async { withTimeoutOrNull(8.seconds) { aliveOrigin(client, url) } } }.awaitAll()
        }
        return listOfNotNull(alive.firstOrNull { it != null })
    }

    private suspend fun aliveOrigin(client: OkHttpClient, url: String): String? = try {
        client.get(url, Fetch.DOCUMENT, CacheControl.FORCE_NETWORK, ensureSuccess = false).use { response ->
            val finalUrl = response.request.url
            val isSite = response.isSuccessful &&
                domainRegex.matches(finalUrl.host) &&
                response.body.string().contains("LuotTruyen")
            if (isSite) "${finalUrl.scheme}://${finalUrl.host}" else null
        }
    } catch (e: IOException) {
        null
    }

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList("$baseUrl/tim-truyen?status=-1&sort=10&page=$page")

    override suspend fun getLatestUpdates(page: Int): MangasPage = getMangaList("$baseUrl/tim-truyen?page=$page")

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/tim-truyen".toHttpUrl().newBuilder()
            .addQueryParameter("keyword", query.trim())
            .addQueryParameter("page", page.toString())
            .build()
        return getMangaList(url.toString())
    }

    private suspend fun getMangaList(url: String): MangasPage {
        val document = client.get(url, Fetch.DOCUMENT).asJsoup()
        val mangas = document.select(".items .item").mapNotNull { element ->
            val anchor = element.selectFirst("figcaption h3 a") ?: return@mapNotNull null
            SManga.create().apply {
                setUrlWithoutDomain(anchor.absUrl("href"))
                title = anchor.text()
                thumbnail_url = element.selectFirst(".image img")?.absUrl("src")
            }
        }
        val hasNextPage = document.selectFirst(".pagination li.next:not(.disabled)") != null
        return MangasPage(mangas, hasNextPage)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (!domainRegex.matches(url.host)) return null
        val segments = url.pathSegments
        // Chapter links don't carry the story id, so only story pages can be resolved.
        if (segments.size != 2 || segments[0] != "truyen-tranh" || !mangaSlugRegex.matches(segments[1])) return null

        val mangaPath = "/truyen-tranh/${segments[1]}"
        return loadDetails(mangaPath).apply { this.url = mangaPath }
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = SMangaUpdate(
        manga = { if (fetchDetails) loadDetails(manga.url) else manga },
        chapters = { if (fetchChapters) loadChapters(manga) else chapters },
    )

    private suspend fun loadDetails(mangaPath: String): SManga {
        val document = client.get("$baseUrl$mangaPath", Fetch.DOCUMENT).asJsoup()
        val info = document.selectFirst(".detail-info")!!
        return SManga.create().apply {
            title = document.selectFirst("h1.title-detail")!!.text()
            thumbnail_url = info.selectFirst(".col-image img")?.absUrl("src")
            author = info.selectFirst(".author p.col-xs-10")?.text()?.takeUnless { it.equals("Đang cập nhật", true) }
            genre = info.select(".kind a").joinToString { it.text() }
            status = parseStatus(info.selectFirst(".status p.col-xs-10")?.text())
            description = document.selectFirst(".detail-content #summary")?.text()
        }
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

    private suspend fun loadChapters(manga: SManga): List<SChapter> {
        val mangaSlug = manga.url.substringAfterLast('/')
        val storyId = mangaSlug.substringAfterLast('-')
        val slug = mangaSlug.substringBeforeLast('-')
        val body = FormBody.Builder().add("StoryID", storyId).build()
        val document = client.post(
            "$baseUrl/Story/ListChapterByStoryID",
            Fetch.XHR.from(getMangaUrl(manga)),
            body,
        ).asJsoup()

        return document.select("li.row:not(.heading)").mapNotNull { row ->
            val anchor = row.selectFirst(".chapter a") ?: return@mapNotNull null
            // The list links use a broken slug (".../chapter-229/chapter-229/<id>"), so rebuild
            // the path from the story slug; the site only routes on the chapter id anyway.
            val segments = anchor.absUrl("href").toHttpUrl().pathSegments
            val chapterId = anchor.attr("data-id").ifEmpty { segments.last() }
            SChapter.create().apply {
                url = "/truyen-tranh/$slug/${segments[segments.size - 2]}/$chapterId"
                name = anchor.text()
                date_upload = parseRelativeDate(row.selectFirst(".col-xs-4")?.text())
            }
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val response = client.get(getChapterUrl(chapter), Fetch.DOCUMENT, CacheControl.FORCE_NETWORK)
        if (response.request.url.encodedPath.contains("/Account/Login", ignoreCase = true)) {
            response.close()
            throw Exception(LOGIN_REQUIRED)
        }
        return response.asJsoup()
            .select(".page-chapter img[data-index]")
            // Some pages are lazy-loaded: `src` holds an inline data: placeholder and the real
            // link sits in a data-* attribute.
            .mapNotNull { img ->
                imageAttributes.firstNotNullOfOrNull { attr -> img.absUrl(attr).takeIf { it.startsWith("http") } }
                    // Unknown lazy-load attribute name: take any attribute holding an image link.
                    ?: img.attributes().firstNotNullOfOrNull { attr ->
                        img.absUrl(attr.key).takeIf { it.startsWith("http") && imageLinkRegex.containsMatchIn(it) }
                    }
            }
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
        const val DOMAIN_PROBE_COUNT = 5
        val imageAttributes = listOf("data-original", "data-src", "data-lazy-src", "data-cdn", "src")
        val imageLinkRegex = Regex("""\.(jpe?g|png|webp|gif|avif)(\?|$)|ImageContent""", RegexOption.IGNORE_CASE)
        const val LOGIN_REQUIRED = "LuotTruyen yêu cầu đăng nhập: mở truyện bằng WebView (biểu tượng 🌐) rồi đăng nhập một lần."
        val zone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
        val domainRegex = Regex("""luottruyen(\d+)\.com""")
        val mangaSlugRegex = Regex(""".+-\d+""")
        val relativeDateRegex = Regex("""(\d+)\s*(giây|phút|giờ|ngày|tuần|tháng|năm)\s*trước""")
    }
}
