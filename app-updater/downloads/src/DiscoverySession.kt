package com.example.appupdater

import android.app.Activity
import android.content.Context
import android.widget.Toast
import com.liulishuo.okdownload.DownloadTask
import com.liulishuo.okdownload.OkDownload
import com.liulishuo.okdownload.core.cause.EndCause
import com.liulishuo.okdownload.core.listener.DownloadListener2
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale

internal enum class Phase { IDLE, QUEUED, ACTIVE, STOPPING, PAUSED, CHECKING, READY, FAILED }
internal class Listing(val app: Candidate, val file: File, val isHost: Boolean = false) {
    val id get() = app.release.sha256
    var installed = false
    var newer = false
    var blocked = ""
    var phase = Phase.IDLE
    var downloadedBytes = 0L
        set(value) { field = value.coerceIn(0L, app.release.size) }
    val percent get() = (downloadedBytes * 100 / app.release.size).toInt()
    private val useKb = app.release.size < 1024L * 1024
    private fun amount(bytes: Long) = if (useKb) "%.1f KB".format(Locale.ROOT, bytes / 1024.0)
        else "%.1f MB".format(Locale.ROOT, bytes / 1048576.0)
    val totalSize = amount(app.release.size)
    val progressText get() = "$percent% · ${amount(downloadedBytes)} / $totalSize"
    var error = ""
    val ribbon: String? get() = when {
        phase == Phase.READY -> "待安装"
        newer -> "可更新"
        installed -> "已安装"
        else -> null
    }
    val action: String get() = if (isHost) {
        when {
            blocked.isNotEmpty() -> blocked
            phase == Phase.QUEUED -> "取消排队"
            newer -> "更新"
            else -> "检查更新"
        }
    } else if (installed) "打开" else when (phase) {
        Phase.IDLE -> if (blocked.isEmpty()) "下载" else blocked
        Phase.QUEUED -> "暂停排队"
        Phase.ACTIVE -> "暂停下载"
        Phase.STOPPING -> "正在停止"
        Phase.PAUSED -> "继续下载"
        Phase.CHECKING -> "正在校验"
        Phase.READY -> "安装"
        Phase.FAILED -> "重试"
    }
    fun options(): List<String> = buildList {
        if (isHost) {
            if (blocked.isEmpty()) add(action)
            add("返回")
            return@buildList
        }
        if (blocked.isEmpty()) when (phase) {
            Phase.IDLE -> if (!installed) add("下载") else if (newer) add("更新")
            Phase.ACTIVE -> add("暂停下载")
            Phase.QUEUED -> add("暂停排队")
            Phase.PAUSED -> add("继续下载")
            Phase.READY -> add("安装")
            Phase.FAILED -> add("重试")
            else -> Unit
        }
        if (installed) add("打开")
        if (phase == Phase.READY) add("删除安装包")
        if (phase in listOf(Phase.ACTIVE, Phase.PAUSED, Phase.QUEUED, Phase.FAILED)) add("取消下载")
        add("返回")
    }
}

/** One session per host Activity. Detaching a page does not interrupt its downloads. */
class DiscoverySession(private val activity: Activity, private val distribution: Distribution?) {
    constructor(activity: Activity, origin: String, signers: String) : this(activity,
        if (origin.isBlank()) null else
            Distribution(origin, signers.split(',').map(String::trim).filter(String::isNotEmpty).toSet()))

    internal val scope = MainScope()
    private val folder = File(activity.filesDir, "recommended")
    private val prefs = activity.getSharedPreferences("discovery_queue", Context.MODE_PRIVATE)
    private val queue = TransferQueue()
    private var download: DownloadTask? = null
    private var stopping = Phase.PAUSED
    private var loadJob: Job? = null
    private var installing: Listing? = null
    private val prompts = linkedSetOf<String>()
    private var installerOpen = false
    private var permissionFor: String? = null
    internal var items = emptyList<Listing>()
        private set
    internal var page: DiscoveryPanel? = null
    internal val waiting get() = queue.waiting
    internal suspend fun icon(item: Listing, pixels: Int) = distribution?.icon(item.app, pixels)
    internal fun load() {
        if (items.isNotEmpty()) page?.renderList()
        if (loadJob?.isActive == true || queue.active != null || installing != null) return
        if (distribution == null) {
            page?.empty("暂无推荐应用", false)
            return
        }
        loadJob = scope.launch {
            try {
                val candidates = distribution.list(activity)
                if (queue.active != null || installing != null) return@launch
                val current = candidates.distinctBy { it.pkg }.distinctBy { it.release.sha256 }.map { app ->
                    Listing(app, File(folder, app.release.sha256 + ".apk"), app.pkg == activity.packageName)
                }
                val pending = prefs.getString("pending", "").orEmpty().split(',')
                val paused = prefs.getStringSet("paused", emptySet()).orEmpty()
                withContext(Dispatchers.IO) {
                    folder.mkdirs()
                    for (item in current) {
                        currentCoroutineContext().ensureActive()
                        readInstalled(item)
                        if (item.isHost || item.blocked.isNotEmpty() || (item.installed && !item.newer)) continue
                        val len = item.file.length()
                        if (len == item.app.release.size) {
                            try {
                                item.app.verify(activity, item.file)
                                item.downloadedBytes = len
                                item.phase = Phase.READY
                            } catch (_: Exception) {
                                item.phase = Phase.FAILED
                                item.error = "校验失败"
                            }
                        } else if (item.id in paused || len > 0L) {
                            val pos = storeOffset(item)
                            if (pos in 1..len && len < item.app.release.size) {
                                item.downloadedBytes = pos
                            }
                            item.phase = Phase.PAUSED
                        }
                    }
                }
                if (queue.active != null || installing != null) return@launch
                val byId = current.associateBy { it.id }
                val removed = items.filter { it.id !in byId }
                items = current
                // After process death the last in-memory catalog is gone. Only expire files
                // owned by this queue after a successful, complete catalog refresh.
                scope.launch(Dispatchers.IO) {
                    removed.forEach { discard(it) }
                    val owned = Regex("[0-9a-f]{64}\\.apk")
                    folder.listFiles()?.forEach { file ->
                        if (owned.matches(file.name) && file.nameWithoutExtension !in byId) file.delete()
                    }
                }
                for (id in pending) {
                    val item = byId[id] ?: continue
                    if (!item.isHost && item.blocked.isEmpty() && (!item.installed || item.newer) &&
                        item.phase in listOf(Phase.IDLE, Phase.PAUSED)) {
                        item.phase = Phase.QUEUED
                        queue.offer(id)
                    }
                }
                for (item in current) {
                    if ((item.installed && !item.newer) || item.phase == Phase.FAILED) {
                        if (item.file.exists()) discard(item)
                    }
                }
                save()
                if (current.isEmpty()) page?.empty("暂无推荐应用", true) else page?.renderList()
                pump()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (items.isEmpty()) page?.empty("推荐加载失败", true)
                else notice("刷新失败，保留上次的推荐")
            }
        }
    }

    private fun readInstalled(item: Listing) {
        val info = item.app.installed(activity)
        item.installed = info != null
        item.blocked = when {
            info != null && info.second != item.app.signers -> "签名不符"
            !item.app.compatible() -> "设备不兼容"
            else -> ""
        }
        item.newer = info != null && info.first < item.app.release.versionCode && item.blocked.isEmpty()
    }

    fun refreshInstalled() {
        if (items.isEmpty()) return
        scope.launch {
            val snapshot = items
            val states = withContext(Dispatchers.IO) {
                snapshot.map { Listing(it.app, it.file).apply { readInstalled(this) } }
            }
            if (snapshot !== items) return@launch
            snapshot.zip(states).forEach { (it, updated) ->
                it.installed = updated.installed
                it.newer = updated.newer
                it.blocked = updated.blocked
                if ((it.installed && !it.newer || it.blocked.isNotEmpty()) && it.phase != Phase.IDLE) {
                    stop(it, true)
                }
            }
            page?.update()
        }
    }

    private fun save() {
        val active = items.firstOrNull { it.id == queue.active }
        val keep = active?.takeIf { it.phase == Phase.ACTIVE || it.phase == Phase.CHECKING }
        val paused = items.filter { it.phase == Phase.PAUSED ||
            (it.phase == Phase.STOPPING && stopping == Phase.PAUSED) }.map { it.id }.toSet()
        prefs.edit().putString("pending", (listOfNotNull(keep?.id) + queue.waiting).joinToString(","))
            .putStringSet("paused", paused).apply()
    }
    private fun changed() { save(); page?.update() }
    private fun task(item: Listing) = DownloadTask.Builder(item.app.release.apkUrl, item.file)
        .setConnectionCount(1).setPreAllocateLength(false)
        .setPassIfAlreadyCompleted(false).setAutoCallbackToUIThread(true)
        .setMinIntervalMillisCallbackProcess(200).build()
    private fun storeOffset(item: Listing) =
        OkDownload.with().breakpointStore().get(task(item).id)?.totalOffset ?: 0L
    private fun discard(item: Listing) {
        item.downloadedBytes = 0L
        runCatching { OkDownload.with().breakpointStore().remove(task(item).id) }
        item.file.delete()
    }
    private fun notice(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    internal fun act(item: Listing, action: String) {
        if (item !in items || !scope.isActive) return
        if (item.isHost) {
            if (action == "返回" || action != item.action) return
            when {
                item.blocked.isNotEmpty() -> notice(item.blocked)
                item.phase == Phase.QUEUED -> {
                    item.phase = Phase.IDLE
                    page?.update()
                }
                queue.active != null -> {
                    item.phase = Phase.QUEUED
                    page?.update()
                }
                else -> checkHost()
            }
            return
        }
        when (action) {
            "返回" -> return
            "打开" -> {
                val pm = activity.packageManager
                val intent = pm.getLeanbackLaunchIntentForPackage(item.app.pkg) ?: pm.getLaunchIntentForPackage(item.app.pkg)
                if (intent == null) notice("没有可用的启动入口")
                else try { activity.startActivity(intent) } catch (_: Exception) { notice("无法打开应用") }
            }
            "安装" -> if (item.phase == Phase.READY && installing !== item) {
                prompts.add(item.id)
                nextInstall()
            }
            "暂停下载", "暂停排队" -> stop(item, false)
            "取消下载", "删除安装包" -> stop(item, true)
            "下载", "继续下载", "更新", "重试" -> {
                if (item.blocked.isNotEmpty() || item.installed && !item.newer ||
                    item.phase !in listOf(Phase.IDLE, Phase.PAUSED, Phase.FAILED)) return
                loadJob?.cancel()
                item.error = ""
                queue.offer(item.id)
                item.phase = Phase.QUEUED
                changed()
                pump()
            }
            else -> if (item.blocked.isNotEmpty()) notice(item.blocked)
        }
    }

    private fun stop(item: Listing, delete: Boolean) {
        prompts.remove(item.id)
        if (permissionFor == item.id) permissionFor = null
        loadJob?.cancel()
        if (queue.active == item.id) {
            stopping = if (delete) Phase.IDLE else Phase.PAUSED
            item.phase = Phase.STOPPING
            changed()
            download?.cancel()
        } else {
            queue.remove(item.id)
            if (delete) discard(item)
            item.phase = if (delete) Phase.IDLE else Phase.PAUSED
            changed()
        }
    }

    internal fun leavePage() {
        prompts.clear()
        permissionFor = null
        installerOpen = false
    }

    internal fun windowReturned() {
        if (installerOpen) {
            installerOpen = false
            val id = permissionFor
            permissionFor = null
            if (id != null) {
                if (!activity.packageManager.canRequestPackageInstalls()) {
                    prompts.clear()
                    return
                }
                // Continue the requested installation before later downloads.
                val later = prompts.toList()
                prompts.clear()
                prompts.add(id)
                prompts.addAll(later)
            }
        }
        nextInstall()
    }

    // A verified file survives cancellation. Only a new completion or an explicit press
    // adds a prompt, so reopening the page does not relaunch cancelled installers.
    private fun nextInstall(fresh: Listing? = null) {
        val panel = page ?: return
        if (installerOpen || installing != null || !panel.hasWindowFocus() || !panel.isShown ||
            activity.isFinishing || activity.isDestroyed || !scope.isActive) return
        while (prompts.isNotEmpty()) {
            val id = prompts.first()
            prompts.remove(id)
            val item = items.firstOrNull { it.id == id && it.phase == Phase.READY && it.blocked.isEmpty() }
                ?: continue
            loadJob?.cancel()
            installing = item
            scope.launch {
                try {
                    if (item !== fresh) withContext(Dispatchers.IO) { item.app.verify(activity, item.file) }
                    if (item.phase != Phase.READY || page !== panel || !panel.isShown || !panel.hasWindowFocus() ||
                        activity.isFinishing || activity.isDestroyed) return@launch
                    if (UpdatePackage.requestInstallPermission(activity)) {
                        UpdatePackage.install(activity, item.file)
                    } else {
                        permissionFor = id
                        notice("请允许安装，返回后继续")
                    }
                    installerOpen = true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice("无法安装，请重新检查安装包或安装权限") }
                finally {
                    installing = null
                    if (!installerOpen && prompts.isNotEmpty()) panel.post { nextInstall() }
                }
            }
            return
        }
    }

    private fun checkHost() {
        if (page == null || activity.isFinishing || activity.isDestroyed) return
        AppUpdater.checkAndPrompt(activity, scope, interactive = true, distribution = distribution)
    }

    private fun pump() {
        if (!scope.isActive || queue.active != null) return
        val id = queue.acquire() ?: run {
            val host = items.firstOrNull { it.isHost && it.phase == Phase.QUEUED } ?: return
            host.phase = Phase.IDLE
            page?.update()
            if (page?.hasWindowFocus() == true && host.blocked.isEmpty()) checkHost()
            return
        }
        val item = items.first { it.id == id }
        item.phase = Phase.ACTIVE
        changed()
        scope.launch {
            try {
                val enough = withContext(Dispatchers.IO) {
                    folder.mkdirs()
                    val length = item.file.length()
                    val size = item.app.release.size
                    if (length > 0 && length != size &&
                        (length > size || storeOffset(item) !in 1..length)) discard(item)
                    folder.usableSpace >= size - item.file.length() + 8L * 1024 * 1024
                }
                if (item.phase == Phase.STOPPING) return@launch
                if (!enough) {
                    item.phase = Phase.FAILED
                    item.error = "空间不足"
                    return@launch
                }
                if (item.file.length() != item.app.release.size) transfer(item)
                if (item.phase == Phase.STOPPING) return@launch
                item.downloadedBytes = item.app.release.size
                item.phase = Phase.CHECKING
                page?.update()
                withContext(Dispatchers.IO) { item.app.verify(activity, item.file) }
                if (item.phase != Phase.STOPPING) {
                    item.phase = Phase.READY
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (item.phase != Phase.STOPPING) {
                    val invalid = item.phase == Phase.CHECKING
                    if (invalid) discard(item)
                    item.error = if (invalid) "校验失败" else "下载中断"
                    item.phase = Phase.FAILED
                }
            } finally {
                download = null
                if (item.phase == Phase.STOPPING) {
                    if (stopping == Phase.IDLE) discard(item)
                    item.phase = stopping
                }
                queue.release(id)
                if (isActive) {
                    changed()
                    if (item.phase == Phase.READY && page != null) {
                        prompts.add(id)
                        nextInstall(item)
                    }
                    pump()
                    if (item.phase == Phase.PAUSED) refreshPausedProgress(item)
                }
            }
        }
    }

    // Cancellation can notify the UI before the final block is flushed. Let the
    // queue proceed, then display the same checkpoint a subsequent resume uses.
    private suspend fun refreshPausedProgress(item: Listing) {
        repeat(5) { attempt ->
            if (attempt > 0) delay(125)
            if (item.phase != Phase.PAUSED || item !in items) return
            val (offset, length) = withContext(Dispatchers.IO) {
                runCatching { storeOffset(item) }.getOrNull() to item.file.length()
            }
            if (item.phase != Phase.PAUSED || item !in items) return
            if (offset != null && offset in 0..length && (offset == length || attempt == 4)) {
                item.downloadedBytes = offset
                page?.progress(item)
                return
            }
        }
    }

    private suspend fun transfer(item: Listing) = suspendCancellableCoroutine<Unit> { cont ->
        val running = task(item)
        download = running
        cont.invokeOnCancellation { running.cancel() }
        running.enqueue(object : DownloadListener2() {
            override fun taskStart(task: DownloadTask) = Unit
            override fun fetchProgress(task: DownloadTask, blockIndex: Int, increaseBytes: Long) {
                if (!cont.isActive || item.phase != Phase.ACTIVE) return
                val done = task.info?.totalOffset ?: return
                if (done > item.app.release.size) { task.cancel(); return }
                item.downloadedBytes = done
                page?.progress(item)
            }
            override fun taskEnd(task: DownloadTask, cause: EndCause, realCause: Exception?) {
                if (!cont.isActive) return
                if (cause == EndCause.COMPLETED || item.phase == Phase.STOPPING)
                    cont.resumeWith(Result.success(Unit))
                else cont.resumeWith(Result.failure(realCause ?: java.io.IOException("下载失败")))
            }
        })
    }

    fun close() {
        page?.detach()
        scope.cancel()
    }
}
