package com.nexalink.app.security

import java.net.URI
import java.util.Base64

internal enum class InviteMode(val id: Int, val label: String) {
    CHECK(1, "Connection check"),
    CHAT(2, "Encrypted chat"),
    SEND_FILE(3, "Send a file to Windows"),
    RECEIVE_FILE(4, "Receive a file from Windows"),
    LOCATION(5, "Share approximate location once"),
    VIEW(6, "View Windows screen"),
    CONTROL(7, "Control Windows")
}

/** The Windows key is a session pin from the invite. It is never saved as a trusted device. */
internal data class QuickInvite(
    val mode: InviteMode,
    val server: String,
    val room: String,
    val peer: TrustedPeerStore.Peer
) {
    companion object {
        fun parse(raw: String): QuickInvite {
            require(raw.length <= 1800)
            val fields = raw.trim().split(':')
            require(fields.size == 7 && fields.take(3) == listOf("nexalink", "invite", "1"))
            val mode = InviteMode.entries.single { it.id.toString() == fields[3] }
            val url = Base64.getUrlDecoder().decode(fields[4])
                .decodeToString(throwOnInvalidSequence = true)
            val uri = URI(url)
            require(url.length <= 512 && uri.scheme == "https" && uri.host != null &&
                uri.userInfo == null && uri.query == null && uri.fragment == null)
            val room = fields[5]
            val tokens = room.split('.')
            require(tokens.size == 2 && tokens.all { token ->
                token.length == 43 && Base64.getUrlDecoder().decode(token).let { key ->
                    key.size == 32 && Base64.getUrlEncoder().withoutPadding().encodeToString(key) == token
                }
            })
            val key = PairingInvitation.parse("nexalink:pair:1:V2luZG93cw:${fields[6]}")
            val peer = TrustedPeerStore.Peer(key.fingerprint(), key.deviceName, key.encodedPublicKey, 0L)
            return QuickInvite(mode, url, room, peer)
        }
    }
}
