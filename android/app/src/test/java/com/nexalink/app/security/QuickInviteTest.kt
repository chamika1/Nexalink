package com.nexalink.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class QuickInviteTest {
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val key = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair().public.encoded
    private val room = encoder.encodeToString(ByteArray(32)) + "." +
        encoder.encodeToString(ByteArray(32) { 1 })
    private fun invite(url: String, mode: Int = 1) =
        "nexalink:invite:1:$mode:${encoder.encodeToString(url.toByteArray())}:$room:${encoder.encodeToString(key)}"

    @Test
    fun parsesOneSessionPinAndMode() {
        val code = QuickInvite.parse(invite("https://example.org/relay", 7))
        assertEquals(InviteMode.CONTROL, code.mode)
        assertEquals("https://example.org/relay", code.server)
        assertEquals(room, code.room)
        assertEquals(encoder.encodeToString(key), code.peer.publicKey)
    }

    @Test
    fun rejectsPlaintextAndUrlsWithCredentials() {
        assertThrows(IllegalArgumentException::class.java) { QuickInvite.parse(invite("http://example.org")) }
        assertThrows(IllegalArgumentException::class.java) { QuickInvite.parse(invite("https://user@example.org")) }
    }
}
