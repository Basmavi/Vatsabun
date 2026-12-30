package com.vatsabun.app

data class Me(
    val id: String,
    val name: String,
    val email: String,
    val phone: String?,
    val about: String,
    val publicKey: String,
    val avatarV: Long = 0,
    val twoFactor: Boolean = false,
    val visibility: String = "everyone",
    val smsAvailable: Boolean = false,
    val official: Boolean = false,
)

data class UserLite(val id: String, val name: String, val about: String, val publicKey: String, val avatarV: Long = 0)

data class Member(
    val id: String,
    val name: String,
    val about: String,
    val publicKey: String,
    val role: String,
    val lastReadId: Int,
    val online: Boolean,
    val avatarV: Long = 0,
    val official: Boolean = false,
    /** Hesaptaki ad. [name] bu telefonda görünen addır (rehber ya da verilen isim). */
    val profileName: String = name,
)

/** Sunucudan gelen şifreli mesaj. */
data class RawMsg(
    val id: Int,
    val chatId: String,
    val senderId: String,
    val clientId: String?,
    val iv: String,
    val ct: String,
    val kind: String,
    val createdAt: Long,
    val editedAt: Long = 0,
    val deletedAt: Long = 0,
    val once: Boolean = false,
    val openedAt: Long = 0,
    val expiresAt: Long = 0,
)

/** dur: sesli mesaj süresi (saniye), 0 ise sesli mesaj değil. */
data class FileInfo(val id: String, val name: String, val mime: String, val size: Long, val sha: String, val dur: Int = 0)

/** Yanıtlanan mesajın şifreli yük içindeki özeti. */
data class ReplyRef(val id: Int, val who: String, val text: String)

/** Çözülmüş (veya gönderilmekte olan) mesaj. status: 0 gönderiliyor, 1 gönderildi, 2 başarısız. */
data class Msg(
    val key: String,
    val id: Int,
    val chatId: String,
    val senderId: String,
    val createdAt: Long,
    val text: String?,
    val file: FileInfo?,
    val status: Int,
    val undecryptable: Boolean = false,
    val clientId: String? = null,
    val reply: ReplyRef? = null,
    val edited: Boolean = false,
    val deleted: Boolean = false,
    val poll: PollInfo? = null,
    val loc: LocInfo? = null, val code: String? = null, val todo: TodoInfo? = null, val todoAdd: TodoAdd? = null,
    val once: Boolean = false, val openedAt: Long = 0,
    val expiresAt: Long = 0,
)

/** Anket (şifreli mesaj yükünde): soru, seçenekler, çoklu seçim. */
data class PollInfo(val q: String, val options: List<String>, val multi: Boolean)

/** Konum (şifreli mesaj yükünde). */
data class LocInfo(val lat: Double, val lon: Double, val until: Long = 0)
data class TodoInfo(val title: String, val items: List<String>)
data class TodoAdd(val ref: Int, val text: String)

data class Chat(
    val id: String,
    val type: String,
    val name: String?,
    val createdBy: String,
    val createdAt: Long,
    val wrappedKey: String,
    val wrappedBy: String,
    val wrappedByPublicKey: String?,
    val unread: Int,
    val lastMessage: RawMsg?,
    val members: List<Member>,
    val pinnedMessageId: Int? = null,
    val avatarV: Long = 0,
    val ttl: Int = 0,
) {
    val isGroup: Boolean get() = type == "group"
}

sealed interface Screen {
    data object Home : Screen
    data class ChatView(val id: String) : Screen
    data class ChatDetails(val id: String) : Screen
    data object NewChat : Screen
    data object NewGroup : Screen
}

/** Düzenlenemeyen / tekrar metin olarak gönderilemeyen özel mesajlar. */
val Msg.special: Boolean get() = poll != null || loc != null || code != null || todo != null || todoAdd != null
