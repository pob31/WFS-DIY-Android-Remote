package com.wfsdiy.wfs_control_2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * /remote/pair, and which of two processors the tablet shows (wire W3 of the WFS-DIY
 * repository's Documentation/redundancy-plan.md).
 */
class PairProtocolTest {

    private val main = "10.0.0.1"
    private val backup = "10.0.0.2"
    private val timeout = 6000L

    private fun selector() = ProcessorSelector(timeout).also { it.setAddresses(main, backup) }

    private fun leading() = PairStatus("main", "leading", true, 1, "")
    private fun following() = PairStatus("backup", "following", true, 1, "")

    // ---- the message

    /** The bytes WFS-DIY writes for ("backup", "following", 1, -1, ""): juce::OSCMessage, big endian. */
    private val desktopBytes = byteArrayOf(
        0x2f, 0x72, 0x65, 0x6d, 0x6f, 0x74, 0x65, 0x2f, 0x70, 0x61, 0x69, 0x72, 0, 0, 0, 0,      // "/remote/pair"
        0x2c, 0x73, 0x73, 0x69, 0x69, 0x73, 0, 0,                                                    // ",ssiis"
        0x62, 0x61, 0x63, 0x6b, 0x75, 0x70, 0, 0,                                                    // "backup"
        0x66, 0x6f, 0x6c, 0x6c, 0x6f, 0x77, 0x69, 0x6e, 0x67, 0, 0, 0,                            // "following"
        0, 0, 0, 1,                                                                                  // linked
        0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),                                  // in step: not known
        0, 0, 0, 0                                                                                   // no alarm
    )

    @Test
    fun theDesktopsBytesDecode() {
        assertEquals(PairStatus("backup", "following", true, -1, ""), PairProtocol.decode(desktopBytes))
        assertArrayEquals(desktopBytes, PairProtocol.encode(PairStatus("backup", "following", true, -1, "")))
    }

    /**
     * One /remote/pair as WFS-DIY sent it (captured from the processor, as a backup that
     * waits for its main, on 2026-12-29): the tablet reads what the processor writes.
     */
    @Test
    fun aDatagramCapturedFromTheProcessorDecodes() {
        val hex = "2f72656d6f74652f70616972000000002c737369697300006261636b7570000077616974696e670000000000ffffffff" +
            "57616974696e6720666f7220746865206d61696e2e205468697320636f6d70757465722073656e6473206e6f7468696e672e0000"
        val captured = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val status = PairStatus("backup", "waiting", false, -1, "Waiting for the main. This computer sends nothing.")
        assertEquals(status, PairProtocol.decode(captured))
        assertArrayEquals(captured, PairProtocol.encode(status))
        assertEquals("/remote/pair", PairProtocol.addressOf(captured))
    }

    @Test
    fun aStatusGoesThereAndBack() {
        val status = PairStatus("main", "alone", false, -1, "The other computer is lost. This one is sending.")
        assertEquals(status, PairProtocol.decode(PairProtocol.encode(status)))
        assertTrue(status.sending)
        assertFalse(following().sending)
        assertFalse(PairStatus("backup", "waiting", false, -1, "x").sending)
        assertTrue(PairStatus("main", "bothSending", true, -1, "x").sending)
    }

    @Test
    fun whatDoesNotReadIsNoStatus() {
        assertNull(PairProtocol.decode(ByteArray(0)))
        assertNull(PairProtocol.decode(desktopBytes.copyOf(desktopBytes.size - 5)))
        assertNull(PairProtocol.decode(getPaddedBytes("/remote/ping") + getPaddedBytes(",ii") + ByteArray(8)))
        assertNull(PairProtocol.decode(PairProtocol.encode(PairStatus("chief", "leading", true, 1, ""))))
        assertNull(PairProtocol.decode(PairProtocol.encode(PairStatus("main", "dancing", true, 1, ""))))
        val otherTags = getPaddedBytes("/remote/pair") + getPaddedBytes(",ssii") + getPaddedBytes("main") +
            getPaddedBytes("leading") + ByteArray(8)
        assertNull(PairProtocol.decode(otherTags))
    }

    @Test
    fun theAddressOfADatagram() {
        assertEquals("/remote/pair", PairProtocol.addressOf(desktopBytes))
        assertEquals("#bundle", PairProtocol.addressOf(getPaddedBytes("#bundle") + ByteArray(8) + ByteArray(4)))
        assertNull(PairProtocol.addressOf(byteArrayOf(1, 2, 3, 4, 5)))
        assertNull(PairProtocol.addressOf(ByteArray(2)))
        assertTrue(PairProtocol.isHandshake("/remote/heartbeat"))
        assertFalse(PairProtocol.isHandshake("/remote/dumpBegin"))
    }

    @Test
    fun theHandshakeOfTheOneNotShownIsAnswered() {
        val ping = getPaddedBytes("/remote/ping") + getPaddedBytes(",ii") + 41.toBytesBigEndian() + 4.toBytesBigEndian()
        assertArrayEquals(
            getPaddedBytes("/remote/pong") + getPaddedBytes(",ii") + 41.toBytesBigEndian() +
                REMOTE_PROTOCOL_VERSION.toBytesBigEndian(),
            PairProtocol.standbyAnswer(ping))
        val heartbeat = getPaddedBytes("/remote/heartbeat") + getPaddedBytes(",i") + 42.toBytesBigEndian()
        assertArrayEquals(
            getPaddedBytes("/remote/heartbeatAck") + getPaddedBytes(",i") + 42.toBytesBigEndian(),
            PairProtocol.standbyAnswer(heartbeat))
        assertNull(PairProtocol.standbyAnswer(desktopBytes))
        assertNull(PairProtocol.standbyAnswer(PairProtocol.disconnectBytes()))
        assertNull(PairProtocol.standbyAnswer(getPaddedBytes("/remote/ping") + getPaddedBytes(",i")))
    }

    @Test
    fun aCommandOfThePairHasNoArgument() {
        assertArrayEquals(getPaddedBytes("/wfs/pair/takeOver") + getPaddedBytes(","), PairProtocol.commandBytes("takeOver"))
        assertEquals(0, PairProtocol.commandBytes("handOver").size % 4)
    }

    @Test
    fun theCommandsThatFit() {
        // A pair at rest: the backup can be told to take over, nothing else
        assertEquals(listOf(PairCommand(Processor.BACKUP, "takeOver")),
            fittingPairCommands(leading(), true, following(), true))
        // The one that follows says the shows differ: Realign, on the one that leads
        assertEquals(listOf(PairCommand(Processor.BACKUP, "takeOver"), PairCommand(Processor.MAIN, "realign")),
            fittingPairCommands(leading().copy(inStep = 0), true, following().copy(inStep = 0), true))
        // Two mains: each can be kept
        val both = PairStatus("main", "bothSending", true, -1, "Two mains!")
        assertEquals(listOf(PairCommand(Processor.MAIN, "keep"), PairCommand(Processor.BACKUP, "keep")),
            fittingPairCommands(both, true, both.copy(role = "backup"), true))
        // A backup that waits for a main that is not there
        assertEquals(listOf(PairCommand(Processor.BACKUP, "takeOver")),
            fittingPairCommands(null, false, PairStatus("backup", "waiting", false, -1, "x"), true))
        // The backup took over, the main is gone: nothing to do
        assertEquals(emptyList<PairCommand>(),
            fittingPairCommands(leading(), false, PairStatus("backup", "alone", false, -1, "x"), true))
        // Processors that say nothing of a pair
        assertEquals(emptyList<PairCommand>(), fittingPairCommands(null, true, null, true))
    }

    @Test
    fun aProcessorIsCalledWhatItSaysItIs() {
        assertEquals("main" to "backup", rolesBySlot("main", "backup"))
        assertEquals("backup" to "main", rolesBySlot("backup", "main"))     // the two addresses typed the wrong way round
        assertEquals("backup" to "main", rolesBySlot("backup", null))
        assertEquals("main" to "backup", rolesBySlot(null, "backup"))
        assertEquals("main" to "backup", rolesBySlot(null, null))
        assertEquals("main" to "backup", rolesBySlot("main", "main"))       // both set the same: by their place
    }

    // ---- with no backup address: nothing changes

    @Test
    fun withOneProcessorEverythingIsRead() {
        val one = ProcessorSelector(timeout).also { it.setAddresses(main, "") }
        assertFalse(one.paired)
        assertEquals(Inbound.READ, one.classify("192.168.5.5", "/remoteInput/positionX", 0))
        assertEquals(Inbound.READ, one.classify(main, "/remote/pair", 0))
        assertNull(one.evaluate(10))
        assertEquals(Processor.MAIN, one.shown)

        val same = ProcessorSelector(timeout).also { it.setAddresses(main, " $main ") }
        assertFalse("a backup address that is the main's own is none", same.paired)
    }

    // ---- with two

    @Test
    fun ofTheOneNotShownOnlyTheHandshakeIsRead() {
        val s = selector()
        assertEquals(Inbound.READ, s.classify(main, "/remote/ping", 0))
        assertEquals(Inbound.READ, s.classify(main, "/remoteInput/positionX", 0))
        assertEquals(Inbound.READ, s.classify(main, "#bundle", 0))
        assertEquals(Inbound.STANDBY, s.classify(backup, "/remote/ping", 0))
        assertEquals(Inbound.STANDBY, s.classify(backup, "/remote/heartbeat", 0))
        assertEquals(Inbound.STANDBY, s.classify(backup, "/remote/disconnect", 0))
        assertEquals(Inbound.DROP, s.classify(backup, "/remoteInput/positionX", 0))
        assertEquals(Inbound.DROP, s.classify(backup, "/remote/dumpBegin", 0))
        assertEquals(Inbound.DROP, s.classify(backup, "#bundle", 0))
        // /remote/pair is read here, never by the parser, whoever says it
        assertEquals(Inbound.STANDBY, s.classify(main, "/remote/pair", 0))
        assertEquals(Inbound.STANDBY, s.classify(backup, "/remote/pair", 0))
    }

    @Test
    fun aStrangerIsNotReadButForFindDevice() {
        val s = selector()
        assertEquals(Inbound.DROP, s.classify("10.0.0.99", "/remoteInput/positionX", 0))
        assertEquals(Inbound.DROP, s.classify("10.0.0.99", "/remote/ping", 0))
        assertEquals(Inbound.READ, s.classify("10.0.0.99", "/findDevice", 0))
        assertEquals(Inbound.DROP, s.classify(main, null, 0))
        // Find Device from the processor that is not shown is read too
        assertEquals(Inbound.READ, s.classify(backup, "/findDevice", 0))
    }

    @Test
    fun anAddressTypedWithLeadingZerosIsTheSameAddress() {
        assertEquals("192.168.1.10", canonicalIpv4(" 192.168.001.010 "))
        assertEquals("10.0.0.1", canonicalIpv4("10.0.0.1"))
        assertEquals("not.an.ip.address", canonicalIpv4("not.an.ip.address"))
        assertEquals("1.2.3", canonicalIpv4("1.2.3"))

        val s = ProcessorSelector(timeout).also { it.setAddresses("010.000.000.001", "10.0.0.002") }
        assertTrue(s.paired)
        assertEquals(Processor.MAIN, s.processorOf("10.0.0.1"))
        assertEquals(Processor.BACKUP, s.processorOf("10.0.0.2"))
        val same = ProcessorSelector(timeout).also { it.setAddresses("10.0.0.1", "010.0.0.1") }
        assertFalse("the main's own address, written another way, is no backup", same.paired)
    }

    @Test
    fun aLostHeartbeatDoesNotMakeAProcessorThatStillTalksLookGone() {
        // The link between the two is cut: both are alone, both reach the tablet.
        // The main's heartbeat and its /remote/pair are lost once; its other
        // messages (the channel list, the map's revision) still arrive.
        val s = selector()
        var t = 0L
        while (t <= 30000L) {
            val lostThisTime = t == 10000L
            if (!lostThisTime) s.onPair(Processor.MAIN, PairStatus("main", "alone", false, -1, "x"), t)
            s.classify(main, "/remote/channelList", t + 300)
            s.classify(main, "/remote/map/rev", t + 1300)
            s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, "x"), t + 700)
            assertNull("at ${t + 900}", s.evaluate(t + 900))
            assertNull("at ${t + 1900}", s.evaluate(t + 1900))
            t += 2000
        }
        assertEquals(Processor.MAIN, s.shown)
    }

    @Test
    fun aMainStartedAgainDoesNotTakeTheTabletFromTheBackupThatSends() {
        val s = selector()
        // The backup carries the show and is shown
        s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, "x"), 0)
        s.onGone(Processor.MAIN)
        assertEquals(Processor.BACKUP, s.evaluate(10))
        // The main is launched again: alone for a moment, then it follows
        var t = 2000L
        s.onPair(Processor.MAIN, PairStatus("main", "alone", false, -1, ""), t)
        s.classify(backup, "/remote/heartbeat", t + 100)
        assertNull(s.evaluate(t + 200))
        s.onPair(Processor.MAIN, PairStatus("main", "following", true, -1, ""), t + 900)
        s.onPair(Processor.BACKUP, PairStatus("backup", "leading", true, -1, ""), t + 950)
        assertNull(s.evaluate(t + 1000))
        assertEquals(Processor.BACKUP, s.shown)
    }

    @Test
    fun theMainLeadsAndIsShown() {
        val s = selector()
        s.classify(main, "/remote/ping", 0); s.onPair(Processor.MAIN, leading(), 0)
        s.classify(backup, "/remote/ping", 5); s.onPair(Processor.BACKUP, following(), 5)
        assertNull(s.evaluate(10))
        assertEquals(Processor.MAIN, s.shown)
    }

    @Test
    fun theBackupTakesOverAndIsShown() {
        val s = selector()
        s.onPair(Processor.MAIN, leading(), 0)
        s.onPair(Processor.BACKUP, following(), 0)
        assertNull(s.evaluate(100))

        // The main dies: the backup says it is alone. The main was heard a moment ago
        // and its last word was "leading": two that send, the one shown stays...
        s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, "The other computer is lost."), 1200)
        assertNull(s.evaluate(1300))
        // ...until the main is no longer heard
        s.classify(backup, "/remote/heartbeat", 6500)
        assertEquals(Processor.BACKUP, s.evaluate(6500))
        assertEquals(Processor.BACKUP, s.shown)
        assertEquals(Inbound.READ, s.classify(backup, "/remote/dumpBegin", 6600))
        assertEquals(Inbound.DROP, s.classify(main, "/remote/dumpBegin", 6600))
        assertNull(s.evaluate(6700))
    }

    @Test
    fun aMainThatDiedIsReplacedWithinAHeartbeatOrSo() {
        val s = selector()
        s.onPair(Processor.MAIN, leading(), 0)
        s.onPair(Processor.BACKUP, following(), 0)
        s.classify(main, "/remote/heartbeat", 2000)
        // The main dies right after that heartbeat; the backup takes over a second later
        s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, "The other computer is lost."), 3100)
        assertNull("the main was heard a second ago", s.evaluate(3100))
        s.classify(backup, "/remote/heartbeat", 4000)
        assertNull(s.evaluate(4400))
        assertEquals(Processor.BACKUP, s.evaluate(4600))
    }

    @Test
    fun twoThatCannotSeeEachOtherAndAreBothThereKeepTheOneShown() {
        val s = selector()
        var t = 0L
        while (t <= 20000L) {
            s.onPair(Processor.MAIN, PairStatus("main", "alone", false, -1, "The other computer is lost."), t)
            s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, "The other computer is lost."), t + 700)
            assertNull(s.evaluate(t + 900))
            assertNull(s.evaluate(t + 1900))
            t += 2000
        }
        assertEquals(Processor.MAIN, s.shown)
    }

    @Test
    fun aHandOverIsFollowedAtOnce() {
        val s = selector()
        s.onPair(Processor.MAIN, leading(), 0)
        s.onPair(Processor.BACKUP, following(), 0)
        assertNull(s.evaluate(10))
        // Hand over: the main says it follows, the backup that it leads
        s.onPair(Processor.MAIN, PairStatus("main", "following", true, 1, ""), 500)
        assertNull("the backup has not said yet that it leads", s.evaluate(501))
        s.onPair(Processor.BACKUP, PairStatus("backup", "leading", true, 1, ""), 510)
        assertEquals(Processor.BACKUP, s.evaluate(511))
        // And back
        s.onPair(Processor.BACKUP, following(), 900)
        s.onPair(Processor.MAIN, leading(), 905)
        assertEquals(Processor.MAIN, s.evaluate(906))
    }

    @Test
    fun twoMainsKeepTheOneShown() {
        val s = selector()
        s.onPair(Processor.MAIN, PairStatus("main", "bothSending", true, -1, "Two mains!"), 0)
        s.onPair(Processor.BACKUP, PairStatus("backup", "bothSending", true, -1, "Two mains!"), 0)
        assertNull(s.evaluate(10))
        assertEquals(Processor.MAIN, s.shown)
    }

    @Test
    fun noneThatSendsKeepsTheOneShown() {
        val s = selector()
        s.onPair(Processor.BACKUP, PairStatus("backup", "waiting", false, -1, "Waiting for the main."), 0)
        assertNull(s.evaluate(10))
        assertEquals(Processor.MAIN, s.shown)
        // The main appears and follows nothing yet: still it
        assertNull(s.evaluate(3000))
    }

    @Test
    fun aBackupOfAPairIsNotTakenForOneThatSendsBeforeItHasSaidWhatItIs() {
        val s = selector()
        // The backup's first ping arrives before its /remote/pair, and the main is not there
        s.classify(backup, "/remote/ping", 0)
        assertNull(s.evaluate(1))
        s.onPair(Processor.BACKUP, following(), 2)
        assertNull(s.evaluate(5000))
        assertEquals(Processor.MAIN, s.shown)
    }

    @Test
    fun aProcessorWithNoRoleSendsOnceItHasSaidNothingOfAPairForAWhile() {
        val s = selector()
        // Only the second address answers, and it never says /remote/pair: a plain processor
        s.classify(backup, "/remote/ping", 0)
        assertNull(s.evaluate(1000))
        s.classify(backup, "/remote/heartbeat", 1600)
        assertEquals(Processor.BACKUP, s.evaluate(1600))
    }

    @Test
    fun aStatusThatIsNoLongerSaidIsForgotten() {
        val s = selector()
        s.onPair(Processor.MAIN, PairStatus("main", "following", true, 1, ""), 0)
        assertFalse(s.link(Processor.MAIN).sends(100, timeout))
        // Its role is taken away: heartbeats go on, /remote/pair stops
        var t = 1000L
        while (t <= 10000L) { s.classify(main, "/remote/heartbeat", t); t += 1000 }
        assertNull(s.link(Processor.MAIN).status)
        assertTrue(s.link(Processor.MAIN).sends(10000, timeout))
    }

    @Test
    fun aProcessorThatLeavesIsNoLongerHeard() {
        val s = selector()
        s.onPair(Processor.MAIN, leading(), 0)
        s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, ""), 0)
        s.onGone(Processor.MAIN)
        assertEquals(Processor.BACKUP, s.evaluate(10))
    }

    @Test
    fun newAddressesStartAfresh() {
        val s = selector()
        s.onPair(Processor.BACKUP, PairStatus("backup", "alone", false, -1, ""), 0)
        s.onGone(Processor.MAIN)
        assertEquals(Processor.BACKUP, s.evaluate(2000))
        s.setAddresses(main, "10.0.0.3")
        assertEquals(Processor.MAIN, s.shown)
        assertFalse(s.link(Processor.BACKUP).heard(2001, timeout))
        assertEquals(Inbound.DROP, s.classify(backup, "/remote/ping", 2001))
    }
}
