package com.vatsabun.app

import android.content.Context
import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID

enum class CallPhase { IDLE, OUTGOING, INCOMING, CONNECTING, ACTIVE, ENDED }

/**
 * Sesli/görüntülü arama (WebRTC). Sinyalleşme mevcut WebSocket üzerinden gider,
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
    var remoteCam by mutableStateOf(false)
        private set
    var remoteScreen by mutableStateOf(false)
        private set
    var remoteTrack by mutableStateOf<VideoTrack?>(null)
        private set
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
    private var pc: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrackOut: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var helper: SurfaceTextureHelper? = null
    private var capturer: VideoCapturer? = null
    private var capturing = false
    private var ringtone: Ringtone? = null
    private var pendingIce = ArrayList<IceCandidate>()
    private var remoteSet = false
    private var iceServers: List<PeerConnection.IceServer> = emptyList()
    private var projectionIntent: Intent? = null
    private val timeout = Runnable { if (phase == CallPhase.OUTGOING || phase == CallPhase.INCOMING) hangUp("Cevap yok") }
    private val connectTimeout = Runnable { if (phase == CallPhase.CONNECTING) hangUp("Bağlantı kurulamadı") }

    /** Ana ekranda küçük "aramaya dön" çubuğu gösterilsin diye arama ekranı küçültülebilir. */
    var minimized by mutableStateOf(false)

    val inCall: Boolean get() = phase != CallPhase.IDLE

    /** Çözünürlük yüzdesi (veri tasarrufunda 50). */
    private fun quality(): Int = if (Store.dataSaver) 50 else Store.callQuality
    private fun fps(screen: Boolean): Int = if (Store.dataSaver) 10 else if (screen) 15 else 24

    /** Giden video bit hızı sınırı. */
    private fun applyBitrate() {
        val s = videoSender ?: return
        try {
            val q = quality()
            val p = s.parameters
            val bps = when {
                Store.dataSaver -> 250_000
                q >= 100 -> 1_500_000
                q >= 75 -> 900_000
                else -> 450_000
            }
            for (e in p.encodings) e.maxBitrateBps = bps
            s.setParameters(p)
        } catch (_: Exception) { }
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
    private fun send(kind: String, data: String? = null) {
        Repo.sendCall(chatId, callId, kind, video, data)
    }

    // ---------- arama başlat / karşıla ----------
    fun start(chat: Chat, withVideo: Boolean) {
        if (inCall || chat.isGroup) return
        val other = Repo.otherMember(chat) ?: return
        reset()
        chatId = chat.id
        peerId = other.id
        peerName = Repo.title(chat)
        video = withVideo
        camOn = withVideo
        isCaller = true
        callId = UUID.randomUUID().toString().take(24)
        phase = CallPhase.OUTGOING
        status = "Aranıyor..."
        send("invite")
        main.postDelayed(timeout, 45000)
        CallService.update(ctx, camera = false, projection = false)
        CallAudio.start(ctx, withVideo)
    }

    fun accept() {
        if (phase != CallPhase.INCOMING) return
        stopRing()
        Notifier.cancelCall(ctx)
        main.removeCallbacks(timeout)
        phase = CallPhase.CONNECTING
        status = "Bağlanıyor..."
        camOn = video
        CallService.update(ctx, camera = false, projection = false)
        CallAudio.start(ctx, video)
        setupPeer {
            send("accept")
            main.postDelayed(connectTimeout, 30000)
        }
    }

    fun reject() {
        if (phase != CallPhase.INCOMING) return
        send("reject")
        finish("")
    }

    /** Kapat (karşıya haber verir). */
    fun hangUp(text: String = "") {
        if (phase == CallPhase.IDLE || phase == CallPhase.ENDED) return
        send("end")
        finish(text)
    }

    // ---------- gelen sinyal ----------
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
            peerName = Repo.title(c)
            video = j.optBoolean("video", false)
            isCaller = false
            phase = CallPhase.INCOMING
            status = if (video) "Görüntülü arama" else "Sesli arama"
            startRing()
            Notifier.incomingCall(ctx, chat, peerName, video)
            main.postDelayed(timeout, 45000)
            return
        }
        if (id != callId || !inCall) return
        when (kind) {
            "unreachable" -> finish("Kullanıcıya ulaşılamıyor")
            "busy" -> finish("Meşgul")
            "reject" -> finish("Reddedildi")
            "end" -> finish(if (phase == CallPhase.INCOMING) "Cevapsız arama" else "Arama bitti")
            "accept" -> if (isCaller && phase == CallPhase.OUTGOING) {
                main.removeCallbacks(timeout)
                phase = CallPhase.CONNECTING
                status = "Bağlanıyor..."
                setupPeer {
                    makeOffer()
                    main.postDelayed(connectTimeout, 30000)
                }
            }
            "offer" -> {
                val sdp = try { JSONObject(data).optString("s") } catch (e: Exception) { "" }
                val p = pc ?: return
                p.setRemoteDescription(object : Obs() {
                    override fun onSetSuccess() {
                        post { remoteSet = true; flushIce(); makeAnswer() }
                    }
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
            "answer" -> {
                val sdp = try { JSONObject(data).optString("s") } catch (e: Exception) { "" }
                val p = pc ?: return
                p.setRemoteDescription(object : Obs() {
                    override fun onSetSuccess() { post { remoteSet = true; flushIce() } }
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "ice" -> {
                val o = try { JSONObject(data) } catch (e: Exception) { return }
                val cand = IceCandidate(o.optString("m"), o.optInt("i"), o.optString("c"))
                if (remoteSet && pc != null) pc?.addIceCandidate(cand) else pendingIce.add(cand)
            }
            "video" -> {
                val o = try { JSONObject(data) } catch (e: Exception) { return }
                remoteCam = o.optBoolean("cam"); remoteScreen = o.optBoolean("screen")
            }
        }
    }

    private fun flushIce() {
        val p = pc ?: return
        for (c in pendingIce) p.addIceCandidate(c)
        pendingIce.clear()
    }

    // ---------- PeerConnection ----------
    private fun setupPeer(then: () -> Unit) {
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
            if (!inCall) return@launch
            iceServers = servers
            try {
                buildPeer()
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

    private fun buildPeer() {
        val f = factory()
        val cfg = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val p = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                val o = JSONObject().put("m", c.sdpMid ?: "").put("i", c.sdpMLineIndex).put("c", c.sdp)
                post { if (inCall) send("ice", o.toString()) }
            }
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
                post {
                    when (s) {
                        PeerConnection.PeerConnectionState.CONNECTED -> if (phase == CallPhase.CONNECTING) {
                            main.removeCallbacks(connectTimeout)
                            phase = CallPhase.ACTIVE
                            status = ""
                            startedAt = System.currentTimeMillis()
                            announceVideo()
                            applyBitrate()
                        }
                        PeerConnection.PeerConnectionState.FAILED -> if (inCall) hangUp("Bağlantı koptu")
                        PeerConnection.PeerConnectionState.DISCONNECTED -> if (phase == CallPhase.ACTIVE) status = "Bağlantı zayıf..."
                        else -> {}
                    }
                    if (s == PeerConnection.PeerConnectionState.CONNECTED && phase == CallPhase.ACTIVE) status = ""
                }
            }
            override fun onTrack(t: RtpTransceiver) {
                val tr = t.receiver.track()
                if (tr is VideoTrack) post { remoteTrack = tr }
            }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: org.webrtc.MediaStream) {}
            override fun onRemoveStream(s: org.webrtc.MediaStream) {}
            override fun onDataChannel(d: org.webrtc.DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver, s: Array<out org.webrtc.MediaStream>) {}
        }) ?: throw IllegalStateException("pc")
        pc = p

        audioSource = f.createAudioSource(MediaConstraints())
        audioTrack = f.createAudioTrack("a0", audioSource).also { it.setEnabled(micOn) }
        p.addTrack(audioTrack, listOf("vs"))

        videoSource = f.createVideoSource(false)
        helper = SurfaceTextureHelper.create("capture", eglBase.eglBaseContext)
        videoTrackOut = f.createVideoTrack("v0", videoSource).also { it.setEnabled(true) }
        videoSender = p.addTrack(videoTrackOut, listOf("vs"))
        applyBitrate()
        if (video) startCamera()
    }

    private fun makeOffer() {
        val p = pc ?: return
        p.createOffer(object : Obs() {
            override fun onCreateSuccess(d: SessionDescription) {
                p.setLocalDescription(Obs(), d)
                post { send("offer", JSONObject().put("s", d.description).toString()) }
            }
        }, MediaConstraints())
    }

    private fun makeAnswer() {
        val p = pc ?: return
        p.createAnswer(object : Obs() {
            override fun onCreateSuccess(d: SessionDescription) {
                p.setLocalDescription(Obs(), d)
                post { send("answer", JSONObject().put("s", d.description).toString()) }
            }
        }, MediaConstraints())
    }

    // ---------- kamera / ekran ----------
    private fun announceVideo() {
        if (!inCall) return
        send("video", JSONObject().put("cam", camOn && !screenOn).put("screen", screenOn).toString())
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
        cleanup()
        phase = CallPhase.ENDED
        status = text.ifEmpty { "Arama bitti" }
        if (had == CallPhase.INCOMING && text == "Cevapsız arama") {
            Sounds.received()
        }
        main.postDelayed({ if (phase == CallPhase.ENDED) { phase = CallPhase.IDLE; status = "" } }, 1500)
    }

    private fun cleanup() {
        stopCapture()
        try { pc?.close() } catch (_: Exception) { }
        try { pc?.dispose() } catch (_: Exception) { }
        pc = null
        try { audioSource?.dispose() } catch (_: Exception) { }
        try { videoSource?.dispose() } catch (_: Exception) { }
        try { helper?.dispose() } catch (_: Exception) { }
        audioSource = null; videoSource = null; helper = null
        audioTrack = null; videoTrackOut = null; videoSender = null
        remoteTrack = null; localTrack = null
        remoteSet = false
        pendingIce.clear()
        screenOn = false; camOn = false; remoteCam = false; remoteScreen = false
        CallAudio.stop(ctx)
        CallService.stop(ctx)
    }

    private fun reset() {
        main.removeCallbacks(timeout)
        main.removeCallbacks(connectTimeout)
        minimized = false
        micOn = true; screenOn = false; camOn = false; remoteCam = false; remoteScreen = false
        frontCamera = true; startedAt = 0L; status = ""
        remoteSet = false; pendingIce.clear()
    }

    /** Oturum kapanınca (çıkış) çağrılır. */
    fun shutdown() {
        if (inCall) hangUp()
        stopRing()
    }

    // ---------- zil ----------
    private fun startRing() {
        try {
            val r = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            if (android.os.Build.VERSION.SDK_INT >= 28) r.isLooping = true
            r.play()
            ringtone = r
        } catch (_: Exception) { }
    }

    private fun stopRing() {
        try { ringtone?.stop() } catch (_: Exception) { }
        ringtone = null
    }

    open class Obs : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(e: String?) {}
        override fun onSetFailure(e: String?) {}
    }
}
