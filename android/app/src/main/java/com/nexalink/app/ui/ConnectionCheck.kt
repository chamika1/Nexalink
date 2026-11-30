package com.nexalink.app.ui

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.location.LocationManagerCompat
import androidx.core.content.ContextCompat
import android.content.ClipboardManager
import android.os.SystemClock
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress

@Composable
internal fun ConnectionCheck(peer: TrustedPeerStore.Peer, internet: Boolean = false, chat: Boolean = false, fileTransfer: Boolean = false, location: Boolean = false) {
    val context = LocalContext.current
    var hasLocationPermission by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            == PackageManager.PERMISSION_GRANTED)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasLocationPermission = it
    }
    var selectedFile by remember { mutableStateOf<Uri?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        selectedFile = it
    }
    var message by remember { mutableStateOf("") }
    var conversation by remember { mutableStateOf(emptyList<String>()) }
    var readyForMessage by remember { mutableStateOf(false) }
    var nextMessage by remember { mutableStateOf<Channel<ChatAction>?>(null) }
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
        onDispose {
            pending?.complete(false)
            nextMessage?.cancel()
        }
    }

    fun start(create: Boolean) {
        val approval = CompletableDeferred<Boolean>()
        pending = approval
        val addressInput = host.trim()
        val portInput = port.toIntOrNull()
        val serverUrl = signalingUrl.trim()
        val privateCode = roomCode.trim()
        val file = selectedFile
        val outgoing = message.trim().toByteArray()
        val actions = Channel<ChatAction>(1)
        if (chat) nextMessage = actions
        conversation = emptyList()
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
                            val capability = when {
                                fileTransfer -> SessionCapability.FILE_TRANSFER
                                location -> SessionCapability.LOCATION
                                else -> SessionCapability.CHAT
                            }
                            consent.approve(peer.id, material.sessionId, capability, 60_000,
                                SystemClock.elapsedRealtime(), approval.await())
                            fun allowed() = consent.allowed(peer.id, material.sessionId, capability,
                                SystemClock.elapsedRealtime())
                            fun send(payload: ByteArray) {
                                check(allowed())
                                SecureFrame.send(stream.output, material.outboundCipher, material.sessionId, payload)
                            }
                            fun receive(): ByteArray {
                                check(allowed())
                                return SecureFrame.receive(stream.input, material.inboundCipher, material.sessionId)
                                    .also { check(allowed()) }
                            }

                            if (chat) {
                                var action: ChatAction = ChatAction.Message(outgoing)
                                while (action is ChatAction.Message) {
                                    currentCoroutineContext().ensureActive()
                                    val bytes = action.bytes
                                    send(CHAT_REQUEST + bytes)
                                    withContext(Dispatchers.Main) {
                                        conversation = (conversation + "You: ${bytes.decodeToString()}").takeLast(20)
                                        message = ""
                                        status = "Waiting for a reply…"
                                    }
                                    val reply = checkNotNull(decodeReply(receive())) { "Invalid chat reply" }
                                    currentCoroutineContext().ensureActive()
                                    send(RECEIPT)
                                    withContext(Dispatchers.Main) {
                                        conversation = (conversation + "Windows: $reply").takeLast(20)
                                        status = "Ready for the next message."
                                        readyForMessage = true
                                    }
                                    val next = withTimeoutOrNull(20_000) { actions.receive() } ?: ChatAction.End
                                    withContext(Dispatchers.Main) { readyForMessage = false }
                                    action = next
                                }
                                send(CHAT_END)
                                val ended = receive().contentEquals(CHAT_ENDED)
                                if (ended) send(RECEIPT)
                                stream.finish()
                                ended
                            } else if (fileTransfer) {
                                val source = checkNotNull(file)
                                checkNotNull(context.contentResolver.openInputStream(source)).use { input ->
                                    send("nexalink-file-v1".toByteArray())
                                    val buffer = ByteArray(32 * 1024)
                                    var total = 0
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val size = input.read(buffer)
                                        if (size < 0) break
                                        if (size == 0) continue
                                        total += size
                                        require(total <= 8 * 1024 * 1024) { "File exceeds 8 MiB" }
                                        send(byteArrayOf(1) + buffer.copyOf(size))
                                        check(receive().contentEquals("nexalink-file-chunk-ok-v1".toByteArray()))
                                    }
                                    send("nexalink-file-end-v1".toByteArray())
                                }
                                val saved = receive().contentEquals("nexalink-file-saved-v1".toByteArray())
                                if (saved) send(RECEIPT)
                                stream.finish()
                                saved
                            } else if (location) {
                                val coordinates = withTimeout(15_000) { approximateLocation(context) }
                                send("nexalink-location-v1\u0000$coordinates".toByteArray())
                                val received = receive().contentEquals("nexalink-location-received-v1".toByteArray())
                                if (received) send(RECEIPT)
                                stream.finish()
                                received
                            } else {
                                send(REQUEST)
                                val valid = receive().contentEquals(REPLY)
                                if (valid) send(RECEIPT)
                                stream.finish()
                                valid
                            }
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
                    chat -> "Encrypted chat ended."
                    fileTransfer -> "Windows saved the encrypted transfer."
                    location -> "Windows received your approximate location."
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
                readyForMessage = false
                nextMessage = null
                actions.cancel()
                pending = null
                invite = ""
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(when {
            chat -> "Chat with ${peer.name}"
            fileTransfer -> "Send a file to ${peer.name}"
            location -> "Share approximate location with ${peer.name}"
            else -> "Check connection to ${peer.name}"
        })
        if (location && !hasLocationPermission) {
            Button(onClick = { askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }) {
                Text("Allow approximate location")
            }
        }
        if (fileTransfer) {
            Button(enabled = pending == null, onClick = { filePicker.launch(arrayOf("*/*")) }) {
                Text(if (selectedFile == null) "Choose file (up to 8 MiB)" else "Choose another file")
            }
            if (selectedFile != null) Text("File selected")
        }
        if (chat) {
            OutlinedTextField(message, { message = it.take(4096) }, label = { Text("Message") },
                enabled = pending == null || readyForMessage, modifier = Modifier.fillMaxWidth())
            if (readyForMessage) {
                val bytes = message.trim().toByteArray()
                Button(enabled = bytes.size in 1..4096, onClick = {
                    if (nextMessage?.trySend(ChatAction.Message(bytes))?.isSuccess == true) {
                        readyForMessage = false
                    }
                }) { Text("Send message") }
                Button(onClick = {
                    if (nextMessage?.trySend(ChatAction.End)?.isSuccess == true) readyForMessage = false
                }) { Text("End chat") }
            }
        }
        if (internet) {
            OutlinedTextField(signalingUrl, { signalingUrl = it.take(512) },
                label = { Text("HTTPS signaling URL") }, singleLine = true,
                enabled = pending == null, modifier = Modifier.fillMaxWidth())
            val ready = signalingUrl.startsWith("https://") && pending == null &&
                (!chat || (message.isNotBlank() && message.trim().toByteArray().size <= 4096)) &&
                (!fileTransfer || selectedFile != null) && (!location || hasLocationPermission)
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
            val action = when {
                chat -> "chat and send your message"
                fileTransfer -> "send the selected file"
                location -> "share your location once"
                else -> "run the encrypted check"
            }
            Text("Session code $displayed. Compare it with Windows before you $action.")
            Button(enabled = pending?.isCompleted == false, onClick = { pending?.complete(true) }) {
                Text(when {
                    chat -> "Codes match. Send message"
                    fileTransfer -> "Codes match. Send file"
                    location -> "Codes match. Share once"
                    else -> "Codes match. Approve check"
                })
            }
            Button(enabled = pending?.isCompleted == false, onClick = { pending?.complete(false) }) {
                Text("Decline")
            }
        }
        if (status.isNotBlank()) Text(status)
        conversation.forEach { Text(it) }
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

private sealed interface ChatAction {
    data class Message(val bytes: ByteArray) : ChatAction
    data object End : ChatAction
}

private val CHAT_END = "nexalink-chat-end-v1".toByteArray()
private val CHAT_ENDED = "nexalink-chat-ended-v1".toByteArray()
private val RECEIPT = "nexalink-connection-received-v1".toByteArray()

private suspend fun approximateLocation(context: Context): String =
    suspendCancellableCoroutine { continuation ->
        val manager = checkNotNull(context.getSystemService(LocationManager::class.java))
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER)
            .firstOrNull { it in manager.getProviders(true) }
            ?: error("Enable location services")
        val cancellation = CancellationSignal()
        continuation.invokeOnCancellation { cancellation.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, provider, cancellation, ContextCompat.getMainExecutor(context)) { fix ->
            val coordinates = fix?.let {
                val latitude = (it.latitude * 1000).roundToInt() / 1000.0
                val longitude = (it.longitude * 1000).roundToInt() / 1000.0
                "$latitude,$longitude"
            }
            continuation.resume(coordinates)
        }
    } ?: error("No location fix available")
