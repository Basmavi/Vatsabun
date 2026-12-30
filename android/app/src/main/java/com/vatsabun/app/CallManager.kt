package com.vatsabun.app

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import livekit.org.webrtc.AudioSource
import livekit.org.webrtc.AudioTrack
import livekit.org.webrtc.Camera2Enumerator
import livekit.org.webrtc.CameraVideoCapturer
import livekit.org.webrtc.DefaultVideoDecoderFactory
import livekit.org.webrtc.DefaultVideoEncoderFactory
import livekit.org.webrtc.EglBase
import livekit.org.webrtc.IceCandidate
import livekit.org.webrtc.MediaConstraints
import livekit.org.webrtc.MediaStreamTrack
import livekit.org.webrtc.PeerConnection
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.RtpReceiver
import livekit.org.webrtc.RtpSender
import livekit.org.webrtc.RtpTransceiver
import livekit.org.webrtc.ScreenCapturerAndroid
import livekit.org.webrtc.SdpObserver
import livekit.org.webrtc.SessionDescription
import livekit.org.webrtc.SurfaceTextureHelper
import livekit.org.webrtc.VideoCapturer
import livekit.org.webrtc.VideoSource
import livekit.org.webrtc.VideoTrack
import livekit.org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID

enum class CallPhase { IDLE, OUTGOING, INCOMING, CONNECTING, ACTIVE, ENDED }

/** Aramadaki karşı taraf; grup aramasında her kişi için ayrı bağlantı (mesh). */
class CallPeer(val id: String, val name: String) {
    var track by mutableStateOf<VideoTrack?>(null)
    var cam by mutableStateOf(false)
    var screen by mutableStateOf(false)
    var connected by mutableStateOf(false)
    var pc: PeerConnection? = null
    var sender: RtpSender? = null
    var remoteSet = false
    val pendingIce = ArrayList<IceCandidate>()
}

/**
 * Sesli/görüntülü arama (WebRTC), birebir ve grup. Sinyalleşme mevcut WebSocket üzerinden gider,
 * medya cihazlar arasında doğrudan (DTLS-SRTP) akar; sunucu medyayı görmez.
 */
object CallManager {
    var phase by mutableStateOf(CallPhase.IDLE)
        private set
    var chatId by mutableStateOf("")
        private set
    var peerName by mutableStateOf("")
        private set
    var video by mutableStateOf(false)          // görüntülü arama mı
        private set
    var micOn by mutableStateOf(true)
        private set
    var camOn by mutableStateOf(false)
        private set
    var screenOn by mutableStateOf(false)
        private set
    var group by mutableStateOf(false)
        private set
    val peers = mutableStateListOf<CallPeer>()
    // birebir ekran için kısayollar
    val remoteCam: Boolean get() = peers.firstOrNull()?.cam == true
    val remoteScreen: Boolean get() = peers.firstOrNull()?.screen == true
    val remoteTrack: VideoTrack? get() = peers.firstOrNull()?.track
    var localTrack by mutableStateOf<VideoTrack?>(null)
        private set
    var status by mutableStateOf("")
        private set
    var startedAt by mutableStateOf(0L)
        private set
    var frontCamera by mutableStateOf(true)
        private set

    val eglBase: EglBase by lazy { EglBase.create() }

    private val main = Handler(Looper.getMainLooper())
    private val ctx: Context get() = Repo.app
    private var callId = ""
    private var peerId = ""
    private var isCaller = false
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrackOut: VideoTrack? = null
    private var helper: SurfaceTextureHelper? = null
    private var capturer: VideoCapturer? = null
    private var capturing = false
    private var mediaReady = false
    private var joined = false   // grup: sunucudaki odaya katılma isteği gönderildi
    private var hadPeer = false
    private val earlyIce = HashMap<String, ArrayList<IceCandidate>>()
    private var iceServers: List<PeerConnection.IceServer> = emptyList()
    private var projectionIntent: Intent? = null
    private val timeout = Runnable {
        if (group && phase == CallPhase.INCOMING) finish("Cevapsız arama")
        else if (phase == CallPhase.OUTGOING || phase == CallPhase.INCOMING) hangUp("Cevap yok")
    }
    private val aloneTimeout = Runnable { if (group && phase == CallPhase.ACTIVE && !hadPeer) hangUp("Cevap yok") }
    private val connectTimeout = Runnable { if (phase == CallPhase.CONNECTING) hangUp("Bağlantı kurulamadı") }

    /** Ana ekranda küçük "aramaya dön" çubuğu gösterilsin diye arama ekranı küçültülebilir. */
    var minimized by mutableStateOf(false)

    val inCall: Boolean get() = phase != CallPhase.IDLE

    /** Çözünürlük yüzdesi (veri tasarrufunda 50). */
    private fun quality(): Int = if (Store.dataSaver) 50 else Store.callQuality
    private fun fps(screen: Boolean): Int = if (Store.dataSaver) 10 else if (screen) 15 else 24

    /** Giden video bit hızı sınırı (grupta kişi sayısına bölünür). */
    private fun applyBitrate() {
        val q = quality()
        val total = when {
            Store.dataSaver -> 250_000
            q >= 100 -> 1_500_000
            q >= 75 -> 900_000
            else -> 450_000
        }
        val bps = if (group) (total / peers.size.coerceAtLeast(1)).coerceAtLeast(150_000) else total
        for (peer in peers) {
            val s = peer.sender ?: continue
            try {
                val p = s.parameters
                for (e in p.encodings) e.maxBitrateBps = bps
                s.setParameters(p)
            } catch (_: Exception) { }
        }
    }

    /** Telefon döndürülünce ekran paylaşımı boyutunu yeni yönle yenile. */
    fun onOrientation() {
        val c = capturer
        if (screenOn && c is ScreenCapturerAndroid) {
            val (w, h) = screenSize()
            try { c.changeCaptureFormat(w, h, fps(true)) } catch (_: Exception) { }
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        val m = ctx.resources.displayMetrics
        val f = quality() / 100f
        // 100% = ekranın yarısı kadar piksel (yeterince net, veri dostu)
        val w = ((m.widthPixels * 0.5f * f * 1.0f).toInt().coerceAtLeast(240)) and 1.inv()
        val h = ((m.heightPixels * 0.5f * f * 1.0f).toInt().coerceAtLeast(240)) and 1.inv()
        return w to h
    }

    private fun post(f: () -> Unit) { main.post(f) }

    // ---------- gönderme ----------
    private fun send(kind: String, data: String? = null, to: String? = null) {
        if (group) Repo.sendGroupCall(chatId, callId, kind, to, video, data)
        else Repo.sendCall(chatId, callId, kind, video, data)
    }

    // ---------- arama başlat / karşıla ----------
    fun start(chat: Chat, withVideo: Boolean) {
        if (inCall) return
        val other = if (chat.isGroup) null else (Repo.otherMember(chat) ?: return)
        reset()
        group = chat.isGroup
        chatId = chat.id
        peerName = Repo.title(chat)
        video = withVideo
        camOn = withVideo && !CallPrefs.on(Opt.CAM_OFF)
        isCaller = true
        callId = UUID.randomUUID().toString().take(24)
        if (other == null) {
            phase = CallPhase.CONNECTING
            status = "Bağlanıyor..."
            CallService.update(ctx, camera = false, projection = false)
            CallAudio.start(ctx, true)
            watchProximity()
            prepare { joinRoom() }
        } else {
            peerId = other.id
            phase = CallPhase.OUTGOING
            status = "Aranıyor..."
            send("invite")
            main.postDelayed(timeout, 45000)
            CallService.update(ctx, camera = false, projection = false)
            CallAudio.start(ctx, withVideo || CallPrefs.on(Opt.SPEAKER))
            watchProximity()
        }
    }

    fun accept() {
        if (phase != CallPhase.INCOMING) return
        stopRing()
        Notifier.cancelCall(ctx)
        main.removeCallbacks(timeout)
        phase = CallPhase.CONNECTING
        status = "Bağlanıyor..."
        camOn = video && !CallPrefs.on(Opt.CAM_OFF)
        CallService.update(ctx, camera = false, projection = false)
        CallAudio.start(ctx, video || group || CallPrefs.on(Opt.SPEAKER))
        watchProximity()
        prepare {
            if (group) joinRoom()
            else {
                addPeer(peerId)
                send("accept")
                main.postDelayed(connectTimeout, 30000)
            }
        }
    }

    fun reject() {
        if (phase != CallPhase.INCOMING) return
        if (!group) send("reject")   // grupta yalnız bu telefonda susar
        finish("")
    }

    /** Kapat (karşıya haber verir). */
    fun hangUp(text: String = "") {
        if (phase == CallPhase.IDLE || phase == CallPhase.ENDED) return
        if (group) { if (joined) send("leave") } else send("end")
        finish(text)
    }

    private fun joinRoom() {
        joined = true
        send("join")
        main.postDelayed(connectTimeout, 30000)
    }

    /** WebSocket yeniden bağlandı: grup odasından düşmüşüzdür, yeniden katıl. */
    fun onReconnect() {
        if (!group || !joined || !mediaReady || phase == CallPhase.ENDED || phase == CallPhase.IDLE) return
        for (p in peers.toList()) removePeer(p.id)
        send("join")
    }

    // ---------- gelen sinyal (birebir) ----------
    fun onSignal(j: JSONObject) {
        val kind = j.optString("kind")
        val id = j.optString("callId")
        val chat = j.optString("chatId")
        val from = j.optString("from")
        val data = if (j.isNull("data")) "" else j.optString("data")
        if (kind == "invite") {
            if (inCall) {
                if (id != callId) Repo.sendCall(chat, id, "busy", false, null)
                return
            }
            val c = Repo.chats.find { it.id == chat } ?: return
            reset()
            chatId = chat; peerId = from; callId = id
            ring(Repo.title(c), j.optBoolean("video", false), isGroup = false)
            return
        }
        if (group || id != callId || !inCall) return
        when (kind) {
            "unreachable" -> finish("Kullanıcıya ulaşılamıyor")
            "busy" -> finish("Meşgul")
            "reject" -> finish("Reddedildi")
            "end" -> finish(if (phase == CallPhase.INCOMING) "Cevapsız arama" else "Arama bitti")
            "accept" -> if (isCaller && phase == CallPhase.OUTGOING) {
                main.removeCallbacks(timeout)
                phase = CallPhase.CONNECTING
                status = "Bağlanıyor..."
                prepare {
                    val p = addPeer(peerId)
                    if (p != null) makeOffer(p)
                    main.postDelayed(connectTimeout, 30000)
                }
            }
            else -> onPeerSignal(kind, peerId, data)
        }
    }

    // ---------- gelen sinyal (grup) ----------
    fun onGroupSignal(j: JSONObject) {
        val kind = j.optString("kind")
        val id = j.optString("callId")
        val chat = j.optString("chatId")
        val from = j.optString("from")
        val data = if (j.isNull("data")) "" else j.optString("data")
        if (kind == "ring") {
            if (inCall) return
            val c = Repo.chats.find { it.id == chat } ?: return
            reset()
            chatId = chat; callId = id
            ring(Repo.title(c), j.optBoolean("video", false), isGroup = true)
            return
        }
        if (!group || chat != chatId || !inCall || phase == CallPhase.ENDED) return
        if (kind == "peers") {
            if (!joined) return
            callId = id   // var olan aramaya katıldıysak onun kimliği
            main.removeCallbacks(connectTimeout)
            phase = CallPhase.ACTIVE
            if (startedAt == 0L) startedAt = System.currentTimeMillis()
            val list = try { JSONArray(data) } catch (e: Exception) { JSONArray() }
            status = if (list.length() == 0) "Diğerleri bekleniyor..." else "Bağlanıyor..."
            for (i in 0 until list.length()) addPeer(list.getString(i))?.let { makeOffer(it) }
            if (list.length() == 0) main.postDelayed(aloneTimeout, 60000)
            return
        }
        if (id != callId) return
        when (kind) {
            "ended" -> finish(if (phase == CallPhase.INCOMING) "Cevapsız arama" else "Arama bitti")
            "full" -> finish("Arama dolu (en fazla 6 kişi)")
            "joined" -> if (joined) { hadPeer = true; if (peers.none { it.id == from }) peers.add(CallPeer(from, nameOf(from))) }
            "left" -> {
                removePeer(from)
                if (phase == CallPhase.ACTIVE && peers.isEmpty()) status = "Diğerleri bekleniyor..."
                applyBitrate()
            }
            else -> if (joined) onPeerSignal(kind, from, data)
        }
    }

    private fun ring(title: String, withVideo: Boolean, isGroup: Boolean) {
        group = isGroup
        peerName = title
        video = withVideo
        isCaller = false
        phase = CallPhase.INCOMING
        status = if (isGroup) (if (withVideo) "Görüntülü grup araması" else "Sesli grup araması")
        else (if (withVideo) "Görüntülü arama" else "Sesli arama")
        startRing()
        // uygulama ekrandaysa arama ekranı zaten görünür; değilse bildirim ve tam ekran açılır
        if (!Repo.appForeground) Notifier.incomingCall(ctx, chatId, peerName, video)
        main.postDelayed(timeout, 45000)
    }

    private fun onPeerSignal(kind: String, from: String, data: String) {
        when (kind) {
            "offer" -> {
                val sdp = try { JSONObject(data).optString("s") } catch (e: Exception) { "" }
                val peer = addPeer(from) ?: return
                val p = peer.pc ?: return
                p.setRemoteDescription(object : Obs() {
                    override fun onSetSuccess() {
                        post { if (peer.pc === p) { peer.remoteSet = true; flushIce(peer); makeAnswer(peer) } }
                    }
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
            "answer" -> {
                val sdp = try { JSONObject(data).optString("s") } catch (e: Exception) { "" }
                val peer = peers.firstOrNull { it.id == from } ?: return
                val p = peer.pc ?: return
                p.setRemoteDescription(object : Obs() {
                    override fun onSetSuccess() { post { if (peer.pc === p) { peer.remoteSet = true; flushIce(peer) } } }
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "ice" -> {
                val o = try { JSONObject(data) } catch (e: Exception) { return }
                val cand = IceCandidate(o.optString("m"), o.optInt("i"), o.optString("c"))
                val peer = peers.firstOrNull { it.id == from }
                if (peer?.pc == null) earlyIce.getOrPut(from) { ArrayList() }.add(cand)
                else if (peer.remoteSet) peer.pc?.addIceCandidate(cand)
                else peer.pendingIce.add(cand)
            }
            "video" -> {
                val o = try { JSONObject(data) } catch (e: Exception) { return }
                val peer = peers.firstOrNull { it.id == from } ?: return
                peer.cam = o.optBoolean("cam"); peer.screen = o.optBoolean("screen")
            }
        }
    }

    private fun flushIce(peer: CallPeer) {
        val p = peer.pc ?: return
        for (c in peer.pendingIce) p.addIceCandidate(c)
        peer.pendingIce.clear()
    }

    private fun nameOf(userId: String): String =
        Repo.chats.find { it.id == chatId }?.let { Repo.senderName(it, userId) } ?: peerName

    // ---------- yerel medya ve PeerConnection ----------
    private fun prepare(then: () -> Unit) {
        Repo.scope.launch {
            val servers = withContext(Dispatchers.IO) {
                val out = ArrayList<PeerConnection.IceServer>()
                try {
                    val arr = JSONObject(Api.request("GET", "/api/calls/ice").text).optJSONArray("iceServers") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val urls = ArrayList<String>()
                        val u = o.opt("urls")
                        if (u is JSONArray) for (k in 0 until u.length()) urls.add(u.getString(k)) else if (u is String) urls.add(u)
                        if (urls.isEmpty()) continue
                        val b = PeerConnection.IceServer.builder(urls)
                        if (o.has("username")) b.setUsername(o.getString("username"))
                        if (o.has("credential")) b.setPassword(o.getString("credential"))
                        out.add(b.createIceServer())
                    }
                } catch (_: Exception) { }
                if (out.isEmpty()) out.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
                out
            }
            if (!inCall || phase == CallPhase.ENDED) return@launch
            iceServers = servers
            try {
                createMedia()
                then()
            } catch (e: Exception) {
                hangUp("Arama başlatılamadı")
            }
        }
    }

    private fun factory(): PeerConnectionFactory {
        factory?.let { return it }
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx).createInitializationOptions())
        val adm = JavaAudioDeviceModule.builder(ctx).createAudioDeviceModule()
        val f = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        factory = f
        return f
    }

    private fun createMedia() {
        if (mediaReady) return
        val f = factory()
        audioSource = f.createAudioSource(MediaConstraints())
        audioTrack = f.createAudioTrack("a0", audioSource).also { it.setEnabled(micOn) }
        videoSource = f.createVideoSource(false)
        helper = SurfaceTextureHelper.create("capture", eglBase.eglBaseContext)
        videoTrackOut = f.createVideoTrack("v0", videoSource).also { it.setEnabled(true) }
        mediaReady = true
        if (video && camOn) startCamera()
    }

    /** Bu kişi için bağlantı yoksa kurar. */
    private fun addPeer(userId: String): CallPeer? {
        if (!mediaReady) return null
        var peer = peers.firstOrNull { it.id == userId }
        if (peer?.pc != null) return peer
        if (peer == null) {
            peer = CallPeer(userId, if (group) nameOf(userId) else peerName)
            peers.add(peer)
        }
        if (group) hadPeer = true
        val cfg = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val me = peer
        val p = factory().createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                val o = JSONObject().put("m", c.sdpMid ?: "").put("i", c.sdpMLineIndex).put("c", c.sdp)
                post { if (inCall && me.pc != null) send("ice", o.toString(), me.id) }
            }
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
                post {
                    if (me.pc != null) onPeerState(me, s)
                }
            }
            override fun onTrack(t: RtpTransceiver) {
                val tr = t.receiver.track()
                if (tr is VideoTrack) post { if (me.pc != null) me.track = tr }
            }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: livekit.org.webrtc.MediaStream) {}
            override fun onRemoveStream(s: livekit.org.webrtc.MediaStream) {}
            override fun onDataChannel(d: livekit.org.webrtc.DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver, s: Array<out livekit.org.webrtc.MediaStream>) {}
        }) ?: throw IllegalStateException("pc")
        me.pc = p
        p.addTrack(audioTrack, listOf("vs"))
        me.sender = p.addTrack(videoTrackOut, listOf("vs"))
        earlyIce.remove(userId)?.let { me.pendingIce.addAll(it) }
        applyBitrate()
        return me
    }

    private fun onPeerState(peer: CallPeer, s: PeerConnection.PeerConnectionState) {
        when (s) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                peer.connected = true
                if (!group && phase == CallPhase.CONNECTING) {
                    main.removeCallbacks(connectTimeout)
                    phase = CallPhase.ACTIVE
                    startedAt = System.currentTimeMillis()
                    CallFx.buzz(ctx)
                }
                status = ""
                announceVideo()
                applyBitrate()
            }
            PeerConnection.PeerConnectionState.FAILED -> {
                peer.connected = false
                if (!group && inCall) hangUp("Bağlantı koptu")
            }
            PeerConnection.PeerConnectionState.DISCONNECTED -> {
                peer.connected = false
                if (!group && phase == CallPhase.ACTIVE) status = "Bağlantı zayıf..."
            }
            else -> {}
        }
    }

    private fun removePeer(userId: String) {
        val peer = peers.firstOrNull { it.id == userId } ?: return
        val p = peer.pc
        peer.pc = null
        peer.sender = null
        peer.track = null
        peers.remove(peer)
        earlyIce.remove(userId)
        try { p?.close() } catch (_: Exception) { }
        try { p?.dispose() } catch (_: Exception) { }
    }

    private fun makeOffer(peer: CallPeer) {
        val p = peer.pc ?: return
        p.createOffer(object : Obs() {
            override fun onCreateSuccess(d: SessionDescription) {
                post {
                    if (peer.pc !== p) return@post
                    p.setLocalDescription(Obs(), d)
                    send("offer", JSONObject().put("s", d.description).toString(), peer.id)
                }
            }
        }, MediaConstraints())
    }

    private fun makeAnswer(peer: CallPeer) {
        val p = peer.pc ?: return
        p.createAnswer(object : Obs() {
            override fun onCreateSuccess(d: SessionDescription) {
                post {
                    if (peer.pc !== p) return@post
                    p.setLocalDescription(Obs(), d)
                    send("answer", JSONObject().put("s", d.description).toString(), peer.id)
                }
            }
        }, MediaConstraints())
    }

    // ---------- kamera / ekran ----------
    private fun announceVideo() {
        if (!inCall) return
        val data = JSONObject().put("cam", camOn && !screenOn).put("screen", screenOn).toString()
        if (group) for (p in peers) send("video", data, p.id) else send("video", data)
    }

    private fun startCamera() {
        val src = videoSource ?: return
        val h = helper ?: return
        if (capturing) return
        try {
            val en = Camera2Enumerator(ctx)
            val names = en.deviceNames
            val name = names.firstOrNull { if (frontCamera) en.isFrontFacing(it) else en.isBackFacing(it) }
                ?: names.firstOrNull() ?: return
            val cap = en.createCapturer(name, null)
            cap.initialize(h, ctx, src.capturerObserver)
            val f = quality() / 100f
            cap.startCapture(((960 * f).toInt() and 1.inv()).coerceAtLeast(320), ((540 * f).toInt() and 1.inv()).coerceAtLeast(180), fps(false))
            src.setIsScreencast(false)
            capturer = cap
            capturing = true
            videoTrackOut?.setEnabled(true)
            localTrack = videoTrackOut
            camOn = true
            CallService.update(ctx, camera = true, projection = false)
        } catch (e: Exception) {
            camOn = false
        }
    }

    private fun stopCapture() {
        try { capturer?.stopCapture() } catch (_: Exception) { }
        try { capturer?.dispose() } catch (_: Exception) { }
        capturer = null
        capturing = false
    }

    fun toggleMic() {
        micOn = !micOn
        audioTrack?.setEnabled(micOn)
    }

    fun toggleCam() {
        if (screenOn) return
        if (camOn) {
            stopCapture()
            camOn = false
            localTrack = null
        } else {
            startCamera()
        }
        announceVideo()
    }

    fun switchCamera() {
        val c = capturer
        if (c is CameraVideoCapturer && camOn && !screenOn) {
            c.switchCamera(null)
            frontCamera = !frontCamera
        }
    }

    /** Ekran paylaşımı izni verildi (MediaProjection sonucu). */
    fun startScreen(data: Intent) {
        if (phase != CallPhase.ACTIVE && phase != CallPhase.CONNECTING) return
        val src = videoSource ?: return
        val h = helper ?: return
        projectionIntent = data
        stopCapture()
        // Android 14: MediaProjection'dan önce uygun türde ön plan servisi çalışıyor olmalı
        CallService.update(ctx, camera = false, projection = true)
        main.postDelayed({
            if (!inCall) return@postDelayed
            try {
                val cap = ScreenCapturerAndroid(data, object : android.media.projection.MediaProjection.Callback() {
                    override fun onStop() { post { if (screenOn) stopScreen() } }
                })
                cap.initialize(h, ctx, src.capturerObserver)
                src.setIsScreencast(true)
                val (w, hh) = screenSize()
                cap.startCapture(w, hh, fps(true))
                capturer = cap
                capturing = true
                screenOn = true
                camOn = false
                localTrack = null
                videoTrackOut?.setEnabled(true)
                announceVideo()
            } catch (e: Exception) {
                screenOn = false
                CallService.update(ctx, camera = false, projection = false)
            }
        }, 300)
    }

    fun stopScreen() {
        if (!screenOn) return
        stopCapture()
        screenOn = false
        projectionIntent = null
        CallService.update(ctx, camera = false, projection = false)
        if (video) startCamera()
        announceVideo()
    }

    // ---------- bitiş ----------
    private fun finish(text: String) {
        if (phase == CallPhase.IDLE) return
        val had = phase
        stopRing()
        Notifier.cancelCall(ctx)
        main.removeCallbacks(timeout)
        main.removeCallbacks(connectTimeout)
        main.removeCallbacks(aloneTimeout)
        cleanup()
        phase = CallPhase.ENDED
        if (had == CallPhase.ACTIVE) CallFx.buzz(ctx)
        status = text.ifEmpty { "Arama bitti" }
        if (had == CallPhase.INCOMING && text == "Cevapsız arama") {
            Sounds.received()
        }
        main.postDelayed({ if (phase == CallPhase.ENDED) { phase = CallPhase.IDLE; status = "" } }, 1500)
    }

    private fun cleanup() {
        stopCapture()
        for (p in peers.toList()) removePeer(p.id)
        try { audioSource?.dispose() } catch (_: Exception) { }
        try { videoSource?.dispose() } catch (_: Exception) { }
        try { helper?.dispose() } catch (_: Exception) { }
        audioSource = null; videoSource = null; helper = null
        audioTrack = null; videoTrackOut = null
        localTrack = null
        mediaReady = false; joined = false
        earlyIce.clear()
        screenOn = false; camOn = false
        main.removeCallbacks(proximityTick)
        CallFx.proximity(ctx, false)
        CallAudio.stop(ctx)
        CallService.stop(ctx)
    }

    private fun reset() {
        main.removeCallbacks(timeout)
        main.removeCallbacks(connectTimeout)
        main.removeCallbacks(aloneTimeout)
        minimized = false
        micOn = !CallPrefs.on(Opt.MIC_OFF); screenOn = false; camOn = false
        frontCamera = !CallPrefs.on(Opt.BACK_CAM); startedAt = 0L; status = ""
        mediaReady = false; joined = false; hadPeer = false; group = false
        peers.clear(); earlyIce.clear()
    }

    /** Oturum kapanınca (çıkış) çağrılır. */
    fun shutdown() {
        if (inCall) hangUp()
        stopRing()
    }

    // ---------- zil ----------
    private fun startRing() = CallFx.startRing(ctx)

    private fun stopRing() = CallFx.stopRing(ctx)

    /** Sesli aramada telefon kulaktayken ekran kapansın; arama sürdükçe saniyede bir güncellenir. */
    private val proximityTick = object : Runnable {
        override fun run() {
            val live = phase == CallPhase.OUTGOING || phase == CallPhase.CONNECTING || phase == CallPhase.ACTIVE
            CallFx.proximity(ctx, live && !video && !camOn && !screenOn && CallAudio.onEar && CallPrefs.on(Opt.PROXIMITY))
            if (live) main.postDelayed(this, 1000)
        }
    }

    private fun watchProximity() {
        main.removeCallbacks(proximityTick)
        main.postDelayed(proximityTick, 300)
    }

    /** Uygulama çalan aramadayken arka plana alınırsa bildirim yine çıksın. */
    fun onBackground() {
        if (phase == CallPhase.INCOMING) Notifier.incomingCall(ctx, chatId, peerName, video)
    }

    open class Obs : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(e: String?) {}
        override fun onSetFailure(e: String?) {}
    }
}
