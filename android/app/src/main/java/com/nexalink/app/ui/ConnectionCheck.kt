package com.nexalink.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexalink.app.protocol.ApprovedOutboundConnection
import com.nexalink.app.security.SessionConsent
import com.nexalink.app.security.SessionCapability
import com.nexalink.app.security.WireHandshake
import com.nexalink.app.protocol.SecureFrame
import com.nexalink.app.rtc.Rendezvous
import com.nexalink.app.rtc.RtcStream
import com.nexalink.app.security.TrustedPeerStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress

@Composable
internal fun ConnectionCheck(peer: TrustedPeerStore.Peer, internet: Boolean = false, chat: Boolean = false) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    var chatReply by remember { mutableStateOf<String?>(null) }
    var signalingUrl by remember { mutableStateOf("") }
    var roomCode by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("4242") }
    var code by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        onDispose { pending?.complete(false) }
    }

    fun start(create: Boolean) {
        val approval = CompletableDeferred<Boolean>()
        pending = approval
        val addressInput = host.trim()
        val portInput = port.toIntOrNull()
        val serverUrl = signalingUrl.trim()
        val privateCode = roomCode.trim()
        val outgoing = message.trim().toByteArray()
        chatReply = null
        invite = ""
        status = "Connecting…"
        scope.launch {
            try {
                val confirmed = withContext(Dispatchers.IO) {
                    val confirm: (String) -> String? = { displayed ->
                        runBlocking {
                            withContext(Dispatchers.Main) { code = displayed }
                            if (withTimeoutOrNull(60_000) { approval.await() } == true) displayed else null
                        }
                    }
                    if (internet) {
                        val server = Rendezvous(serverUrl)
                        val room = if (create) {
                            val (newRoom, invitation) = server.create()
                            withContext(Dispatchers.Main) {
                                invite = invitation
                                status = "Share the room code with your paired peer."
                            }
                            newRoom
                        } else {
                            server.join(privateCode)
                        }
                        RtcStream(context, create).use { stream ->
                            withTimeout(180_000) { stream.negotiate(server, room) }
                            val material = WireHandshake.initiateWithKeystore(
                                stream.input, stream.output, peer, confirm
                            )
                            check(material.peerId == peer.id)
                            val consent = SessionConsent()
                            val capability = SessionCapability.CHAT
                            consent.approve(peer.id, material.sessionId, capability, 60_000,
                                SystemClock.elapsedRealtime(), approval.await())
                            fun allowed() = consent.allowed(peer.id, material.sessionId, capability,
                                SystemClock.elapsedRealtime())
                            check(allowed())
                            val payload = if (chat) CHAT_REQUEST + outgoing else REQUEST
                            SecureFrame.send(stream.output, material.outboundCipher, material.sessionId, payload)
                            if (chat) withContext(Dispatchers.Main) { status = "Waiting for a reply…" }
                            val reply = SecureFrame.receive(stream.input, material.inboundCipher, material.sessionId)
                            check(allowed())
                            val decoded = if (chat) decodeReply(reply) else null
                            val valid = if (chat) decoded != null else reply.contentEquals(REPLY)
                            if (valid) {
                                SecureFrame.send(stream.output, material.outboundCipher, material.sessionId,
                                    "nexalink-connection-received-v1".toByteArray())
                                stream.finish()
                                if (decoded != null) withContext(Dispatchers.Main) { chatReply = decoded }
                            }
                            valid
                        }
                    } else {
                        val address = InetSocketAddress(InetAddress.getByName(addressInput), requireNotNull(portInput))
                        ApprovedOutboundConnection.connectAuthenticated(
                            address, peer, SessionConsent(), confirmCode = confirm,
                            approveChat = { runBlocking { approval.await() } }, timeoutMillis = 15_000
                        ).use { connection ->
                            connection.sendChat(REQUEST)
                            connection.receiveChat().contentEquals(REPLY)
                        }
                    }
                }
                status = when {
                    !confirmed -> "Unexpected connection response."
                    chat -> "Encrypted reply received."
                    else -> "Encrypted connection check passed."
                }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                status = "Connection timed out."
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                status = if (internet) "Connection check ended. Check the room code, signaling URL and direct network route."
                    else "Connection check ended. Check the address, Windows listener, and approvals."
            } finally {
                code = null
                pending = null
                invite = ""
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (chat) "Chat with ${peer.name}" else "Check connection to ${peer.name}")
        if (chat) {
            OutlinedTextField(message, { message = it.take(4096) }, label = { Text("Message") },
                enabled = pending == null, modifier = Modifier.fillMaxWidth())
        }
        if (internet) {
            OutlinedTextField(signalingUrl, { signalingUrl = it.take(512) },
                label = { Text("HTTPS signaling URL") }, singleLine = true,
                enabled = pending == null, modifier = Modifier.fillMaxWidth())
            val ready = signalingUrl.startsWith("https://") && pending == null &&
                (!chat || (message.isNotBlank() && message.trim().toByteArray().size <= 4096))
            Button(enabled = ready, onClick = { start(true) }) { Text("Create room") }
            OutlinedTextField(roomCode, { roomCode = it.take(128) },
                label = { Text("Private room code") }, singleLine = true,
                enabled = pending == null, modifier = Modifier.fillMaxWidth())
            Button(enabled = ready && roomCode.isNotBlank(), onClick = { start(false) }) { Text("Join room") }
            if (invite.isNotEmpty()) {
                Button(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("NexaLink room", invite)
                    )
                }) { Text("Copy private room code") }
            }
        } else {
            OutlinedTextField(host, { host = it.take(253) }, label = { Text("Windows IP address") },
                singleLine = true, enabled = pending == null, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(port, { port = it.take(5) }, label = { Text("Port") },
                singleLine = true, enabled = pending == null, modifier = Modifier.fillMaxWidth())
            Button(enabled = pending == null && host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535,
                onClick = { start(true) }) { Text("Check encrypted connection") }
        }

        code?.let { displayed ->
            val action = if (chat) "chat and send your message" else "run the encrypted check"
            Text("Session code $displayed. Compare it with Windows before you $action.")
            Button(enabled = pending?.isCompleted == false, onClick = { pending?.complete(true) }) {
                Text(if (chat) "Codes match. Send message" else "Codes match. Approve check")
            }
            Button(enabled = pending?.isCompleted == false, onClick = { pending?.complete(false) }) {
                Text("Decline")
            }
        }
        if (status.isNotBlank()) Text(status)
        chatReply?.let { Text("Windows reply: $it") }
    }
}

private val REQUEST = "nexalink-connection-check-v1".toByteArray()
private val REPLY = "nexalink-connection-ok-v1".toByteArray()


private val CHAT_REQUEST = "nexalink-chat-v1\u0000".toByteArray()
private val CHAT_REPLY = "nexalink-chat-reply-v1\u0000".toByteArray()

private fun decodeReply(payload: ByteArray): String? {
    if (payload.size !in (CHAT_REPLY.size + 1)..(CHAT_REPLY.size + 4096) ||
        !payload.copyOf(CHAT_REPLY.size).contentEquals(CHAT_REPLY)) return null
    return payload.decodeToString(startIndex = CHAT_REPLY.size, throwOnInvalidSequence = true)
        .takeIf { it.isNotBlank() }
}
