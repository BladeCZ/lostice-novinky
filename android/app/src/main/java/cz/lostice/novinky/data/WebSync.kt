package cz.lostice.novinky.data

import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

data class LiveCheckResult(
    val newItemsByCategory: Map<Category, List<Item>>,
    val failedCategories: List<Category>,
    val totalNew: Int
)

/** Přímá živá kontrola nových příspěvků přímo z webu www.mu-lostice.cz bez čekání na GitHub. */
object DirectWebChecker {
    private const val BASE = "https://www.mu-lostice.cz"
    private const val UA = "Mozilla/5.0 (compatible; LosticeNovinkyAndroid/1.4)"

    suspend fun checkAndFetchNew(currentFeeds: Map<Category, Feed>): LiveCheckResult =
        withContext(Dispatchers.IO) {
            val found = mutableMapOf<Category, List<Item>>()
            val failed = mutableListOf<Category>()
            var total = 0

            for (cat in Category.values()) {
                val existingIds = currentFeeds[cat]?.items?.map { it.id }?.toSet() ?: emptySet()
                runCatching {
                    when (cat) {
                        Category.AKTUALITY -> checkAktuality(existingIds)
                        Category.AKCE -> checkAkce(existingIds)
                        Category.HLASENI -> checkHlaseni(existingIds)
                        Category.RM -> checkUsneseni(cat, "$BASE/mesto/samosprava/usneseni-rm/", existingIds)
                        Category.ZM -> checkUsneseni(cat, "$BASE/mesto/samosprava/usneseni-zm/", existingIds)
                        Category.HLAS -> checkHlas(existingIds)
                    }
                }.onSuccess { list ->
                    if (list.isNotEmpty()) {
                        found[cat] = list
                        total += list.size
                    }
                }.onFailure {
                    failed.add(cat)
                }
            }

            LiveCheckResult(found, failed, total)
        }

    private fun fetchHtml(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.connectTimeout = 12000
        conn.readTimeout = 20000
        conn.useCaches = false
        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun absUrl(href: String): String {
        val h = href.replace("&amp;", "&").trim()
        return when {
            h.startsWith("http://") || h.startsWith("https://") -> h
            h.startsWith("/") -> BASE + h
            else -> "$BASE/$h"
        }
    }

    private fun stripHtml(raw: String): String {
        val noTags = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString()
        return noTags.replace('\u00A0', ' ').replace(Regex("[ \\t\\r\\n]+"), " ").trim()
    }

    private fun parseCzDateToIso(txt: String?): String? {
        if (txt.isNullOrBlank()) return null
        val m = Regex("(\\d{1,2})\\.\\s*(\\d{1,2})\\.\\s*(\\d{4})").find(txt) ?: return null
        val (d, mo, y) = m.destructured
        return "%s-%02d-%02d".format(y, mo.toInt(), d.toInt())
    }

    private fun extractDateInsertUpdate(html: String): Pair<String, String> {
        val ins = Regex("class=[\"'][^\"']*date-insert-value[^\"']*[\"'][^>]*>([^<]+)<")
            .find(html)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""
        val upd = Regex("class=[\"'][^\"']*date-update-value[^\"']*[\"'][^>]*>([^<]+)<")
            .find(html)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""
        return ins to upd
    }

    private fun extractParagraphs(htmlBlock: String): String {
        val paras = Regex("<(p|div|li)\\b[^>]*>(.*?)</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(htmlBlock)
            .map { stripHtml(it.groupValues[2]) }
            .filter { it.length > 1 }
            .distinct()
            .toList()
        return if (paras.isNotEmpty()) paras.joinToString("\n\n") else stripHtml(htmlBlock)
    }

    private fun checkAktuality(existingIds: Set<String>): List<Item> {
        val html = fetchHtml("$BASE/obcan/aktualne/aktuality/")
        val links = Regex("href=[\"'](/obcan/aktualne/aktuality/[^\"']+\\.html)[\"']")
            .findAll(html)
            .map { it.groupValues[1].replace("&amp;", "&") }
            .distinct()
            .take(10)
            .toList()

        val out = mutableListOf<Item>()
        for (href in links) {
            val id = Regex("-(\\d+)cs\\.html$").find(href)?.groupValues?.get(1)
                ?: href.substringAfterLast('/').removeSuffix(".html")
            if (id in existingIds) continue

            val artUrl = absUrl(href)
            val d = fetchHtml(artUrl)
            val title = Regex("<h1[^>]*>(.*?)</h1>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: id
            val (dIns, dUpd) = extractDateInsertUpdate(d)
            val dateIso = parseCzDateToIso(dIns.ifEmpty { dUpd }) ?: ""

            val leadRaw = Regex("class=[\"'][^\"']*\\blead\\b[^\"']*[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1) ?: ""
            val lead = stripHtml(leadRaw)
            val bodyRaw = Regex("class=[\"'][^\"']*event-text[^\"']*[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1) ?: ""
            val body = extractParagraphs(bodyRaw)

            val parts = mutableListOf<String>()
            if (lead.isNotBlank()) parts.add(lead)
            if (body.isNotBlank()) parts.add(body)
            val footer = buildList {
                if (dIns.isNotBlank()) add("Datum vložení: $dIns")
                if (dUpd.isNotBlank()) add("Datum poslední aktualizace: $dUpd")
            }
            if (footer.isNotEmpty()) parts.add(footer.joinToString("\n"))

            val imgs = Regex("(?:src|href)=[\"']([^\"']*evt_image\\.php[^\"']*)[\"']")
                .findAll(d)
                .map { absUrl(it.groupValues[1]).replace(Regex("&(width|height|box)=\\d+"), "") }
                .filter { !it.contains("logo", ignoreCase = true) && !it.contains("crest", ignoreCase = true) }
                .distinct()
                .toList()

            val filesBlock = Regex("class=[\"'][^\"']*event-files[^\"']*[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1) ?: ""
            val files = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
                .findAll(filesBlock)
                .map { Attachment(stripHtml(it.groupValues[2]).ifBlank { "Příloha" }, absUrl(it.groupValues[1])) }
                .toList()

            out.add(
                Item(
                    id = id,
                    title = title,
                    date = dateIso,
                    date_insert = dIns,
                    date_update = dUpd,
                    url = artUrl,
                    page = artUrl,
                    text = parts.joinToString("\n\n"),
                    images = imgs,
                    files = files
                )
            )
        }
        return out
    }

    private fun checkAkce(existingIds: Set<String>): List<Item> {
        val html = fetchHtml("$BASE/volny-cas/kalendar-akci/")
        val evBlocks = html.split(Regex("(?=<div[^>]+class=[\"'][^\"']*event-message)"))
            .drop(1)
            .take(15)

        val out = mutableListOf<Item>()
        for (block in evBlocks) {
            val idFromAttr = Regex("id=[\"']event-(\\d+)[\"']").find(block)?.groupValues?.get(1)
            val href = Regex("class=[\"']event-link[\"'][^>]*href=[\"']([^\"']+)[\"']")
                .find(block)?.groupValues?.get(1)?.replace("&amp;", "&") ?: continue
            val id = idFromAttr ?: Regex("-(\\d+)(?:_\\d+)?cs\\.html$").find(href)?.groupValues?.get(1)
                ?: href.substringAfterLast('/').removeSuffix(".html")
            if (id in existingIds) continue

            val thumbRaw = Regex("<img[^>]+src=[\"']([^\"']+)[\"']").find(block)?.groupValues?.get(1)
            val thumb = thumbRaw?.let { absUrl(it) }
            val artUrl = absUrl(href)
            val d = fetchHtml(artUrl)

            val title = Regex("<h1[^>]*>(.*?)</h1>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: id

            val adMatch = Regex("<h2[^>]*class=[\"'][^\"']*action-date[^\"']*[\"']([^>]*)>(.*?)</h2>", RegexOption.DOT_MATCHES_ALL)
                .find(d)
            val adAttrs = adMatch?.groupValues?.get(1) ?: ""
            val dsRaw = Regex("data-date-start=[\"']([^\"']+)[\"']").find(adAttrs)?.groupValues?.get(1) ?: ""
            val deRaw = Regex("data-date-end=[\"']([^\"']+)[\"']").find(adAttrs)?.groupValues?.get(1) ?: ""
            val (dateStart, timeStart) = parseIsoDt(dsRaw)
            val (dateEnd, timeEnd) = parseIsoDt(deRaw)
            val finalStart = dateStart.ifBlank { parseCzDateToIso(adMatch?.groupValues?.get(2)) ?: "" }
            val finalEnd = dateEnd.ifBlank { finalStart }
            val dateText = adMatch?.groupValues?.get(2)?.let { stripHtml(it) }
                ?.replace(Regex("^Kdy:\\s*", RegexOption.IGNORE_CASE), "")?.trim() ?: ""

            val venue = Regex("<h2[^>]*class=[\"'][^\"']*venue[^\"']*[\"'][^>]*>(.*?)</h2>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) }
                ?.replace(Regex("^Kde:\\s*", RegexOption.IGNORE_CASE), "")?.trim() ?: ""

            val eventType = Regex("class=[\"'][^\"']*categories-list[^\"']*[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) }
                ?.replace(Regex("^Typ akce:\\s*", RegexOption.IGNORE_CASE), "")?.trim() ?: ""

            val address = Regex("id=[\"']action-address[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""
            val duration = Regex("class=[\"'][^\"']*duration[^\"']*[\"'][^>]*>.*?</h3>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""
            val organizer = Regex("class=[\"'][^\"']*organiser[^\"']*[\"'][^>]*>(.*?)<", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""
            val price = Regex("class=[\"'][^\"']*price[^\"']*[\"'][^>]*>.*?</h3>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""

            val lead = Regex("id=[\"']action-detail[\"'][^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1)?.let { stripHtml(it) } ?: ""
            val bodyRaw = Regex("class=[\"'][^\"']*event-text[^\"']*[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1) ?: ""
            val body = extractParagraphs(bodyRaw)

            val (dIns, dUpd) = extractDateInsertUpdate(d)
            val parts = mutableListOf<String>()
            if (lead.isNotBlank() && !body.startsWith(lead)) parts.add(lead)
            if (body.isNotBlank()) parts.add(body)
            val footer = buildList {
                if (dIns.isNotBlank()) add("Datum vložení: $dIns")
                if (dUpd.isNotBlank()) add("Datum poslední aktualizace: $dUpd")
            }
            if (footer.isNotEmpty()) parts.add(footer.joinToString("\n"))

            val imgs = Regex("(?:src|href)=[\"']([^\"']*evt_image\\.php[^\"']*)[\"']")
                .findAll(d)
                .map { absUrl(it.groupValues[1]).replace(Regex("&(width|height|box)=\\d+"), "") }
                .filter { !it.contains("logo", ignoreCase = true) && !it.contains("crest", ignoreCase = true) }
                .distinct()
                .toList()

            val filesBlock = Regex("class=[\"'][^\"']*event-files[^\"']*[\"'][^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(d)?.groupValues?.get(1) ?: ""
            val files = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
                .findAll(filesBlock)
                .map { Attachment(stripHtml(it.groupValues[2]).ifBlank { "Příloha" }, absUrl(it.groupValues[1])) }
                .toList()

            out.add(
                Item(
                    id = id,
                    title = title,
                    date = finalStart,
                    date_start = finalStart,
                    date_end = finalEnd,
                    time_start = timeStart,
                    time_end = timeEnd,
                    date_text = dateText,
                    venue = venue,
                    address = address,
                    duration = duration,
                    organizer = organizer,
                    price = price,
                    event_type = eventType,
                    categories = normalizeEventCategories(eventType),
                    date_insert = dIns,
                    date_update = dUpd,
                    url = artUrl,
                    page = artUrl,
                    thumb = thumb ?: imgs.firstOrNull(),
                    text = parts.joinToString("\n\n"),
                    images = imgs,
                    files = files
                )
            )
        }
        return out
    }

    private fun parseIsoDt(raw: String): Pair<String, String> {
        val m = Regex("(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})").find(raw) ?: return "" to ""
        val (y, mo, d, hh, mm) = m.destructured
        val dateS = "$y-$mo-$d"
        val timeS = if (hh == "00" && mm == "00") "" else "${hh.toInt().toString().padStart(2, '0')}:$mm"
        return dateS to timeS
    }

    private fun normalizeEventCategories(evType: String): List<String> {
        val low = evType.lowercase()
        val cats = mutableListOf<String>()
        if (listOf("výstav", "trhy", "veletrh", "jarmark").any { it in low }) cats.add("Výstavy a trhy")
        if ("přednášk" in low || "besed" in low) cats.add("Přednášky")
        if ("rodin" in low || "dět" in low) cats.add("Pro rodiny a děti")
        if (listOf("koncert", "hudb", "divadl", "kino", "film", "ples", "zábav", "kulturn").any { it in low }) cats.add("Kultura a zábava")
        if (listOf("sport", "turist", "závod", "pochod").any { it in low }) cats.add("Sport")
        if ("veřejnost" in low || cats.isEmpty()) cats.add("Pro veřejnost")
        return cats
    }

    private fun checkHlaseni(existingIds: Set<String>): List<Item> {
        val html = fetchHtml("$BASE/obcan/aktualne/aktualni-hlaseni-mestskeho-rozhlasu/")
        val matches = Regex("<a[^>]+href=[\"'](/obcan/aktualne/aktualni-hlaseni-mestskeho-rozhlasu/[^\"']+-(\\d+)cs\\.html)[\"'][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html)
            .distinctBy { it.groupValues[2] }
            .take(8)
            .toList()

        val out = mutableListOf<Item>()
        for (m in matches) {
            val href = m.groupValues[1].replace("&amp;", "&")
            val id = m.groupValues[2]
            if (id in existingIds) continue

            val rawLinkText = stripHtml(m.groupValues[3])
            val title = rawLinkText.substringBefore("Datum:").trim().ifBlank { "Hlášení rozhlasu" }
            val pageUrl = absUrl(href)
            val d = fetchHtml(pageUrl)
            val (dIns, dUpd) = extractDateInsertUpdate(d)
            val pdfHref = Regex("href=[\"']([^\"']*(?:evt_file\\.php[^\"']*\\.pdf|evt_file\\.php[^\"']*))[\"']")
                .find(d)?.groupValues?.get(1)
                ?: Regex("href=[\"']([^\"']+\\.pdf)[\"']", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
            val pdfUrl = pdfHref?.let { absUrl(it) } ?: pageUrl
            val dateIso = parseCzDateToIso(title) ?: parseCzDateToIso(rawLinkText) ?: parseCzDateToIso(dIns)

            out.add(
                Item(
                    id = id,
                    title = title,
                    date = dateIso,
                    date_insert = dIns,
                    date_update = dUpd,
                    url = pdfUrl,
                    page = pageUrl,
                    text = "Nově zveřejněné hlášení na webu města Loštice.\n\nDokument PDF si můžete ihned prohlédnout klepnutím na ikonu PDF vpravo nahoře. Úplný textový přepis se automaticky doplní po zpracování na serveru."
                )
            )
        }
        return out
    }

    private fun checkUsneseni(cat: Category, pageUrl: String, existingIds: Set<String>): List<Item> {
        val html = fetchHtml(pageUrl)
        val matches = Regex("<a[^>]+href=[\"']([^\"']*download\\.php\\?[^\"']*file=([^\"'&]+)[^\"']*)[\"'][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html)
            .take(8)
            .toList()

        val out = mutableListOf<Item>()
        for (m in matches) {
            val href = m.groupValues[1].replace("&amp;", "&")
            val rawFile = URLDecoder.decode(m.groupValues[2], "UTF-8")
            val id = rawFile.replace("|", "-")
            if (id in existingIds) continue
            val title = stripHtml(m.groupValues[3]).ifBlank { cat.notifyTitle }
            val pdfUrl = absUrl(href)
            out.add(
                Item(
                    id = id,
                    title = title,
                    date = parseCzDateToIso(title),
                    url = pdfUrl,
                    page = pageUrl,
                    text = "Nově zveřejněný dokument na webu města Loštice.\n\nOriginální PDF si můžete ihned otevřít klepnutím na ikonu PDF vpravo nahoře. Strukturovaný text a přehled bodů se doplní po zpracování na GitHubu."
                )
            )
        }
        return out
    }

    private fun checkHlas(existingIds: Set<String>): List<Item> {
        val html = fetchHtml("$BASE/obcan/hlas-lostic/")
        val matches = Regex("<a[^>]+href=[\"']([^\"']*download\\.php\\?[^\"']*file=([^\"'&]+)[^\"']*)[\"'][^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html)
            .take(5)
            .toList()

        val out = mutableListOf<Item>()
        for (m in matches) {
            val href = m.groupValues[1].replace("&amp;", "&")
            val rawFile = URLDecoder.decode(m.groupValues[2], "UTF-8")
            val id = rawFile.replace("|", "-")
            if (id in existingIds) continue
            val title = stripHtml(m.groupValues[3]).ifBlank { "Hlas Loštic" }
            val pdfUrl = absUrl(href)
            out.add(
                Item(
                    id = id,
                    title = title,
                    date = parseCzDateToIso(title) ?: "",
                    url = pdfUrl,
                    page = "$BASE/obcan/hlas-lostic/",
                    text = "Nové číslo zpravodaje Hlas Loštic je na webu města.\n\nPůvodní PDF si můžete ihned otevřít tlačítkem PDF vpravo nahoře; převedená A5 verze pro telefon se vygeneruje při synchronizaci na GitHubu."
                )
            )
        }
        return out
    }
}

/** Spuštění plného scraperu na GitHub Actions pomocí volitelného Fine-Grained Tokenu. */
object GitHubActionsSync {
    private const val REPO = "BladeCZ/lostice-novinky"
    private const val WORKFLOW = "scraper.yml"

    private fun fetchLatestDispatchRun(token: String): Pair<Long, Pair<String, String>>? {
        val conn = URL("https://api.github.com/repos/$REPO/actions/workflows/$WORKFLOW/runs?event=workflow_dispatch&per_page=1")
            .openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        return try {
            if (conn.responseCode !in 200..299) return null
            val txt = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(txt).optJSONArray("workflow_runs") ?: return null
            if (arr.length() == 0) return null
            val run = arr.getJSONObject(0)
            run.getLong("id") to (run.optString("status") to run.optString("conclusion"))
        } finally {
            conn.disconnect()
        }
    }

    suspend fun triggerAndWait(
        token: String,
        onProgress: suspend (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Není zadán GitHub token."))
        }

        val prevRunId = runCatching { fetchLatestDispatchRun(cleanToken)?.first ?: 0L }.getOrDefault(0L)

        onProgress("Odesílám požadavek na GitHub…")
        val conn = URL("https://api.github.com/repos/$REPO/actions/workflows/$WORKFLOW/dispatches")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization", "Bearer $cleanToken")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.setRequestProperty("Content-Type", "application/json")
        conn.doOutput = true
        conn.connectTimeout = 12000
        conn.readTimeout = 15000

        val code = try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write("""{"ref":"main"}""")
            }
            conn.responseCode
        } finally {
            conn.disconnect()
        }

        if (code == 401 || code == 403) {
            return@withContext Result.failure(
                IllegalStateException("Neplatný nebo nedostatečně oprávněný GitHub token (HTTP $code) – zkontrolujte oprávnění Actions: Read and write.")
            )
        }
        if (code !in 200..299) {
            return@withContext Result.failure(
                IllegalStateException("GitHub API vrátilo chybu HTTP $code.")
            )
        }

        onProgress("Čeká ve frontě na GitHubu…")
        delay(4000)

        for (attempt in 1..24) {
            val info = runCatching { fetchLatestDispatchRun(cleanToken) }.getOrNull()
            if (info != null && info.first != prevRunId) {
                val (_, state) = info
                val (status, conclusion) = state
                when (status) {
                    "queued", "waiting", "pending" -> onProgress("Čeká ve frontě na GitHubu…")
                    "in_progress" -> onProgress("Probíhá stahování dat a zpracování PDF…")
                    "completed" -> {
                        return@withContext if (conclusion == "success") {
                            Result.success(Unit)
                        } else {
                            Result.failure(IllegalStateException("Synchronizace na GitHubu skončila stavem: $conclusion"))
                        }
                    }
                }
            }
            delay(5000)
        }

        Result.failure(IllegalStateException("Časový limit sledování vypršel – scraper na GitHubu ještě dobíhá na pozadí."))
    }
}
