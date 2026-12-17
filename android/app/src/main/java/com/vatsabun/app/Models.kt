package com.vatsabun.app

data class Me(
    val id: String,
    val name: String,
    val email: String,
    val phone: String?,
    val about: String,
    val publicKey: String,
)

data class UserLite(val id: String, val name: String, val about: String, val publicKey: String)

data class Member(
    val id: String,
    val name: String,
    val about: String,
    val publicKey: String,
    val role: String,
    val lastReadId: Int,
    val online: Boolean,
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
)

data class FileInfo(val id: String, val name: String, val mime: String, val size: Long, val sha: String)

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
)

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
