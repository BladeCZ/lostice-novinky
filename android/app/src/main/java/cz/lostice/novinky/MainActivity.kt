package cz.lostice.novinky

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.lostice.novinky.data.Category
import cz.lostice.novinky.data.DirectWebChecker
import cz.lostice.novinky.data.Feed
import cz.lostice.novinky.data.GitHubActionsSync
import cz.lostice.novinky.data.Prefs
import cz.lostice.novinky.data.Repository
import cz.lostice.novinky.ui.App
import cz.lostice.novinky.work.UpdateWorker
import kotlinx.coroutines.launch

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository(app)
    val prefs = Prefs(app)
    val feeds = mutableStateMapOf<Category, Feed>()
    var loading by mutableStateOf(false)
        private set
    var offline by mutableStateOf(false)
        private set
    var syncingWeb by mutableStateOf(false)
        private set
    var syncStatus by mutableStateOf<String?>(null)
        private set

    var readIds by mutableStateOf<Set<String>>(prefs.getReadIds())
        private set

    init {
        viewModelScope.launch {
            Category.values().forEach { c -> repo.cached(c)?.let { feeds[c] = it } }
            checkInitialReadState()
            refresh()
        }
    }

    private fun checkInitialReadState() {
        if (!prefs.isFirstRun() && feeds.isNotEmpty()) {
            val toMark = mutableSetOf<String>()
            feeds.values.forEach { feed ->
                if (feed.items.size > 2) {
                    toMark.addAll(feed.items.drop(2).map { it.id })
                }
            }
            prefs.markAllRead(toMark)
            prefs.setFirstRunCompleted()
            readIds = prefs.getReadIds()
        }
    }

    fun isItemRead(id: String): Boolean = id in readIds

    fun markAsRead(id: String) {
        prefs.markRead(id)
        readIds = prefs.getReadIds()
    }

    fun markAllAsRead() {
        val allIds = feeds.values.flatMap { it.items.map { it.id } }.toSet()
        prefs.markAllRead(allIds)
        readIds = prefs.getReadIds()
    }

    fun unreadCount(c: Category): Int {
        val items = feeds[c]?.items ?: return 0
        return items.count { it.id !in readIds }
    }

    fun clearSyncStatus() {
        syncStatus = null
    }

    private suspend fun refreshInternal(): Boolean {
        loading = true
        var failed = false
        for (c in Category.values()) {
            val feed = repo.refresh(c)
            if (feed == null) {
                failed = true
            } else {
                feeds[c] = feed
                prefs.setSeen(c, (prefs.seen(c) ?: emptySet()) + feed.items.map { it.id })
            }
        }
        checkInitialReadState()
        offline = failed
        loading = false
        return !failed
    }

    fun refresh() {
        viewModelScope.launch {
            refreshInternal()
        }
    }

    fun syncWithWebsite(forceGitHubWorkflow: Boolean = false) {
        if (syncingWeb) return
        viewModelScope.launch {
            syncingWeb = true
            if (forceGitHubWorkflow && prefs.githubToken.isNotBlank()) {
                val res = GitHubActionsSync.triggerAndWait(prefs.githubToken) { msg ->
                    syncStatus = msg
                }
                if (res.isSuccess) {
                    syncStatus = "Stahuji aktualizovaná data z GitHubu…"
                    refreshInternal()
                    syncStatus = "Plná synchronizace s webem úspěšně dokončena."
                } else {
                    syncStatus = res.exceptionOrNull()?.message ?: "Chyba při synchronizaci přes GitHub."
                }
                syncingWeb = false
                return@launch
            }

            syncStatus = "Obnovuji data a kontroluji www.mu-lostice.cz…"
            refreshInternal()
            val live = DirectWebChecker.checkAndFetchNew(feeds)
            if (live.totalNew > 0) {
                for ((cat, newItems) in live.newItemsByCategory) {
                    val existingFeed = feeds[cat] ?: Feed()
                    val existingIds = existingFeed.items.map { it.id }.toSet()
                    val merged = if (cat == Category.AKCE) {
                        (existingFeed.items + newItems.filter { it.id !in existingIds })
                            .sortedWith(compareBy({ it.date_start ?: it.date ?: "9999-99-99" }, { it.time_start ?: "" }, { it.id }))
                    } else {
                        newItems.filter { it.id !in existingIds } + existingFeed.items
                    }
                    val updatedFeed = existingFeed.copy(items = merged)
                    feeds[cat] = updatedFeed
                    repo.saveLocalFeed(cat, updatedFeed)
                }
                if (prefs.githubToken.isNotBlank()) {
                    syncStatus = "Nalezeno novinek na webu: ${live.totalNew}. Spouštím zpracování PDF na GitHubu…"
                    val res = GitHubActionsSync.triggerAndWait(prefs.githubToken) { msg ->
                        syncStatus = msg
                    }
                    if (res.isSuccess) {
                        refreshInternal()
                        syncStatus = "Nalezeno ${live.totalNew} novinek a dokončena plná synchronizace."
                    } else {
                        syncStatus = "Nalezeno ${live.totalNew} novinek přímo z webu (GitHub: ${res.exceptionOrNull()?.message})"
                    }
                } else {
                    val word = when {
                        live.totalNew == 1 -> "1 novinka"
                        live.totalNew in 2..4 -> "${live.totalNew} novinky"
                        else -> "${live.totalNew} novinek"
                    }
                    syncStatus = "Nalezeno na webu: $word"
                }
            } else if (live.failedCategories.size == Category.values().size) {
                syncStatus = "Nepodařilo se připojit k www.mu-lostice.cz."
            } else {
                syncStatus = "Vše je aktuální (zkontrolováno přímo na mu-lostice.cz)."
            }
            syncingWeb = false
        }
    }
}

class MainActivity : ComponentActivity() {
    private var startTab by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startTab = intent?.getIntExtra(UpdateWorker.EXTRA_TAB, 0) ?: 0
        UpdateWorker.schedule(this)
        setContent {
            val vm: MainViewModel = viewModel()
            App(vm, startTab)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        startTab = intent.getIntExtra(UpdateWorker.EXTRA_TAB, 0)
    }
}
