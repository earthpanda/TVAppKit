package com.example.appupdater

/** Main-thread FIFO. A cancelled worker keeps its slot until its terminal callback. */
internal class TransferQueue {
    private val pending = linkedSetOf<String>()
    var active: String? = null
        private set
    val waiting: List<String> get() = pending.toList()
    fun offer(id: String) {
        if (active != id) pending.add(id)
    }
    fun remove(id: String) = pending.remove(id)
    fun acquire(): String? {
        if (active != null) return null
        val id = pending.firstOrNull() ?: return null
        pending.remove(id)
        active = id
        return id
    }
    fun release(id: String) {
        check(active == id)
        active = null
    }
}
