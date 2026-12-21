package app.klipino.core

/** Single-writer, bounded tracking for diagnostics; late test clips must not evict real history. */
class ProbeTracker {
    companion object {
        /** Starts every self-test copy. The app writes it and its recorder checks it; both come from this one build. */
        const val NONCE_PREFIX = "Klipino self-test "
    }
    enum class Match { NOT_TEST, CURRENT, IGNORE }
    private val remembered = LinkedHashSet<String>()
    private var current: String? = null
    private var started = 0L
    private var result = "NOT_RUN"
    /** The test copy has arrived and its storage check is under way. With a large history that check takes seconds. */
    private var arrived = false
    fun arm(nonce: String, now: Long) {
        if(!nonce.startsWith(NONCE_PREFIX) || nonce.length !in 30..120)throw StoreException("INVALID_TEST_NONCE")
        remembered.remove(nonce);remembered.add(nonce)
        while(remembered.size>8)remembered.remove(remembered.first())
        current=nonce;started=now;result="WAITING";arrived=false
    }
    fun match(text: String?, now: Long): Match {
        status(now)
        if(text==null || text !in remembered)return Match.NOT_TEST
        return if(text==current && result=="WAITING") { arrived=true;Match.CURRENT } else Match.IGNORE
    }
    fun complete(success: Boolean) { if(result=="WAITING")result=if(success) "PASS" else "STORAGE_FAILED" }
    fun status(now: Long): String {
        if(result=="WAITING" && !arrived && now-started>=10_000)result="NO_CALLBACK_RECEIVED"
        return result
    }
}
