package com.wfsdiy.wfs_control_2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * The one place a datagram leaves the tablet from (sendOscPacketTo), against a
 * socket on this machine: what is handed over is what arrives, whole, one
 * datagram per call.
 */
class OscPacketSenderTest {

    private fun receive(socket: DatagramSocket): ByteArray {
        val buffer = ByteArray(2048)
        val packet = DatagramPacket(buffer, buffer.size)
        socket.receive(packet)
        return packet.data.copyOf(packet.length)
    }

    @Test
    fun aPacketArrivesAsItWasHandedOver() {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 2000

            val pong = getPaddedBytes("/remote/pong") + getPaddedBytes(",ii") +
                    7.toBytesBigEndian() + REMOTE_PROTOCOL_VERSION.toBytesBigEndian()
            sendOscPacketTo(pong, "127.0.0.1", listener.localPort)

            assertArrayEquals(pong, receive(listener))
        }
    }

    @Test
    fun eachCallIsOneDatagram() {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 2000

            val first = getPaddedBytes("/remoteInput/positionX") + getPaddedBytes(",if") +
                    3.toBytesBigEndian() + 1.5f.toBytesBigEndian()
            val second = getPaddedBytes("/arrayAdjust/mute") + getPaddedBytes(",ii") +
                    2.toBytesBigEndian() + 1.toBytesBigEndian()
            sendOscPacketTo(first, "127.0.0.1", listener.localPort)
            sendOscPacketTo(second, "127.0.0.1", listener.localPort)

            assertArrayEquals(first, receive(listener))
            assertArrayEquals(second, receive(listener))
        }
    }

    @Test
    fun aPacketKeepsItsFourByteAlignment() {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 2000

            val disconnect = getPaddedBytes("/remote/disconnect") + getPaddedBytes(",")
            sendOscPacketTo(disconnect, "127.0.0.1", listener.localPort)

            val got = receive(listener)
            assertEquals(0, got.size % 4)
            assertArrayEquals(disconnect, got)
        }
    }
}
