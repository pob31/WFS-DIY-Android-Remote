package com.wfsdiy.wfs_control_2

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Two processors: a main one and a backup (wire W3 of Documentation/redundancy-plan.md
 * in the WFS-DIY repository).
 *
 * The tablet sends everything to both. Each processor of a pair says what it is with
 * /remote/pair after every ping and heartbeat and when it changes; only one of the two
 * sends its state (a dump, echoes, the visualisation), the other keeps the handshake
 * and nothing else. The tablet SHOWS the one that sends, and of the other it reads
 * only the handshake and /remote/pair.
 *
 * Everything here is pure JVM, with the clock passed in, so that the tests run what the
 * app runs.
 */
enum class Processor { MAIN, BACKUP }

fun Processor.other(): Processor = if (this == Processor.MAIN) Processor.BACKUP else Processor.MAIN

/** One /remote/pair ",ssiis": role, state, linked, in step (1, 0, -1 not known), alarm. */
data class PairStatus(
    val role: String,
    val state: String,
    val linked: Boolean,
    val inStep: Int,
    val alarm: String
) {
    /** The processor that says this is the one to listen to. */
    val sending: Boolean get() = state == "alone" || state == "leading" || state == "bothSending"
}

/**
 * An IPv4 address as the system writes one: "192.168.001.010" is "192.168.1.10". What
 * arrives carries its sender in that form, and an address typed with leading zeros
 * would otherwise be a stranger's. Anything that is not four numbers is returned as it is.
 */
fun canonicalIpv4(text: String): String {
    val parts = text.trim().split(".")
    if (parts.size != 4) return text.trim()
    val numbers = parts.map { it.toIntOrNull() ?: return text.trim() }
    if (numbers.any { it !in 0..255 }) return text.trim()
    return numbers.joinToString(".")
}

object PairProtocol {
    const val PAIR_ADDRESS = "/remote/pair"

    private val roles = setOf("main", "backup")
    private val states = setOf("alone", "leading", "following", "waiting", "bothSending")

    /** What a processor that holds still says to a tablet, and nothing else of it is read. */
    private val handshake = setOf("/remote/ping", "/remote/heartbeat", "/remote/disconnect", PAIR_ADDRESS)

    fun isHandshake(address: String): Boolean = address in handshake

    /**
     * The address of a datagram: its own, or "#bundle" for a bundle. Null when it does
     * not read as OSC.
     */
    fun addressOf(data: ByteArray): String? {
        if (data.size < 4) return null
        if (data[0] == '#'.code.toByte()) return if (isBundle(data)) "#bundle" else null
        if (data[0] != '/'.code.toByte()) return null
        var end = 0
        while (end < data.size && data[end] != 0.toByte()) end++
        if (end == data.size || end > 256) return null
        return String(data, 0, end, Charsets.US_ASCII)
    }

    private fun isBundle(data: ByteArray): Boolean {
        val head = "#bundle"
        if (data.size < 16) return false
        for (i in head.indices) if (data[i] != head[i].code.toByte()) return false
        return data[7] == 0.toByte()
    }

    /** Decodes a /remote/pair datagram. Null for anything else, or one that does not read. */
    fun decode(data: ByteArray): PairStatus? {
        try {
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            if (readString(buffer) != PAIR_ADDRESS) return null
            if (readString(buffer) != ",ssiis") return null
            val role = readString(buffer) ?: return null
            val state = readString(buffer) ?: return null
            if (buffer.remaining() < 8) return null
            val linked = buffer.int
            val inStep = buffer.int
            val alarm = readString(buffer) ?: return null
            if (role !in roles || state !in states) return null
            return PairStatus(role, state, linked != 0, inStep.coerceIn(-1, 1), alarm.take(300))
        } catch (e: Exception) {
            return null
        }
    }

    private fun readString(buffer: ByteBuffer): String? {
        val start = buffer.position()
        var end = start
        val limit = buffer.limit()
        while (end < limit && buffer.get(end) != 0.toByte()) end++
        if (end == limit || end - start > 1024) return null
        val bytes = ByteArray(end - start)
        buffer.get(bytes)
        val next = (end + 4) and -4      // past the terminator, to the next multiple of four
        if (next > limit) return null
        buffer.position(next)
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * The answer to the handshake of the processor that is not shown: a /remote/pong
     * for its ping, a /remote/heartbeatAck for its heartbeat, each with the sequence
     * number it sent. Null for anything else. So the path to it is proven before it
     * is needed.
     */
    fun standbyAnswer(data: ByteArray): ByteArray? {
        try {
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            val address = readString(buffer) ?: return null
            val tags = readString(buffer) ?: return null
            if (buffer.remaining() < 4) return null
            val sequence = buffer.int
            return when {
                address == "/remote/ping" && (tags == ",i" || tags == ",ii") ->
                    getPaddedBytes("/remote/pong") + getPaddedBytes(",ii") +
                        sequence.toBytesBigEndian() + REMOTE_PROTOCOL_VERSION.toBytesBigEndian()
                address == "/remote/heartbeat" && tags == ",i" ->
                    getPaddedBytes("/remote/heartbeatAck") + getPaddedBytes(",i") + sequence.toBytesBigEndian()
                else -> null
            }
        } catch (e: Exception) {
            return null
        }
    }

    /** /remote/disconnect: the processor forgets this tablet, pings it again and sends it its whole state. */
    fun disconnectBytes(): ByteArray = getPaddedBytes("/remote/disconnect") + getPaddedBytes(",")

    /** A command of the pair for ONE processor: /wfs/pair/takeOver, handOver, keep or realign, no argument. */
    fun commandBytes(command: String): ByteArray = getPaddedBytes("/wfs/pair/$command") + getPaddedBytes(",")

    /** The bytes of a /remote/pair, as the processor writes them: for the tests. */
    fun encode(status: PairStatus): ByteArray =
        getPaddedBytes(PAIR_ADDRESS) + getPaddedBytes(",ssiis") +
            getPaddedBytes(status.role) + getPaddedBytes(status.state) +
            (if (status.linked) 1 else 0).toBytesBigEndian() + status.inStep.toBytesBigEndian() +
            getPaddedBytes(status.alarm)
}

/**
 * What to call the processor at each of the two addresses: what it says it is ("main",
 * "backup"), so that two addresses typed the wrong way round still read true. One that
 * says nothing is the other one's opposite; two that say the same, or nothing, are
 * called by their place in the settings.
 */
fun rolesBySlot(mainSays: String?, backupSays: String?): Pair<String, String> {
    fun opposite(role: String) = if (role == "main") "backup" else "main"
    return when {
        mainSays != null && backupSays != null && mainSays != backupSays -> mainSays to backupSays
        mainSays != null && backupSays == null -> mainSays to opposite(mainSays)
        mainSays == null && backupSays != null -> opposite(backupSays) to backupSays
        else -> "main" to "backup"
    }
}

/** A command of the pair offered on the tablet, for one of the two processors. */
data class PairCommand(val processor: Processor, val command: String)

/**
 * The commands that fit what the two processors say, at most one for each and one
 * Realign: Take over for one that holds (it follows, or waits for its main), Make this
 * the main for each of two that both send, and Realign, for the one that leads, when
 * the one that follows it says the two shows differ. Nothing for a processor that is
 * not heard or says nothing of a pair.
 */
fun fittingPairCommands(
    main: PairStatus?, mainHeard: Boolean,
    backup: PairStatus?, backupHeard: Boolean
): List<PairCommand> {
    val said = listOf(Processor.MAIN to (if (mainHeard) main else null), Processor.BACKUP to (if (backupHeard) backup else null))
    val out = mutableListOf<PairCommand>()

    for ((processor, status) in said) {
        when (status?.state) {
            "bothSending" -> out.add(PairCommand(processor, "keep"))
            "following", "waiting" -> out.add(PairCommand(processor, "takeOver"))
        }
    }

    val differs = said.any { (_, status) -> status != null && status.linked && status.inStep == 0 }
    val leader = said.firstOrNull { (_, status) -> status?.state == "leading" && status.linked }?.first
    if (differs && leader != null) out.add(PairCommand(leader, "realign"))
    return out
}

/** What to do with a datagram that arrived. */
enum class Inbound {
    /** From the processor that is shown: read as before. */
    READ,
    /** The handshake of the processor that is not shown: answered, and nothing shown of it. */
    STANDBY,
    /** Not read at all. */
    DROP
}

/**
 * Which of the two processors is shown, and what is read of each.
 *
 * With no backup address there is one processor and nothing changes: everything is
 * read, whoever sent it. With one, a datagram from any other address is dropped,
 * except /findDevice.
 *
 * Not thread safe: call it from one thread (the one that processes what arrives), or
 * under a lock.
 */
class ProcessorSelector(private val timeoutMs: Long) {

    companion object {
        /** Heard for this long with no /remote/pair: a processor with no role. */
        const val SILENT_ABOUT_PAIRS_MS = 1500L
        /** A /remote/pair older than this, with the handshake going on: no longer true. */
        const val PAIR_STATUS_STALE_MS = 8000L
        /** A processor says something every 2 s: quiet for longer than this, with the other one saying it is alone, it is gone. */
        const val QUIET_WHEN_THE_OTHER_IS_ALONE_MS = 2500L
    }

    class Link {
        var heardAtMs: Long = -1
        var firstHeardAtMs: Long = -1
        var status: PairStatus? = null
        var statusAtMs: Long = -1

        fun heard(nowMs: Long, timeoutMs: Long): Boolean = heardAtMs >= 0 && nowMs - heardAtMs < timeoutMs

        /**
         * It sends: it says so. One that says nothing of a pair at all (a processor
         * with no role) sends too, once it has been heard for long enough to know
         * that it says nothing: a processor of a pair says what it is right after its
         * first ping.
         */
        fun sends(nowMs: Long, timeoutMs: Long): Boolean {
            if (!heard(nowMs, timeoutMs)) return false
            val said = status
            return said?.sending ?: (firstHeardAtMs >= 0 && nowMs - firstHeardAtMs >= SILENT_ABOUT_PAIRS_MS)
        }

        fun note(nowMs: Long, timeoutMs: Long) {
            if (!heard(nowMs, timeoutMs)) firstHeardAtMs = nowMs
            heardAtMs = nowMs
            // Heartbeats with no /remote/pair any more: its role was taken away
            if (status != null && nowMs - statusAtMs > PAIR_STATUS_STALE_MS) status = null
        }

        fun forget() {
            heardAtMs = -1
            firstHeardAtMs = -1
            status = null
            statusAtMs = -1
        }
    }

    private val links = mapOf(Processor.MAIN to Link(), Processor.BACKUP to Link())

    var mainAddress: String = ""
        private set
    var backupAddress: String = ""
        private set

    /** The one whose state the tablet shows. */
    var shown: Processor = Processor.MAIN
        private set

    val paired: Boolean get() = backupAddress.isNotEmpty()

    fun link(processor: Processor): Link = links.getValue(processor)

    fun addressOf(processor: Processor): String = if (processor == Processor.MAIN) mainAddress else backupAddress

    /** The addresses of the settings. A backup address that is blank, or the main's own, is none. */
    fun setAddresses(main: String, backup: String) {
        val mainAs = canonicalIpv4(main)
        val backupAs = canonicalIpv4(backup)
        val backupOrNone = if (backup.isBlank() || backupAs == mainAs) "" else backupAs
        if (mainAs == mainAddress && backupOrNone == backupAddress) return
        mainAddress = mainAs
        backupAddress = backupOrNone
        links.values.forEach { it.forget() }
        shown = Processor.MAIN
    }

    fun processorOf(sender: String): Processor? {
        val from = canonicalIpv4(sender)
        return when {
            from == mainAddress -> Processor.MAIN
            paired && from == backupAddress -> Processor.BACKUP
            else -> null
        }
    }

    /**
     * What to do with a datagram from [sender] whose address is [address] (see
     * PairProtocol.addressOf). The handshake and /remote/pair of either processor
     * count as hearing it, and so does anything else it sends.
     */
    fun classify(sender: String, address: String?, nowMs: Long): Inbound {
        if (!paired) return Inbound.READ
        // Find Device is this tablet's own business, whoever asks, a processor that holds included
        if (address == "/findDevice") return Inbound.READ
        val processor = processorOf(sender) ?: return Inbound.DROP
        if (address == null) return Inbound.DROP

        // Anything a processor says is hearing it, not its handshake alone: one that
        // sends says a dozen things between two heartbeats, and a heartbeat lost on
        // the way must not make it look gone
        if (address != "/remote/disconnect")
            link(processor).note(nowMs, timeoutMs)

        return when {
            address == PairProtocol.PAIR_ADDRESS -> Inbound.STANDBY     // never the parser's: read here
            processor == shown -> Inbound.READ
            PairProtocol.isHandshake(address) -> Inbound.STANDBY
            else -> Inbound.DROP
        }
    }

    fun onPair(processor: Processor, status: PairStatus, nowMs: Long) {
        val link = link(processor)
        link.note(nowMs, timeoutMs)
        link.status = status
        link.statusAtMs = nowMs
    }

    /** The processor said it leaves (/remote/disconnect), or the tablet's socket restarted. */
    fun onGone(processor: Processor) {
        link(processor).forget()
    }

    /**
     * Decides which processor is shown, now. Returns the one newly shown when it
     * changed, null when it did not.
     *
     * The one that is shown stays shown while it sends. When it no longer does (it
     * says it follows or waits, or it is no longer heard) and the other one sends, the
     * other one is shown. So is the other one when it says it is alone and the one
     * shown has gone quiet: a main that died is replaced within a heartbeat or so,
     * not after the whole timeout. Two that both send (two mains): the one already shown
     * stays, the alarm of both says so. None that sends: the one shown stays, there is
     * nothing better to show.
     */
    fun evaluate(nowMs: Long): Processor? {
        if (!paired) {
            if (shown == Processor.MAIN) return null
            shown = Processor.MAIN
            return shown
        }
        val other = shown.other()
        val shownLink = link(shown)
        val otherLink = link(other)

        if (shownLink.sends(nowMs, timeoutMs)) {
            // Both say they send. One that says it is ALONE has lost the other one: if
            // the one shown has indeed been quiet for more than a heartbeat, it is the
            // one that died, and its last word is no longer true. (Two that are both
            // alive and cannot see each other both go on being heard: the one shown stays.)
            val otherLostIt = otherLink.sends(nowMs, timeoutMs) && otherLink.status?.state == "alone"
            if (!(otherLostIt && nowMs - shownLink.heardAtMs > QUIET_WHEN_THE_OTHER_IS_ALONE_MS)) return null
        } else if (!otherLink.sends(nowMs, timeoutMs)) {
            return null
        }
        shown = other
        return shown
    }
}
